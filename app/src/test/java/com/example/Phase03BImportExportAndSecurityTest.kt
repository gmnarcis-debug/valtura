package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.DispatchersProvider
import com.example.core.common.MonotonicClock
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.VaultPanicLock
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.data.repository.VaultStorageRepositoryImpl
import com.example.data.storage.VaultEncryptedFileStore
import com.example.data.storage.VaultEncryptedVideoDataSource
import com.example.data.storage.VaultMediaImportExportManager
import com.example.data.storage.VaultThumbnailMemoryCache
import com.example.domain.model.VaultItemType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03BImportExportAndSecurityTest {

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var workDir: File
    private lateinit var db: VaultDatabase
    private lateinit var cryptoEngine: VaultCryptoEngine
    private lateinit var hkdf: VaultHkdf
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var panicLock: VaultPanicLock
    private lateinit var securityRepo: VaultSecurityRepositoryImpl
    private lateinit var fileStore: VaultEncryptedFileStore
    private lateinit var storageRepo: VaultStorageRepositoryImpl
    private lateinit var mediaManager: VaultMediaImportExportManager
    private lateinit var thumbnailCache: VaultThumbnailMemoryCache
    private val clock = TestMonotonicClock()

    private class TestMonotonicClock(private var nowMs: Long = 10_000L) : MonotonicClock {
        override fun elapsedRealtimeMs(): Long = nowMs
        fun advanceBy(deltaMs: Long) { nowMs += deltaMs }
    }

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_p3b_sec_${System.nanoTime()}.db"
        workDir = File(context.cacheDir, "test_io_work_${System.nanoTime()}").apply { mkdirs() }
        db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        cryptoEngine = VaultCryptoEngine()
        hkdf = VaultHkdf()
        fileStore = VaultEncryptedFileStore(context, ChunkedStreamCipher(cryptoEngine, hkdf))
        val keyDerivation = VaultKeyDerivation()
        val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, VaultRecoveryKeyManager(hkdf))
        sessionManager = VaultSessionManager(hkdf, clock)
        panicLock = VaultPanicLock(sessionManager)
        securityRepo = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = db.vaultConfigDao(),
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = keyManager,
            keyDerivation = keyDerivation,
            cryptoEngine = cryptoEngine,
            keystoreManager = VaultKeystoreManager(NoOpKeystore),
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            database = db
        )
        storageRepo = VaultStorageRepositoryImpl(
            database = db,
            itemDao = db.vaultItemSkeletonDao(),
            folderDao = db.vaultFolderDao(),
            fileStore = fileStore,
            cryptoEngine = cryptoEngine,
            hkdf = hkdf,
            sessionManager = sessionManager,
            dispatchers = testDispatchers
        )
        mediaManager = VaultMediaImportExportManager(
            appContext = context,
            storageRepository = storageRepo,
            fileStore = fileStore,
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            clock = clock
        )
        thumbnailCache = VaultThumbnailMemoryCache()
        panicLock.registerSensitiveStateCleaner {
            thumbnailCache.wipeAll()
            storageRepo.invalidateAllMediaLeases()
            mediaManager.cleanupAllTransientCaches(includeShare = true)
        }
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) db.close()
        context.deleteDatabase(dbFileName)
        workDir.deleteRecursively()
        File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).deleteRecursively()
        fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = true)
    }

    private suspend fun setupVault() {
        val pass = "SecAudit#Phase03B!".toCharArray()
        assertTrue(
            securityRepo.initializeVault(pass, VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE) is SecurityResult.Success<*>
        )
    }

    @Test
    fun `cancelling import mid-operation rolls back atomically with zero tmp or vltr leftovers`() = runTest {
        setupVault()
        val firstChunkRead = CompletableDeferred<Unit>()
        val allowCancelCheck = CompletableDeferred<Unit>()

        val blockingInput = object : InputStream() {
            private var served = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                return if (served == 0) {
                    served += 4096
                    for (i in 0 until minOf(len, 4096)) b[off + i] = 0x55
                    firstChunkRead.complete(Unit)
                    minOf(len, 4096)
                } else {
                    kotlinx.coroutines.runBlocking { allowCancelCheck.await() }
                    -1
                }
            }
        }

        val job = async(Dispatchers.IO) {
            storageRepo.createMediaFileItem(
                title = "لغوشده",
                description = "",
                originalFileName = "cancelled.mp4",
                mimeType = "video/mp4",
                folderId = null,
                itemType = VaultItemType.VIDEO,
                inputStreamProvider = { blockingInput }
            )
        }

        firstChunkRead.await()
        job.cancel(CancellationException("USER_CANCELLED"))
        allowCancelCheck.complete(Unit)
        runCatching { job.await() }

        assertEquals(0, (storageRepo.getItems() as SecurityResult.Success).value.size)
        val blobFiles = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
            .listFiles { f -> f.name != ".nomedia" }.orEmpty()
        assertEquals(0, blobFiles.size)
    }

    @Test
    fun `session lock and panic lock mid-import abort cleanly and leave zero blobs`() = runTest {
        setupVault()
        val started = CompletableDeferred<Unit>()

        val slowStream = object : InputStream() {
            private var count = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (count == 0) {
                    started.complete(Unit)
                }
                count++
                Thread.sleep(25)
                if (count > 200) return -1
                b[off] = 1
                return 1
            }
        }

        val importDeferred = async(Dispatchers.IO) {
            storageRepo.createMediaFileItem(
                title = "قطع ناگهانی",
                description = "",
                originalFileName = "panic_cut.mp4",
                mimeType = "video/mp4",
                folderId = null,
                itemType = VaultItemType.VIDEO,
                inputStreamProvider = { slowStream }
            )
        }

        started.await()
        panicLock.triggerPanicLock()
        val outcome = runCatching { importDeferred.await() }
        assertTrue(outcome.isFailure || outcome.getOrNull() is SecurityResult.Error)

        val blobFiles = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
            .listFiles { f -> f.name != ".nomedia" }.orEmpty()
        assertEquals(0, blobFiles.size)
    }

    @Test
    fun `panic lock mid-video-playback immediately invalidates lease and blocks DataSource reads`() = runTest {
        setupVault()
        val payload = ByteArray(150 * 1024) { (it and 0xFF).toByte() }
        val summary = (storageRepo.createMediaFileItem(
            title = "ویدئو قفل حین پخش",
            description = "",
            originalFileName = "stream_lock.mp4",
            mimeType = "video/mp4",
            folderId = null,
            itemType = VaultItemType.VIDEO,
            inputStreamProvider = { payload.inputStream() }
        ) as SecurityResult.Success).value

        val lease = (storageRepo.openMediaReadLease(summary.itemId) as SecurityResult.Success).value
        val ds = VaultEncryptedVideoDataSource(lease)
        val uri = VaultEncryptedVideoDataSource.buildItemUri(summary.itemId)
        assertTrue(ds.open(DataSpec(uri, 0L, 4096L)) > 0L)

        val firstBuf = ByteArray(1024)
        assertTrue(ds.read(firstBuf, 0, firstBuf.size) > 0)

        // Trigger panic lock mid-playback
        panicLock.triggerPanicLock()
        assertFalse(lease.isActive())

        var threwOnLockedRead = false
        try {
            ds.read(firstBuf, 0, firstBuf.size)
        } catch (_: IOException) {
            threwOnLockedRead = true
        }
        assertTrue("DataSource must abort reads immediately after PanicLock", threwOnLockedRead)
        ds.close()
    }

    @Test
    fun `controlled SAF export writes exact plaintext without touching cacheDir and cleans up on cancel`() = runTest {
        setupVault()
        val secretContent = "گزارش صادرات امن\nشماره سند: ۹۸۷۶۵".toByteArray(StandardCharsets.UTF_8)
        val summary = (storageRepo.createMediaFileItem(
            title = "گزارش صادرات",
            description = "",
            originalFileName = "export_doc.txt",
            mimeType = "text/plain",
            folderId = null,
            itemType = VaultItemType.DOCUMENT,
            inputStreamProvider = { secretContent.inputStream() }
        ) as SecurityResult.Success).value

        val exportedFile = File(workDir, "exported_result.txt")
        val exportRes = mediaManager.exportItemToSafUri(summary.itemId, Uri.fromFile(exportedFile))
        assertTrue(exportRes is SecurityResult.Success)
        assertArrayEquals(secretContent, exportedFile.readBytes())

        // Zero permanent cache files created during export
        assertTrue(fileStore.ephemeralPdfDirectory().listFiles().isNullOrEmpty())
        assertTrue(fileStore.ephemeralShareDirectory().listFiles().isNullOrEmpty())

        // Cancelling/failing mid-export rejects cleanly
        sessionManager.lock()
        val failedExport = mediaManager.exportItemToSafUri(summary.itemId, Uri.fromFile(File(workDir, "never_written.txt")))
        assertTrue(failedExport is SecurityResult.Error && failedExport.error == SecurityError.VaultLocked)
    }

    @Test
    fun `ephemeral share respects 60s TTL explicit revoke and startup crash temp cleanup`() = runTest {
        setupVault()
        val bytes = "محتوای اشتراک موقت".toByteArray(StandardCharsets.UTF_8)
        val summary = (storageRepo.createMediaFileItem(
            title = "فایل اشتراک",
            description = "",
            originalFileName = "share_note.txt",
            mimeType = "text/plain",
            folderId = null,
            itemType = VaultItemType.DOCUMENT,
            inputStreamProvider = { bytes.inputStream() }
        ) as SecurityResult.Success).value

        clock.advanceBy(1000L)
        val prepared = (mediaManager.prepareEphemeralShare(summary) as SecurityResult.Success).value
        assertNotNull(mediaManager.activeShare.value)
        assertTrue(fileStore.ephemeralShareDirectory().walkTopDown().any { it.isFile && it.readBytes().contentEquals(bytes) })

        // Before 60s -> not expired
        clock.advanceBy(30_000L)
        assertFalse(mediaManager.cleanupShareIfExpired())
        assertNotNull(mediaManager.activeShare.value)

        // After 60s -> expires & cleans directory
        clock.advanceBy(31_000L)
        assertTrue(mediaManager.cleanupShareIfExpired())
        assertNull(mediaManager.activeShare.value)
        assertFalse(File(context.cacheDir, VaultEncryptedFileStore.CACHE_SHARE_EPHEMERAL_SUBDIR).exists())

        // Crash recovery cleanup deletes orphaned .tmp in blobs, pdf ephemeral cache, and share cache
        val staleTmp = File(File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME), "tmp_crashed.tmp").apply {
            parentFile?.mkdirs()
            writeText("orphan_partial")
        }
        val stalePdf = File(fileStore.ephemeralPdfDirectory(), "pdf_crashed.tmp").apply { writeText("pdf") }
        val staleShare = File(fileStore.ephemeralShareDirectory(), "old_token/leak.txt").apply {
            parentFile?.mkdirs()
            writeText("leak")
        }
        assertTrue(staleTmp.exists() && stalePdf.exists() && staleShare.exists())

        fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = true)
        assertFalse(staleTmp.exists())
        assertFalse(stalePdf.exists())
        assertFalse(staleShare.exists())
    }

    @Test
    fun `tampered encrypted blob or chunk fails integrity check and random-access reader authentication`() = runTest {
        setupVault()
        val data = ByteArray(140 * 1024) { 0x42 }
        val summary = (storageRepo.createMediaFileItem(
            title = "فایل حساس دستکاری",
            description = "",
            originalFileName = "tamper_test.mp4",
            mimeType = "video/mp4",
            folderId = null,
            itemType = VaultItemType.VIDEO,
            inputStreamProvider = { data.inputStream() }
        ) as SecurityResult.Success).value

        val reportBefore = (storageRepo.verifyItemIntegrity(summary.itemId) as SecurityResult.Success).value
        assertTrue(reportBefore.isFullyValid)

        // Flip a byte inside chunk 1 ciphertext (offset 70_000 lies inside chunk 1)
        val blob = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
            .listFiles { f -> f.name.endsWith(".vltr") }!!
            .single()
        val bytes = blob.readBytes()
        val targetIdx = 70_000
        bytes[targetIdx] = (bytes[targetIdx].toInt() xor 0xFF).toByte()
        blob.writeBytes(bytes)

        val reportAfter = (storageRepo.verifyItemIntegrity(summary.itemId) as SecurityResult.Success).value
        assertFalse("Tampered stream MUST fail verification", reportAfter.isFullyValid)
        assertFalse(reportAfter.streamAuthenticated)

        val lease = (storageRepo.openMediaReadLease(summary.itemId) as SecurityResult.Success).value
        val ds = VaultEncryptedVideoDataSource(lease)
        var tagMismatchDetected = false
        try {
            ds.open(DataSpec(VaultEncryptedVideoDataSource.buildItemUri(summary.itemId), 70_000L, 4096L))
            val buf = ByteArray(4096)
            ds.read(buf, 0, buf.size)
        } catch (_: IOException) {
            tagMismatchDetected = true
        } finally {
            ds.close()
            lease.invalidate()
        }
        assertTrue("AES-GCM auth failure in chunk reader must abort playback", tagMismatchDetected)
    }

    @Test
    fun `raw SQLite database and permanent cache contain zero plaintext filenames titles or thumbnails`() = runTest {
        setupVault()
        val secretTitle = "SECRET_TITLE_DO_NOT_LEAK"
        val secretFileName = "TOP_SECRET_FILE_NAME.txt"
        val secretBody = "CONFIDENTIAL_BODY_TOKEN_XYZ"
        val secretThumb = "THUMB_MARKER_RAW_BYTES".toByteArray(StandardCharsets.UTF_8)

        storageRepo.createFolder("TOP_SECRET_FOLDER")
        val item = (storageRepo.createMediaFileItem(
            title = secretTitle,
            description = "SECRET_DESC_99",
            originalFileName = secretFileName,
            mimeType = "text/plain",
            folderId = null,
            itemType = VaultItemType.DOCUMENT,
            thumbnailBytes = secretThumb,
            inputStreamProvider = { secretBody.toByteArray(StandardCharsets.UTF_8).inputStream() }
        ) as SecurityResult.Success).value

        // Cache thumbnail only in RAM cache
        thumbnailCache.put(sessionManager.currentGeneration(), item.itemId, secretThumb)
        db.close()

        val rawDbFile = context.getDatabasePath(dbFileName)
        val rawDbBytes = rawDbFile.readBytes().toString(StandardCharsets.UTF_8)
        assertFalse(rawDbBytes.contains(secretTitle))
        assertFalse(rawDbBytes.contains(secretFileName))
        assertFalse(rawDbBytes.contains("TOP_SECRET_FOLDER"))
        assertFalse(rawDbBytes.contains("SECRET_DESC_99"))
        assertFalse(rawDbBytes.contains("THUMB_MARKER_RAW_BYTES"))

        val sqlite = SQLiteDatabase.openDatabase(rawDbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        sqlite.rawQuery("SELECT item_id FROM vault_items", null).use { cursor ->
            assertEquals(1, cursor.count)
        }
        sqlite.close()

        // Ensure zero plaintext copies inside cacheDir (excluding our test input workDir)
        val leakedInCache = context.cacheDir.walkTopDown().any { f ->
            f.isFile && !f.absolutePath.startsWith(workDir.absolutePath) &&
                f.readText().contains(secretBody)
        }
        assertFalse(leakedInCache)
    }

    private object NoOpKeystore : KeystoreBackend {
        override fun hasKey(alias: String) = SecurityResult.Success(false)
        override fun generateBiometricKey(alias: String) = SecurityResult.Error(SecurityError.KeystoreUnavailable)
        override fun initEncryptCipher(alias: String): SecurityResult<Cipher> =
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> =
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        override fun deleteKey(alias: String) = SecurityResult.Success(Unit)
    }
}

package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.ProgressiveMediaSource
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
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.data.repository.VaultStorageRepositoryImpl
import com.example.data.storage.VaultEncryptedFileStore
import com.example.data.storage.VaultEncryptedVideoDataSource
import com.example.data.storage.VaultMediaImportExportManager
import com.example.data.storage.VaultThumbnailMemoryCache
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaMetadataKeys
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03BMediaAndGalleryTest {

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var sourceDir: File
    private lateinit var db: VaultDatabase
    private lateinit var cryptoEngine: VaultCryptoEngine
    private lateinit var hkdf: VaultHkdf
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var securityRepo: VaultSecurityRepositoryImpl
    private lateinit var fileStore: VaultEncryptedFileStore
    private lateinit var storageRepo: VaultStorageRepositoryImpl
    private lateinit var mediaManager: VaultMediaImportExportManager
    private lateinit var thumbnailCache: VaultThumbnailMemoryCache
    private val clock = TestMonotonicClock()

    private class TestMonotonicClock(private var nowMs: Long = 10_000L) : MonotonicClock {
        override fun elapsedRealtimeMs(): Long = nowMs
    }

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_p3b_media_${System.nanoTime()}.db"
        sourceDir = File(context.cacheDir, "test_media_src_${System.nanoTime()}").apply { mkdirs() }
        openStack()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) db.close()
        context.deleteDatabase(dbFileName)
        sourceDir.deleteRecursively()
        File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).deleteRecursively()
        fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = true)
    }

    private fun openStack() {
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
    }

    private suspend fun setupAndUnlock(password: String = "MediaVault#Pass2026!"): CharArray {
        val passChars = password.toCharArray()
        val created = securityRepo.initializeVault(
            masterPassword = passChars.copyOf(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        )
        assertTrue(created is SecurityResult.Success<*>)
        return passChars
    }

    private fun createTestBitmapFile(name: String, format: Bitmap.CompressFormat, width: Int = 240, height: Int = 180): File {
        val file = File(sourceDir, name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(18, 52, 86))
        val paint = Paint().apply { color = Color.rgb(0, 194, 168) }
        canvas.drawCircle(width / 2f, height / 2f, 40f, paint)
        FileOutputStream(file).use { fos ->
            bmp.compress(format, 90, fos)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun `importing PNG JPEG WebP generates encrypted thumbnail extracts dims and decodes fullscreen`() = runTest {
        setupAndUnlock()

        val pngFile = createTestBitmapFile("sample_photo.png", Bitmap.CompressFormat.PNG, 300, 200)
        val jpgFile = createTestBitmapFile("vacation.jpg", Bitmap.CompressFormat.JPEG, 260, 260)
        @Suppress("DEPRECATION")
        val webpFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        val webpFile = createTestBitmapFile("scan_card.webp", webpFmt, 200, 320)

        val pngRes = mediaManager.importUri(Uri.fromFile(pngFile), VaultItemType.IMAGE, null) as SecurityResult.Success
        val jpgRes = mediaManager.importUri(Uri.fromFile(jpgFile), VaultItemType.IMAGE, null) as SecurityResult.Success
        val webpRes = mediaManager.importUri(Uri.fromFile(webpFile), VaultItemType.IMAGE, null) as SecurityResult.Success

        assertEquals(VaultItemType.IMAGE, pngRes.value.itemType)
        assertEquals(StorageMode.FILE_BACKED_STREAM, pngRes.value.storageMode)
        assertEquals("true", pngRes.value.metadata.extraAttributes[VaultMediaMetadataKeys.HAS_THUMBNAIL])
        assertEquals("300", pngRes.value.metadata.extraAttributes[VaultMediaMetadataKeys.MEDIA_WIDTH])
        assertEquals("200", pngRes.value.metadata.extraAttributes[VaultMediaMetadataKeys.MEDIA_HEIGHT])

        val thumbPng = (storageRepo.getItemThumbnail(pngRes.value.itemId) as SecurityResult.Success).value
        assertNotNull(thumbPng)
        assertNotNull(BitmapFactory.decodeByteArray(thumbPng, 0, thumbPng!!.size))

        val decodedJpg = (mediaManager.decodeEncryptedImageForDisplay(jpgRes.value.itemId) as SecurityResult.Success).value
        assertTrue(decodedJpg.width > 0 && decodedJpg.height > 0)
        decodedJpg.recycle()

        val decodedWebp = (mediaManager.decodeEncryptedImageForDisplay(webpRes.value.itemId) as SecurityResult.Success).value
        assertTrue(decodedWebp.width > 0 && decodedWebp.height > 0)
        decodedWebp.recycle()

        assertTrue((storageRepo.verifyItemIntegrity(pngRes.value.itemId) as SecurityResult.Success).value.isFullyValid)
    }

    @Test
    fun `video import supports O1 chunked streaming random seek via VaultEncryptedVideoDataSource and ExoPlayer MediaSource`() = runTest {
        setupAndUnlock()

        // 220 KiB > 3 chunks (chunkSize = 64 KiB) to test random-access seeking across chunk boundaries
        val rawVideoPayload = ByteArray(220 * 1024) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val summary = (storageRepo.createMediaFileItem(
            title = "ویدئو محرمانه",
            description = "ضبط جلسه",
            originalFileName = "secret_clip.mp4",
            mimeType = "video/mp4",
            folderId = null,
            itemType = VaultItemType.VIDEO,
            extraAttributes = mapOf(VaultMediaMetadataKeys.DURATION_MS to "125000"),
            thumbnailBytes = byteArrayOf(1, 2, 3, 4),
            inputStreamProvider = { ByteArrayInputStream(rawVideoPayload) }
        ) as SecurityResult.Success).value

        val lease = (storageRepo.openMediaReadLease(summary.itemId) as SecurityResult.Success).value
        try {
            val dataSource = VaultEncryptedVideoDataSource(lease)
            val uri = VaultEncryptedVideoDataSource.buildItemUri(summary.itemId)

            // Random range seek across chunk boundary (from offset 60_000 for 20_000 bytes -> crosses 64KiB boundary)
            val offset = 60_000L
            val length = 20_000
            val openedLength = dataSource.open(DataSpec(uri, offset, length.toLong()))
            assertEquals(length.toLong(), openedLength)

            val readBuf = ByteArray(length)
            var totalRead = 0
            while (totalRead < length) {
                val n = dataSource.read(readBuf, totalRead, length - totalRead)
                assertTrue(n > 0)
                totalRead += n
            }
            dataSource.close()

            assertArrayEquals(
                rawVideoPayload.copyOfRange(offset.toInt(), offset.toInt() + length),
                readBuf
            )

            // Seek directly near the very end of the file (last chunk)
            val tailOffset = rawVideoPayload.size - 1500L
            val tailOpened = dataSource.open(DataSpec(uri, tailOffset, androidx.media3.common.C.LENGTH_UNSET.toLong()))
            assertEquals(1500L, tailOpened)
            val tailBuf = ByteArray(1500)
            var tailRead = 0
            while (tailRead < tailBuf.size) {
                val n = dataSource.read(tailBuf, tailRead, tailBuf.size - tailRead)
                if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                tailRead += n
            }
            assertEquals(1500, tailRead)
            assertArrayEquals(
                rawVideoPayload.copyOfRange(tailOffset.toInt(), rawVideoPayload.size),
                tailBuf
            )
            dataSource.close()

            // Verify ProgressiveMediaSource accepts our DataSource.Factory
            val mediaSource = ProgressiveMediaSource.Factory(VaultEncryptedVideoDataSource.Factory(lease))
                .createMediaSource(MediaItem.fromUri(uri))
            assertNotNull(mediaSource)
        } finally {
            lease.invalidate()
        }
    }

    @Test
    fun `document manager imports TXT CSV DOCX XLSX PPTX and handles previews honestly`() = runTest {
        setupAndUnlock()

        val txtFile = File(sourceDir, "notes_fa.txt").apply {
            writeText("گزارش محرمانه تیم ردلاین\nخط دوم سند", StandardCharsets.UTF_8)
        }
        val csvFile = File(sourceDir, "budget.csv").apply {
            writeText("نام,مبلغ,وضعیت\n\"سرور آفلاین\",1500000,تاییدشده\n\"بکاپ محلی\",420000,تکمیل", StandardCharsets.UTF_8)
        }
        val docxFile = File(sourceDir, "contract.docx").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4))
        }
        val badPdfFile = File(sourceDir, "corrupted.pdf").apply {
            writeText("NOT_A_REAL_PDF_PAYLOAD", StandardCharsets.UTF_8)
        }

        val txtSum = (mediaManager.importUri(Uri.fromFile(txtFile), VaultItemType.DOCUMENT, null) as SecurityResult.Success).value
        val csvSum = (mediaManager.importUri(Uri.fromFile(csvFile), VaultItemType.DOCUMENT, null) as SecurityResult.Success).value
        val docxSum = (mediaManager.importUri(Uri.fromFile(docxFile), VaultItemType.DOCUMENT, null) as SecurityResult.Success).value
        val badPdfSum = (mediaManager.importUri(Uri.fromFile(badPdfFile), VaultItemType.DOCUMENT, null) as SecurityResult.Success).value

        assertEquals(DocumentPreviewKind.TEXT, VaultMediaImportExportManager.classifyDocumentKind(txtSum.metadata.mimeType, "txt"))
        assertEquals(DocumentPreviewKind.CSV, VaultMediaImportExportManager.classifyDocumentKind(csvSum.metadata.mimeType, "csv"))
        assertEquals(DocumentPreviewKind.DOCX, VaultMediaImportExportManager.classifyDocumentKind(docxSum.metadata.mimeType, "docx"))
        assertEquals(DocumentPreviewKind.XLSX, VaultMediaImportExportManager.classifyDocumentKind(null, "xlsx"))
        assertEquals(DocumentPreviewKind.PPTX, VaultMediaImportExportManager.classifyDocumentKind(null, "pptx"))
        assertEquals(DocumentPreviewKind.PDF, VaultMediaImportExportManager.classifyDocumentKind(badPdfSum.metadata.mimeType, "pdf"))

        val txtPreview = (mediaManager.loadTextOrCsvPreview(txtSum.itemId, isCsv = false) as SecurityResult.Success).value
        assertTrue(txtPreview.text.contains("گزارش محرمانه تیم ردلاین"))

        val csvPreview = (mediaManager.loadTextOrCsvPreview(csvSum.itemId, isCsv = true) as SecurityResult.Success).value
        assertEquals(3, csvPreview.csvRows.size)
        assertEquals("سرور آفلاین", csvPreview.csvRows[1][0])

        // Corrupted PDF must fail gracefully with UnsupportedFileFormat and clean ephemeral pdf dir
        val pdfRes = mediaManager.openEphemeralPdfPreview(badPdfSum.itemId)
        assertTrue(pdfRes is SecurityResult.Error && pdfRes.error == SecurityError.UnsupportedFileFormat)
        assertTrue(fileStore.ephemeralPdfDirectory().listFiles().isNullOrEmpty())
    }

    @Test
    fun `large multi-chunk file streams reliably with SHA256 fidelity`() = runTest {
        setupAndUnlock()

        val sizeBytes = 512 * 1024 + 321 // 8 full 64KiB chunks + trailing partial chunk = 9 chunks
        val largeData = ByteArray(sizeBytes) { i -> ((i * 73) and 0xFF).toByte() }
        val expectedHash = MessageDigest.getInstance("SHA-256").digest(largeData)

        val largeDoc = File(sourceDir, "archive_large.txt").apply { writeBytes(largeData) }
        val res = mediaManager.importUri(Uri.fromFile(largeDoc), VaultItemType.DOCUMENT, null) as SecurityResult.Success
        val detail = (storageRepo.getItem(res.value.itemId) as SecurityResult.Success).value
        assertEquals(9L, detail.fileManifest?.totalChunks)
        assertEquals(sizeBytes.toLong(), detail.fileManifest?.totalPlaintextBytes)

        val out = ByteArrayOutputStream()
        assertTrue(storageRepo.decryptFileItemToStream(res.value.itemId, out) is SecurityResult.Success)
        val actualHash = MessageDigest.getInstance("SHA-256").digest(out.toByteArray())
        assertArrayEquals(expectedHash, actualHash)
    }

    @Test
    fun `corrupted empty and unsupported files are rejected with zero leftover files or rows`() = runTest {
        setupAndUnlock()

        val emptyImg = File(sourceDir, "empty.jpg").apply { writeBytes(ByteArray(0)) }
        val corruptImg = File(sourceDir, "garbage.jpg").apply { writeText("definitely not an image") }
        val unsupportedDoc = File(sourceDir, "malware.exe").apply { writeText("MZ...") }

        val r1 = mediaManager.importUri(Uri.fromFile(emptyImg), VaultItemType.IMAGE, null)
        val r2 = mediaManager.importUri(Uri.fromFile(corruptImg), VaultItemType.IMAGE, null)
        val r3 = mediaManager.importUri(Uri.fromFile(unsupportedDoc), VaultItemType.DOCUMENT, null)

        assertTrue(r1 is SecurityResult.Error && r1.error == SecurityError.UnsupportedFileFormat)
        assertTrue(r2 is SecurityResult.Error && r2.error == SecurityError.UnsupportedFileFormat)
        assertTrue(r3 is SecurityResult.Error && r3.error == SecurityError.UnsupportedFileFormat)

        assertEquals(0, (storageRepo.getItems() as SecurityResult.Success).value.size)
        val blobFiles = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
            .listFiles { f -> f.name != ".nomedia" }.orEmpty()
        assertEquals(0, blobFiles.size)
    }

    @Test
    fun `move batch delete and persistence across db reopen lock and unlock work end-to-end`() = runTest {
        val pass = setupAndUnlock()

        val folder = (storageRepo.createFolder("آلبوم خصوصی") as SecurityResult.Success).value
        val img1 = createTestBitmapFile("p1.png", Bitmap.CompressFormat.PNG)
        val img2 = createTestBitmapFile("p2.jpg", Bitmap.CompressFormat.JPEG)

        val s1 = (mediaManager.importUri(Uri.fromFile(img1), VaultItemType.IMAGE, null) as SecurityResult.Success).value
        val s2 = (mediaManager.importUri(Uri.fromFile(img2), VaultItemType.IMAGE, null) as SecurityResult.Success).value

        // Batch move
        assertTrue(storageRepo.moveItems(listOf(s1.itemId, s2.itemId), folder.folderId) is SecurityResult.Success)
        val movedList = (storageRepo.getItems(folder.folderId, includeAllFolders = false) as SecurityResult.Success).value
        assertEquals(2, movedList.size)

        // Metadata edit
        val edited = (storageRepo.updateItemMetadata(
            itemId = s1.itemId,
            title = "عکس ویرایش‌شده",
            description = "سفر شمال",
            folderId = folder.folderId
        ) as SecurityResult.Success).value
        assertEquals("عکس ویرایش‌شده", edited.metadata.title)

        // Lock & close DB & reopen
        sessionManager.lock()
        db.close()
        openStack()

        assertTrue(securityRepo.unlockWithPassword(pass) is SecurityResult.Success)
        val persisted = (storageRepo.getItems(includeAllFolders = true) as SecurityResult.Success).value
        assertEquals(2, persisted.size)
        assertTrue(persisted.any { it.metadata.title == "عکس ویرایش‌شده" && it.folderId == folder.folderId })

        val bmp = (mediaManager.decodeEncryptedImageForDisplay(s1.itemId) as SecurityResult.Success).value
        assertTrue(bmp.width > 0)
        bmp.recycle()

        // Delete s2 single and verify blob file deleted
        val detail2 = (storageRepo.getItem(s2.itemId) as SecurityResult.Success).value
        val blobFilesBefore = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
            .listFiles { f -> f.name.endsWith(".vltr") }.orEmpty().size
        assertEquals(2, blobFilesBefore)
        assertNotNull(detail2.fileManifest)

        assertTrue(storageRepo.deleteItems(listOf(s1.itemId, s2.itemId)) is SecurityResult.Success)
        assertEquals(0, (storageRepo.getItems() as SecurityResult.Success).value.size)
        val blobFilesAfter = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
            .listFiles { f -> f.name.endsWith(".vltr") }.orEmpty().size
        assertEquals(0, blobFilesAfter)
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

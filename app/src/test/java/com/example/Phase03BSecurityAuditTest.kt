package com.example

import android.content.ClipDescription
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.ByteArrayUtils
import com.example.core.common.DispatchersProvider
import com.example.core.common.MonotonicClock
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultChunkedMediaReader
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.crypto.VaultPayloadCodec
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
import com.example.feature.common.VaultWindowSecurity
import com.example.feature.home.OpenedAudioPlayerState
import com.example.feature.home.OpenedVideoViewerState
import com.example.feature.home.SecureAudioPlayerDialog
import com.example.feature.home.SecureVideoPlayerDialog
import com.example.ui.theme.VaultoraTheme
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03BSecurityAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var workDir: File
    private lateinit var db: VaultDatabase
    private lateinit var cryptoEngine: VaultCryptoEngine
    private lateinit var hkdf: VaultHkdf
    private lateinit var streamCipher: ChunkedStreamCipher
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
    }

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_p3b_audit_${System.nanoTime()}.db"
        workDir = File(context.cacheDir, "test_audit_work_${System.nanoTime()}").apply { mkdirs() }
        db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        cryptoEngine = VaultCryptoEngine()
        hkdf = VaultHkdf()
        streamCipher = ChunkedStreamCipher(cryptoEngine, hkdf)
        fileStore = VaultEncryptedFileStore(context, streamCipher)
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
        sessionManager.registerOnLockCleaner {
            thumbnailCache.wipeAll()
            storageRepo.invalidateAllMediaLeases()
            mediaManager.cleanupAllTransientCaches(includeShare = false)
            fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = false)
        }
        panicLock.registerSensitiveStateCleaner {
            thumbnailCache.wipeAll()
            storageRepo.invalidateAllMediaLeases()
            mediaManager.cleanupAllTransientCaches(includeShare = true)
            fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = true)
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
        val pass = "SecAudit#2026Vault!".toCharArray()
        assertTrue(
            securityRepo.initializeVault(pass, VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE)
                is SecurityResult.Success<*>
        )
    }

    private fun parseStreamFrames(vltrBytes: ByteArray): Pair<ByteArray, MutableList<ByteArray>> {
        val header = vltrBytes.copyOfRange(0, ChunkedStreamCipher.HEADER_SIZE_BYTES)
        val body = ByteArrayInputStream(
            vltrBytes,
            ChunkedStreamCipher.HEADER_SIZE_BYTES,
            vltrBytes.size - ChunkedStreamCipher.HEADER_SIZE_BYTES
        )
        val dis = DataInputStream(body)
        val frames = mutableListOf<ByteArray>()
        while (body.available() > 0) {
            val len = dis.readInt()
            val frame = ByteArray(len)
            dis.readFully(frame)
            frames.add(frame)
        }
        return header to frames
    }

    private fun rebuildStream(header: ByteArray, frames: List<ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.write(header)
        frames.forEach { frame ->
            dos.writeInt(frame.size)
            dos.write(frame)
        }
        dos.flush()
        return baos.toByteArray()
    }

    // 1. Session lock and Panic Lock immediately wipe RAM thumbnails, active leases, and ephemeral caches
    @Test
    fun `session lock and panic lock immediately wipe leases thumbnails and temp files and export blocks when locked`() = runTest {
        setupVault()
        val payload = ByteArray(180_000) { idx -> (idx * 13 + 7).toByte() }
        val imported = (storageRepo.createMediaFileItem(
            title = "export-cancel-target",
            description = "",
            originalFileName = "secret.bin",
            mimeType = "application/octet-stream",
            folderId = null,
            itemType = VaultItemType.DOCUMENT,
            inputStreamProvider = { ByteArrayInputStream(payload) }
        ) as SecurityResult.Success).value

        val gen = sessionManager.currentGeneration()
        thumbnailCache.put(gen, imported.itemId, byteArrayOf(1, 2, 3, 4))
        val lease = (storageRepo.openMediaReadLease(imported.itemId) as SecurityResult.Success).value
        assertTrue(lease.isActive())

        val fakePdfTmp = File(fileStore.ephemeralPdfDirectory(), "ephemeral_doc_test.pdf").apply {
            writeText("temp-pdf")
        }
        assertTrue(fakePdfTmp.exists())

        // Normal lock (e.g., auto-lock) MUST immediately invalidate lease, thumbnail RAM, and PDF temp files
        sessionManager.lock()
        assertFalse(lease.isActive())
        assertNull(thumbnailCache.get(gen, imported.itemId))
        assertFalse(fakePdfTmp.exists())

        // Export attempt while locked must fail cleanly without creating target file
        val partialDestFile = File(workDir, "partial_export_output.bin")
        val blockedExport = mediaManager.exportItemToSafUri(imported.itemId, Uri.fromFile(partialDestFile))
        assertTrue(blockedExport is SecurityResult.Error)
        assertFalse(partialDestFile.exists())

        // Re-unlock, verify PanicLock also wipes share dir and re-locks session
        assertTrue(
            securityRepo.unlockWithPassword("SecAudit#2026Vault!".toCharArray()) is SecurityResult.Success<*>
        )
        val shareFile = File(fileStore.ephemeralShareDirectory(), "temp_share.png").apply {
            parentFile?.mkdirs()
            writeText("shared")
        }
        panicLock.triggerPanicLock()
        assertFalse(shareFile.exists())
        assertFalse(sessionManager.isUnlocked())
    }

    // 2. Chunk tampering (bit flip in nonce, ciphertext, tag) fails both ChunkedStreamCipher and VaultChunkedMediaReader
    @Test
    fun `tampering nonce ciphertext or tag in any chunk is rejected by both stream cipher and media reader`() = runTest {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val fileId = ByteArrayUtils.generateRandomBytes(16)
        val plaintext = ByteArray(140_000) { (it % 251).toByte() }
        val originalOut = ByteArrayOutputStream()
        val meta = (streamCipher.encryptStream(
            input = ByteArrayInputStream(plaintext),
            output = originalOut,
            masterKey = masterKey,
            fileId = fileId,
            chunkSize = 32 * 1024
        ) as SecurityResult.Success).value
        val validVltr = originalOut.toByteArray()
        assertEquals(5L, meta.totalChunks)

        val (header, frames) = parseStreamFrames(validVltr)
        assertEquals(5, frames.size)

        val fileKey = (hkdf.deriveDomainKey(
            masterKey,
            VaultHkdf.KeyDomain.FILE_STREAM,
            ByteArrayUtils.toHex(fileId)
        ) as SecurityResult.Success).value
        val manifest = VaultPayloadCodec.EncryptedFileManifestPayload(
            fileId = fileId,
            relativeEncryptedPath = "blobs/tamper.vltr",
            chunkSize = 32 * 1024,
            totalChunks = 5L,
            totalPlaintextBytes = plaintext.size.toLong(),
            plaintextSha256 = ByteArray(32)
        )

        val tamperTargets = listOf(
            1 to 2, // chunk 1, inside nonce
            2 to VaultCryptoEngine.NONCE_SIZE_BYTES + 10, // chunk 2, inside ciphertext
            4 to frames[4].size - 2 // final chunk, inside GCM auth tag
        )

        for ((chunkIdx, byteOffset) in tamperTargets) {
            val mutatedFrames = frames.map { it.copyOf() }
            mutatedFrames[chunkIdx][byteOffset] = (mutatedFrames[chunkIdx][byteOffset].toInt() xor 0xFF).toByte()
            val mutatedBytes = rebuildStream(header, mutatedFrames)

            val streamResult = streamCipher.decryptStream(
                input = ByteArrayInputStream(mutatedBytes),
                output = ByteArrayOutputStream(),
                masterKey = masterKey
            )
            assertTrue("Expected stream decryption failure for chunk $chunkIdx", streamResult is SecurityResult.Error)

            val tmpBlob = File(workDir, "tamper_${chunkIdx}_$byteOffset.vltr").apply {
                writeBytes(mutatedBytes)
            }
            VaultChunkedMediaReader(tmpBlob, manifest, fileKey, cryptoEngine).use { reader ->
                val outBuf = ByteArray(plaintext.size)
                var threw = false
                try {
                    reader.readAt(0L, outBuf, 0, outBuf.size)
                } catch (_: IOException) {
                    threw = true
                }
                assertTrue("Expected VaultChunkedMediaReader failure for chunk $chunkIdx", threw)
            }
        }
    }

    // 3. Chunk reordering, deletion, duplication, and 1..3-byte trailing append / extra chunk append
    @Test
    fun `chunk reordering deletion duplication trailing garbage bytes and extra chunks are rejected`() = runTest {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val fileId = ByteArrayUtils.generateRandomBytes(16)
        val plaintext = ByteArray(10_000) { (it * 5).toByte() }
        val originalOut = ByteArrayOutputStream()
        (streamCipher.encryptStream(
            input = ByteArrayInputStream(plaintext),
            output = originalOut,
            masterKey = masterKey,
            fileId = fileId,
            chunkSize = 2048
        ) as SecurityResult.Success).value
        val validVltr = originalOut.toByteArray()
        val (header, frames) = parseStreamFrames(validVltr)
        assertTrue(frames.size >= 4)

        val fileKey = (hkdf.deriveDomainKey(
            masterKey,
            VaultHkdf.KeyDomain.FILE_STREAM,
            ByteArrayUtils.toHex(fileId)
        ) as SecurityResult.Success).value
        val validManifest = VaultPayloadCodec.EncryptedFileManifestPayload(
            fileId = fileId,
            relativeEncryptedPath = "blobs/reorder.vltr",
            chunkSize = 2048,
            totalChunks = frames.size.toLong(),
            totalPlaintextBytes = plaintext.size.toLong(),
            plaintextSha256 = ByteArray(32)
        )

        val attacks = mutableListOf<Pair<String, ByteArray>>()
        val reordered = frames.map { it.copyOf() }.toMutableList()
        val tmp = reordered[1]
        reordered[1] = reordered[2]
        reordered[2] = tmp
        attacks.add("reordered" to rebuildStream(header, reordered))

        val deleted = frames.map { it.copyOf() }.toMutableList().apply { removeAt(1) }
        attacks.add("deleted_middle" to rebuildStream(header, deleted))

        val duplicated = frames.map { it.copyOf() }.toMutableList().apply { add(1, frames[1].copyOf()) }
        attacks.add("duplicated_chunk" to rebuildStream(header, duplicated))

        val truncated = frames.map { it.copyOf() }.toMutableList().apply { removeAt(lastIndex) }
        attacks.add("truncated_final" to rebuildStream(header, truncated))

        for (extraLen in 1..3) {
            val withTrailingBytes = validVltr + ByteArray(extraLen) { 0x42 }
            attacks.add("trailing_${extraLen}_bytes" to withTrailingBytes)
        }

        val extraChunkAfterFinal = frames.map { it.copyOf() } + listOf(frames[0].copyOf())
        attacks.add("extra_chunk_after_final" to rebuildStream(header, extraChunkAfterFinal))

        for ((name, attackedBytes) in attacks) {
            val decResult = streamCipher.decryptStream(
                input = ByteArrayInputStream(attackedBytes),
                output = ByteArrayOutputStream(),
                masterKey = masterKey
            )
            assertTrue("Attack '$name' must fail in ChunkedStreamCipher", decResult is SecurityResult.Error)

            val attackedBlob = File(workDir, "attack_$name.vltr").apply { writeBytes(attackedBytes) }
            var readerRejected = false
            try {
                VaultChunkedMediaReader(attackedBlob, validManifest, fileKey, cryptoEngine).use { reader ->
                    val buf = ByteArray(plaintext.size)
                    reader.readAt(0L, buf, 0, buf.size)
                }
            } catch (_: IOException) {
                readerRejected = true
            }
            assertTrue("Attack '$name' must fail in VaultChunkedMediaReader", readerRejected)
        }
    }

    // 4. Manifest corruption / bad totalChunks / invalid chunkSize
    @Test
    fun `tampered manifest bounds and arithmetic mismatches are rejected on decode and media open`() {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val fileId = ByteArrayUtils.generateRandomBytes(16)
        val dummyFile = File(workDir, "dummy.vltr").apply { writeBytes(ByteArray(128)) }

        val badChunkCountManifest = VaultPayloadCodec.EncryptedFileManifestPayload(
            fileId = fileId,
            relativeEncryptedPath = "blobs/bad.vltr",
            chunkSize = 4096,
            totalChunks = 99L, // Impossible for 5000 plaintext bytes (must be 2)
            totalPlaintextBytes = 5000L,
            plaintextSha256 = ByteArray(32)
        )
        val encoded = (VaultPayloadCodec.encodeFileManifest(badChunkCountManifest) as SecurityResult.Success).value
        val decoded = VaultPayloadCodec.decodeFileManifest(encoded)
        assertTrue(decoded is SecurityResult.Error)

        var readerFailed = false
        try {
            VaultChunkedMediaReader(dummyFile, badChunkCountManifest, masterKey, cryptoEngine).close()
        } catch (_: IOException) {
            readerFailed = true
        }
        assertTrue(readerFailed)

        val tinyChunkManifest = badChunkCountManifest.copy(chunkSize = 128, totalChunks = 1L, totalPlaintextBytes = 10L)
        val encodedTiny = (VaultPayloadCodec.encodeFileManifest(tinyChunkManifest) as SecurityResult.Success).value
        assertTrue(VaultPayloadCodec.decodeFileManifest(encodedTiny) is SecurityResult.Error)
    }

    // 5. Crash / orphan recovery: unreferenced .vltr deleted safely ONLY when unlocked & manifests valid
    @Test
    fun `orphan blob reconciliation cleans orphaned vltr only when unlocked without touching valid items`() = runTest {
        setupVault()
        val item = (storageRepo.createMediaFileItem(
            title = "valid-photo",
            description = "",
            originalFileName = "valid.png",
            mimeType = "image/png",
            folderId = null,
            itemType = VaultItemType.IMAGE,
            inputStreamProvider = { ByteArrayInputStream(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)) }
        ) as SecurityResult.Success).value

        val blobDir = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).apply { mkdirs() }
        val orphanBlob = File(blobDir, "${UUID.randomUUID()}.vltr").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val staleTmp = File(blobDir, "crashed_import.vltr.tmp").apply { writeBytes(byteArrayOf(5, 6, 7)) }
        assertTrue(orphanBlob.exists())
        assertTrue(staleTmp.exists())

        // While locked -> must NOT run and must NOT touch blobs!
        sessionManager.lock()
        assertEquals(0, storageRepo.reconcileOrphanEncryptedBlobs())
        assertTrue(orphanBlob.exists())

        // Unlock -> cleans orphan & stale temp, while keeping valid item's .vltr untouched!
        assertTrue(
            securityRepo.unlockWithPassword("SecAudit#2026Vault!".toCharArray()) is SecurityResult.Success<*>
        )
        val removedCount = storageRepo.reconcileOrphanEncryptedBlobs()
        assertTrue(removedCount >= 1)
        assertFalse(orphanBlob.exists())
        assertFalse(staleTmp.exists())

        val integrity = (storageRepo.verifyItemIntegrity(item.itemId) as SecurityResult.Success).value
        assertTrue(integrity.isFullyValid)
    }

    // 6. Startup & foreground-while-locked zero temp cleanup
    @Test
    fun `cleanupTransientArtifactsOnStartup removes pdf share and tmp artifacts completely`() {
        val pdfDir = fileStore.ephemeralPdfDirectory()
        val shareDir = fileStore.ephemeralShareDirectory()
        val blobDir = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).apply { mkdirs() }

        val pdfFile = File(pdfDir, "leftover.pdf").apply { writeText("pdf") }
        val shareFile = File(shareDir, "leftover.png").apply { writeText("png") }
        val tmpFile = File(blobDir, "incomplete.tmp").apply { writeText("tmp") }

        mediaManager.cleanupAllTransientCaches(includeShare = true)
        fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = true)

        assertFalse(pdfFile.exists())
        assertFalse(shareFile.exists())
        assertFalse(tmpFile.exists())
    }

    // 7. DataSource + Video/Audio Compose UI lifecycle pause & playback lock invalidation
    @Test
    fun `video dataSource double open lock mid-read and dialog lifecycle pause work securely`() = runTest {
        setupVault()
        val videoBytes = ByteArray(100_000) { (it * 3).toByte() }
        val item = (storageRepo.createMediaFileItem(
            title = "demo-clip",
            description = "",
            originalFileName = "demo.mp4",
            mimeType = "video/mp4",
            folderId = null,
            itemType = VaultItemType.VIDEO,
            inputStreamProvider = { ByteArrayInputStream(videoBytes) }
        ) as SecurityResult.Success).value

        val lease = (storageRepo.openMediaReadLease(item.itemId) as SecurityResult.Success).value
        val dataSource = VaultEncryptedVideoDataSource(lease)
        val spec = DataSpec(VaultEncryptedVideoDataSource.buildItemUri(item.itemId))

        assertEquals(videoBytes.size.toLong(), dataSource.open(spec))
        assertEquals(videoBytes.size.toLong(), dataSource.open(spec))
        val firstSlice = ByteArray(16)
        assertEquals(16, dataSource.read(firstSlice, 0, 16))
        assertArrayEquals(videoBytes.copyOfRange(0, 16), firstSlice)

        sessionManager.lock()
        assertFalse(lease.isActive())
        var failedOnLock = false
        try {
            dataSource.read(firstSlice, 0, 16)
        } catch (_: IOException) {
            failedOnLock = true
        }
        assertTrue(failedOnLock)
        dataSource.close()

        var failedReopen = false
        try {
            dataSource.open(spec)
        } catch (_: IOException) {
            failedReopen = true
        }
        assertTrue(failedReopen)

        assertTrue(
            securityRepo.unlockWithPassword("SecAudit#2026Vault!".toCharArray()) is SecurityResult.Success<*>
        )
        val liveLease = (storageRepo.openMediaReadLease(item.itemId) as SecurityResult.Success).value
        val lifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
            override val lifecycle: Lifecycle get() = registry
        }

        var showAudio by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalLifecycleOwner provides lifecycleOwner
            ) {
                VaultoraTheme {
                    if (!showAudio) {
                        SecureVideoPlayerDialog(
                            state = OpenedVideoViewerState(summary = item, lease = liveLease),
                            integrityReport = null,
                            folders = emptyList(),
                            isProcessing = false,
                            onDismiss = {},
                            onUpdateMetadata = { _, _, _ -> },
                            onVerifyIntegrity = {},
                            onRequestExport = {},
                            onRequestShare = {},
                            onDeleteItem = {}
                        )
                    } else {
                        SecureAudioPlayerDialog(
                            state = OpenedAudioPlayerState(summary = item.copy(itemType = VaultItemType.AUDIO), lease = liveLease),
                            coverBitmapBytes = null,
                            integrityReport = null,
                            folders = emptyList(),
                            isProcessing = false,
                            onDismiss = {},
                            onUpdateMetadata = { _, _, _ -> },
                            onVerifyIntegrity = {},
                            onRequestExport = {},
                            onRequestShare = {},
                            onDeleteItem = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_secure_video_player").assertIsDisplayed()
        composeRule.onNodeWithTag("video_player_surface").assertIsDisplayed()
        // Non-MP4 payload causes ExoPlayer onPlayerError -> error banner shown & playback controls disabled
        composeRule.onNodeWithTag("video_play_pause_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("video_timeline_slider").assertIsNotEnabled()

        composeRule.runOnUiThread {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        composeRule.waitForIdle()

        showAudio = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_secure_audio_player").assertIsDisplayed()

        sessionManager.lock()
        composeRule.waitForIdle()
        assertFalse(liveLease.isActive())
        composeRule.onNodeWithTag("audio_play_pause_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("audio_timeline_slider").assertIsNotEnabled()
    }

    // 8. Large multi-chunk file streaming (> 1.5 MiB = 24 chunks) + 0-byte SAF import rejection
    @Test
    fun `large multi-chunk file streams cleanly and zero-byte import leaves no record`() = runTest {
        setupVault()
        val largeSize = 1_572_864
        val sourceFile = File(workDir, "large_1_5mb.txt")
        FileOutputStream(sourceFile).use { fos ->
            val pattern = ByteArray(4096) { (it * 19 + 3).toByte() }
            var written = 0
            while (written < largeSize) {
                val n = minOf(pattern.size, largeSize - written)
                fos.write(pattern, 0, n)
                written += n
            }
        }

        val uri = Uri.fromFile(sourceFile)
        val imported = (mediaManager.importUri(
            uri = uri,
            targetType = VaultItemType.DOCUMENT,
            folderId = null
        ) as SecurityResult.Success).value

        assertEquals(largeSize.toLong(), imported.metadata.contentSizeBytes)
        val exportFile = File(workDir, "large_out.bin")
        assertTrue(mediaManager.exportItemToSafUri(imported.itemId, Uri.fromFile(exportFile)) is SecurityResult.Success<*>)
        assertEquals(largeSize.toLong(), exportFile.length())
        assertArrayEquals(sourceFile.readBytes().copyOfRange(0, 8192), exportFile.readBytes().copyOfRange(0, 8192))

        val zeroFile = File(workDir, "zero_unknown.png").apply { writeBytes(ByteArray(0)) }
        val zeroImport = mediaManager.importUri(
            uri = Uri.fromFile(zeroFile),
            targetType = VaultItemType.IMAGE,
            folderId = null
        )
        assertTrue(zeroImport is SecurityResult.Error)
        assertEquals(SecurityError.UnsupportedFileFormat, (zeroImport as SecurityResult.Error).error)
    }

    // 9. Nested recursive folder deletion invalidates open media leases and wipes all DB rows & blobs
    @Test
    fun `recursive nested folder delete invalidates active leases and deletes every blob with zero orphans`() = runTest {
        setupVault()
        val rootFolder = (storageRepo.createFolder("Root", "", null) as SecurityResult.Success).value
        val childFolder = (storageRepo.createFolder("Child", "", rootFolder.folderId) as SecurityResult.Success).value
        val grandchildFolder = (storageRepo.createFolder("Grandchild", "", childFolder.folderId) as SecurityResult.Success).value

        val mediaA = (storageRepo.createMediaFileItem(
            title = "a.mp4",
            description = "",
            originalFileName = "a.mp4",
            mimeType = "video/mp4",
            folderId = childFolder.folderId,
            itemType = VaultItemType.VIDEO,
            inputStreamProvider = { ByteArrayInputStream(ByteArray(70_000) { 1 }) }
        ) as SecurityResult.Success).value

        val mediaB = (storageRepo.createMediaFileItem(
            title = "b.mp3",
            description = "",
            originalFileName = "b.mp3",
            mimeType = "audio/mpeg",
            folderId = grandchildFolder.folderId,
            itemType = VaultItemType.AUDIO,
            inputStreamProvider = { ByteArrayInputStream(ByteArray(50_000) { 2 }) }
        ) as SecurityResult.Success).value

        val leaseA = (storageRepo.openMediaReadLease(mediaA.itemId) as SecurityResult.Success).value
        val leaseB = (storageRepo.openMediaReadLease(mediaB.itemId) as SecurityResult.Success).value
        assertTrue(leaseA.isActive() && leaseB.isActive())
        assertTrue(fileStore.calculateEncryptedStorageBytes() > 0L)

        assertTrue(storageRepo.deleteFolder(rootFolder.folderId, deleteContents = true) is SecurityResult.Success<*>)
        assertFalse(leaseA.isActive())
        assertFalse(leaseB.isActive())
        assertEquals(0L, fileStore.calculateEncryptedStorageBytes())
        assertTrue(fileStore.listEncryptedBlobNames().isEmpty())
        assertEquals(0, (storageRepo.getFolders() as SecurityResult.Success).value.size)
        assertEquals(0, (storageRepo.getItems() as SecurityResult.Success).value.size)
    }

    // 10. Clipboard sensitive flag helper & decodeFileManifest 0-byte file manifest compatibility
    @Test
    fun `sensitive clipboard marks EXTRA_IS_SENSITIVE on API 33 plus and zero-byte file manifest remains valid`() {
        val clip = VaultWindowSecurity.createSensitiveClipData("Vaultora Recovery Key", "AAAA-BBBB")
        assertEquals("AAAA-BBBB", clip.getItemAt(0).text.toString())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(
                clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            )
        }

        val zeroManifest = VaultPayloadCodec.EncryptedFileManifestPayload(
            fileId = ByteArrayUtils.generateRandomBytes(16),
            relativeEncryptedPath = "blobs/empty.vltr",
            chunkSize = ChunkedStreamCipher.DEFAULT_CHUNK_SIZE_BYTES,
            totalChunks = 1L,
            totalPlaintextBytes = 0L,
            plaintextSha256 = ByteArray(32)
        )
        val encoded = (VaultPayloadCodec.encodeFileManifest(zeroManifest) as SecurityResult.Success).value
        val roundTrip = VaultPayloadCodec.decodeFileManifest(encoded)
        assertTrue(roundTrip is SecurityResult.Success)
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

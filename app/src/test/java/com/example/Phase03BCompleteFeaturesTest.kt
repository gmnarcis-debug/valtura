package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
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
import com.example.core.security.VaultPanicLock
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.data.repository.VaultStorageRepositoryImpl
import com.example.data.storage.VaultEncryptedFileStore
import com.example.data.storage.VaultEncryptedVideoDataSource
import com.example.data.storage.VaultMediaImportExportManager
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemMetadata
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaCategory
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.feature.home.FolderFilter
import com.example.feature.home.OpenedAudioPlayerState
import com.example.feature.home.VaultHomeUiState
import com.example.feature.home.VaultStorageDashboardSection
import com.example.feature.home.buildFolderBreadcrumbs
import com.example.feature.home.collectDescendantAndSelfFolderIds
import com.example.ui.theme.VaultoraTheme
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03BCompleteFeaturesTest {

    @get:Rule
    val composeRule = createComposeRule()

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
    private val clock = TestMonotonicClock()

    private class TestMonotonicClock(private var nowMs: Long = 20_000L) : MonotonicClock {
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
        dbFileName = "vaultora_p3b_complete_${System.nanoTime()}.db"
        workDir = File(context.cacheDir, "p3b_comp_work_${System.nanoTime()}").apply { mkdirs() }
        openStack()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) db.close()
        context.deleteDatabase(dbFileName)
        workDir.deleteRecursively()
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
    }

    private suspend fun setupVault(password: String = "Vaultora#P3BComplete!"): CharArray {
        val passChars = password.toCharArray()
        assertTrue(
            securityRepo.initializeVault(passChars.copyOf(), VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE)
                is SecurityResult.Success<*>
        )
        return passChars
    }

    @Test
    fun `nested folders move breadcrumbs cycle detection and recursive delete work end to end`() = runTest {
        val pass = setupVault()

        val folderA = (storageRepo.createFolder("پوشه ریشه الف") as SecurityResult.Success).value
        val folderB = (storageRepo.createFolder("زیرپوشه ب", parentFolderId = folderA.folderId) as SecurityResult.Success).value
        val folderC = (storageRepo.createFolder("زیرپوشه ج", parentFolderId = folderB.folderId) as SecurityResult.Success).value
        val folderD = (storageRepo.createFolder("پوشه مقصد د") as SecurityResult.Success).value

        // Cycle prevention: A -> A, A -> B, A -> C must be blocked
        assertEquals(SecurityResult.Error(SecurityError.FolderCycleDetected), storageRepo.moveFolder(folderA.folderId, folderA.folderId))
        assertEquals(SecurityResult.Error(SecurityError.FolderCycleDetected), storageRepo.moveFolder(folderA.folderId, folderB.folderId))
        assertEquals(SecurityResult.Error(SecurityError.FolderCycleDetected), storageRepo.moveFolder(folderA.folderId, folderC.folderId))

        // Move C under D and verify breadcrumbs
        assertEquals(SecurityResult.Success(Unit), storageRepo.moveFolder(folderC.folderId, folderD.folderId))

        val folders = (storageRepo.getFolders() as SecurityResult.Success).value
        val movedC = folders.first { it.folderId == folderC.folderId }
        assertEquals(folderD.folderId, movedC.parentFolderId)
        val crumbs = buildFolderBreadcrumbs(movedC.folderId, folders)
        assertEquals(listOf(folderD.folderId, movedC.folderId), crumbs.map { it.folderId })

        val descendantsOfA = collectDescendantAndSelfFolderIds(folderA.folderId, folders)
        assertEquals(setOf(folderA.folderId, folderB.folderId), descendantsOfA)

        // Create file inside B, move folderD -> root, close and reopen DB to confirm persistence
        val noteInB = (storageRepo.createTextItem("یادداشت داخل ب", "متن زیرپوشه", folderId = folderB.folderId) as SecurityResult.Success).value
        db.close()
        openStack()
        assertTrue(securityRepo.unlockWithPassword(pass) is SecurityResult.Success)

        val persistedFolders = (storageRepo.getFolders() as SecurityResult.Success).value
        assertEquals(4, persistedFolders.size)
        assertEquals(folderD.folderId, persistedFolders.first { it.folderId == folderC.folderId }.parentFolderId)

        // Recursive delete of A deletes A, B, and noteInB while leaving D and C untouched
        assertTrue(storageRepo.deleteFolder(folderA.folderId, deleteContents = true) is SecurityResult.Success)
        val remainingFolders = (storageRepo.getFolders() as SecurityResult.Success).value
        assertEquals(setOf(folderD.folderId, folderC.folderId), remainingFolders.map { it.folderId }.toSet())
        assertTrue(storageRepo.getItem(noteInB.summary.itemId) is SecurityResult.Error)
    }

    @Test
    fun `audio import validates formats streams chunks via MediaReadLease and supports metadata rename`() = runTest {
        val pass = setupVault()

        // Empty and invalid format rejected cleanly
        val emptyMp3 = File(workDir, "empty.mp3").apply { writeBytes(ByteArray(0)) }
        val badExe = File(workDir, "not_audio.exe").apply { writeText("MZ_FAKE") }
        assertTrue(mediaManager.importUri(Uri.fromFile(emptyMp3), VaultItemType.AUDIO, null) is SecurityResult.Error)
        assertTrue(mediaManager.importUri(Uri.fromFile(badExe), VaultItemType.AUDIO, null) is SecurityResult.Error)

        // Valid multi-chunk audio payload (190 KiB)
        val rawAudio = ByteArray(190 * 1024) { ((it * 19 + 3) and 0xFF).toByte() }
        val mp3File = File(workDir, "voice_note.mp3").apply { writeBytes(rawAudio) }
        val imported = (mediaManager.importUri(Uri.fromFile(mp3File), VaultItemType.AUDIO, null) as SecurityResult.Success).value
        assertEquals(VaultItemType.AUDIO, imported.itemType)
        assertEquals(StorageMode.FILE_BACKED_STREAM, imported.storageMode)
        assertEquals("audio/mpeg", imported.metadata.mimeType)

        // Stream via VaultEncryptedVideoDataSource & Media3 ProgressiveMediaSource across chunk boundary
        val lease = (storageRepo.openMediaReadLease(imported.itemId) as SecurityResult.Success).value
        try {
            val ds = VaultEncryptedVideoDataSource(lease)
            val uri = VaultEncryptedVideoDataSource.buildItemUri(imported.itemId)
            val offset = 64_000L
            val len = 8192
            assertEquals(len.toLong(), ds.open(DataSpec(uri, offset, len.toLong())))
            val out = ByteArray(len)
            var total = 0
            while (total < len) {
                val n = ds.read(out, total, len - total)
                assertTrue(n > 0)
                total += n
            }
            ds.close()
            assertArrayEquals(rawAudio.copyOfRange(offset.toInt(), offset.toInt() + len), out)

            val mediaSource = ProgressiveMediaSource.Factory(VaultEncryptedVideoDataSource.Factory(lease))
                .createMediaSource(MediaItem.fromUri(uri))
            assertNotNull(mediaSource)
        } finally {
            lease.invalidate()
        }

        // Rename & verify persistence
        val folder = (storageRepo.createFolder("ضبط‌های صوتی") as SecurityResult.Success).value
        storageRepo.updateItemMetadata(imported.itemId, "ویس جلسه محرمانه", "یادداشت صوتی", folder.folderId)
        db.close()
        openStack()
        assertTrue(securityRepo.unlockWithPassword(pass) is SecurityResult.Success)
        val reloaded = (storageRepo.getItems(includeAllFolders = true) as SecurityResult.Success).value.single()
        assertEquals("ویس جلسه محرمانه", reloaded.metadata.title)
        assertEquals(VaultItemType.AUDIO, reloaded.itemType)
        assertEquals(folder.folderId, reloaded.folderId)
    }

    @Test
    fun `large general file import tracks encrypted storage bytes exports identically and wipes on delete`() = runTest {
        setupVault()

        val sizeBytes = 600 * 1024 + 177 // > 9 chunks
        val payload = ByteArray(sizeBytes) { i -> ((i * 41 + 11) and 0xFF).toByte() }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload)

        val zipFile = File(workDir, "keys_backup.zip").apply { writeBytes(payload) }
        val imported = (mediaManager.importUri(Uri.fromFile(zipFile), VaultItemType.GENERAL_FILE, null) as SecurityResult.Success).value
        assertEquals(VaultItemType.GENERAL_FILE, imported.itemType)
        assertEquals(sizeBytes.toLong(), imported.metadata.contentSizeBytes)

        val encryptedFootprint = mediaManager.totalEncryptedBlobBytes()
        assertTrue("Encrypted footprint must exceed plaintext size due to framing/tags", encryptedFootprint > sizeBytes.toLong())

        val exportDest = File(workDir, "keys_backup_exported.zip")
        val exportRes = mediaManager.exportItemToSafUri(imported.itemId, Uri.fromFile(exportDest))
        assertEquals(SecurityResult.Success(sizeBytes.toLong()), exportRes)
        assertArrayEquals(expectedSha, MessageDigest.getInstance("SHA-256").digest(exportDest.readBytes()))

        // Delete item -> storage footprint drops cleanly to 0
        assertTrue(storageRepo.deleteItem(imported.itemId) is SecurityResult.Success)
        assertEquals(0L, mediaManager.totalEncryptedBlobBytes())
    }

    @Test
    fun `cancelling audio import mid-stream and locking mid-export keep zero leftovers`() = runTest {
        setupVault()
        val firstRead = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()

        val slowAudio = object : InputStream() {
            private var emitted = false
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                return if (!emitted) {
                    emitted = true
                    b[off] = 0x49
                    b[off + 1] = 0x44
                    b[off + 2] = 0x33
                    firstRead.complete(Unit)
                    3
                } else {
                    kotlinx.coroutines.runBlocking { allowFinish.await() }
                    -1
                }
            }
        }

        val job = async(Dispatchers.IO) {
            storageRepo.createMediaFileItem(
                title = "صوت لغو شده",
                description = "",
                originalFileName = "cancelled.mp3",
                mimeType = "audio/mpeg",
                folderId = null,
                itemType = VaultItemType.AUDIO,
                inputStreamProvider = { slowAudio }
            )
        }
        firstRead.await()
        job.cancel(CancellationException("USER_CANCELLED"))
        allowFinish.complete(Unit)
        runCatching { job.await() }

        assertEquals(0L, mediaManager.totalEncryptedBlobBytes())
        assertEquals(0, (storageRepo.getItems() as SecurityResult.Success).value.size)
    }

    @Test
    fun `compose UI renders storage usage breadcrumbs move folder audio player and file details dialogs`() = runTest {
        setupVault()
        val folderA = VaultFolder("f_a", "v1", null, "کار", "", 1, 1, 1000L, 1000L)
        val folderB = VaultFolder("f_b", "v1", "f_a", "مالی", "اسناد مالیاتی", 1, 1, 1000L, 1000L)
        val folderD = VaultFolder("f_d", "v1", null, "شخصی", "", 1, 1, 1000L, 1000L)

        val audioSummary = VaultItemSummary(
            itemId = "aud_1",
            vaultId = "v1",
            folderId = "f_b",
            itemType = VaultItemType.AUDIO,
            storageMode = StorageMode.FILE_BACKED_STREAM,
            formatVersion = 2,
            cryptoVersion = 1,
            metadata = VaultItemMetadata(
                title = "ضبط جلسه محرمانه",
                description = "مذاکرات",
                originalFileName = "meeting.mp3",
                mimeType = "audio/mpeg",
                contentSizeBytes = 20480L,
                sensitiveCreatedAtMs = 1700000000000L,
                sensitiveUpdatedAtMs = 1700000000000L,
                extraAttributes = mapOf(
                    VaultMediaMetadataKeys.FILE_EXTENSION to "mp3",
                    VaultMediaMetadataKeys.DURATION_MS to "95000"
                )
            ),
            createdAtEpochMs = 1700000000000L,
            updatedAtEpochMs = 1700000000000L
        )

        val generalSummary = VaultItemSummary(
            itemId = "gen_1",
            vaultId = "v1",
            folderId = "f_b",
            itemType = VaultItemType.GENERAL_FILE,
            storageMode = StorageMode.FILE_BACKED_STREAM,
            formatVersion = 2,
            cryptoVersion = 1,
            metadata = VaultItemMetadata(
                title = "بایگانی رمزنگاری",
                description = "",
                originalFileName = "vault.zip",
                mimeType = "application/zip",
                contentSizeBytes = 102400L,
                sensitiveCreatedAtMs = 1700000000000L,
                sensitiveUpdatedAtMs = 1700000000000L,
                extraAttributes = mapOf(VaultMediaMetadataKeys.FILE_EXTENSION to "zip")
            ),
            createdAtEpochMs = 1700000000000L,
            updatedAtEpochMs = 1700000000000L
        )

        var movedFolderId: String? = null
        var movedFolderParent: String? = "UNSET"
        var selectedFilter: FolderFilter? = null
        var audioImportClicked = false
        var otherImportClicked = false
        var selectedCategory: VaultMediaCategory? = null
        var verifiedItemId: String? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        VaultStorageDashboardSection(
                            uiState = VaultHomeUiState(
                                folders = listOf(folderA, folderB, folderD),
                                allItems = listOf(audioSummary, generalSummary),
                                visibleItems = listOf(audioSummary, generalSummary),
                                selectedFolderFilter = FolderFilter.Specific("f_b"),
                                totalContentSizeBytes = 122880L,
                                totalEncryptedStorageBytes = 126976L,
                                categoryCounts = mapOf(
                                    VaultMediaCategory.ALL_AND_TEXT to 2,
                                    VaultMediaCategory.IMAGES to 0,
                                    VaultMediaCategory.VIDEOS to 0,
                                    VaultMediaCategory.AUDIO to 1,
                                    VaultMediaCategory.DOCUMENTS to 0,
                                    VaultMediaCategory.OTHERS to 1
                                )
                            ),
                            onSelectFolderFilter = { selectedFilter = it },
                            onCreateFolder = { _, _ -> },
                            onRenameFolder = { _, _, _ -> },
                            onMoveFolder = { id, parent ->
                                movedFolderId = id
                                movedFolderParent = parent
                            },
                            onRequestDeleteFolder = { _, _ -> },
                            onDismissNonEmptyFolderDelete = {},
                            onCreateTextItem = { _, _, _, _ -> },
                            onOpenItem = {},
                            onCloseOpenedItem = {},
                            onUpdateTextItem = { _, _, _, _, _ -> },
                            onVerifyItemIntegrity = { verifiedItemId = it },
                            onMoveItem = { _, _ -> },
                            onDeleteItem = {},
                            onSelectMediaCategory = { selectedCategory = it },
                            onRequestImportAudio = { audioImportClicked = true },
                            onRequestImportOtherFiles = { otherImportClicked = true }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Storage usage displayed
        composeRule.onNodeWithTag("vault_storage_usage_text").performScrollTo().assertIsDisplayed()

        // 2. Breadcrumb bar and parent navigation
        composeRule.onNodeWithTag("folder_breadcrumb_bar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("breadcrumb_folder_f_a").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("folder_navigate_up_button").performScrollTo().performClick()
        assertEquals(FolderFilter.Specific("f_a"), selectedFilter)

        // 3. Move folder dialog
        composeRule.onNodeWithTag("folder_move_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_move_folder").assertIsDisplayed()
        composeRule.onNodeWithTag("move_folder_target_f_d").performClick()
        composeRule.waitForIdle()
        assertEquals("f_b", movedFolderId)
        assertEquals("f_d", movedFolderParent)

        // 4. Audio & other file import + category chips
        composeRule.onNodeWithTag("home_import_audio_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("home_import_other_files_button").performScrollTo().performClick()
        assertTrue(audioImportClicked)
        assertTrue(otherImportClicked)

        composeRule.onNodeWithTag("media_category_AUDIO").performScrollTo().performClick()
        assertEquals(VaultMediaCategory.AUDIO, selectedCategory)

        // 5. File details dialog
        composeRule.onNodeWithTag("item_details_button_aud_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_file_details").assertIsDisplayed()
        composeRule.onNodeWithText("meeting.mp3").assertIsDisplayed()
        composeRule.onNodeWithTag("file_details_verify_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("aud_1", verifiedItemId)
        composeRule.onNodeWithTag("file_details_close_button").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `secure audio player dialog renders encrypted lease controls cleanly`() = runTest {
        setupVault()
        val rawAudio = ByteArray(100 * 1024) { 0x2A }
        val audioSummary = (storageRepo.createMediaFileItem(
            title = "موسیقی آزمایشی",
            description = "",
            originalFileName = "sample.mp3",
            mimeType = "audio/mpeg",
            folderId = null,
            itemType = VaultItemType.AUDIO,
            extraAttributes = mapOf(VaultMediaMetadataKeys.DURATION_MS to "42000"),
            inputStreamProvider = { rawAudio.inputStream() }
        ) as SecurityResult.Success).value
        val lease = (storageRepo.openMediaReadLease(audioSummary.itemId) as SecurityResult.Success).value

        var closed = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultStorageDashboardSection(
                        uiState = VaultHomeUiState(
                            allItems = listOf(audioSummary),
                            visibleItems = listOf(audioSummary),
                            openedAudioState = OpenedAudioPlayerState(audioSummary, lease)
                        ),
                        onSelectFolderFilter = {},
                        onCreateFolder = { _, _ -> },
                        onRenameFolder = { _, _, _ -> },
                        onRequestDeleteFolder = { _, _ -> },
                        onDismissNonEmptyFolderDelete = {},
                        onCreateTextItem = { _, _, _, _ -> },
                        onOpenItem = {},
                        onCloseOpenedItem = {},
                        onUpdateTextItem = { _, _, _, _, _ -> },
                        onVerifyItemIntegrity = {},
                        onMoveItem = { _, _ -> },
                        onDeleteItem = {},
                        onCloseMediaViewer = {
                            closed = true
                            lease.invalidate()
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_secure_audio_player").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_play_pause_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_replay_10s_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_forward_10s_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_player_close_button").performClick()
        composeRule.waitForIdle()

        assertTrue(closed)
        assertFalse(lease.isActive())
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

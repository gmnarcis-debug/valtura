package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.PersianFormatter
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.data.database.VaultDatabase
import com.example.data.storage.VaultEncryptedFileStore
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaCategory
import com.example.feature.home.FolderFilter
import com.example.feature.home.VaultHomeScreen
import com.example.feature.home.VaultHomeViewModel
import com.example.ui.theme.VaultoraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w380dp-h800dp-xxhdpi")
class VaultMultiFileImportDisplayTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var workDir: File
    private lateinit var viewModelStore: ViewModelStore

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        workDir = File(app.cacheDir, "vault_multi_test_${System.nanoTime()}").apply { mkdirs() }
        viewModelStore = ViewModelStore()
        resetVaultState()
    }

    @After
    fun tearDown() {
        runCatching {
            viewModelStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
        resetVaultState()
        workDir.deleteRecursively()
    }

    private fun resetVaultState() {
        runBlocking(Dispatchers.IO) {
            VaultServiceLocator.panicLock.triggerPanicLock()
            val fileStore = VaultServiceLocator.provideFileStore(app)
            fileStore.listEncryptedBlobNames().forEach { name ->
                fileStore.deleteEncryptedBlob(name)
            }
            fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = true)
            VaultDatabase.getInstance(app).clearAllTables()
            File(app.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).deleteRecursively()
        }
    }

    private fun initAndUnlockVault(password: String = "VaultoraMulti#2026!"): String {
        val secRepo = VaultServiceLocator.provideSecurityRepository(app)
        return runBlocking {
            val res = secRepo.initializeVault(
                password.toCharArray(),
                VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            )
            check(res is SecurityResult.Success) { "initializeVault failed: $res" }
            checkNotNull(
                VaultDatabase.getInstance(app).vaultConfigDao().getPrimaryConfig()?.vaultId
            ) { "Primary VaultConfig missing after initializeVault" }
        }
    }

    private fun createViewModel(
        store: ViewModelStore = viewModelStore,
        key: String = "vm_${System.nanoTime()}"
    ): VaultHomeViewModel {
        return ViewModelProvider(
            store,
            ViewModelProvider.AndroidViewModelFactory.getInstance(app)
        )[key, VaultHomeViewModel::class.java]
    }

    private fun mountHomeScreen(vm: VaultHomeViewModel) {
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultHomeScreen(viewModel = vm, activity = null)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun createPng(name: String, color: Int): Uri {
        val file = File(workDir, name)
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        bmp.recycle()
        return Uri.fromFile(file)
    }

    private fun createBinaryFile(name: String, bytes: ByteArray): Uri {
        val file = File(workDir, name)
        file.writeBytes(bytes)
        return Uri.fromFile(file)
    }

    private fun createTextFile(name: String, text: String): Uri {
        val file = File(workDir, name)
        file.writeText(text, Charsets.UTF_8)
        return Uri.fromFile(file)
    }

    private fun encryptedBlobNames(): List<String> {
        return VaultServiceLocator.provideFileStore(app).listEncryptedBlobNames()
    }

    private fun waitUntil(timeoutMs: Long = 15_000L, description: String = "condition", predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            if (predicate()) return
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
        assertTrue("Timed out waiting for: $description", predicate())
    }

    private fun waitForItemCount(vm: VaultHomeViewModel, expectedAllCount: Int) {
        waitUntil(description = "allItems.size == $expectedAllCount and importProgress == null") {
            val st = vm.uiState.value
            st.importProgress == null && st.allItems.size == expectedAllCount
        }
    }

    @Test
    fun test1_importFivePhotos_allFivePersistedAndDisplayedInListAndGalleryGrid() {
        val vaultId = initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val colors = listOf(Color.RED, Color.BLUE, Color.GREEN, Color.CYAN, Color.MAGENTA)
        colors.forEachIndexed { index, color ->
            val photoUri = createPng("gallery_photo_${index + 1}.png", color)
            vm.importMediaUris(listOf(photoUri), VaultItemType.IMAGE, null)
            waitForItemCount(vm, index + 1)
        }

        val state = vm.uiState.value
        assertEquals(5, state.allItems.size)
        assertEquals(5, state.visibleItems.size)
        assertEquals(VaultMediaCategory.ALL_AND_TEXT, state.selectedMediaCategory)

        val activeDbRows = runBlocking(Dispatchers.IO) {
            VaultDatabase.getInstance(app).vaultItemSkeletonDao().getAllActiveItems(vaultId)
        }
        assertEquals(5, activeDbRows.size)
        assertEquals(5, encryptedBlobNames().size)

        // All 5 visible in ALL_AND_TEXT list
        composeRule.onNodeWithTag("vault_items_list").assertExists()
        state.visibleItems.forEach { item ->
            composeRule.onNodeWithTag("vault_item_card_${item.itemId}")
                .performScrollTo()
                .assertIsDisplayed()
        }

        // Switch to IMAGES gallery grid and confirm all 5 render cleanly there too
        composeRule.onNodeWithTag("vault_media_categories_strip").performScrollTo()
        composeRule.onNodeWithTag("media_category_IMAGES").performScrollTo().performClick()
        waitUntil(description = "IMAGES category selected") {
            vm.uiState.value.selectedMediaCategory == VaultMediaCategory.IMAGES &&
                vm.uiState.value.visibleItems.size == 5
        }
        composeRule.onNodeWithTag("secure_image_gallery_grid").assertExists()
        vm.uiState.value.visibleItems.forEach { item ->
            composeRule.onNodeWithTag("vault_item_card_${item.itemId}")
                .performScrollTo()
                .assertIsDisplayed()
        }
    }

    @Test
    fun test2_importFiveDifferentTypes_allFivePersistedAndVisibleSimultaneously() {
        val vaultId = initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val imageUri = createPng("sample_photo.png", Color.YELLOW)
        val videoUri = createBinaryFile("sample_video.mp4", ByteArray(4096) { (it and 0xFF).toByte() })
        val audioUri = createBinaryFile("sample_audio.mp3", ByteArray(2048) { ((it * 7) and 0xFF).toByte() })
        val docUri = createTextFile("sample_notes.txt", "Confidential Persian & English report")
        val otherUri = createBinaryFile("sample_archive.zip", ByteArray(1024) { ((it * 13) and 0xFF).toByte() })

        val imports = listOf(
            imageUri to VaultItemType.IMAGE,
            videoUri to VaultItemType.VIDEO,
            audioUri to VaultItemType.AUDIO,
            docUri to VaultItemType.DOCUMENT,
            otherUri to VaultItemType.GENERAL_FILE
        )

        imports.forEachIndexed { idx, (uri, type) ->
            vm.importMediaUris(listOf(uri), type, null)
            waitForItemCount(vm, idx + 1)
            assertEquals(
                "ALL_AND_TEXT must stay active so prior types stay visible",
                VaultMediaCategory.ALL_AND_TEXT,
                vm.uiState.value.selectedMediaCategory
            )
            assertEquals(idx + 1, vm.uiState.value.visibleItems.size)
        }

        val finalState = vm.uiState.value
        assertEquals(5, finalState.allItems.size)
        assertEquals(5, finalState.visibleItems.size)
        assertEquals(
            setOf(
                VaultItemType.IMAGE,
                VaultItemType.VIDEO,
                VaultItemType.AUDIO,
                VaultItemType.DOCUMENT,
                VaultItemType.GENERAL_FILE
            ),
            finalState.visibleItems.map { it.itemType }.toSet()
        )

        val dbRows = runBlocking(Dispatchers.IO) {
            VaultDatabase.getInstance(app).vaultItemSkeletonDao().getAllActiveItems(vaultId)
        }
        assertEquals(5, dbRows.size)
        assertEquals(5, encryptedBlobNames().size)

        composeRule.onNodeWithTag("vault_items_list").assertExists()
        finalState.visibleItems.forEach { item ->
            composeRule.onNodeWithTag("vault_item_card_${item.itemId}")
                .performScrollTo()
                .assertIsDisplayed()
        }
    }

    @Test
    fun test3_concurrentAndMultiSelectImports_noDroppedOrCancelledFiles() {
        initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val img1 = createPng("concurrent_img_1.png", Color.RED)
        val img2 = createPng("concurrent_img_2.png", Color.GREEN)
        val doc1 = createTextFile("concurrent_doc_1.txt", "First concurrent document")
        val doc2 = createTextFile("concurrent_doc_2.csv", "col1,col2\na,b")
        val bin1 = createBinaryFile("concurrent_bin_1.bin", byteArrayOf(1, 2, 3, 4, 5, 6))

        // Trigger multiple multi-select and concurrent imports simultaneously
        vm.importMediaUris(listOf(img1, img2), VaultItemType.IMAGE, null)
        vm.importMediaUris(listOf(doc1, doc2), VaultItemType.DOCUMENT, null)
        vm.importMediaUris(listOf(bin1), VaultItemType.GENERAL_FILE, null)

        waitForItemCount(vm, 5)

        val titles = vm.uiState.value.allItems.map { it.metadata.title }.toSet()
        assertEquals(
            setOf(
                "concurrent_img_1",
                "concurrent_img_2",
                "concurrent_doc_1",
                "concurrent_doc_2",
                "concurrent_bin_1"
            ),
            titles
        )
        assertEquals(5, vm.uiState.value.visibleItems.size)
        assertEquals(5, encryptedBlobNames().size)

        vm.uiState.value.visibleItems.forEach { item ->
            composeRule.onNodeWithTag("vault_item_card_${item.itemId}")
                .performScrollTo()
                .assertIsDisplayed()
        }
    }

    @Test
    fun test4_appRestart_freshViewModelAndRepoReloadAllPersistedFiles() {
        val password = "VaultoraRestart#2026!"
        val vaultId = initAndUnlockVault(password)

        val initialStore = ViewModelStore()
        var currentVm by mutableStateOf(createViewModel(initialStore, "session_1"))

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultHomeScreen(viewModel = currentVm, activity = null)
                }
            }
        }
        composeRule.waitForIdle()

        currentVm.createFolder("پوشه اسناد مالی", "")
        waitUntil(description = "folder created") { currentVm.uiState.value.folders.size == 1 }
        val folderId = currentVm.uiState.value.folders.single().folderId

        currentVm.importMediaUris(listOf(createPng("restart_img.png", Color.BLUE)), VaultItemType.IMAGE, folderId)
        waitForItemCount(currentVm, 1)
        currentVm.importMediaUris(listOf(createBinaryFile("restart_vid.mp4", ByteArray(2048) { 9 })), VaultItemType.VIDEO, null)
        waitForItemCount(currentVm, 2)
        currentVm.importMediaUris(listOf(createBinaryFile("restart_aud.mp3", ByteArray(1500) { 5 })), VaultItemType.AUDIO, folderId)
        waitForItemCount(currentVm, 3)
        currentVm.importMediaUris(listOf(createTextFile("restart_doc.txt", "Saved across restarts")), VaultItemType.DOCUMENT, null)
        waitForItemCount(currentVm, 4)
        currentVm.createTextItem("یادداشت امن", "محتوای متنی پایدار", "", null)
        waitForItemCount(currentVm, 5)

        val expectedIds = currentVm.uiState.value.allItems.map { it.itemId }.toSet()

        // Simulate app process kill / restart: destroy old ViewModel and lock session
        currentVm.lockNow()
        waitUntil(description = "vault locked") {
            !VaultServiceLocator.sessionManager.isUnlocked()
        }
        initialStore.clear()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Verify DB + fresh StorageRepository independently persist all records while restarted
        val dbRows = runBlocking(Dispatchers.IO) {
            VaultDatabase.getInstance(app).vaultItemSkeletonDao().getAllActiveItems(vaultId)
        }
        assertEquals(5, dbRows.size)
        assertEquals(4, encryptedBlobNames().size)

        // Unlock as in a fresh app launch and mount a brand new ViewModel
        val secRepo = VaultServiceLocator.provideSecurityRepository(app)
        runBlocking {
            val unlock = secRepo.unlockWithPassword(password.toCharArray())
            check(unlock is SecurityResult.Success)
        }

        val restartedStore = ViewModelStore()
        try {
            val restartedVm = createViewModel(restartedStore, "session_2")
            currentVm = restartedVm
            composeRule.waitForIdle()

            waitForItemCount(restartedVm, 5)
            val reloadedState = restartedVm.uiState.value
            assertEquals(1, reloadedState.folders.size)
            assertEquals(5, reloadedState.allItems.size)
            assertEquals(5, reloadedState.visibleItems.size)
            assertEquals(expectedIds, reloadedState.visibleItems.map { it.itemId }.toSet())

            reloadedState.visibleItems.forEach { item ->
                composeRule.onNodeWithTag("vault_item_card_${item.itemId}")
                    .performScrollTo()
                    .assertIsDisplayed()
            }
        } finally {
            restartedStore.clear()
        }
    }

    @Test
    fun test5_enteringSpecificFolder_displaysOnlyThatFoldersFiles() {
        initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val storageRepo = VaultServiceLocator.provideStorageRepository(app)
        val folderA = runBlocking { (storageRepo.createFolder("پوشه الف") as SecurityResult.Success).value }
        val folderB = runBlocking { (storageRepo.createFolder("پوشه ب") as SecurityResult.Success).value }

        vm.importMediaUris(listOf(createPng("root_photo.png", Color.RED)), VaultItemType.IMAGE, null)
        waitForItemCount(vm, 1)
        vm.importMediaUris(listOf(createTextFile("folder_a_doc1.txt", "Doc A1")), VaultItemType.DOCUMENT, folderA.folderId)
        waitForItemCount(vm, 2)
        vm.importMediaUris(listOf(createPng("folder_a_img2.png", Color.GREEN)), VaultItemType.IMAGE, folderA.folderId)
        waitForItemCount(vm, 3)
        vm.importMediaUris(listOf(createBinaryFile("folder_b_bin.zip", byteArrayOf(7, 8, 9))), VaultItemType.GENERAL_FILE, folderB.folderId)
        waitForItemCount(vm, 4)

        val rootItem = vm.uiState.value.allItems.first { it.folderId == null }
        val folderAItems = vm.uiState.value.allItems.filter { it.folderId == folderA.folderId }
        val folderBItem = vm.uiState.value.allItems.first { it.folderId == folderB.folderId }
        assertEquals(2, folderAItems.size)

        // Click Folder A chip
        composeRule.onNodeWithTag("folder_chip_${folderA.folderId}").performScrollTo().performClick()
        waitUntil(description = "Folder A selected") {
            vm.uiState.value.selectedFolderFilter == FolderFilter.Specific(folderA.folderId)
        }

        val stateInFolderA = vm.uiState.value
        assertEquals(4, stateInFolderA.allItems.size)
        assertEquals(2, stateInFolderA.visibleItems.size)
        assertEquals(folderAItems.map { it.itemId }.toSet(), stateInFolderA.visibleItems.map { it.itemId }.toSet())

        // Only Folder A cards exist in UI
        folderAItems.forEach { item ->
            composeRule.onNodeWithTag("vault_item_card_${item.itemId}")
                .performScrollTo()
                .assertIsDisplayed()
        }
        composeRule.onNodeWithTag("vault_item_card_${rootItem.itemId}").assertDoesNotExist()
        composeRule.onNodeWithTag("vault_item_card_${folderBItem.itemId}").assertDoesNotExist()
    }

    @Test
    fun test6_returningToParentRootAndAll_displaysExpectedFilesCleanly() {
        initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val storageRepo = VaultServiceLocator.provideStorageRepository(app)
        val parentFolder = runBlocking { (storageRepo.createFolder("پوشه والد") as SecurityResult.Success).value }
        val childFolder = runBlocking {
            (storageRepo.createFolder("زیرپوشه فرزند", parentFolderId = parentFolder.folderId) as SecurityResult.Success).value
        }

        vm.importMediaUris(listOf(createTextFile("root_item.txt", "root")), VaultItemType.DOCUMENT, null)
        waitForItemCount(vm, 1)
        vm.importMediaUris(listOf(createPng("parent_item_1.png", Color.CYAN)), VaultItemType.IMAGE, parentFolder.folderId)
        waitForItemCount(vm, 2)
        vm.importMediaUris(listOf(createTextFile("parent_item_2.txt", "parent")), VaultItemType.DOCUMENT, parentFolder.folderId)
        waitForItemCount(vm, 3)
        vm.importMediaUris(listOf(createBinaryFile("child_item.zip", byteArrayOf(11, 22, 33))), VaultItemType.GENERAL_FILE, childFolder.folderId)
        waitForItemCount(vm, 4)

        val rootId = vm.uiState.value.allItems.first { it.folderId == null }.itemId
        val parentIds = vm.uiState.value.allItems.filter { it.folderId == parentFolder.folderId }.map { it.itemId }.toSet()
        val childId = vm.uiState.value.allItems.first { it.folderId == childFolder.folderId }.itemId

        // Enter child folder
        composeRule.onNodeWithTag("folder_chip_${childFolder.folderId}").performScrollTo().performClick()
        waitUntil(description = "child folder selected") {
            vm.uiState.value.selectedFolderFilter == FolderFilter.Specific(childFolder.folderId)
        }
        assertEquals(setOf(childId), vm.uiState.value.visibleItems.map { it.itemId }.toSet())
        composeRule.onNodeWithTag("vault_item_card_$childId").performScrollTo().assertIsDisplayed()

        // Navigate up to parent folder
        composeRule.onNodeWithTag("folder_navigate_up_button").performScrollTo().performClick()
        waitUntil(description = "parent folder selected after up") {
            vm.uiState.value.selectedFolderFilter == FolderFilter.Specific(parentFolder.folderId)
        }
        assertEquals(parentIds, vm.uiState.value.visibleItems.map { it.itemId }.toSet())
        parentIds.forEach { id ->
            composeRule.onNodeWithTag("vault_item_card_$id").performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("vault_item_card_$childId").assertDoesNotExist()

        // Switch to RootOnly
        composeRule.onNodeWithTag("folder_filter_root").performScrollTo().performClick()
        waitUntil(description = "root filter selected") {
            vm.uiState.value.selectedFolderFilter == FolderFilter.RootOnly
        }
        assertEquals(setOf(rootId), vm.uiState.value.visibleItems.map { it.itemId }.toSet())
        composeRule.onNodeWithTag("vault_item_card_$rootId").performScrollTo().assertIsDisplayed()

        // Return to All
        composeRule.onNodeWithTag("folder_filter_all").performScrollTo().performClick()
        waitUntil(description = "all filter selected") {
            vm.uiState.value.selectedFolderFilter == FolderFilter.All
        }
        assertEquals(4, vm.uiState.value.visibleItems.size)
        vm.uiState.value.visibleItems.forEach { item ->
            composeRule.onNodeWithTag("vault_item_card_${item.itemId}").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun test7_countersAndBadgesMatchActualPersistedAndVisibleCounts() {
        initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val storageRepo = VaultServiceLocator.provideStorageRepository(app)
        val folder1 = runBlocking { (storageRepo.createFolder("پوشه اسناد") as SecurityResult.Success).value }
        val folder2 = runBlocking { (storageRepo.createFolder("پوشه رسانه") as SecurityResult.Success).value }

        vm.importMediaUris(listOf(createPng("c_img.png", Color.MAGENTA)), VaultItemType.IMAGE, folder2.folderId)
        waitForItemCount(vm, 1)
        vm.importMediaUris(listOf(createBinaryFile("c_vid.mp4", ByteArray(1024) { 1 })), VaultItemType.VIDEO, folder2.folderId)
        waitForItemCount(vm, 2)
        vm.importMediaUris(listOf(createBinaryFile("c_aud.mp3", ByteArray(1024) { 2 })), VaultItemType.AUDIO, null)
        waitForItemCount(vm, 3)
        vm.importMediaUris(listOf(createTextFile("c_doc.txt", "document")), VaultItemType.DOCUMENT, folder1.folderId)
        waitForItemCount(vm, 4)
        vm.importMediaUris(listOf(createBinaryFile("c_zip.zip", ByteArray(512) { 3 })), VaultItemType.GENERAL_FILE, null)
        waitForItemCount(vm, 5)

        // All view assertions
        composeRule.onNodeWithText(PersianFormatter.toPersianDigits("۲ پوشه / ۵ فایل")).assertExists()
        composeRule.onNodeWithTag("vault_storage_usage_text")
            .assertTextContains(PersianFormatter.toPersianDigits("۲ پوشه • ۵ آیتم"), substring = true)
        composeRule.onNodeWithTag("folder_filter_all")
            .assertTextContains(PersianFormatter.toPersianDigits("همه (۵)"), substring = true)
        composeRule.onNodeWithTag("folder_filter_root")
            .assertTextContains(PersianFormatter.toPersianDigits("ریشه (۲)"), substring = true)
        composeRule.onNodeWithTag("folder_chip_${folder1.folderId}")
            .assertTextContains(PersianFormatter.toPersianDigits("پوشه اسناد (۱)"), substring = true)
        composeRule.onNodeWithTag("folder_chip_${folder2.folderId}")
            .assertTextContains(PersianFormatter.toPersianDigits("پوشه رسانه (۲)"), substring = true)
        composeRule.onNodeWithTag("media_category_ALL_AND_TEXT")
            .assertTextContains(PersianFormatter.toPersianDigits("همه و متنی (۵)"), substring = true)
        composeRule.onNodeWithTag("media_category_IMAGES")
            .assertTextContains(PersianFormatter.toPersianDigits("گالری تصاویر (۱)"), substring = true)
        composeRule.onNodeWithTag("media_category_VIDEOS")
            .assertTextContains(PersianFormatter.toPersianDigits("ویدئوها (۱)"), substring = true)
        composeRule.onNodeWithTag("media_category_AUDIO")
            .assertTextContains(PersianFormatter.toPersianDigits("صوت (۱)"), substring = true)
        composeRule.onNodeWithTag("media_category_DOCUMENTS")
            .assertTextContains(PersianFormatter.toPersianDigits("اسناد (۱)"), substring = true)
        composeRule.onNodeWithTag("media_category_OTHERS")
            .assertTextContains(PersianFormatter.toPersianDigits("سایر فایل‌ها (۱)"), substring = true)

        // Overview dot labels must reflect global breakdown (1 each)
        composeRule.onNodeWithText(PersianFormatter.toPersianDigits("تصویر ۱")).assertExists()
        composeRule.onNodeWithText(PersianFormatter.toPersianDigits("ویدئو ۱")).assertExists()
        composeRule.onNodeWithText(PersianFormatter.toPersianDigits("صوت ۱")).assertExists()
        composeRule.onNodeWithText(PersianFormatter.toPersianDigits("سند ۱")).assertExists()
        composeRule.onNodeWithText(PersianFormatter.toPersianDigits("سایر ۱")).assertExists()

        // Enter folder1 (only 1 document): category chips become folder-scoped while global overview stays consistent
        composeRule.onNodeWithTag("folder_chip_${folder1.folderId}").performScrollTo().performClick()
        waitUntil(description = "folder1 selected") {
            vm.uiState.value.selectedFolderFilter == FolderFilter.Specific(folder1.folderId)
        }
        composeRule.onNodeWithTag("media_category_ALL_AND_TEXT")
            .assertTextContains(PersianFormatter.toPersianDigits("همه و متنی (۱)"), substring = true)
        composeRule.onNodeWithTag("media_category_DOCUMENTS")
            .assertTextContains(PersianFormatter.toPersianDigits("اسناد (۱)"), substring = true)
        composeRule.onNodeWithTag("media_category_IMAGES")
            .assertTextContains(PersianFormatter.toPersianDigits("گالری تصاویر (۰)"), substring = true)
        // Global overview dot labels remain accurate (no bogus "سایر ۴" bug)
        assertTrue(
            composeRule.onAllNodesWithText(PersianFormatter.toPersianDigits("سایر ۱")).fetchSemanticsNodes().isNotEmpty()
        )
    }

    @Test
    fun test8_subsequentImportsNeverOverwriteOrCorruptPriorEncryptedFiles() {
        initAndUnlockVault()
        val vm = createViewModel()
        mountHomeScreen(vm)

        val storageRepo = VaultServiceLocator.provideStorageRepository(app)

        val png1Uri = createPng("preserve_1.png", Color.RED)
        val txt2Uri = createTextFile("preserve_2.txt", "Immutable second payload")
        val csv3Uri = createTextFile("preserve_3.csv", "id,value\n1,secret\n2,vault")
        val bin4Uri = createBinaryFile("preserve_4.zip", ByteArray(8192) { ((it * 31 + 7) and 0xFF).toByte() })

        val expectedPlaintextByTitle = mapOf(
            "preserve_1" to File(png1Uri.path!!).readBytes(),
            "preserve_2" to File(txt2Uri.path!!).readBytes(),
            "preserve_3" to File(csv3Uri.path!!).readBytes(),
            "preserve_4" to File(bin4Uri.path!!).readBytes()
        )

        val steps = listOf(
            png1Uri to VaultItemType.IMAGE,
            txt2Uri to VaultItemType.DOCUMENT,
            csv3Uri to VaultItemType.DOCUMENT,
            bin4Uri to VaultItemType.GENERAL_FILE
        )

        val seenIds = LinkedHashSet<String>()

        steps.forEachIndexed { idx, (uri, type) ->
            vm.importMediaUris(listOf(uri), type, null)
            waitForItemCount(vm, idx + 1)

            val allItems = vm.uiState.value.allItems
            assertEquals(idx + 1, allItems.size)
            assertEquals(idx + 1, allItems.map { it.itemId }.toSet().size)
            assertEquals(idx + 1, encryptedBlobNames().size)

            allItems.forEach { summary ->
                seenIds.add(summary.itemId)
                val integrity = runBlocking { storageRepo.verifyItemIntegrity(summary.itemId) }
                assertTrue(
                    "Integrity verification failed for ${summary.metadata.title} after step ${idx + 1}",
                    integrity is SecurityResult.Success && integrity.value.isFullyValid
                )

                val out = ByteArrayOutputStream()
                val dec = runBlocking { storageRepo.decryptFileItemToStream(summary.itemId, out) }
                assertTrue("Decrypting ${summary.metadata.title} after step ${idx + 1} failed", dec is SecurityResult.Success)
                assertArrayEquals(
                    "Bytes of ${summary.metadata.title} corrupted after step ${idx + 1}",
                    expectedPlaintextByTitle.getValue(summary.metadata.title),
                    out.toByteArray()
                )
            }
        }

        assertEquals(4, seenIds.size)
        assertEquals(4, encryptedBlobNames().size)
    }
}

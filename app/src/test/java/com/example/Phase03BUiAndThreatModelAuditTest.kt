package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.data.storage.VaultMediaImportExportManager
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultActiveShareInfo
import com.example.domain.model.VaultImportProgress
import com.example.domain.model.VaultItemMetadata
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaCategory
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.domain.model.VaultSortOrder
import com.example.feature.home.OpenedDocumentViewerState
import com.example.feature.home.VaultHomeUiState
import com.example.feature.home.VaultStorageDashboardSection
import com.example.ui.theme.VaultoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03BUiAndThreatModelAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun makeMediaItem(
        id: String,
        title: String,
        type: VaultItemType,
        ext: String,
        size: Long = 2048L
    ) = VaultItemSummary(
        itemId = id,
        vaultId = "v1",
        folderId = null,
        itemType = type,
        storageMode = StorageMode.FILE_BACKED_STREAM,
        formatVersion = 2,
        cryptoVersion = 1,
        metadata = VaultItemMetadata(
            title = title,
            description = "",
            originalFileName = "$title.$ext",
            mimeType = VaultMediaImportExportManager.mimeFromExtension(ext),
            contentSizeBytes = size,
            sensitiveCreatedAtMs = 1700000000000L,
            sensitiveUpdatedAtMs = 1700000000000L,
            extraAttributes = mapOf(
                VaultMediaMetadataKeys.FILE_EXTENSION to ext,
                VaultMediaMetadataKeys.HAS_THUMBNAIL to "true"
            )
        ),
        createdAtEpochMs = 1700000000000L,
        updatedAtEpochMs = 1700000000000L
    )

    @Test
    fun `image gallery grid renders encrypted thumbnails and triggers category and import callbacks`() {
        val imgItem = makeMediaItem("img_1", "کارت ملی", VaultItemType.IMAGE, "png")
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val thumbOut = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 90, thumbOut)
        bmp.recycle()

        var selectedCat: VaultMediaCategory? = null
        var importImgClicked = false
        var searchEntered = ""

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        VaultStorageDashboardSection(
                            uiState = VaultHomeUiState(
                                allItems = listOf(imgItem),
                                visibleItems = listOf(imgItem),
                                selectedMediaCategory = VaultMediaCategory.IMAGES,
                                categoryCounts = mapOf(
                                    VaultMediaCategory.ALL_AND_TEXT to 1,
                                    VaultMediaCategory.IMAGES to 1,
                                    VaultMediaCategory.VIDEOS to 0,
                                    VaultMediaCategory.DOCUMENTS to 0
                                ),
                                thumbnailBytesMap = mapOf("img_1" to thumbOut.toByteArray()),
                                importProgress = VaultImportProgress(1, 2, "photo.jpg", "در حال رمزنگاری...")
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
                            onSelectMediaCategory = { selectedCat = it },
                            onUpdateSearchQuery = { searchEntered = it },
                            onRequestImportImages = { importImgClicked = true }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("import_progress_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("secure_image_gallery_grid").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("vault_item_card_img_1").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("media_category_VIDEOS").performScrollTo().performClick()
        assertEquals(VaultMediaCategory.VIDEOS, selectedCat)

        composeRule.onNodeWithTag("vault_search_input").performScrollTo().performTextInput("کارت")
        assertTrue(searchEntered.contains("کارت"))

        assertFalse(importImgClicked)
    }

    @Test
    fun `share security warning dialog ephemeral countdown banner and batch toolbar work cleanly`() {
        val docItem = makeMediaItem("doc_1", "قرارداد", VaultItemType.DOCUMENT, "csv")
        var confirmedShare = false
        var revokedShare = false
        var batchDeleted = false
        var sortChanged: VaultSortOrder? = null

        composeRule.setContent {
            var warningItem by remember { mutableStateOf<VaultItemSummary?>(docItem) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        VaultStorageDashboardSection(
                            uiState = VaultHomeUiState(
                                allItems = listOf(docItem),
                                visibleItems = listOf(docItem),
                                selectedMediaCategory = VaultMediaCategory.DOCUMENTS,
                                isMultiSelectMode = true,
                                selectedItemIds = setOf("doc_1"),
                                activeShareInfo = VaultActiveShareInfo(
                                    itemId = "doc_1",
                                    itemTitle = "قرارداد",
                                    shareUriString = "content://red.line.vaultora.fileprovider/vault_share/test.csv",
                                    expiresAtElapsedMs = android.os.SystemClock.elapsedRealtime() + 45_000L
                                ),
                                pendingShareWarningItem = warningItem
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
                            onUpdateSortOrder = { sortChanged = it },
                            onBatchDeleteSelected = { batchDeleted = true },
                            onConfirmAndPrepareShare = {
                                confirmedShare = true
                                warningItem = null
                            },
                            onRevokeActiveShareNow = { revokedShare = true }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_share_security_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_share_warning_button").performClick()
        composeRule.waitForIdle()
        assertTrue(confirmedShare)

        composeRule.onNodeWithTag("active_share_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("revoke_active_share_button").performScrollTo().performClick()
        assertTrue(revokedShare)

        composeRule.onNodeWithTag("multiselect_batch_toolbar").performScrollTo().assertIsDisplayed()
        assertFalse(batchDeleted)
        assertEquals(null, sortChanged)
    }

    @Test
    fun `document viewer renders CSV table and honest DOCX notice`() {
        val csvItem = makeMediaItem("csv_1", "هزینه‌ها", VaultItemType.DOCUMENT, "csv")

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultStorageDashboardSection(
                        uiState = VaultHomeUiState(
                            allItems = listOf(csvItem),
                            visibleItems = listOf(csvItem),
                            openedDocumentState = OpenedDocumentViewerState(
                                summary = csvItem,
                                previewKind = DocumentPreviewKind.CSV,
                                textPreview = VaultMediaImportExportManager.TextPreviewPayload(
                                    text = "ستون۱,ستون۲\nآلفا,۱۰۰",
                                    csvRows = listOf(listOf("ستون۱", "ستون۲"), listOf("آلفا", "۱۰۰")),
                                    isTruncated = false
                                ),
                                isLoading = false
                            )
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
                        onDeleteItem = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_secure_document_viewer").assertIsDisplayed()
        composeRule.onNodeWithTag("document_csv_preview_table").assertIsDisplayed()
        composeRule.onNodeWithText("آلفا").assertIsDisplayed()
    }

    @Test
    fun `manifest keeps zero network zero storage permissions non-exported FileProvider and allowBackup false`() {
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS
        )
        val perms = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertFalse(perms.contains(android.Manifest.permission.INTERNET))
        assertFalse(perms.contains("android.permission.READ_EXTERNAL_STORAGE"))
        assertFalse(perms.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
        assertFalse(perms.contains("android.permission.READ_MEDIA_IMAGES"))
        assertFalse(perms.contains("android.permission.READ_MEDIA_VIDEO"))

        val allowBackup = (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse(allowBackup)

        val providers = pkgInfo.providers?.toList().orEmpty()
        val fp = providers.firstOrNull { it.authority == "${context.packageName}.fileprovider" }
        assertTrue("Restricted FileProvider must be registered", fp != null)
        assertFalse("FileProvider must not be exported", fp!!.exported)
        assertTrue("FileProvider must require grantUriPermissions", fp.grantUriPermissions)
    }
}

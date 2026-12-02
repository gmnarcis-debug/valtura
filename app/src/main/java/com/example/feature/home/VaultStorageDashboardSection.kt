package com.example.feature.home

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.PersianFormatter
import com.example.data.storage.VaultMediaImportExportManager
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultActiveShareInfo
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultImportProgress
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaCategory
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.domain.model.VaultSortOrder
import kotlinx.coroutines.delay

@Composable
fun VaultStorageDashboardSection(
    uiState: VaultHomeUiState,
    onSelectFolderFilter: (FolderFilter) -> Unit,
    onCreateFolder: (name: String, description: String) -> Unit,
    onRenameFolder: (folderId: String, newName: String, newDescription: String) -> Unit,
    onRequestDeleteFolder: (folder: VaultFolder, confirmWithContents: Boolean) -> Unit,
    onDismissNonEmptyFolderDelete: () -> Unit,
    onCreateTextItem: (title: String, content: String, description: String, folderId: String?) -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    onCloseOpenedItem: () -> Unit,
    onUpdateTextItem: (itemId: String, title: String, content: String, description: String, folderId: String?) -> Unit,
    onVerifyItemIntegrity: (itemId: String) -> Unit,
    onMoveItem: (itemId: String, targetFolderId: String?) -> Unit,
    onDeleteItem: (itemId: String) -> Unit,
    modifier: Modifier = Modifier,
    // Phase 03-B defaults to preserve Phase 03-A test calls untouched
    onSelectMediaCategory: (VaultMediaCategory) -> Unit = {},
    onUpdateSearchQuery: (String) -> Unit = {},
    onUpdateSortOrder: (VaultSortOrder) -> Unit = {},
    onToggleMultiSelectMode: (Boolean?) -> Unit = {},
    onToggleItemSelection: (String) -> Unit = {},
    onSelectAllVisible: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onRequestImportImages: () -> Unit = {},
    onRequestImportVideos: () -> Unit = {},
    onRequestImportDocuments: () -> Unit = {},
    onCancelImport: () -> Unit = {},
    onRequestLoadThumbnail: (VaultItemSummary) -> Unit = {},
    onOpenMediaOrTextItem: (VaultItemSummary) -> Unit = { item -> onOpenItem(item.itemId) },
    onCloseMediaViewer: () -> Unit = {},
    onUpdateMediaMetadata: (itemId: String, title: String, description: String, folderId: String?) -> Unit = { _, _, _, _ -> },
    onBatchMoveSelected: (targetFolderId: String?) -> Unit = {},
    onBatchDeleteSelected: () -> Unit = {},
    onRequestExportItem: (VaultItemSummary) -> Unit = {},
    onRequestShareWithWarning: (VaultItemSummary) -> Unit = {},
    onDismissShareWarning: () -> Unit = {},
    onConfirmAndPrepareShare: (VaultItemSummary) -> Unit = {},
    onRevokeActiveShareNow: () -> Unit = {}
) {
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderToRename by remember { mutableStateOf<VaultFolder?>(null) }
    var folderToDeleteConfirm by remember { mutableStateOf<VaultFolder?>(null) }
    var showCreateItemDialog by remember { mutableStateOf(false) }
    var itemToMove by remember { mutableStateOf<VaultItemSummary?>(null) }
    var itemToDelete by remember { mutableStateOf<VaultItemSummary?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    val selectedSpecificFolder = remember(uiState.selectedFolderFilter, uiState.folders) {
        val id = (uiState.selectedFolderFilter as? FolderFilter.Specific)?.folderId
        uiState.folders.firstOrNull { it.folderId == id }
    }

    val folderNameMap = remember(uiState.folders) {
        uiState.folders.associate { it.folderId to it.name }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "فضای ذخیره‌سازی امن والتورا",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = PersianFormatter.toPersianDigits(
                            "${uiState.folders.size} پوشه • ${uiState.allItems.size} آیتم رمزنگاری‌شده"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { onToggleMultiSelectMode(null) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_multiselect_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Checklist,
                        contentDescription = "انتخاب چندتایی",
                        tint = if (uiState.isMultiSelectMode) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            // Active share ephemeral banner
            uiState.activeShareInfo?.let { shareInfo ->
                ActiveShareCountdownBanner(
                    shareInfo = shareInfo,
                    onRevokeNow = onRevokeActiveShareNow
                )
            }

            // Streaming Import progress banner
            uiState.importProgress?.let { progress ->
                ImportProgressBanner(
                    progress = progress,
                    onCancel = onCancelImport
                )
            }

            // Primary creation buttons (Text + Folder)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { showCreateItemDialog = true },
                    enabled = !uiState.isProcessing && uiState.importProgress == null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("home_create_item_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("آیتم جدید")
                }

                OutlinedButton(
                    onClick = { showCreateFolderDialog = true },
                    enabled = !uiState.isProcessing && uiState.importProgress == null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("home_create_folder_button")
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("پوشه جدید")
                }
            }

            // SAF Import Action Strip (Image / Video / Document)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRequestImportImages,
                    enabled = !uiState.isProcessing && uiState.importProgress == null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("home_import_images_button")
                ) {
                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("تصویر", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onRequestImportVideos,
                    enabled = !uiState.isProcessing && uiState.importProgress == null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("home_import_videos_button")
                ) {
                    Icon(Icons.Filled.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("ویدئو", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onRequestImportDocuments,
                    enabled = !uiState.isProcessing && uiState.importProgress == null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("home_import_documents_button")
                ) {
                    Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("سند", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Media Category Filter Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("vault_media_categories_strip"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VaultMediaCategory.entries.forEach { category ->
                    val count = uiState.categoryCounts[category] ?: if (category == VaultMediaCategory.ALL_AND_TEXT) {
                        uiState.allItems.size
                    } else 0
                    val selected = uiState.selectedMediaCategory == category
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectMediaCategory(category) },
                        label = {
                            Text(
                                text = PersianFormatter.toPersianDigits("${category.labelFa} ($count)"),
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("media_category_${category.name}")
                    )
                }
            }

            // Search & Sort Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onUpdateSearchQuery,
                    placeholder = { Text("جست‌وجوی امن در گاوصندوق...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onUpdateSearchQuery("") },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "پاک کردن جست‌وجو")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_search_input")
                )

                Box {
                    OutlinedButton(
                        onClick = { showSortMenu = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("vault_sort_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "مرتب‌سازی")
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false }
                    ) {
                        VaultSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = order.labelFa,
                                        color = if (uiState.sortOrder == order) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                },
                                onClick = {
                                    showSortMenu = false
                                    onUpdateSortOrder(order)
                                },
                                modifier = Modifier.testTag("sort_option_${order.name}")
                            )
                        }
                    }
                }
            }

            // Folder filter strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("vault_folders_strip"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = uiState.selectedFolderFilter == FolderFilter.All,
                    onClick = { onSelectFolderFilter(FolderFilter.All) },
                    label = {
                        Text(PersianFormatter.toPersianDigits("همه (${uiState.allItems.size})"))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("folder_filter_all")
                )

                val rootCount = uiState.allItems.count { it.folderId == null }
                FilterChip(
                    selected = uiState.selectedFolderFilter == FolderFilter.RootOnly,
                    onClick = { onSelectFolderFilter(FolderFilter.RootOnly) },
                    label = {
                        Text(PersianFormatter.toPersianDigits("ریشه ($rootCount)"))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("folder_filter_root")
                )

                uiState.folders.forEach { folder ->
                    val countInFolder = uiState.allItems.count { it.folderId == folder.folderId }
                    val isSelected = (uiState.selectedFolderFilter as? FolderFilter.Specific)?.folderId == folder.folderId
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectFolderFilter(FolderFilter.Specific(folder.folderId)) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isSelected) Icons.Filled.FolderOpen else Icons.Filled.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = PersianFormatter.toPersianDigits("${folder.name} ($countInFolder)"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("folder_chip_${folder.folderId}")
                    )
                }
            }

            // Selected folder actions
            if (selectedSpecificFolder != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedSpecificFolder.name,
                                style = MaterialTheme.typography.titleSmall
                            )
                            if (selectedSpecificFolder.description.isNotBlank()) {
                                Text(
                                    text = selectedSpecificFolder.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row {
                            IconButton(
                                onClick = { folderToRename = selectedSpecificFolder },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("folder_rename_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "تغییر نام پوشه",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { folderToDeleteConfirm = selectedSpecificFolder },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("folder_delete_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "حذف پوشه",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            // Multi-select Batch Toolbar
            if (uiState.isMultiSelectMode) {
                MultiSelectBatchToolbar(
                    selectedCount = uiState.selectedItemIds.size,
                    onSelectAll = onSelectAllVisible,
                    onMoveSelected = { showBatchMoveDialog = true },
                    onDeleteSelected = { showBatchDeleteConfirm = true },
                    onCancel = onClearSelection
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

            // Items view or empty state
            if (uiState.visibleItems.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_empty_state")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = if (uiState.searchQuery.isNotBlank()) "موردی با این جست‌وجو یافت نشد" else "این بخش خالی است",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "تمام متادیتا، تصاویر بندانگشتی و محتوای فایل‌ها پیش از ذخیره با کلید اختصاصی AES-256-GCM رمزنگاری می‌شوند.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (uiState.selectedMediaCategory == VaultMediaCategory.IMAGES) {
                SecureImageGalleryGrid(
                    items = uiState.visibleItems,
                    thumbnailBytesMap = uiState.thumbnailBytesMap,
                    isMultiSelectMode = uiState.isMultiSelectMode,
                    selectedItemIds = uiState.selectedItemIds,
                    onRequestLoadThumbnail = onRequestLoadThumbnail,
                    onItemClick = { item ->
                        if (uiState.isMultiSelectMode) {
                            onToggleItemSelection(item.itemId)
                        } else {
                            onOpenMediaOrTextItem(item)
                        }
                    },
                    onItemLongClick = { item ->
                        if (!uiState.isMultiSelectMode) onToggleMultiSelectMode(true)
                        onToggleItemSelection(item.itemId)
                    }
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.testTag("vault_items_list")
                ) {
                    uiState.visibleItems.forEach { item ->
                        if (item.storageMode == StorageMode.FILE_BACKED_STREAM &&
                            item.metadata.extraAttributes[VaultMediaMetadataKeys.HAS_THUMBNAIL] == "true" &&
                            !uiState.thumbnailBytesMap.containsKey(item.itemId)
                        ) {
                            LaunchedEffect(item.itemId) {
                                onRequestLoadThumbnail(item)
                            }
                        }
                        VaultItemRowCard(
                            item = item,
                            folderLabel = item.folderId?.let { folderNameMap[it] } ?: "ریشه گاوصندوق",
                            thumbnailBytes = uiState.thumbnailBytesMap[item.itemId],
                            isMultiSelectMode = uiState.isMultiSelectMode,
                            isSelected = item.itemId in uiState.selectedItemIds,
                            onOpen = {
                                if (uiState.isMultiSelectMode) {
                                    onToggleItemSelection(item.itemId)
                                } else {
                                    onOpenMediaOrTextItem(item)
                                }
                            },
                            onLongClick = {
                                if (!uiState.isMultiSelectMode) onToggleMultiSelectMode(true)
                                onToggleItemSelection(item.itemId)
                            },
                            onExport = { onRequestExportItem(item) },
                            onMove = { itemToMove = item },
                            onDelete = { itemToDelete = item }
                        )
                    }
                }
            }
        }
    }

    // Existing Phase 03-A Dialogs
    if (showCreateFolderDialog) {
        FolderEditorDialog(
            title = "ایجاد پوشه امن جدید",
            initialName = "",
            initialDescription = "",
            confirmLabel = "ایجاد پوشه",
            dialogTag = "dialog_create_folder",
            nameTag = "input_folder_name",
            descTag = "input_folder_description",
            confirmTag = "confirm_create_folder_button",
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name, desc ->
                showCreateFolderDialog = false
                onCreateFolder(name, desc)
            }
        )
    }

    folderToRename?.let { target ->
        FolderEditorDialog(
            title = "تغییر نام پوشه",
            initialName = target.name,
            initialDescription = target.description,
            confirmLabel = "ذخیره تغییرات",
            dialogTag = "dialog_rename_folder",
            nameTag = "input_rename_folder_name",
            descTag = "input_rename_folder_description",
            confirmTag = "confirm_rename_folder_button",
            onDismiss = { folderToRename = null },
            onConfirm = { name, desc ->
                val id = target.folderId
                folderToRename = null
                onRenameFolder(id, name, desc)
            }
        )
    }

    folderToDeleteConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { folderToDeleteConfirm = null },
            title = { Text("حذف پوشه") },
            text = {
                Text("آیا از حذف پوشه «${target.name}» اطمینان دارید؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        folderToDeleteConfirm = null
                        onRequestDeleteFolder(target, false)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_delete_folder_button")
                ) {
                    Text("حذف")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { folderToDeleteConfirm = null },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("انصراف")
                }
            }
        )
    }

    uiState.pendingNonEmptyFolderDelete?.let { nonEmptyFolder ->
        AlertDialog(
            onDismissRequest = onDismissNonEmptyFolderDelete,
            title = { Text("پوشه دارای محتواست") },
            text = {
                Text(
                    "پوشه «${nonEmptyFolder.name}» شامل زیرپوشه یا آیتم است. آیا مایلید پوشه به همراه تمام محتویات آن به‌صورت کامل حذف شود؟"
                )
            },
            confirmButton = {
                Button(
                    onClick = { onRequestDeleteFolder(nonEmptyFolder, true) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_delete_folder_with_contents_button")
                ) {
                    Text("حذف پوشه و محتویات")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissNonEmptyFolderDelete,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("انصراف")
                }
            }
        )
    }

    if (showCreateItemDialog) {
        CreateTextItemDialog(
            folders = uiState.folders,
            initialFolderId = (uiState.selectedFolderFilter as? FolderFilter.Specific)?.folderId,
            onDismiss = { showCreateItemDialog = false },
            onConfirm = { title, content, description, folderId ->
                showCreateItemDialog = false
                onCreateTextItem(title, content, description, folderId)
            }
        )
    }

    uiState.openedItemDetail?.let { detail ->
        ItemDetailEditorDialog(
            detail = detail,
            integrityReport = uiState.integrityReport,
            folders = uiState.folders,
            isProcessing = uiState.isProcessing,
            onDismiss = onCloseOpenedItem,
            onSave = { title, content, desc, folderId ->
                onUpdateTextItem(detail.summary.itemId, title, content, desc, folderId)
            },
            onVerifyIntegrity = { onVerifyItemIntegrity(detail.summary.itemId) }
        )
    }

    itemToMove?.let { targetItem ->
        MoveItemDialog(
            item = targetItem,
            folders = uiState.folders,
            onDismiss = { itemToMove = null },
            onSelectFolder = { targetFolderId ->
                val id = targetItem.itemId
                itemToMove = null
                onMoveItem(id, targetFolderId)
            }
        )
    }

    itemToDelete?.let { targetItem ->
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            title = { Text("حذف آیتم از گاوصندوق") },
            text = {
                Text("آیا از حذف دائمی «${targetItem.metadata.title}» از گاوصندوق اطمینان دارید؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = targetItem.itemId
                        itemToDelete = null
                        onDeleteItem(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_delete_item_button")
                ) {
                    Text("حذف دائمی")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { itemToDelete = null },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("انصراف")
                }
            }
        )
    }

    // Phase 03-B Viewers & Batch Dialogs
    uiState.openedImageState?.let { imageState ->
        SecureImageViewerDialog(
            state = imageState,
            integrityReport = uiState.integrityReport,
            folders = uiState.folders,
            isProcessing = uiState.isProcessing,
            onDismiss = onCloseMediaViewer,
            onUpdateMetadata = { title, desc, folderId ->
                onUpdateMediaMetadata(imageState.summary.itemId, title, desc, folderId)
            },
            onVerifyIntegrity = { onVerifyItemIntegrity(imageState.summary.itemId) },
            onRequestExport = onRequestExportItem,
            onRequestShare = onRequestShareWithWarning,
            onDeleteItem = onDeleteItem
        )
    }

    uiState.openedVideoState?.let { videoState ->
        SecureVideoPlayerDialog(
            state = videoState,
            integrityReport = uiState.integrityReport,
            folders = uiState.folders,
            isProcessing = uiState.isProcessing,
            onDismiss = onCloseMediaViewer,
            onUpdateMetadata = { title, desc, folderId ->
                onUpdateMediaMetadata(videoState.summary.itemId, title, desc, folderId)
            },
            onVerifyIntegrity = { onVerifyItemIntegrity(videoState.summary.itemId) },
            onRequestExport = onRequestExportItem,
            onRequestShare = onRequestShareWithWarning,
            onDeleteItem = onDeleteItem
        )
    }

    uiState.openedDocumentState?.let { docState ->
        SecureDocumentViewerDialog(
            state = docState,
            integrityReport = uiState.integrityReport,
            folders = uiState.folders,
            isProcessing = uiState.isProcessing,
            onDismiss = onCloseMediaViewer,
            onUpdateMetadata = { title, desc, folderId ->
                onUpdateMediaMetadata(docState.summary.itemId, title, desc, folderId)
            },
            onVerifyIntegrity = { onVerifyItemIntegrity(docState.summary.itemId) },
            onRequestExport = onRequestExportItem,
            onRequestShare = onRequestShareWithWarning,
            onDeleteItem = onDeleteItem
        )
    }

    uiState.pendingShareWarningItem?.let { warningItem ->
        SecureShareWarningDialog(
            item = warningItem,
            onDismiss = onDismissShareWarning,
            onConfirmShare = { onConfirmAndPrepareShare(warningItem) }
        )
    }

    if (showBatchMoveDialog) {
        BatchMoveItemsDialog(
            selectedCount = uiState.selectedItemIds.size,
            folders = uiState.folders,
            onDismiss = { showBatchMoveDialog = false },
            onSelectFolder = { targetId ->
                showBatchMoveDialog = false
                onBatchMoveSelected(targetId)
            }
        )
    }

    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("حذف گروهی") },
            text = {
                Text(
                    PersianFormatter.toPersianDigits(
                        "آیا از حذف دائمی ${uiState.selectedItemIds.size} مورد انتخاب‌شده اطمینان دارید؟"
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatchDeleteConfirm = false
                        onBatchDeleteSelected()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_batch_delete_button")
                ) {
                    Text("حذف همه")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchDeleteConfirm = false },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("انصراف")
                }
            }
        )
    }
}

@Composable
private fun ImportProgressBanner(
    progress: VaultImportProgress,
    onCancel: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("import_progress_banner")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = PersianFormatter.toPersianDigits(
                            "واردسازی (${progress.currentIndex}/${progress.totalCount}): ${progress.currentTitle}"
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = progress.stageLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("cancel_import_button")
                ) {
                    Text("لغو", color = MaterialTheme.colorScheme.error)
                }
            }
            LinearProgressIndicator(
                progress = {
                    if (progress.totalCount > 0) {
                        progress.currentIndex.toFloat() / progress.totalCount.toFloat()
                    } else 0f
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ActiveShareCountdownBanner(
    shareInfo: VaultActiveShareInfo,
    onRevokeNow: () -> Unit
) {
    var remainingSeconds by remember(shareInfo.shareUriString, shareInfo.expiresAtElapsedMs) {
        mutableLongStateOf(((shareInfo.expiresAtElapsedMs - SystemClock.elapsedRealtime()) / 1000L).coerceAtLeast(0L))
    }

    LaunchedEffect(shareInfo.shareUriString, shareInfo.expiresAtElapsedMs) {
        while (remainingSeconds > 0L) {
            delay(1000L)
            remainingSeconds = ((shareInfo.expiresAtElapsedMs - SystemClock.elapsedRealtime()) / 1000L).coerceAtLeast(0L)
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_share_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "نسخه اشتراک موقت فعال: ${shareInfo.itemTitle}",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = PersianFormatter.toPersianDigits("پاک‌سازی خودکار در $remainingSeconds ثانیه"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onRevokeNow,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("revoke_active_share_button")
            ) {
                Text("پاک‌سازی نسخه موقت", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun MultiSelectBatchToolbar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onCancel: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("multiselect_batch_toolbar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = PersianFormatter.toPersianDigits("$selectedCount انتخاب‌شده"),
                style = MaterialTheme.typography.labelLarge
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(
                    onClick = onSelectAll,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("batch_select_all_button")
                ) {
                    Text("همه")
                }
                IconButton(
                    onClick = onMoveSelected,
                    enabled = selectedCount > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("batch_move_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "انتقال انتخاب‌شده‌ها")
                }
                IconButton(
                    onClick = onDeleteSelected,
                    enabled = selectedCount > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("batch_delete_button")
                ) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "حذف انتخاب‌شده‌ها",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("batch_cancel_button")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "لغو انتخاب")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SecureImageGalleryGrid(
    items: List<VaultItemSummary>,
    thumbnailBytesMap: Map<String, ByteArray>,
    isMultiSelectMode: Boolean,
    selectedItemIds: Set<String>,
    onRequestLoadThumbnail: (VaultItemSummary) -> Unit,
    onItemClick: (VaultItemSummary) -> Unit,
    onItemLongClick: (VaultItemSummary) -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("secure_image_gallery_grid")
    ) {
        val columns = if (maxWidth >= 500.dp) 3 else 2
        val rows = remember(items, columns) { items.chunked(columns) }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { item ->
                        if (item.metadata.extraAttributes[VaultMediaMetadataKeys.HAS_THUMBNAIL] == "true" &&
                            !thumbnailBytesMap.containsKey(item.itemId)
                        ) {
                            LaunchedEffect(item.itemId) {
                                onRequestLoadThumbnail(item)
                            }
                        }
                        val thumbBytes = thumbnailBytesMap[item.itemId]
                        val thumbBitmap: ImageBitmap? = remember(thumbBytes) {
                            thumbBytes?.let { bytes ->
                                runCatching {
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                }.getOrNull()
                            }
                        }
                        val isSelected = item.itemId in selectedItemIds

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { onItemClick(item) },
                                    onLongClick = { onItemLongClick(item) }
                                )
                                .testTag("vault_item_card_${item.itemId}")
                        ) {
                            Column {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .background(Color(0xFF0E131B)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (thumbBitmap != null) {
                                        Image(
                                            bitmap = thumbBitmap,
                                            contentDescription = item.metadata.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Image,
                                            contentDescription = item.metadata.title,
                                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }

                                    if (isMultiSelectMode) {
                                        Icon(
                                            imageVector = if (isSelected) {
                                                Icons.Filled.CheckCircle
                                            } else {
                                                Icons.Filled.RadioButtonUnchecked
                                            },
                                            contentDescription = if (isSelected) "انتخاب‌شده" else "انتخاب‌نشده",
                                            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(8.dp)
                                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                                                .size(22.dp)
                                        )
                                    }
                                }

                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(
                                        text = item.metadata.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = PersianFormatter.formatByteSize(item.metadata.contentSizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    repeat(columns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultItemRowCard(
    item: VaultItemSummary,
    folderLabel: String,
    thumbnailBytes: ByteArray?,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    onExport: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    val thumbBitmap: ImageBitmap? = remember(thumbnailBytes) {
        thumbnailBytes?.let { bytes ->
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }

    val ext = item.metadata.extraAttributes[VaultMediaMetadataKeys.FILE_EXTENSION]
        ?: item.metadata.originalFileName?.substringAfterLast('.', "")
    val docKind = if (item.itemType == VaultItemType.DOCUMENT) {
        VaultMediaImportExportManager.classifyDocumentKind(item.metadata.mimeType, ext)
    } else null

    val durationText = item.metadata.extraAttributes[VaultMediaMetadataKeys.DURATION_MS]
        ?.toLongOrNull()?.takeIf { it > 0L }
        ?.let { PersianFormatter.formatDurationMs(it) }

    val pageCountText = item.metadata.extraAttributes[VaultMediaMetadataKeys.PAGE_COUNT]
        ?.toIntOrNull()?.takeIf { it > 0 }
        ?.let { PersianFormatter.toPersianDigits("$it صفحه") }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongClick
            )
            .testTag("vault_item_card_${item.itemId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isMultiSelectMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onOpen() }
                    )
                }

                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap,
                            contentDescription = item.metadata.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        val icon = when (item.itemType) {
                            VaultItemType.IMAGE -> Icons.Filled.Image
                            VaultItemType.VIDEO -> Icons.Filled.PlayCircleOutline
                            VaultItemType.DOCUMENT -> if (docKind == DocumentPreviewKind.PDF) {
                                Icons.Outlined.PictureAsPdf
                            } else {
                                Icons.Outlined.Description
                            }
                            else -> Icons.Outlined.Description
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.metadata.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val typeBadge = docKind?.badgeLabel ?: item.itemType.labelFa
                    val extraDetail = listOfNotNull(durationText, pageCountText).joinToString(" • ")
                    val metaLine = buildString {
                        append(typeBadge)
                        append(" • ")
                        append(folderLabel)
                        append(" • ")
                        append(PersianFormatter.formatByteSize(item.metadata.contentSizeBytes))
                        if (extraDetail.isNotEmpty()) {
                            append(" • ")
                            append(extraDetail)
                        }
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (item.metadata.description.isNotBlank()) {
                Text(
                    text = item.metadata.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = PersianFormatter.formatEpochToJalaliDateTime(item.updatedAtEpochMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                if (!isMultiSelectMode) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = onOpen,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("item_open_button_${item.itemId}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "مشاهده و ویرایش",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (item.storageMode == StorageMode.FILE_BACKED_STREAM) {
                            IconButton(
                                onClick = onExport,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("item_export_button_${item.itemId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = "خروجی امن",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(
                            onClick = onMove,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("item_move_button_${item.itemId}")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = "انتقال به پوشه",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("item_delete_button_${item.itemId}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "حذف آیتم",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderEditorDialog(
    title: String,
    initialName: String,
    initialDescription: String,
    confirmLabel: String,
    dialogTag: String,
    nameTag: String,
    descTag: String,
    confirmTag: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, description: String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var description by remember { mutableStateOf(initialDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(dialogTag),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("نام پوشه") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(nameTag)
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات (اختیاری)") },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(descTag)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, description) },
                enabled = name.trim().isNotEmpty(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(confirmTag)
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("انصراف")
            }
        }
    )
}

@Composable
private fun CreateTextItemDialog(
    folders: List<VaultFolder>,
    initialFolderId: String?,
    onDismiss: () -> Unit,
    onConfirm: (title: String, content: String, description: String, folderId: String?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var selectedFolderId by remember { mutableStateOf(initialFolderId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog_create_item"),
        title = { Text("افزودن آیتم متنی امن") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("عنوان آیتم") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_item_title")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیح کوتاه (اختیاری)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_item_description")
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("محتوای محرمانه") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_item_content")
                )
                if (folders.isNotEmpty()) {
                    Text(
                        text = "پوشه مقصد:",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedFolderId == null,
                            onClick = { selectedFolderId = null },
                            label = { Text("ریشه") }
                        )
                        folders.forEach { folder ->
                            FilterChip(
                                selected = selectedFolderId == folder.folderId,
                                onClick = { selectedFolderId = folder.folderId },
                                label = { Text(folder.name) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, content, description, selectedFolderId) },
                enabled = title.trim().isNotEmpty(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("confirm_create_item_button")
            ) {
                Text("ذخیره امن")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("انصراف")
            }
        }
    )
}

@Composable
private fun ItemDetailEditorDialog(
    detail: VaultItemDetail,
    integrityReport: ItemIntegrityReport?,
    folders: List<VaultFolder>,
    isProcessing: Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, content: String, description: String, folderId: String?) -> Unit,
    onVerifyIntegrity: () -> Unit
) {
    var title by remember(detail.summary.itemId, detail.summary.updatedAtEpochMs) {
        mutableStateOf(detail.summary.metadata.title)
    }
    var description by remember(detail.summary.itemId, detail.summary.updatedAtEpochMs) {
        mutableStateOf(detail.summary.metadata.description)
    }
    var content by remember(detail.summary.itemId, detail.summary.updatedAtEpochMs) {
        mutableStateOf(detail.inlineTextContent.orEmpty())
    }
    var folderId by remember(detail.summary.itemId, detail.summary.folderId) {
        mutableStateOf(detail.summary.folderId)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog_view_edit_item"),
        title = { Text("مشاهده و ویرایش آیتم امن") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("عنوان") },
                    singleLine = true,
                    enabled = !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_edit_item_title")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات") },
                    singleLine = true,
                    enabled = !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_edit_item_description")
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("محتوای محرمانه") },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_edit_item_content")
                )

                if (folders.isNotEmpty()) {
                    Text(text = "پوشه:", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = folderId == null,
                            onClick = { folderId = null },
                            label = { Text("ریشه") }
                        )
                        folders.forEach { folder ->
                            FilterChip(
                                selected = folderId == folder.folderId,
                                onClick = { folderId = folder.folderId },
                                label = { Text(folder.name) }
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onVerifyIntegrity,
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("item_verify_integrity_button")
                ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("بررسی اصالت و یکپارچگی رمزنگاری")
                }

                integrityReport?.let { report ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (report.isFullyValid) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("item_integrity_status_badge")
                    ) {
                        Text(
                            text = if (report.isFullyValid) {
                                "تایید شد: متادیتا و محتوا با AEAD معتبر هستند."
                            } else {
                                "هشدار: بررسی یکپارچگی با خطا مواجه شد."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, content, description, folderId) },
                enabled = !isProcessing && title.trim().isNotEmpty(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("confirm_save_item_button")
            ) {
                Text("ذخیره")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("بستن")
            }
        }
    )
}

@Composable
private fun MoveItemDialog(
    item: VaultItemSummary,
    folders: List<VaultFolder>,
    onDismiss: () -> Unit,
    onSelectFolder: (targetFolderId: String?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog_move_item"),
        title = { Text("انتقال «${item.metadata.title}»") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectFolder(null) }
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("move_target_root"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = item.folderId == null,
                        onClick = { onSelectFolder(null) }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("ریشه گاوصندوق")
                }

                folders.forEach { folder ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectFolder(folder.folderId) }
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("move_target_folder_${folder.folderId}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = item.folderId == folder.folderId,
                            onClick = { onSelectFolder(folder.folderId) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(folder.name)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("انصراف")
            }
        }
    )
}

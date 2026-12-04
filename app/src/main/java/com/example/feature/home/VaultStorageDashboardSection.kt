package com.example.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SubdirectoryArrowLeft
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.PersianFormatter
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultMediaCategory
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.domain.model.VaultSortOrder
import com.example.feature.common.SecureDialogWindowFlagEffect
import com.example.feature.common.VaultEmptyStateCard
import com.example.feature.common.VaultSurfaceCard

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
    onRevokeActiveShareNow: () -> Unit = {},
    onMoveFolder: (folderId: String, newParentFolderId: String?) -> Unit = { _, _ -> },
    onRequestImportAudio: () -> Unit = {},
    onRequestImportOtherFiles: () -> Unit = {}
) {
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderToRename by remember { mutableStateOf<VaultFolder?>(null) }
    var folderToMove by remember { mutableStateOf<VaultFolder?>(null) }
    var folderToDeleteConfirm by remember { mutableStateOf<VaultFolder?>(null) }
    var showCreateItemDialog by remember { mutableStateOf(false) }
    var itemToMove by remember { mutableStateOf<VaultItemSummary?>(null) }
    var itemToDelete by remember { mutableStateOf<VaultItemSummary?>(null) }
    var itemForDetails by remember { mutableStateOf<VaultItemSummary?>(null) }
    var itemForMetadataEdit by remember { mutableStateOf<VaultItemSummary?>(null) }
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

    val folderBreadcrumbs = remember(selectedSpecificFolder, uiState.folders) {
        buildFolderBreadcrumbs(selectedSpecificFolder?.folderId, uiState.folders)
    }

    val childFoldersInScope = remember(uiState.selectedFolderFilter, uiState.folders) {
        when (val filter = uiState.selectedFolderFilter) {
            is FolderFilter.Specific -> uiState.folders.filter { it.parentFolderId == filter.folderId }
            FolderFilter.RootOnly -> uiState.folders.filter { it.parentFolderId == null }
            FolderFilter.All -> emptyList()
        }
    }

    val liveItemForDetails = remember(itemForDetails, uiState.allItems) {
        itemForDetails?.let { cur ->
            uiState.allItems.firstOrNull { it.itemId == cur.itemId } ?: cur
        }
    }

    VaultSurfaceCard(
        modifier = modifier,
        contentPadding = 12.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
        // Explorer Header + Usage + Multiselect Trigger
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "فضای ذخیره‌سازی امن والتورا",
                    style = MaterialTheme.typography.titleMedium
                )
                val displayStorageBytes = if (uiState.totalContentSizeBytes > 0L) {
                    uiState.totalContentSizeBytes
                } else {
                    uiState.totalEncryptedStorageBytes
                }
                val usageSuffix = if (uiState.totalEncryptedStorageBytes > 0L) {
                    "حجم: ${PersianFormatter.formatByteSize(displayStorageBytes)} (بسته: ${PersianFormatter.formatByteSize(uiState.totalEncryptedStorageBytes)})"
                } else {
                    "حجم: ${PersianFormatter.formatByteSize(displayStorageBytes)}"
                }
                Text(
                    text = PersianFormatter.toPersianDigits(
                        "${uiState.folders.size} پوشه • ${uiState.allItems.size} آیتم • $usageSuffix"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("vault_storage_usage_text")
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (uiState.isMultiSelectMode) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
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
        }

        // Active Share Banner
        uiState.activeShareInfo?.let { shareInfo ->
            ActiveShareCountdownBanner(
                shareInfo = shareInfo,
                onRevokeNow = onRevokeActiveShareNow
            )
        }

        // Import Progress Banner
        uiState.importProgress?.let { progress ->
            ImportProgressBanner(
                progress = progress,
                onCancel = onCancelImport
            )
        }

        // Primary Create + Compact Import Dock
        val importActionsEnabled = !uiState.isProcessing && uiState.importProgress == null
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { showCreateItemDialog = true },
                enabled = importActionsEnabled,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("home_create_item_button")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("آیتم جدید", style = MaterialTheme.typography.labelLarge)
            }

            OutlinedButton(
                onClick = { showCreateFolderDialog = true },
                enabled = importActionsEnabled,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("home_create_folder_button")
            ) {
                Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("پوشه جدید", style = MaterialTheme.typography.labelLarge)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuickImportPillButton(
                label = "تصویر",
                icon = Icons.Filled.Image,
                enabled = importActionsEnabled,
                testTag = "home_import_images_button",
                onClick = onRequestImportImages
            )
            QuickImportPillButton(
                label = "ویدئو",
                icon = Icons.Filled.VideoLibrary,
                enabled = importActionsEnabled,
                testTag = "home_import_videos_button",
                onClick = onRequestImportVideos
            )
            QuickImportPillButton(
                label = "صوت",
                icon = Icons.Filled.AudioFile,
                enabled = importActionsEnabled,
                testTag = "home_import_audio_button",
                onClick = onRequestImportAudio
            )
            QuickImportPillButton(
                label = "سند",
                icon = Icons.Filled.UploadFile,
                enabled = importActionsEnabled,
                testTag = "home_import_documents_button",
                onClick = onRequestImportDocuments
            )
            QuickImportPillButton(
                label = "سایر فایل‌ها",
                icon = Icons.Filled.AttachFile,
                enabled = importActionsEnabled,
                testTag = "home_import_other_files_button",
                onClick = onRequestImportOtherFiles
            )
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
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.5f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.35f)
                ),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .weight(1f)
                    .testTag("vault_search_input")
            )

            Box {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    IconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier
                            .size(52.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("vault_sort_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Sort,
                            contentDescription = "مرتب‌سازی",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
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
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("media_category_${category.name}")
                )
            }
        }

        // Folder Filter Strip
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
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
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
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("folder_filter_root")
            )

            uiState.folders.forEach { folder ->
                key(folder.folderId) {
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
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("folder_chip_${folder.folderId}")
                    )
                }
            }
        }

        // Selected Folder Breadcrumbs & Management Bar
        if (selectedSpecificFolder != null) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("folder_breadcrumb_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            val parentId = selectedSpecificFolder.parentFolderId
                            if (parentId != null) {
                                onSelectFolderFilter(FolderFilter.Specific(parentId))
                            } else {
                                onSelectFolderFilter(FolderFilter.RootOnly)
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("folder_navigate_up_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "بازگشت به پوشه والد",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TextButton(
                            onClick = { onSelectFolderFilter(FolderFilter.RootOnly) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("breadcrumb_root")
                        ) {
                            Text("ریشه")
                        }
                        folderBreadcrumbs.forEach { crumb ->
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            TextButton(
                                onClick = { onSelectFolderFilter(FolderFilter.Specific(crumb.folderId)) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("breadcrumb_folder_${crumb.folderId}")
                            ) {
                                Text(
                                    text = crumb.name,
                                    color = if (crumb.folderId == selectedSpecificFolder.folderId) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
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
                            onClick = { folderToMove = selectedSpecificFolder },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("folder_move_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = "انتقال پوشه",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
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

        // Subfolders Strip
        if (childFoldersInScope.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("folder_children_strip"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.SubdirectoryArrowLeft,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                childFoldersInScope.forEach { childFolder ->
                    key(childFolder.folderId) {
                        val childCount = uiState.allItems.count { it.folderId == childFolder.folderId }
                        FilterChip(
                            selected = false,
                            onClick = { onSelectFolderFilter(FolderFilter.Specific(childFolder.folderId)) },
                            leadingIcon = {
                                Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = {
                                Text(
                                    text = PersianFormatter.toPersianDigits("${childFolder.name} ($childCount)"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("subfolder_chip_${childFolder.folderId}")
                        )
                    }
                }
            }
        }

        // Multi-Select Batch Toolbar
        if (uiState.isMultiSelectMode) {
            MultiSelectBatchToolbar(
                selectedCount = uiState.selectedItemIds.size,
                onSelectAll = onSelectAllVisible,
                onMoveSelected = { showBatchMoveDialog = true },
                onDeleteSelected = { showBatchDeleteConfirm = true },
                onCancel = onClearSelection
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Items List / Image Gallery / Empty State
        if (uiState.visibleItems.isEmpty()) {
            VaultEmptyStateCard(
                icon = Icons.Filled.Lock,
                title = if (uiState.searchQuery.isNotBlank()) "موردی با این جست‌وجو یافت نشد" else "این بخش هنوز خالی است",
                subtitle = "تمام متادیتا، تصاویر بندانگشتی و محتوای فایل‌ها پیش از ذخیره با کلید اختصاصی AES-256-GCM رمزنگاری می‌شوند.",
                modifier = Modifier.testTag("vault_empty_state")
            )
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
                    key(item.itemId) {
                        if (item.metadata.extraAttributes[VaultMediaMetadataKeys.HAS_THUMBNAIL] == "true" &&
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
                            onShowDetails = { itemForDetails = item },
                            onMove = { itemToMove = item },
                            onDelete = { itemToDelete = item }
                        )
                    }
                }
            }
        }
        }
    }

    // Dialogs & Viewers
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
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("حذف پوشه", style = MaterialTheme.typography.titleLarge) },
            text = {
                SecureDialogWindowFlagEffect()
                Text("آیا از حذف پوشه «${target.name}» اطمینان دارید؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        folderToDeleteConfirm = null
                        onRequestDeleteFolder(target, false)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = MaterialTheme.shapes.small,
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
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("پوشه دارای محتواست", style = MaterialTheme.typography.titleLarge) },
            text = {
                SecureDialogWindowFlagEffect()
                Text(
                    "پوشه «${nonEmptyFolder.name}» شامل زیرپوشه یا آیتم است. آیا مایلید پوشه به همراه تمام محتویات آن به‌صورت کامل حذف شود؟"
                )
            },
            confirmButton = {
                Button(
                    onClick = { onRequestDeleteFolder(nonEmptyFolder, true) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = MaterialTheme.shapes.small,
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
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("حذف آیتم از گاوصندوق", style = MaterialTheme.typography.titleLarge) },
            text = {
                SecureDialogWindowFlagEffect()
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
                    shape = MaterialTheme.shapes.small,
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

    uiState.openedAudioState?.let { audioState ->
        SecureAudioPlayerDialog(
            state = audioState,
            coverBitmapBytes = uiState.thumbnailBytesMap[audioState.summary.itemId],
            integrityReport = uiState.integrityReport,
            folders = uiState.folders,
            isProcessing = uiState.isProcessing,
            onDismiss = onCloseMediaViewer,
            onUpdateMetadata = { title, desc, folderId ->
                onUpdateMediaMetadata(audioState.summary.itemId, title, desc, folderId)
            },
            onVerifyIntegrity = { onVerifyItemIntegrity(audioState.summary.itemId) },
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

    folderToMove?.let { movingFolder ->
        MoveFolderDialog(
            folder = movingFolder,
            allFolders = uiState.folders,
            onDismiss = { folderToMove = null },
            onSelectParent = { targetParentId ->
                val fId = movingFolder.folderId
                folderToMove = null
                onMoveFolder(fId, targetParentId)
            }
        )
    }

    liveItemForDetails?.let { detailItem ->
        FileDetailsDialog(
            item = detailItem,
            folders = uiState.folders,
            integrityReport = uiState.integrityReport,
            isProcessing = uiState.isProcessing,
            onDismiss = { itemForDetails = null },
            onOpenViewer = {
                itemForDetails = null
                onOpenMediaOrTextItem(detailItem)
            },
            onEditMetadata = {
                itemForDetails = null
                if (detailItem.storageMode == StorageMode.FILE_BACKED_STREAM) {
                    itemForMetadataEdit = detailItem
                } else {
                    onOpenItem(detailItem.itemId)
                }
            },
            onVerifyIntegrity = { onVerifyItemIntegrity(detailItem.itemId) },
            onRequestExport = {
                itemForDetails = null
                onRequestExportItem(detailItem)
            },
            onRequestShare = {
                itemForDetails = null
                onRequestShareWithWarning(detailItem)
            }
        )
    }

    itemForMetadataEdit?.let { editingItem ->
        MediaMetadataEditorDialog(
            summary = editingItem,
            folders = uiState.folders,
            isProcessing = uiState.isProcessing,
            onDismiss = { itemForMetadataEdit = null },
            onConfirm = { title, desc, folderId ->
                val id = editingItem.itemId
                itemForMetadataEdit = null
                onUpdateMediaMetadata(id, title, desc, folderId)
            }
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
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("حذف گروهی", style = MaterialTheme.typography.titleLarge) },
            text = {
                SecureDialogWindowFlagEffect()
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
                    shape = MaterialTheme.shapes.small,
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
private fun QuickImportPillButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, onClick = onClick)
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

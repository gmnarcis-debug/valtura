package com.example.feature.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.core.common.PersianFormatter
import com.example.core.security.AutoLockTimeout
import com.example.domain.model.BiometricAvailability
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaCategory
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.domain.model.VaultStatus
import com.example.feature.common.PasswordStrengthIndicator
import com.example.feature.common.SecurePasswordTextField
import com.example.feature.common.VaultBadgePill
import com.example.feature.common.VaultFeedbackBanner
import com.example.feature.common.VaultSectionHeader
import com.example.feature.common.VaultSurfaceCard
import com.example.ui.theme.VaultTheme
import com.example.ui.theme.VaultThemeController
import com.example.ui.theme.VaultThemeMode
import kotlinx.coroutines.flow.collectLatest

private enum class VaultHomeTab(
    val labelFa: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    VAULT("گاوصندوق", Icons.Filled.Folder, Icons.Outlined.Folder, "home_nav_vault"),
    SECURITY("مرکز امنیت", Icons.Filled.Shield, Icons.Outlined.Shield, "home_nav_security"),
    SETTINGS("تنظیمات", Icons.Filled.Settings, Icons.Outlined.Settings, "home_nav_settings")
}

private class CreateDocumentWithMimeContract : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.first)
            .putExtra(Intent.EXTRA_TITLE, input.second)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

private fun buildExportFileName(item: VaultItemSummary): String {
    val orig = item.metadata.originalFileName?.trim()
    if (!orig.isNullOrEmpty()) return orig
    val ext = item.metadata.extraAttributes[VaultMediaMetadataKeys.FILE_EXTENSION]
        ?: when (item.itemType) {
            VaultItemType.IMAGE -> "jpg"
            VaultItemType.VIDEO -> "mp4"
            VaultItemType.AUDIO -> "mp3"
            VaultItemType.DOCUMENT -> "pdf"
            else -> "bin"
        }
    return "${item.metadata.title}.$ext"
}

@Composable
fun VaultHomeScreen(
    viewModel: VaultHomeViewModel,
    activity: FragmentActivity?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var activeTab by rememberSaveable { mutableStateOf(VaultHomeTab.VAULT) }
    var showChangePassword by rememberSaveable { mutableStateOf(false) }

    val activeFolderId = (uiState.selectedFolderFilter as? FolderFilter.Specific)?.folderId

    val importImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importMediaUris(uris, VaultItemType.IMAGE, activeFolderId)
        }
    }

    val importVideosLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importMediaUris(uris, VaultItemType.VIDEO, activeFolderId)
        }
    }

    val importDocumentsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importMediaUris(uris, VaultItemType.DOCUMENT, activeFolderId)
        }
    }

    val importAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importMediaUris(uris, VaultItemType.AUDIO, activeFolderId)
        }
    }

    val importGeneralFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importMediaUris(uris, VaultItemType.GENERAL_FILE, activeFolderId)
        }
    }

    val exportDocumentLauncher = rememberLauncherForActivityResult(
        contract = CreateDocumentWithMimeContract()
    ) { destUri ->
        viewModel.exportPendingItemToUri(destUri)
    }

    LaunchedEffect(uiState.pendingExportItem) {
        val item = uiState.pendingExportItem ?: return@LaunchedEffect
        val mime = item.metadata.mimeType ?: "application/octet-stream"
        val fileName = buildExportFileName(item)
        exportDocumentLauncher.launch(mime to fileName)
    }

    LaunchedEffect(viewModel) {
        viewModel.shareIntentEvents.collectLatest { shareIntent ->
            runCatching {
                context.startActivity(shareIntent)
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = if (useRail) {
                WindowInsets.safeDrawing
            } else {
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useRail) {
                    VaultBottomNavBar(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it }
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    VaultSideNavRail(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it }
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = if (useRail) 840.dp else 620.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ActiveSessionHeader(
                            vaultIdPrefix = uiState.vaultStatus.vaultId?.take(8).orEmpty(),
                            biometricEnabled = uiState.vaultStatus.biometricEnabled,
                            onPanicLock = viewModel::triggerPanicLock,
                            onLockNow = viewModel::lockNow
                        )

                        AnimatedVisibility(visible = uiState.errorMessage != null) {
                            uiState.errorMessage?.let { VaultFeedbackBanner(message = it, isError = true) }
                        }

                        AnimatedVisibility(visible = uiState.statusMessage != null) {
                            uiState.statusMessage?.let { VaultFeedbackBanner(message = it, isError = false) }
                        }

                        AnimatedContent(targetState = activeTab, label = "vaultHomeTab") { tab ->
                            when (tab) {
                                VaultHomeTab.VAULT -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        StorageOverviewCard(
                                            allItems = uiState.allItems,
                                            foldersCount = uiState.folders.size,
                                            contentBytes = uiState.totalContentSizeBytes,
                                            encryptedBytes = uiState.totalEncryptedStorageBytes
                                        )

                                        VaultStorageDashboardSection(
                                            uiState = uiState,
                                            onSelectFolderFilter = viewModel::selectFolderFilter,
                                            onCreateFolder = viewModel::createFolder,
                                            onRenameFolder = viewModel::renameFolder,
                                            onMoveFolder = viewModel::moveFolder,
                                            onRequestDeleteFolder = viewModel::requestDeleteFolder,
                                            onDismissNonEmptyFolderDelete = viewModel::dismissNonEmptyFolderDeletePrompt,
                                            onCreateTextItem = viewModel::createTextItem,
                                            onOpenItem = viewModel::openItem,
                                            onCloseOpenedItem = viewModel::closeOpenedItem,
                                            onUpdateTextItem = viewModel::updateTextItem,
                                            onVerifyItemIntegrity = viewModel::verifyOpenedItemIntegrity,
                                            onMoveItem = viewModel::moveItem,
                                            onDeleteItem = viewModel::deleteItem,
                                            onSelectMediaCategory = viewModel::selectMediaCategory,
                                            onUpdateSearchQuery = viewModel::updateSearchQuery,
                                            onUpdateSortOrder = viewModel::updateSortOrder,
                                            onToggleMultiSelectMode = viewModel::toggleMultiSelectMode,
                                            onToggleItemSelection = viewModel::toggleItemSelection,
                                            onSelectAllVisible = viewModel::selectAllVisible,
                                            onClearSelection = viewModel::clearSelection,
                                            onRequestImportImages = {
                                                importImagesLauncher.launch(arrayOf("image/jpeg", "image/png", "image/webp", "image/*"))
                                            },
                                            onRequestImportVideos = {
                                                importVideosLauncher.launch(arrayOf("video/mp4", "video/*"))
                                            },
                                            onRequestImportDocuments = {
                                                importDocumentsLauncher.launch(
                                                    arrayOf(
                                                        "application/pdf",
                                                        "text/plain",
                                                        "text/csv",
                                                        "text/comma-separated-values",
                                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                                        "application/msword",
                                                        "application/vnd.ms-excel",
                                                        "application/vnd.ms-powerpoint"
                                                    )
                                                )
                                            },
                                            onRequestImportAudio = {
                                                importAudioLauncher.launch(arrayOf("audio/*"))
                                            },
                                            onRequestImportOtherFiles = {
                                                importGeneralFilesLauncher.launch(arrayOf("*/*"))
                                            },
                                            onCancelImport = viewModel::cancelImport,
                                            onRequestLoadThumbnail = viewModel::loadThumbnailIfNeeded,
                                            onOpenMediaOrTextItem = viewModel::openMediaOrTextItem,
                                            onCloseMediaViewer = viewModel::closeMediaViewer,
                                            onUpdateMediaMetadata = viewModel::updateMediaMetadata,
                                            onBatchMoveSelected = viewModel::moveSelectedItems,
                                            onBatchDeleteSelected = viewModel::deleteSelectedItems,
                                            onRequestExportItem = viewModel::requestSafExport,
                                            onRequestShareWithWarning = viewModel::requestShareWithWarning,
                                            onDismissShareWarning = viewModel::dismissShareWarning,
                                            onConfirmAndPrepareShare = viewModel::confirmAndPrepareShare,
                                            onRevokeActiveShareNow = viewModel::revokeActiveShareNow
                                        )
                                    }
                                }

                                VaultHomeTab.SECURITY -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        SecurityHealthOverviewCard(status = uiState.vaultStatus)

                                        SecurityControlsCard(
                                            biometricAvailability = uiState.biometricAvailability,
                                            biometricEnabled = uiState.vaultStatus.biometricEnabled,
                                            isProcessing = uiState.isProcessing,
                                            showChangePassword = showChangePassword,
                                            onToggleChangePassword = { showChangePassword = !showChangePassword },
                                            evaluateStrength = viewModel::evaluatePasswordStrength,
                                            onChangePassword = viewModel::changeMasterPassword,
                                            onEnableBiometric = {
                                                if (activity != null) {
                                                    viewModel.enableBiometric(activity)
                                                }
                                            },
                                            onDisableBiometric = viewModel::disableBiometric
                                        )
                                    }
                                }

                                VaultHomeTab.SETTINGS -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        AutoLockPolicyCard(
                                            selectedTimeout = uiState.vaultStatus.autoLockTimeout,
                                            onSelectTimeout = viewModel::updateAutoLockTimeout
                                        )

                                        AppearanceThemeCard(
                                            selectedMode = VaultThemeController.currentMode,
                                            onSelectMode = { mode ->
                                                VaultThemeController.setThemeMode(context, mode)
                                            }
                                        )

                                        VaultAboutCard()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultBottomNavBar(
    activeTab: VaultHomeTab,
    onSelectTab: (VaultHomeTab) -> Unit
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        windowInsets = WindowInsets.navigationBars
    ) {
        VaultHomeTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationBarItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = tab.labelFa
                    )
                },
                label = {
                    Text(
                        text = tab.labelFa,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(tab.testTag)
            )
        }
    }
}

@Composable
private fun VaultSideNavRail(
    activeTab: VaultHomeTab,
    onSelectTab: (VaultHomeTab) -> Unit
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        VaultHomeTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = tab.labelFa
                    )
                },
                label = {
                    Text(
                        text = tab.labelFa,
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(tab.testTag)
            )
        }
    }
}

@Composable
private fun ActiveSessionHeader(
    vaultIdPrefix: String,
    biometricEnabled: Boolean,
    onPanicLock: () -> Unit,
    onLockNow: () -> Unit
) {
    VaultSurfaceCard(
        emphasized = true,
        contentPadding = 16.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.LockOpen,
                    contentDescription = "نشست فعال",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "گاوصندوق والتورا باز است",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = PersianFormatter.toPersianDigits(
                        "شناسه $vaultIdPrefix • بیومتریک: ${if (biometricEnabled) "فعال" else "غیرفعال"}"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            VaultBadgePill(
                text = "آفلاین",
                icon = Icons.Filled.CloudOff,
                containerColor = VaultTheme.extra.successContainer,
                contentColor = VaultTheme.extra.success
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onPanicLock,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("home_panic_lock_button")
            ) {
                Icon(Icons.Filled.Emergency, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("قفل اضطراری", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }

            OutlinedButton(
                onClick = onLockNow,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("home_lock_now_button")
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("قفل کردن", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
private fun StorageOverviewCard(
    allItems: List<VaultItemSummary>,
    foldersCount: Int,
    contentBytes: Long,
    encryptedBytes: Long
) {
    val totalItemsCount = allItems.size
    val imagesCount = allItems.count { it.itemType == VaultItemType.IMAGE }
    val videosCount = allItems.count { it.itemType == VaultItemType.VIDEO }
    val audioCount = allItems.count { it.itemType == VaultItemType.AUDIO }
    val docsCount = allItems.count { it.itemType == VaultItemType.DOCUMENT }
    val otherCount = (totalItemsCount - imagesCount - videosCount - audioCount - docsCount).coerceAtLeast(0)

    VaultSurfaceCard(
        containerColor = MaterialTheme.colorScheme.surface,
        contentPadding = 16.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column {
                    Text(
                        text = "نمای کلی فضای امن",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = PersianFormatter.toPersianDigits(
                            "محتوا: ${PersianFormatter.formatByteSize(contentBytes)} • حجم رمزنگاری‌شده: ${PersianFormatter.formatByteSize(encryptedBytes)}"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            VaultBadgePill(
                text = PersianFormatter.toPersianDigits("$foldersCount پوشه / $totalItemsCount فایل"),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        }

        if (totalItemsCount > 0) {
            val totalF = totalItemsCount.toFloat()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val segments = listOf(
                    imagesCount to MaterialTheme.colorScheme.primary,
                    videosCount to VaultTheme.extra.gold,
                    audioCount to VaultTheme.extra.success,
                    docsCount to MaterialTheme.colorScheme.secondary,
                    otherCount to MaterialTheme.colorScheme.outline
                ).filter { it.first > 0 }

                segments.forEach { (count, color) ->
                    Box(
                        modifier = Modifier
                            .weight((count / totalF).coerceAtLeast(0.05f))
                            .fillMaxHeight()
                            .background(color)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StorageStatDotLabel("تصویر", imagesCount, MaterialTheme.colorScheme.primary)
                StorageStatDotLabel("ویدئو", videosCount, VaultTheme.extra.gold)
                StorageStatDotLabel("صوت", audioCount, VaultTheme.extra.success)
                StorageStatDotLabel("سند", docsCount, MaterialTheme.colorScheme.secondary)
                StorageStatDotLabel("سایر", otherCount, MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun StorageStatDotLabel(
    label: String,
    count: Int,
    color: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = PersianFormatter.toPersianDigits("$label $count"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SecurityHealthOverviewCard(status: VaultStatus) {
    VaultSurfaceCard(emphasized = true) {
        VaultSectionHeader(
            title = "سلامت امنیتی و معماری رمزنگاری",
            subtitle = "وضعیت زنده لایه‌های حفاظتی والتورا",
            icon = Icons.Filled.VerifiedUser
        )

        val argonLabel = status.argon2Params?.let {
            "Argon2id (حافظه ${it.memoryKiB / 1024} MiB • ${it.iterations} دور)"
        } ?: "Argon2id (پروفایل ۶۴ MiB)"

        SecurityCheckItemRow(
            icon = Icons.Filled.EnhancedEncryption,
            title = "رمزنگاری داده‌ها و فایل‌ها",
            detail = "AES-256-GCM با کلید مستقل برای هر فایل و جریان قطعه‌بندی‌شده"
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SecurityCheckItemRow(
            icon = Icons.Filled.Shield,
            title = "مشتق‌سازی و جداسازی کلید",
            detail = PersianFormatter.toPersianDigits("$argonLabel و جداسازی دامنه‌ای HKDF-SHA256")
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SecurityCheckItemRow(
            icon = Icons.Filled.CloudOff,
            title = "انزوای شبکه و پشتیبان‌گیری",
            detail = "بدون مجوز INTERNET، مسدودسازی اسکرین‌شات (FLAG_SECURE) و غیرفعال‌سازی AutoBackup"
        )
    }
}

@Composable
private fun SecurityCheckItemRow(
    icon: ImageVector,
    title: String,
    detail: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = VaultTheme.extra.success,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AutoLockPolicyCard(
    selectedTimeout: AutoLockTimeout,
    onSelectTimeout: (AutoLockTimeout) -> Unit
) {
    VaultSurfaceCard {
        VaultSectionHeader(
            title = "قفل خودکار",
            subtitle = "هنگام خروج از برنامه یا خاموش شدن صفحه نمایش",
            icon = Icons.Filled.LockClock
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AutoLockTimeout.entries.forEach { option ->
                val isSelected = option == selectedTimeout
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        } else {
                            Color.Transparent
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { onSelectTimeout(option) }
                        .minimumInteractiveComponentSize()
                        .testTag("autolock_option_${option.name}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelectTimeout(option) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = option.labelFa,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceThemeCard(
    selectedMode: VaultThemeMode,
    onSelectMode: (VaultThemeMode) -> Unit
) {
    VaultSurfaceCard {
        VaultSectionHeader(
            title = "ظاهر و پوسته برنامه",
            subtitle = "انتخاب حالت روشن یا تاریک هماهنگ",
            icon = Icons.Filled.Palette
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            VaultThemeMode.entries.forEach { mode ->
                val isSelected = mode == selectedMode
                val modeIcon = when (mode) {
                    VaultThemeMode.DARK -> Icons.Filled.DarkMode
                    VaultThemeMode.LIGHT -> Icons.Filled.LightMode
                    VaultThemeMode.SYSTEM -> Icons.Filled.Palette
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        } else {
                            Color.Transparent
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { onSelectMode(mode) }
                        .minimumInteractiveComponentSize()
                        .testTag("theme_mode_${mode.name}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelectMode(mode) }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = modeIcon,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.labelFa,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            )
                            Text(
                                text = mode.subtitleFa,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultAboutCard() {
    VaultSurfaceCard(contentPadding = 18.dp) {
        VaultSectionHeader(
            title = "درباره والتورا",
            subtitle = PersianFormatter.toPersianDigits("نسخه ${BuildConfig.VERSION_NAME} • انتشار آفلاین مایکت"),
            icon = Icons.Outlined.Info
        )
        Text(
            text = "والتورا یک گاوصندوق دیجیتال کاملاً آفلاین برای نگهداری امن تصاویر، ویدئوها، فایل‌های صوتی، اسناد و یادداشت‌های شخصی شماست. توسعه‌یافته توسط تیم نرم‌افزاری ردلاین سافت البرز.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SecurityControlsCard(
    biometricAvailability: BiometricAvailability,
    biometricEnabled: Boolean,
    isProcessing: Boolean,
    showChangePassword: Boolean,
    onToggleChangePassword: () -> Unit,
    evaluateStrength: (String) -> com.example.core.keymanagement.PasswordStrengthEvaluator.EvaluationResult,
    onChangePassword: (CharArray, CharArray) -> Unit,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit
) {
    var currentPwd by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }
    val strength = remember(newPwd) { evaluateStrength(newPwd) }

    VaultSurfaceCard {
        VaultSectionHeader(
            title = "احراز هویت و کلید دسترسی",
            subtitle = "مدیریت اثر انگشت Keystore و رمز اصلی",
            icon = Icons.Filled.Fingerprint
        )

        if (biometricAvailability == BiometricAvailability.AVAILABLE) {
            OutlinedButton(
                onClick = if (biometricEnabled) onDisableBiometric else onEnableBiometric,
                enabled = !isProcessing,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("home_biometric_toggle_button")
            ) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    if (biometricEnabled) "غیرفعال‌سازی ورود با اثر انگشت"
                    else "فعالسازی ورود با اثر انگشت (Keystore)"
                )
            }
        } else {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = when (biometricAvailability) {
                        BiometricAvailability.NONE_ENROLLED ->
                            "بیومتریک: هیچ اثر انگشتی در تنظیمات گوشی ثبت نشده است."
                        else ->
                            "بیومتریک: سخت‌افزار BIOMETRIC_STRONG روی این دستگاه در دسترس نیست."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                )
            }
        }

        OutlinedButton(
            onClick = onToggleChangePassword,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .minimumInteractiveComponentSize()
                .testTag("home_toggle_change_password_button")
        ) {
            Icon(Icons.Outlined.Password, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("تغییر رمز اصلی گاوصندوق")
        }

        AnimatedVisibility(visible = showChangePassword) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SecurePasswordTextField(
                    value = currentPwd,
                    onValueChange = { currentPwd = it },
                    label = "رمز اصلی فعلی",
                    testTag = "home_current_password_input",
                    enabled = !isProcessing
                )
                SecurePasswordTextField(
                    value = newPwd,
                    onValueChange = { newPwd = it },
                    label = "رمز اصلی جدید",
                    testTag = "home_new_password_input",
                    enabled = !isProcessing
                )
                if (newPwd.isNotEmpty()) {
                    PasswordStrengthIndicator(evaluation = strength)
                }
                Button(
                    onClick = {
                        val cur = currentPwd.toCharArray()
                        val nxt = newPwd.toCharArray()
                        currentPwd = ""
                        newPwd = ""
                        onChangePassword(cur, nxt)
                    },
                    enabled = !isProcessing && currentPwd.isNotEmpty() && strength.isAcceptable,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("home_submit_change_password_button")
                ) {
                    Text("ثبت رمز جدید")
                }
            }
        }
    }
}

package com.example.feature.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.PersianFormatter
import com.example.core.security.AutoLockTimeout
import com.example.domain.model.BiometricAvailability
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.feature.common.PasswordStrengthIndicator
import com.example.feature.common.SecurePasswordTextField
import com.example.feature.common.VaultFeedbackBanner
import kotlinx.coroutines.flow.collectLatest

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

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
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

                VaultStorageDashboardSection(
                    uiState = uiState,
                    onSelectFolderFilter = viewModel::selectFolderFilter,
                    onCreateFolder = viewModel::createFolder,
                    onRenameFolder = viewModel::renameFolder,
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

                AutoLockPolicyCard(
                    selectedTimeout = uiState.vaultStatus.autoLockTimeout,
                    onSelectTimeout = viewModel::updateAutoLockTimeout
                )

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
    }
}

@Composable
private fun ActiveSessionHeader(
    vaultIdPrefix: String,
    biometricEnabled: Boolean,
    onPanicLock: () -> Unit,
    onLockNow: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.LockOpen,
                        contentDescription = "نشست فعال",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "گاوصندوق والتورا باز است",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = PersianFormatter.toPersianDigits(
                            "نشست امن فعال • شناسه $vaultIdPrefix • بیومتریک: ${if (biometricEnabled) "فعال" else "غیرفعال"}"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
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
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("home_panic_lock_button")
                ) {
                    Icon(Icons.Filled.Emergency, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("قفل اضطراری")
                }

                OutlinedButton(
                    onClick = onLockNow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("home_lock_now_button")
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("قفل کردن")
                }
            }
        }
    }
}

@Composable
private fun AutoLockPolicyCard(
    selectedTimeout: AutoLockTimeout,
    onSelectTimeout: (AutoLockTimeout) -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.LockClock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "قفل خودکار هنگام خروج یا خاموش‌شدن صفحه",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            AutoLockTimeout.entries.forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTimeout(option) }
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("autolock_option_${option.name}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = option == selectedTimeout,
                        onClick = { onSelectTimeout(option) }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = option.labelFa,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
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

    Card(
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
            Text(
                text = "تنظیمات احراز هویت و کلیدها",
                style = MaterialTheme.typography.titleMedium
            )

            if (biometricAvailability == BiometricAvailability.AVAILABLE) {
                OutlinedButton(
                    onClick = if (biometricEnabled) onDisableBiometric else onEnableBiometric,
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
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
                Text(
                    text = when (biometricAvailability) {
                        BiometricAvailability.NONE_ENROLLED ->
                            "بیومتریک: هیچ اثر انگشتی در تنظیمات گوشی ثبت نشده است."
                        else ->
                            "بیومتریک: سخت‌افزار BIOMETRIC_STRONG روی این دستگاه در دسترس نیست."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedButton(
                onClick = onToggleChangePassword,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("home_toggle_change_password_button")
            ) {
                Icon(Icons.Outlined.Password, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("تغییر رمز اصلی گاوصندوق")
            }

            AnimatedVisibility(visible = showChangePassword) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("home_submit_change_password_button")
                    ) {
                        Text("ثبت رمز جدید")
                    }
                }
            }
        }
    }
}

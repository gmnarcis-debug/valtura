package com.example.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.PersianFormatter
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.feature.common.SecureDialogWindowFlagEffect

internal fun buildFolderBreadcrumbs(
    folderId: String?,
    folders: List<VaultFolder>
): List<VaultFolder> {
    if (folderId == null) return emptyList()
    val byId = folders.associateBy { it.folderId }
    val chain = ArrayList<VaultFolder>()
    val visited = HashSet<String>()
    var cursorId: String? = folderId
    while (cursorId != null && visited.add(cursorId)) {
        val folder = byId[cursorId] ?: break
        chain.add(folder)
        cursorId = folder.parentFolderId
    }
    chain.reverse()
    return chain
}

internal fun collectDescendantAndSelfFolderIds(
    folderId: String,
    folders: List<VaultFolder>
): Set<String> {
    val result = HashSet<String>()
    val queue = ArrayDeque<String>()
    result.add(folderId)
    queue.add(folderId)
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        folders.forEach { candidate ->
            if (candidate.parentFolderId == current && result.add(candidate.folderId)) {
                queue.add(candidate.folderId)
            }
        }
    }
    return result
}

@Composable
fun MoveFolderDialog(
    folder: VaultFolder,
    allFolders: List<VaultFolder>,
    onDismiss: () -> Unit,
    onSelectParent: (targetParentFolderId: String?) -> Unit
) {
    val forbiddenTargets = remember(folder.folderId, allFolders) {
        collectDescendantAndSelfFolderIds(folder.folderId, allFolders)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_move_folder"),
        title = { Text("انتقال پوشه «${folder.name}»", style = MaterialTheme.typography.titleLarge) },
        text = {
            SecureDialogWindowFlagEffect()
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "پوشه مقصد را انتخاب کنید (انتقال به خود پوشه یا زیرپوشه‌هایش مجاز نیست):",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val isRootSelected = folder.parentFolderId == null
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (isRootSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isRootSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onSelectParent(null) }
                        .minimumInteractiveComponentSize()
                        .testTag("move_folder_target_root")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isRootSelected,
                            onClick = { onSelectParent(null) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("ریشه گاوصندوق", style = MaterialTheme.typography.bodyMedium)
                    }
                }

                allFolders.forEach { candidate ->
                    val isBlocked = candidate.folderId in forbiddenTargets
                    val isSelected = folder.parentFolderId == candidate.folderId
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color.Transparent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .alpha(if (isBlocked) 0.48f else 1f)
                            .clickable(enabled = !isBlocked) { onSelectParent(candidate.folderId) }
                            .minimumInteractiveComponentSize()
                            .testTag("move_folder_target_${candidate.folderId}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { if (!isBlocked) onSelectParent(candidate.folderId) },
                                enabled = !isBlocked
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isBlocked) {
                                    Text(
                                        text = if (candidate.folderId == folder.folderId) "پوشه فعلی" else "زیرپوشه همین پوشه",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_move_folder_button")
            ) {
                Text("انصراف")
            }
        }
    )
}

@Composable
fun FileDetailsDialog(
    item: VaultItemSummary,
    folders: List<VaultFolder>,
    integrityReport: ItemIntegrityReport?,
    isProcessing: Boolean,
    onDismiss: () -> Unit,
    onOpenViewer: () -> Unit,
    onEditMetadata: () -> Unit,
    onVerifyIntegrity: () -> Unit,
    onRequestExport: () -> Unit,
    onRequestShare: () -> Unit
) {
    val breadcrumbs = remember(item.folderId, folders) {
        buildFolderBreadcrumbs(item.folderId, folders)
    }
    val folderPathLabel = remember(breadcrumbs) {
        if (breadcrumbs.isEmpty()) "ریشه گاوصندوق"
        else "ریشه > " + breadcrumbs.joinToString(" > ") { it.name }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_file_details"),
        title = { Text("جزئیات و امنیت فایل", style = MaterialTheme.typography.titleLarge) },
        text = {
            SecureDialogWindowFlagEffect()
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        DetailRow("عنوان:", item.metadata.title)
                        item.metadata.originalFileName?.let {
                            DetailRow("نام فایل اصلی:", it)
                        }
                        DetailRow("دسته‌بندی:", item.itemType.labelFa)
                        item.metadata.mimeType?.let {
                            DetailRow("نوع MIME:", it)
                        }
                        DetailRow("حجم محتوا:", PersianFormatter.formatByteSize(item.metadata.contentSizeBytes))
                        DetailRow("مسیر پوشه:", folderPathLabel)
                        val dimsW = item.metadata.extraAttributes[VaultMediaMetadataKeys.MEDIA_WIDTH]
                        val dimsH = item.metadata.extraAttributes[VaultMediaMetadataKeys.MEDIA_HEIGHT]
                        if (dimsW != null && dimsH != null) {
                            DetailRow("ابعاد:", PersianFormatter.toPersianDigits("${dimsW}×${dimsH}"))
                        }
                        item.metadata.extraAttributes[VaultMediaMetadataKeys.DURATION_MS]
                            ?.toLongOrNull()?.takeIf { it > 0L }?.let { dur ->
                                DetailRow("مدت زمان:", PersianFormatter.formatDurationMs(dur))
                            }
                        item.metadata.extraAttributes[VaultMediaMetadataKeys.PAGE_COUNT]
                            ?.toIntOrNull()?.takeIf { it > 0 }?.let { pages ->
                                DetailRow("تعداد صفحات:", PersianFormatter.toPersianDigits("$pages صفحه"))
                            }
                        item.metadata.extraAttributes[VaultMediaMetadataKeys.AUDIO_ARTIST]?.let { artist ->
                            DetailRow("هنرمند:", artist)
                        }
                        DetailRow("تاریخ ثبت:", PersianFormatter.formatEpochToJalaliDateTime(item.createdAtEpochMs))
                        DetailRow("آخرین تغییر:", PersianFormatter.formatEpochToJalaliDateTime(item.updatedAtEpochMs))
                        DetailRow(
                            "حالت رمزنگاری:",
                            if (item.storageMode == StorageMode.FILE_BACKED_STREAM) {
                                PersianFormatter.toPersianDigits("جریان قطعه‌بندی‌شده AES-GCM (نسخه ${item.cryptoVersion})")
                            } else {
                                PersianFormatter.toPersianDigits("رمزنگاری درون‌رکوردی AES-GCM (نسخه ${item.cryptoVersion})")
                            }
                        )
                        if (item.metadata.description.isNotBlank()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = "توضیحات: ${item.metadata.description}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                integrityReport?.takeIf { it.itemId == item.itemId }?.let { report ->
                    IntegrityStatusCard(report = report)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenViewer,
                        enabled = !isProcessing,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("file_details_open_button")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("باز کردن")
                    }
                    OutlinedButton(
                        onClick = onEditMetadata,
                        enabled = !isProcessing,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("file_details_edit_button")
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تغییر نام")
                    }
                }

                OutlinedButton(
                    onClick = onVerifyIntegrity,
                    enabled = !isProcessing,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("file_details_verify_button")
                ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("بررسی اصالت و یکپارچگی رمزنگاری")
                }

                if (item.storageMode == StorageMode.FILE_BACKED_STREAM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRequestExport,
                            enabled = !isProcessing,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("file_details_export_button")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("خروجی امن")
                        }
                        OutlinedButton(
                            onClick = onRequestShare,
                            enabled = !isProcessing,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("file_details_share_button")
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("اشتراک موقت")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("file_details_close_button")
            ) {
                Text("بستن")
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

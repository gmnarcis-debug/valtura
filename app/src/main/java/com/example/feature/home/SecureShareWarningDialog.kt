package com.example.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.common.PersianFormatter
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import com.example.feature.common.SecureDialogWindowFlagEffect
import com.example.ui.theme.VaultTheme

@Composable
fun SecureShareWarningDialog(
    item: VaultItemSummary,
    onDismiss: () -> Unit,
    onConfirmShare: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_share_security_warning"),
        icon = {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = "هشدار امنیتی اشتراک‌گذاری",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            SecureDialogWindowFlagEffect()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "برای اشتراک‌گذاری «${item.metadata.title}» با برنامه‌های دیگر، یک نسخه رمزگشایی‌شده موقت از طریق FileProvider ساخته می‌شود.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "پس از ارسال فایل به برنامه مقصد، والتورا کنترلی بر نگهداری یا کپی شدن فایل در برنامه خارجی ندارد. دسترسی موقت پس از ۶۰ ثانیه یا با بازگشت به برنامه لغو می‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmShare,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("confirm_share_warning_button")
            ) {
                Text("می‌پذیرم و ادامه می‌دهم")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_share_warning_button")
            ) {
                Text("انصراف")
            }
        }
    )
}

@Composable
fun MediaMetadataEditorDialog(
    summary: VaultItemSummary,
    folders: List<VaultFolder>,
    isProcessing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (title: String, description: String, folderId: String?) -> Unit
) {
    var title by remember(summary.itemId, summary.updatedAtEpochMs) {
        mutableStateOf(summary.metadata.title)
    }
    var description by remember(summary.itemId, summary.updatedAtEpochMs) {
        mutableStateOf(summary.metadata.description)
    }
    var selectedFolderId by remember(summary.itemId, summary.folderId) {
        mutableStateOf(summary.folderId)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_edit_media_metadata"),
        title = { Text("ویرایش عنوان و مشخصات", style = MaterialTheme.typography.titleLarge) },
        text = {
            SecureDialogWindowFlagEffect()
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
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_media_title")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات") },
                    minLines = 2,
                    maxLines = 4,
                    enabled = !isProcessing,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_media_description")
                )
                if (folders.isNotEmpty()) {
                    Text(
                        text = "پوشه:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                            label = { Text("ریشه") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                        folders.forEach { folder ->
                            FilterChip(
                                selected = selectedFolderId == folder.folderId,
                                onClick = { selectedFolderId = folder.folderId },
                                label = { Text(folder.name) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, description, selectedFolderId) },
                enabled = !isProcessing && title.trim().isNotEmpty(),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("confirm_edit_media_metadata_button")
            ) {
                Text("ذخیره تغییرات")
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
fun BatchMoveItemsDialog(
    selectedCount: Int,
    folders: List<VaultFolder>,
    onDismiss: () -> Unit,
    onSelectFolder: (targetFolderId: String?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_batch_move_items"),
        title = {
            Text(
                text = PersianFormatter.toPersianDigits("انتقال $selectedCount مورد انتخاب‌شده"),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            SecureDialogWindowFlagEffect()
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onSelectFolder(null) }
                        .minimumInteractiveComponentSize()
                        .testTag("batch_move_target_root")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = false, onClick = { onSelectFolder(null) })
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("ریشه گاوصندوق", style = MaterialTheme.typography.bodyMedium)
                    }
                }

                folders.forEach { folder ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, Color.Transparent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelectFolder(folder.folderId) }
                            .minimumInteractiveComponentSize()
                            .testTag("batch_move_target_${folder.folderId}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = false, onClick = { onSelectFolder(folder.folderId) })
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(folder.name, style = MaterialTheme.typography.bodyMedium)
                        }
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

@Composable
fun IntegrityStatusCard(
    report: ItemIntegrityReport,
    modifier: Modifier = Modifier
) {
    val extra = VaultTheme.extra
    val accent = if (report.isFullyValid) extra.success else MaterialTheme.colorScheme.error
    val bg = if (report.isFullyValid) {
        extra.successContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f)
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("media_integrity_status_badge")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.VerifiedUser,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = if (report.isFullyValid) {
                    "اصالت متادیتا و تمامی قطعه‌های رمزنگاری‌شده تایید شد."
                } else {
                    "هشدار: نقص یا دست‌کاری در داده‌های رمزنگاری‌شده شناسایی شد."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (report.isFullyValid) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

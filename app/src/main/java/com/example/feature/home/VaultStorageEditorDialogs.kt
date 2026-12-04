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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemSummary
import com.example.feature.common.SecureDialogWindowFlagEffect
import com.example.ui.theme.VaultTheme

@Composable
internal fun FolderEditorDialog(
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
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag(dialogTag),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            SecureDialogWindowFlagEffect()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("نام پوشه") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(nameTag)
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات (اختیاری)") },
                    maxLines = 3,
                    shape = MaterialTheme.shapes.medium,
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
                shape = MaterialTheme.shapes.small,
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
internal fun CreateTextItemDialog(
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
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_create_item"),
        title = { Text("افزودن آیتم متنی امن", style = MaterialTheme.typography.titleLarge) },
        text = {
            SecureDialogWindowFlagEffect()
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("عنوان آیتم") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_item_title")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیح کوتاه (اختیاری)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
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
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_item_content")
                )
                if (folders.isNotEmpty()) {
                    Text(
                        text = "پوشه مقصد:",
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
                onClick = { onConfirm(title, content, description, selectedFolderId) },
                enabled = title.trim().isNotEmpty(),
                shape = MaterialTheme.shapes.small,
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
internal fun ItemDetailEditorDialog(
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
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_view_edit_item"),
        title = { Text("مشاهده و ویرایش آیتم امن", style = MaterialTheme.typography.titleLarge) },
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
                        .testTag("input_edit_item_title")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات") },
                    singleLine = true,
                    enabled = !isProcessing,
                    shape = MaterialTheme.shapes.medium,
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
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_edit_item_content")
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
                            selected = folderId == null,
                            onClick = { folderId = null },
                            label = { Text("ریشه") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                        folders.forEach { folder ->
                            FilterChip(
                                selected = folderId == folder.folderId,
                                onClick = { folderId = folder.folderId },
                                label = { Text(folder.name) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onVerifyIntegrity,
                    enabled = !isProcessing,
                    shape = MaterialTheme.shapes.small,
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
                    val ok = report.isFullyValid
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (ok) {
                            VaultTheme.extra.successContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        },
                        border = BorderStroke(
                            1.dp,
                            (if (ok) VaultTheme.extra.success else MaterialTheme.colorScheme.error).copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("item_integrity_status_badge")
                    ) {
                        Text(
                            text = if (ok) {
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
                shape = MaterialTheme.shapes.small,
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
internal fun MoveItemDialog(
    item: VaultItemSummary,
    folders: List<VaultFolder>,
    onDismiss: () -> Unit,
    onSelectFolder: (targetFolderId: String?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("dialog_move_item"),
        title = { Text("انتقال «${item.metadata.title}»", style = MaterialTheme.typography.titleLarge) },
        text = {
            SecureDialogWindowFlagEffect()
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (item.folderId == null) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (item.folderId == null) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onSelectFolder(null) }
                        .minimumInteractiveComponentSize()
                        .testTag("move_target_root")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = item.folderId == null,
                            onClick = { onSelectFolder(null) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("ریشه گاوصندوق")
                    }
                }

                folders.forEach { folder ->
                    val isCurrent = item.folderId == folder.folderId
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color.Transparent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelectFolder(folder.folderId) }
                            .minimumInteractiveComponentSize()
                            .testTag("move_target_folder_${folder.folderId}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isCurrent,
                                onClick = { onSelectFolder(folder.folderId) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(folder.name)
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

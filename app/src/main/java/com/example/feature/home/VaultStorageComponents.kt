package com.example.feature.home

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.PersianFormatter
import com.example.data.storage.VaultMediaImportExportManager
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultActiveShareInfo
import com.example.domain.model.VaultImportProgress
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.feature.common.VaultBadgePill
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.delay

@Composable
internal fun ImportProgressBanner(
    progress: VaultImportProgress,
    onCancel: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("import_progress_banner")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
            )
        }
    }
}

@Composable
internal fun ActiveShareCountdownBanner(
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
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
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
internal fun MultiSelectBatchToolbar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onCancel: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("multiselect_batch_toolbar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            VaultBadgePill(
                text = PersianFormatter.toPersianDigits("$selectedCount انتخاب‌شده"),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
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
internal fun SecureImageGalleryGrid(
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
                key(rowItems.joinToString("|") { it.itemId }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { item ->
                            key(item.itemId) {
                                if (item.metadata.extraAttributes[VaultMediaMetadataKeys.HAS_THUMBNAIL] == "true" &&
                                    !thumbnailBytesMap.containsKey(item.itemId)
                                ) {
                                    LaunchedEffect(item.itemId) {
                                        onRequestLoadThumbnail(item)
                                    }
                                }
                                val thumbBytes = thumbnailBytesMap[item.itemId]
                                val thumbBitmap: ImageBitmap? = remember(item.itemId, thumbBytes) {
                                    thumbBytes?.let { bytes ->
                                        runCatching {
                                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                        }.getOrNull()
                                    }
                                }
                        val isSelected = item.itemId in selectedItemIds

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(MaterialTheme.shapes.medium)
                                .combinedClickable(
                                    onClick = { onItemClick(item) },
                                    onLongClick = { onItemLongClick(item) }
                                )
                                .testTag("vault_item_card_${item.itemId}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.92f)
                                    .background(VaultTheme.extra.mediaTheaterBg),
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
                                        modifier = Modifier.size(38.dp)
                                    )
                                }

                                // Sleek gradient scrim at bottom for readable title & size
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    Color.Black.copy(alpha = 0.80f)
                                                )
                                            )
                                        )
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Column {
                                        Text(
                                            text = item.metadata.title,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = PersianFormatter.formatByteSize(item.metadata.contentSizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.78f)
                                        )
                                    }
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
                                            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                                            .size(24.dp)
                                    )
                                }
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VaultItemRowCard(
    item: VaultItemSummary,
    folderLabel: String,
    thumbnailBytes: ByteArray?,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    onExport: () -> Unit,
    onShowDetails: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    val thumbBitmap: ImageBitmap? = remember(item.itemId, thumbnailBytes) {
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

    val typeBadge = docKind?.badgeLabel ?: item.itemType.labelFa
    val extraDetail = listOfNotNull(durationText, pageCountText).joinToString(" • ")

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.58f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isMultiSelectMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onOpen() }
                    )
                }

                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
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
                            VaultItemType.AUDIO -> Icons.Filled.AudioFile
                            VaultItemType.DOCUMENT -> if (docKind == DocumentPreviewKind.PDF) {
                                Icons.Outlined.PictureAsPdf
                            } else {
                                Icons.Outlined.Description
                            }
                            VaultItemType.GENERAL_FILE -> Icons.Filled.AttachFile
                            else -> Icons.Outlined.Description
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.metadata.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        VaultBadgePill(
                            text = typeBadge,
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }

                    val metaLine = buildString {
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = PersianFormatter.formatEpochToJalaliDateTime(item.updatedAtEpochMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isMultiSelectMode) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                            IconButton(
                                onClick = onOpen,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("item_open_button_${item.itemId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "مشاهده و ویرایش",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onShowDetails,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("item_details_button_${item.itemId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Info,
                                    contentDescription = "جزئیات فایل",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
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
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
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
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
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
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

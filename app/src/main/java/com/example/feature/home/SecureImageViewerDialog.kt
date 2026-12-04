package com.example.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.common.PersianFormatter
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.feature.common.SecureDialogWindowFlagEffect
import com.example.feature.common.VaultBadgePill
import com.example.ui.theme.VaultSoftGray
import com.example.ui.theme.VaultTextWhite
import com.example.ui.theme.VaultTheme
import kotlin.math.roundToInt

@Composable
fun SecureImageViewerDialog(
    state: OpenedImageViewerState,
    integrityReport: ItemIntegrityReport?,
    folders: List<VaultFolder>,
    isProcessing: Boolean,
    onDismiss: () -> Unit,
    onUpdateMetadata: (title: String, description: String, folderId: String?) -> Unit,
    onVerifyIntegrity: () -> Unit,
    onRequestExport: (VaultItemSummary) -> Unit,
    onRequestShare: (VaultItemSummary) -> Unit,
    onDeleteItem: (String) -> Unit
) {
    var scale by remember(state.summary.itemId) { mutableFloatStateOf(1f) }
    var offset by remember(state.summary.itemId) { mutableStateOf(Offset.Zero) }
    var showMetadataEditor by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val bmp = state.bitmap
    DisposableEffect(bmp) {
        onDispose {
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    val theaterBg = VaultTheme.extra.mediaTheaterBg
    val theaterSurface = VaultTheme.extra.mediaTheaterSurface

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        SecureDialogWindowFlagEffect()
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(theaterBg)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("dialog_secure_image_viewer"),
            color = theaterBg
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Sleek Theater Top Bar
                Surface(
                    color = theaterSurface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, VaultTextWhite.copy(alpha = 0.08f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("image_viewer_close_button")
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "بستن نمایشگر تصویر",
                                tint = VaultTextWhite
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = state.summary.metadata.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = VaultTextWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val w = state.summary.metadata.extraAttributes[VaultMediaMetadataKeys.MEDIA_WIDTH]
                            val h = state.summary.metadata.extraAttributes[VaultMediaMetadataKeys.MEDIA_HEIGHT]
                            val dimText = if (w != null && h != null) " • ${w}×${h}" else ""
                            Text(
                                text = PersianFormatter.toPersianDigits(
                                    "${PersianFormatter.formatByteSize(state.summary.metadata.contentSizeBytes)}$dimText"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = VaultSoftGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val zoomPercent = (scale * 100f).roundToInt()
                        if (scale > 1.02f) {
                            VaultBadgePill(
                                text = PersianFormatter.toPersianDigits("${zoomPercent}%"),
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                        }

                        IconButton(
                            onClick = {
                                scale = 1f
                                offset = Offset.Zero
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("image_viewer_reset_zoom_button")
                        ) {
                            Icon(
                                Icons.Filled.ZoomOutMap,
                                contentDescription = "بازنشانی بزرگ‌نمایی",
                                tint = if (scale > 1.02f) MaterialTheme.colorScheme.primary else VaultTextWhite
                            )
                        }
                    }
                }

                // Image Canvas with Pinch-Zoom & Pan
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(state.summary.itemId) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 5f)
                                scale = newScale
                                offset = if (newScale > 1.01f) {
                                    Offset(
                                        x = (offset.x + pan.x).coerceIn(-1200f, 1200f),
                                        y = (offset.y + pan.y).coerceIn(-1200f, 1200f)
                                    )
                                } else {
                                    Offset.Zero
                                }
                            }
                        }
                        .pointerInput(state.summary.itemId) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        state.isLoading -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = "در حال رمزگشایی ایمن در حافظه موقت...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VaultSoftGray
                                )
                            }
                        }
                        bmp != null && !bmp.isRecycled -> {
                            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = state.summary.metadata.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer(
                                        scaleX = scale,
                                        scaleY = scale,
                                        translationX = offset.x,
                                        translationY = offset.y
                                    )
                                    .testTag("fullscreen_decrypted_image")
                            )
                        }
                        else -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.BrokenImage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = "امکان رمزگشایی این تصویر وجود ندارد.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                // Bottom Details & Theater Action Console
                Surface(
                    color = theaterSurface.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    border = BorderStroke(1.dp, VaultTextWhite.copy(alpha = 0.08f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.summary.metadata.description.isNotBlank()) {
                            Text(
                                text = state.summary.metadata.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = VaultSoftGray,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        integrityReport?.let {
                            IntegrityStatusCard(report = it)
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = theaterBg.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, VaultTextWhite.copy(alpha = 0.07f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TheaterActionIcon(
                                    icon = Icons.Filled.Edit,
                                    contentDescription = "ویرایش مشخصات",
                                    tint = VaultTextWhite,
                                    enabled = !isProcessing,
                                    testTag = "image_viewer_edit_button",
                                    onClick = { showMetadataEditor = true }
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.VerifiedUser,
                                    contentDescription = "بررسی اصالت",
                                    tint = MaterialTheme.colorScheme.primary,
                                    enabled = !isProcessing,
                                    testTag = "image_viewer_verify_button",
                                    onClick = onVerifyIntegrity
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.Download,
                                    contentDescription = "خروجی امن",
                                    tint = VaultTextWhite,
                                    enabled = !isProcessing,
                                    testTag = "image_viewer_export_button",
                                    onClick = { onRequestExport(state.summary) }
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.Share,
                                    contentDescription = "اشتراک‌گذاری موقت",
                                    tint = VaultTextWhite,
                                    enabled = !isProcessing,
                                    testTag = "image_viewer_share_button",
                                    onClick = { onRequestShare(state.summary) }
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.Delete,
                                    contentDescription = "حذف تصویر",
                                    tint = MaterialTheme.colorScheme.error,
                                    enabled = !isProcessing,
                                    testTag = "image_viewer_delete_button",
                                    onClick = { showDeleteConfirm = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMetadataEditor) {
        MediaMetadataEditorDialog(
            summary = state.summary,
            folders = folders,
            isProcessing = isProcessing,
            onDismiss = { showMetadataEditor = false },
            onConfirm = { title, desc, folderId ->
                showMetadataEditor = false
                onUpdateMetadata(title, desc, folderId)
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("حذف تصویر از گاوصندوق", style = MaterialTheme.typography.titleLarge) },
            text = {
                SecureDialogWindowFlagEffect()
                Text(
                    "آیا از حذف دائمی «${state.summary.metadata.title}» اطمینان دارید؟",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteItem(state.summary.itemId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("حذف دائمی")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("انصراف")
                }
            }
        )
    }
}

@Composable
internal fun TheaterActionIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    testTag: String? = null,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .let { mod -> if (testTag != null) mod.testTag(testTag) else mod }
    ) {
        Surface(
            shape = CircleShape,
            color = tint.copy(alpha = 0.12f),
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (enabled) tint else tint.copy(alpha = 0.4f),
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

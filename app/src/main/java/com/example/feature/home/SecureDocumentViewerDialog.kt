package com.example.feature.home

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.common.PersianFormatter
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SecureDocumentViewerDialog(
    state: OpenedDocumentViewerState,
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
    var showMetadataEditor by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("dialog_secure_document_viewer"),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("document_viewer_close_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "بستن سند")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.summary.metadata.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${state.previewKind.badgeLabel} • ${PersianFormatter.formatByteSize(state.summary.metadata.contentSizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                // Body
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        state.isLoading -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = "در حال بازگشایی امن سند...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        state.previewKind == DocumentPreviewKind.PDF && state.pdfSession != null -> {
                            PdfPagesViewport(session = state.pdfSession)
                        }

                        state.previewKind == DocumentPreviewKind.TEXT && state.textPreview != null -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (state.textPreview.isTruncated) {
                                        Text(
                                            text = "پیش‌نمایش تا سقف ۱ مگابایت اول فایل نمایش داده شده است. برای دسترسی به کل فایل از «خروجی امن» استفاده کنید.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                    Text(
                                        text = state.textPreview.text,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                        modifier = Modifier.testTag("document_text_preview_body")
                                    )
                                }
                            }
                        }

                        state.previewKind == DocumentPreviewKind.CSV && state.textPreview != null -> {
                            CsvTableViewport(
                                rows = state.textPreview.csvRows,
                                isTruncated = state.textPreview.isTruncated
                            )
                        }

                        else -> {
                            OfficeOrGeneralDocumentInfoPanel(
                                summary = state.summary,
                                kind = state.previewKind,
                                onRequestExport = { onRequestExport(state.summary) },
                                onRequestShare = { onRequestShare(state.summary) }
                            )
                        }
                    }
                }

                // Bottom Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        integrityReport?.let {
                            IntegrityStatusCard(report = it)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            IconButton(
                                onClick = { showMetadataEditor = true },
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "ویرایش مشخصات")
                            }
                            IconButton(
                                onClick = onVerifyIntegrity,
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Filled.VerifiedUser,
                                    contentDescription = "بررسی اصالت",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { onRequestExport(state.summary) },
                                enabled = !isProcessing,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("document_viewer_export_button")
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = "خروجی امن")
                            }
                            IconButton(
                                onClick = { onRequestShare(state.summary) },
                                enabled = !isProcessing,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("document_viewer_share_button")
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = "اشتراک‌گذاری موقت")
                            }
                            IconButton(
                                onClick = { showDeleteConfirm = true },
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "حذف سند",
                                    tint = MaterialTheme.colorScheme.error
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
            title = { Text("حذف سند از گاوصندوق") },
            text = { Text("آیا از حذف دائمی «${state.summary.metadata.title}» اطمینان دارید؟") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteItem(state.summary.itemId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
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
private fun PdfPagesViewport(session: com.example.data.storage.VaultMediaImportExportManager.PdfPreviewSession) {
    var pageIndex by remember(session) { mutableIntStateOf(0) }
    var pageBitmap by remember(session) { mutableStateOf<Bitmap?>(null) }
    var scale by remember(session, pageIndex) { mutableFloatStateOf(1f) }
    var offset by remember(session, pageIndex) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(session, pageIndex) {
        val rendered = withContext(Dispatchers.IO) {
            session.renderPage(pageIndex)
        }
        val old = pageBitmap
        pageBitmap = rendered
        if (old != null && old !== rendered && !old.isRecycled) {
            old.recycle()
        }
    }

    DisposableEffect(session) {
        onDispose {
            val b = pageBitmap
            pageBitmap = null
            if (b != null && !b.isRecycled) b.recycle()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF141820), RoundedCornerShape(14.dp))
                .pointerInput(session, pageIndex) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 4f)
                        scale = next
                        offset = if (next > 1.01f) {
                            Offset(
                                x = (offset.x + pan.x).coerceIn(-900f, 900f),
                                y = (offset.y + pan.y).coerceIn(-900f, 900f)
                            )
                        } else {
                            Offset.Zero
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val bmp = pageBitmap
            if (bmp != null && !bmp.isRecycled) {
                val imgBmp = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    bitmap = imgBmp,
                    contentDescription = PersianFormatter.toPersianDigits("صفحه ${pageIndex + 1} PDF"),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                        .testTag("pdf_rendered_page")
                )
            } else {
                CircularProgressIndicator()
            }
        }

        if (session.pageCount > 0) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { if (pageIndex > 0) pageIndex-- },
                        enabled = pageIndex > 0,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pdf_prev_page_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "صفحه قبل")
                    }
                    Text(
                        text = PersianFormatter.toPersianDigits("صفحه ${pageIndex + 1} از ${session.pageCount}"),
                        style = MaterialTheme.typography.labelLarge
                    )
                    IconButton(
                        onClick = { if (pageIndex + 1 < session.pageCount) pageIndex++ },
                        enabled = pageIndex + 1 < session.pageCount,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pdf_next_page_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "صفحه بعد")
                    }
                }
            }
        }
    }
}

@Composable
private fun CsvTableViewport(rows: List<List<String>>, isTruncated: Boolean) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
                .testTag("document_csv_preview_table")
        ) {
            if (isTruncated || rows.size >= 150) {
                Text(
                    text = "بخش ابتدایی جدول CSV نمایش داده می‌شود. برای کل داده‌ها از خروجی امن استفاده کنید.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            rows.forEachIndexed { rowIdx, cols ->
                Row(
                    modifier = Modifier
                        .background(
                            if (rowIdx == 0) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                            else if (rowIdx % 2 == 0) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                            else Color.Transparent
                        )
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                ) {
                    cols.forEach { cell ->
                        Text(
                            text = cell,
                            style = if (rowIdx == 0) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .widthIn(min = 90.dp, max = 220.dp)
                                .padding(horizontal = 6.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
            }
        }
    }
}

@Composable
private fun OfficeOrGeneralDocumentInfoPanel(
    summary: VaultItemSummary,
    kind: DocumentPreviewKind,
    onRequestExport: () -> Unit,
    onRequestShare: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("document_office_info_panel")
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = "قالب ${kind.badgeLabel} رمزنگاری‌شده",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "برای حفظ کارکرد ۱۰۰٪ آفلاین و امنیت بدون کتابخانه خارجی، پیش‌نمایش داخلی مستقیم برای قالب ${kind.badgeLabel} وجود ندارد؛ اما فایل با رمزنگاری کامل نگهداری می‌شود و می‌توانید با «خروجی امن» یا «اشتراک‌گذاری موقت» از آن استفاده کنید.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                summary.metadata.originalFileName?.let {
                    Text("نام اصلی: $it", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "حجم: ${PersianFormatter.formatByteSize(summary.metadata.contentSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "تاریخ ثبت: ${PersianFormatter.formatEpochToJalaliDateTime(summary.createdAtEpochMs)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onRequestExport,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("خروجی امن")
                }
                OutlinedButton(
                    onClick = onRequestShare,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("اشتراک موقت")
                }
            }
        }
    }
}

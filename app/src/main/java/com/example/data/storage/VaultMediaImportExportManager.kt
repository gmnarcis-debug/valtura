package com.example.data.storage

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.core.common.ByteArrayUtils
import com.example.core.common.DispatchersProvider
import com.example.core.common.MonotonicClock
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.security.VaultSessionManager
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.VaultActiveShareInfo
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.domain.repository.VaultStorageRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Coordinates Storage Access Framework (SAF) streaming imports, controlled exports,
 * volatile in-memory image/text/CSV/PDF previews, and FileProvider ephemeral shares.
 *
 * Security invariants:
 * - Uses SAF `ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT` without broad storage permissions.
 * - Never leaves plaintext copies in permanent cache or MediaStore.
 * - PDF previews use POSIX unlink-while-open in `cacheDir/vault_pdf_ephemeral/` + immediate cleanup.
 * - Ephemeral shares live in `cacheDir/vault_share_ephemeral/<token>/`, bind a 60-second monotonic TTL,
 *   and revoke URI permissions + wipe files on expiry, panic lock, startup, or user wipe.
 */
class VaultMediaImportExportManager(
    private val appContext: Context,
    private val storageRepository: VaultStorageRepository,
    private val fileStore: VaultEncryptedFileStore,
    private val sessionManager: VaultSessionManager,
    private val dispatchers: DispatchersProvider,
    private val clock: MonotonicClock
) {
    data class InspectedDocument(
        val uri: Uri,
        val displayName: String,
        val mimeType: String,
        val extension: String,
        val reportedSizeBytes: Long
    )

    data class TextPreviewPayload(
        val text: String,
        val csvRows: List<List<String>>,
        val isTruncated: Boolean
    )

    class PdfPreviewSession internal constructor(
        private val pfd: ParcelFileDescriptor,
        private val renderer: PdfRenderer,
        private val onCleanup: () -> Unit
    ) : Closeable {
        val pageCount: Int = renderer.pageCount

        fun renderPage(pageIndex: Int, maxWidthPx: Int = 1440): Bitmap? {
            if (pageIndex < 0 || pageIndex >= pageCount) return null
            return renderer.openPage(pageIndex).use { page ->
                val srcW = page.width.coerceAtLeast(1)
                val srcH = page.height.coerceAtLeast(1)
                val scale = (maxWidthPx.toFloat() / srcW.toFloat()).coerceIn(0.25f, 3.0f)
                val targetW = (srcW * scale).roundToInt().coerceAtLeast(1)
                val targetH = (srcH * scale).roundToInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }

        override fun close() {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
            runCatching { onCleanup() }
        }
    }

    data class PreparedShare(
        val shareUri: Uri,
        val shareIntent: Intent,
        val info: VaultActiveShareInfo
    )

    private val _activeShare = MutableStateFlow<VaultActiveShareInfo?>(null)
    val activeShare: StateFlow<VaultActiveShareInfo?> = _activeShare.asStateFlow()

    fun inspectUri(uri: Uri): InspectedDocument {
        val resolver = appContext.contentResolver
        var displayName = ""
        var reportedSize = -1L

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx).orEmpty()
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        reportedSize = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        if (reportedSize < 0L && uri.scheme == "file") {
            reportedSize = uri.path?.let { path ->
                runCatching { File(path).length() }.getOrDefault(-1L)
            } ?: -1L
        }

        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                .orEmpty()
                .ifBlank { "vault_item_${System.currentTimeMillis()}" }
        }

        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        val rawMime = resolver.getType(uri)?.trim()?.lowercase(Locale.US).orEmpty()
        val resolvedMime = when {
            rawMime.isNotEmpty() && rawMime != "application/octet-stream" -> rawMime
            else -> mimeFromExtension(ext)
        }

        return InspectedDocument(
            uri = uri,
            displayName = displayName,
            mimeType = resolvedMime,
            extension = ext,
            reportedSizeBytes = reportedSize
        )
    }

    suspend fun importUri(
        uri: Uri,
        targetType: VaultItemType,
        folderId: String?,
        onStageUpdate: (String) -> Unit = {}
    ): SecurityResult<VaultItemSummary> = withContext(dispatchers.io) {
        if (!sessionManager.isUnlocked()) {
            return@withContext SecurityResult.Error(SecurityError.VaultLocked)
        }
        val inspected = inspectUri(uri)
        if (!isSupportedForTargetType(inspected, targetType)) {
            return@withContext SecurityResult.Error(SecurityError.UnsupportedFileFormat)
        }

        var thumbnailBytes: ByteArray? = null
        try {
            currentCoroutineContext().ensureActive()
            onStageUpdate("در حال بررسی و ساخت پیش‌نمایش رمزنگاری‌شده...")

            val attrs = LinkedHashMap<String, String>()
            if (inspected.extension.isNotEmpty()) {
                attrs[VaultMediaMetadataKeys.FILE_EXTENSION] = inspected.extension
            }

            when (targetType) {
                VaultItemType.IMAGE -> {
                    val imgInfo = extractImageThumbnailAndDims(uri)
                        ?: return@withContext SecurityResult.Error(SecurityError.UnsupportedFileFormat)
                    thumbnailBytes = imgInfo.thumbnailBytes
                    attrs[VaultMediaMetadataKeys.MEDIA_WIDTH] = imgInfo.width.toString()
                    attrs[VaultMediaMetadataKeys.MEDIA_HEIGHT] = imgInfo.height.toString()
                }
                VaultItemType.VIDEO -> {
                    val vidInfo = extractVideoThumbnailAndMetadata(uri)
                    if (vidInfo != null) {
                        thumbnailBytes = vidInfo.thumbnailBytes
                        if (vidInfo.durationMs > 0L) {
                            attrs[VaultMediaMetadataKeys.DURATION_MS] = vidInfo.durationMs.toString()
                        }
                        if (vidInfo.width > 0) {
                            attrs[VaultMediaMetadataKeys.MEDIA_WIDTH] = vidInfo.width.toString()
                        }
                        if (vidInfo.height > 0) {
                            attrs[VaultMediaMetadataKeys.MEDIA_HEIGHT] = vidInfo.height.toString()
                        }
                    }
                }
                VaultItemType.AUDIO -> {
                    val audioInfo = extractAudioMetadataAndCover(uri)
                    if (audioInfo != null) {
                        thumbnailBytes = audioInfo.thumbnailBytes
                        if (audioInfo.durationMs > 0L) {
                            attrs[VaultMediaMetadataKeys.DURATION_MS] = audioInfo.durationMs.toString()
                        }
                        if (!audioInfo.artist.isNullOrBlank()) {
                            attrs[VaultMediaMetadataKeys.AUDIO_ARTIST] = audioInfo.artist
                        }
                    }
                }
                VaultItemType.DOCUMENT -> {
                    if (classifyDocumentKind(inspected.mimeType, inspected.extension) == DocumentPreviewKind.PDF) {
                        val pdfInfo = extractPdfThumbnailAndPages(uri)
                        if (pdfInfo != null) {
                            thumbnailBytes = pdfInfo.thumbnailBytes
                            if (pdfInfo.pageCount > 0) {
                                attrs[VaultMediaMetadataKeys.PAGE_COUNT] = pdfInfo.pageCount.toString()
                            }
                        }
                    }
                }
                else -> Unit
            }

            if (thumbnailBytes != null && thumbnailBytes.isNotEmpty()) {
                attrs[VaultMediaMetadataKeys.HAS_THUMBNAIL] = "true"
            }

            currentCoroutineContext().ensureActive()
            onStageUpdate("در حال رمزنگاری جریانی با AES-256-GCM...")

            val cleanTitle = inspected.displayName
                .substringBeforeLast('.', inspected.displayName)
                .trim()
                .ifEmpty { inspected.displayName }

            val created = storageRepository.createMediaFileItem(
                title = cleanTitle,
                description = "",
                originalFileName = inspected.displayName,
                mimeType = inspected.mimeType,
                folderId = folderId,
                itemType = targetType,
                extraAttributes = attrs,
                thumbnailBytes = thumbnailBytes,
                inputStreamProvider = {
                    appContext.contentResolver.openInputStream(uri)
                        ?: throw IOException("CANNOT_OPEN_SAF_STREAM")
                }
            )
            if (created is SecurityResult.Success && created.value.metadata.contentSizeBytes == 0L) {
                storageRepository.deleteItem(created.value.itemId)
                SecurityResult.Error(SecurityError.UnsupportedFileFormat)
            } else {
                created
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            SecurityResult.Error(SecurityError.StorageError("SAF_PERMISSION_DENIED"))
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
        } finally {
            ByteArrayUtils.wipe(thumbnailBytes)
        }
    }

    suspend fun decodeEncryptedImageForDisplay(
        itemId: String,
        maxDimensionPx: Int = MAX_FULLSCREEN_IMAGE_DIM_PX
    ): SecurityResult<Bitmap> = withContext(dispatchers.io) {
        if (!sessionManager.isUnlocked()) {
            return@withContext SecurityResult.Error(SecurityError.VaultLocked)
        }
        val detail = when (val r = storageRepository.getItem(itemId)) {
            is SecurityResult.Success -> r.value
            is SecurityResult.Error -> return@withContext r
        }
        val totalBytes = detail.fileManifest?.totalPlaintextBytes ?: detail.summary.metadata.contentSizeBytes
        if (totalBytes > MAX_IMAGE_DECODE_RAM_BYTES) {
            return@withContext SecurityResult.Error(
                SecurityError.ValidationFailed("IMAGE_TOO_LARGE_FOR_PREVIEW")
            )
        }

        val buffer = ByteArrayOutputStream(totalBytes.toInt().coerceIn(4096, 4 * 1024 * 1024))
        val limitedSink = object : OutputStream() {
            private var written = 0L
            override fun write(b: Int) {
                if (written + 1L > MAX_IMAGE_DECODE_RAM_BYTES) {
                    throw IOException("IMAGE_EXCEEDS_DISPLAY_RAM_LIMIT")
                }
                buffer.write(b)
                written++
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                if (written + len > MAX_IMAGE_DECODE_RAM_BYTES) {
                    throw IOException("IMAGE_EXCEEDS_DISPLAY_RAM_LIMIT")
                }
                buffer.write(b, off, len)
                written += len
            }
        }

        val rawBytes = try {
            when (val dec = storageRepository.decryptFileItemToStream(itemId, limitedSink)) {
                is SecurityResult.Success -> buffer.toByteArray()
                is SecurityResult.Error -> return@withContext dec
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext SecurityResult.Error(SecurityError.IntegrityCheckFailed)
        }

        try {
            currentCoroutineContext().ensureActive()
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                return@withContext SecurityResult.Error(SecurityError.UnsupportedFileFormat)
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDimensionPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return@withContext SecurityResult.Error(SecurityError.UnsupportedFileFormat)
            SecurityResult.Success(bitmap)
        } finally {
            ByteArrayUtils.wipe(rawBytes)
        }
    }

    suspend fun loadTextOrCsvPreview(
        itemId: String,
        isCsv: Boolean
    ): SecurityResult<TextPreviewPayload> = withContext(dispatchers.io) {
        if (!sessionManager.isUnlocked()) {
            return@withContext SecurityResult.Error(SecurityError.VaultLocked)
        }
        val baos = ByteArrayOutputStream()
        var truncated = false
        val limitedSink = object : OutputStream() {
            override fun write(b: Int) {
                if (baos.size() < MAX_TEXT_PREVIEW_BYTES) {
                    baos.write(b)
                } else {
                    truncated = true
                }
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                val remaining = MAX_TEXT_PREVIEW_BYTES - baos.size()
                if (remaining > 0) {
                    val toWrite = len.coerceAtMost(remaining)
                    baos.write(b, off, toWrite)
                    if (toWrite < len) truncated = true
                } else {
                    truncated = true
                }
            }
        }

        val decryptRes = storageRepository.decryptFileItemToStream(itemId, limitedSink)
        if (decryptRes is SecurityResult.Error) {
            return@withContext decryptRes
        }

        val raw = baos.toByteArray()
        return@withContext try {
            val text = String(raw, StandardCharsets.UTF_8)
            val rows = if (isCsv) parseCsvRows(text, maxRows = 150) else emptyList()
            SecurityResult.Success(
                TextPreviewPayload(
                    text = text,
                    csvRows = rows,
                    isTruncated = truncated
                )
            )
        } finally {
            ByteArrayUtils.wipe(raw)
        }
    }

    suspend fun openEphemeralPdfPreview(itemId: String): SecurityResult<PdfPreviewSession> =
        withContext(dispatchers.io) {
            if (!sessionManager.isUnlocked()) {
                return@withContext SecurityResult.Error(SecurityError.VaultLocked)
            }
            val pdfDir = fileStore.ephemeralPdfDirectory()
            val tempFile = File(pdfDir, "pdf_${UUID.randomUUID()}.tmp")

            val decryptRes = try {
                FileOutputStream(tempFile).use { fos ->
                    storageRepository.decryptFileItemToStream(itemId, fos)
                }
            } catch (e: CancellationException) {
                tempFile.delete()
                throw e
            } catch (e: Exception) {
                tempFile.delete()
                return@withContext SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
            }

            if (decryptRes is SecurityResult.Error) {
                tempFile.delete()
                return@withContext decryptRes
            }

            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                currentCoroutineContext().ensureActive()
                pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                // POSIX unlink while descriptor remains open so zero directory entry persists on disk
                tempFile.delete()
                renderer = PdfRenderer(pfd)
                SecurityResult.Success(
                    PdfPreviewSession(
                        pfd = pfd,
                        renderer = renderer,
                        onCleanup = { fileStore.cleanupEphemeralPdfCache() }
                    )
                )
            } catch (e: CancellationException) {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
                tempFile.delete()
                throw e
            } catch (_: LinkageError) {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
                tempFile.delete()
                SecurityResult.Error(SecurityError.UnsupportedFileFormat)
            } catch (_: Exception) {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
                tempFile.delete()
                SecurityResult.Error(SecurityError.UnsupportedFileFormat)
            }
        }

    suspend fun exportItemToSafUri(
        itemId: String,
        destinationUri: Uri
    ): SecurityResult<Long> = withContext(dispatchers.io) {
        if (!sessionManager.isUnlocked()) {
            return@withContext SecurityResult.Error(SecurityError.VaultLocked)
        }
        val resolver = appContext.contentResolver
        try {
            val outStream = resolver.openOutputStream(destinationUri, "wt")
                ?: return@withContext SecurityResult.Error(SecurityError.StorageError("EXPORT_STREAM_NULL"))
            val result = outStream.use { os ->
                storageRepository.decryptFileItemToStream(itemId, os).also { res ->
                    if (res is SecurityResult.Success) {
                        os.flush()
                    }
                }
            }
            if (result is SecurityResult.Error) {
                deletePartialExportTarget(destinationUri)
            }
            result
        } catch (e: CancellationException) {
            deletePartialExportTarget(destinationUri)
            throw e
        } catch (e: Exception) {
            deletePartialExportTarget(destinationUri)
            SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
        }
    }

    private fun deletePartialExportTarget(destinationUri: Uri) {
        val deletedDoc = runCatching {
            DocumentsContract.deleteDocument(appContext.contentResolver, destinationUri)
        }.getOrDefault(false)
        if (!deletedDoc && destinationUri.scheme == "file") {
            destinationUri.path?.let { path ->
                runCatching { File(path).delete() }
            }
        }
    }

    suspend fun prepareEphemeralShare(item: VaultItemSummary): SecurityResult<PreparedShare> =
        withContext(dispatchers.io) {
            if (!sessionManager.isUnlocked()) {
                return@withContext SecurityResult.Error(SecurityError.VaultLocked)
            }
            revokeAndCleanupShare()

            val tokenDir = File(fileStore.ephemeralShareDirectory(), UUID.randomUUID().toString())
            tokenDir.mkdirs()
            val safeName = sanitizeFileName(
                item.metadata.originalFileName ?: "${item.metadata.title}.${defaultExtForItem(item)}"
            )
            val shareFile = File(tokenDir, safeName)

            val decryptRes = try {
                FileOutputStream(shareFile).use { fos ->
                    storageRepository.decryptFileItemToStream(item.itemId, fos).also { res ->
                        if (res is SecurityResult.Success) {
                            fos.flush()
                        }
                    }
                }
            } catch (e: CancellationException) {
                tokenDir.deleteRecursively()
                throw e
            } catch (e: Exception) {
                tokenDir.deleteRecursively()
                return@withContext SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
            }

            if (decryptRes is SecurityResult.Error) {
                tokenDir.deleteRecursively()
                return@withContext decryptRes
            }

            val authority = "${appContext.packageName}.fileprovider"
            val shareUri = try {
                FileProvider.getUriForFile(appContext, authority, shareFile)
            } catch (e: Exception) {
                tokenDir.deleteRecursively()
                return@withContext SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
            }

            val mime = item.metadata.mimeType ?: "*/*"
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "اشتراک‌گذاری موقت از والتورا")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val expiresAt = clock.elapsedRealtimeMs() + SHARE_TTL_MS
            val info = VaultActiveShareInfo(
                itemId = item.itemId,
                itemTitle = item.metadata.title,
                shareUriString = shareUri.toString(),
                expiresAtElapsedMs = expiresAt
            )
            _activeShare.value = info
            SecurityResult.Success(PreparedShare(shareUri = shareUri, shareIntent = chooser, info = info))
        }

    fun cleanupShareIfExpired(): Boolean {
        val current = _activeShare.value ?: return false
        return if (clock.elapsedRealtimeMs() >= current.expiresAtElapsedMs) {
            revokeAndCleanupShare()
            true
        } else {
            false
        }
    }

    fun revokeAndCleanupShare() {
        val current = _activeShare.value
        _activeShare.value = null
        if (current != null) {
            runCatching {
                appContext.revokeUriPermission(
                    Uri.parse(current.shareUriString),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        fileStore.cleanupEphemeralShareCache()
    }

    fun totalEncryptedBlobBytes(): Long = fileStore.calculateEncryptedStorageBytes()

    fun cleanupAllTransientCaches(includeShare: Boolean = true) {
        if (includeShare) {
            revokeAndCleanupShare()
        } else {
            fileStore.cleanupEphemeralPdfCache()
        }
        fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = includeShare)
    }

    private data class ExtractedMediaThumb(
        val thumbnailBytes: ByteArray?,
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0L,
        val pageCount: Int = 0,
        val artist: String? = null
    )

    private fun hasValidImageMagicHeader(header: ByteArray, len: Int): Boolean {
        if (len >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
            return true // JPEG
        }
        if (len >= 8 &&
            header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() && header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() && header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() && header[7] == 0x0A.toByte()
        ) {
            return true // PNG
        }
        if (len >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            return true // WebP
        }
        return false
    }

    private fun extractImageThumbnailAndDims(uri: Uri): ExtractedMediaThumb? {
        return runCatching {
            val header = ByteArray(12)
            val headerLen = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                var readTotal = 0
                while (readTotal < header.size) {
                    val n = stream.read(header, readTotal, header.size - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                readTotal
            } ?: 0
            if (!hasValidImageMagicHeader(header, headerLen)) return null

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val w = boundsOpts.outWidth
            val h = boundsOpts.outHeight
            if (w <= 0 || h <= 0) return null

            val sampleOpts = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(w, h, THUMBNAIL_MAX_DIM_PX)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, sampleOpts)
            } ?: return ExtractedMediaThumb(thumbnailBytes = null, width = w, height = h)

            val thumbBytes = compressBitmapThumbnail(bitmap)
            bitmap.recycle()
            ExtractedMediaThumb(thumbnailBytes = thumbBytes, width = w, height = h)
        }.getOrNull()
    }

    private fun extractVideoThumbnailAndMetadata(uri: Uri): ExtractedMediaThumb? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    THUMBNAIL_MAX_DIM_PX,
                    THUMBNAIL_MAX_DIM_PX
                )
            } else {
                retriever.frameAtTime
            }
            val thumbBytes = frame?.let { bmp ->
                compressBitmapThumbnail(bmp).also { bmp.recycle() }
            }
            ExtractedMediaThumb(
                thumbnailBytes = thumbBytes,
                width = width,
                height = height,
                durationMs = durationMs
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractAudioMetadataAndCover(uri: Uri): ExtractedMediaThumb? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val coverArt = retriever.embeddedPicture
            val thumbBytes = coverArt?.let { raw ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    val sample = BitmapFactory.Options().apply {
                        inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, THUMBNAIL_MAX_DIM_PX)
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeByteArray(raw, 0, raw.size, sample)?.let { bmp ->
                        compressBitmapThumbnail(bmp).also { bmp.recycle() }
                    }
                } else null
            }
            ExtractedMediaThumb(
                thumbnailBytes = thumbBytes,
                durationMs = durationMs,
                artist = artist
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractPdfThumbnailAndPages(uri: Uri): ExtractedMediaThumb? {
        return runCatching {
            val pfd = appContext.contentResolver.openFileDescriptor(uri, "r") ?: return null
            pfd.use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) return ExtractedMediaThumb(null, pageCount = 0)
                    val thumb = renderer.openPage(0).use { page ->
                        val srcW = page.width.coerceAtLeast(1)
                        val srcH = page.height.coerceAtLeast(1)
                        val scale = THUMBNAIL_MAX_DIM_PX.toFloat() / max(srcW, srcH).toFloat()
                        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        compressBitmapThumbnail(bmp).also { bmp.recycle() }
                    }
                    ExtractedMediaThumb(thumbnailBytes = thumb, pageCount = count)
                }
            }
        }.getOrNull()
    }

    private fun compressBitmapThumbnail(bitmap: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(format, 75, baos)
        return baos.toByteArray()
    }

    private fun computeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        var halfW = width / 2
        var halfH = height / 2
        while (max(halfW / inSampleSize, halfH / inSampleSize) >= maxDim) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun isSupportedForTargetType(doc: InspectedDocument, targetType: VaultItemType): Boolean {
        if (doc.reportedSizeBytes == 0L) return false
        return when (targetType) {
            VaultItemType.IMAGE ->
                doc.mimeType.startsWith("image/") ||
                    doc.extension in setOf("jpg", "jpeg", "png", "webp")
            VaultItemType.VIDEO ->
                doc.mimeType.startsWith("video/") ||
                    doc.extension in setOf("mp4", "m4v", "mkv", "webm", "3gp", "mov", "avi")
            VaultItemType.AUDIO ->
                doc.mimeType.startsWith("audio/") ||
                    doc.extension in SUPPORTED_AUDIO_EXTENSIONS
            VaultItemType.DOCUMENT ->
                doc.extension in SUPPORTED_DOC_EXTENSIONS ||
                    doc.mimeType in SUPPORTED_DOC_MIMES ||
                    doc.mimeType.startsWith("text/") ||
                    doc.mimeType == "application/pdf"
            VaultItemType.GENERAL_FILE -> true
            else -> true
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val stripped = raw.replace(Regex("[^A-Za-z0-9._\\-\\u0600-\\u06FF ]"), "_").trim()
        return stripped.take(96).ifEmpty { "vaultora_file" }
    }

    private fun defaultExtForItem(item: VaultItemSummary): String {
        val attrExt = item.metadata.extraAttributes[VaultMediaMetadataKeys.FILE_EXTENSION]
        if (!attrExt.isNullOrBlank()) return attrExt
        return when (item.itemType) {
            VaultItemType.IMAGE -> "jpg"
            VaultItemType.VIDEO -> "mp4"
            VaultItemType.AUDIO -> "mp3"
            VaultItemType.DOCUMENT -> "pdf"
            else -> "bin"
        }
    }

    companion object {
        const val THUMBNAIL_MAX_DIM_PX = 320
        const val MAX_FULLSCREEN_IMAGE_DIM_PX = 2048
        const val MAX_IMAGE_DECODE_RAM_BYTES = 24L * 1024L * 1024L
        const val MAX_TEXT_PREVIEW_BYTES = 1024 * 1024
        const val SHARE_TTL_MS = 60_000L

        private val SUPPORTED_AUDIO_EXTENSIONS = setOf(
            "mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "amr", "wma", "mid"
        )
        private val SUPPORTED_DOC_EXTENSIONS = setOf(
            "pdf", "txt", "csv", "docx", "xlsx", "pptx", "doc", "xls", "ppt", "md", "json"
        )
        private val SUPPORTED_DOC_MIMES = setOf(
            "application/pdf",
            "text/plain",
            "text/csv",
            "text/comma-separated-values",
            "application/csv",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/msword",
            "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint"
        )

        fun classifyDocumentKind(mimeType: String?, extension: String?): DocumentPreviewKind {
            val mime = mimeType?.lowercase(Locale.US).orEmpty()
            val ext = extension?.lowercase(Locale.US).orEmpty()
            return when {
                mime == "application/pdf" || ext == "pdf" -> DocumentPreviewKind.PDF
                mime == "text/csv" || mime == "text/comma-separated-values" ||
                    mime == "application/csv" || ext == "csv" -> DocumentPreviewKind.CSV
                mime.startsWith("text/") || ext in setOf("txt", "md", "json", "log") -> DocumentPreviewKind.TEXT
                ext == "docx" || ext == "doc" || mime.contains("wordprocessingml") ||
                    mime == "application/msword" -> DocumentPreviewKind.DOCX
                ext == "xlsx" || ext == "xls" || mime.contains("spreadsheetml") ||
                    mime == "application/vnd.ms-excel" -> DocumentPreviewKind.XLSX
                ext == "pptx" || ext == "ppt" || mime.contains("presentationml") ||
                    mime == "application/vnd.ms-powerpoint" -> DocumentPreviewKind.PPTX
                else -> DocumentPreviewKind.OTHER
            }
        }

        fun mimeFromExtension(ext: String): String = when (ext.lowercase(Locale.US)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "opus" -> "audio/opus"
            "pdf" -> "application/pdf"
            "txt", "md", "log" -> "text/plain"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "zip" -> "application/zip"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "application/octet-stream"
        }

        fun parseCsvRows(text: String, maxRows: Int = 150): List<List<String>> {
            val rows = ArrayList<List<String>>()
            val lines = text.lineSequence().take(maxRows)
            for (line in lines) {
                if (line.isBlank()) continue
                val cells = ArrayList<String>()
                val current = StringBuilder()
                var inQuotes = false
                var i = 0
                while (i < line.length) {
                    val ch = line[i]
                    when {
                        ch == '"' -> {
                            if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                                current.append('"')
                                i++
                            } else {
                                inQuotes = !inQuotes
                            }
                        }
                        ch == ',' && !inQuotes -> {
                            cells.add(current.toString().trim())
                            current.setLength(0)
                        }
                        else -> current.append(ch)
                    }
                    i++
                }
                cells.add(current.toString().trim())
                rows.add(cells)
            }
            return rows
        }
    }
}

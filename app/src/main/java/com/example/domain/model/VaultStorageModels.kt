package com.example.domain.model

import com.example.core.common.ByteArrayUtils

/**
 * Supported Vaultora item categories for Phase 03-A generic storage core
 * and upcoming Phase 03-B+ modules.
 */
enum class VaultItemType(val code: Int, val labelFa: String) {
    TEXT_ENTRY(1, "متن امن"),
    IMAGE(2, "تصویر"),
    VIDEO(3, "ویدئو"),
    DOCUMENT(4, "سند"),
    GENERAL_FILE(5, "فایل عمومی"),
    NOTE(6, "یادداشت"),
    LINK(7, "لینک"),
    PERSONAL_INFO(8, "اطلاعات شخصی"),
    SECRET(9, "اطلاعات محرمانه"),
    PASSWORD_ACCOUNT(10, "رمز عبور"),
    AUDIO(11, "صوت");

    companion object {
        fun fromCode(code: Int): VaultItemType =
            entries.firstOrNull { it.code == code } ?: GENERAL_FILE
    }
}

enum class StorageMode(val code: Int) {
    LEGACY_SKELETON(0),
    INLINE_ENCRYPTED(1),
    FILE_BACKED_STREAM(2);

    companion object {
        fun fromCode(code: Int): StorageMode =
            entries.firstOrNull { it.code == code } ?: LEGACY_SKELETON
    }
}

data class VaultItemMetadata(
    val title: String,
    val description: String = "",
    val originalFileName: String? = null,
    val mimeType: String? = null,
    val contentSizeBytes: Long = 0L,
    val sensitiveCreatedAtMs: Long,
    val sensitiveUpdatedAtMs: Long,
    val extraAttributes: Map<String, String> = emptyMap()
)

data class VaultItemSummary(
    val itemId: String,
    val vaultId: String,
    val folderId: String?,
    val itemType: VaultItemType,
    val storageMode: StorageMode,
    val formatVersion: Int,
    val cryptoVersion: Int,
    val metadata: VaultItemMetadata,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

data class FileManifestSummary(
    val chunkSize: Int,
    val totalChunks: Long,
    val totalPlaintextBytes: Long
)

data class VaultItemDetail(
    val summary: VaultItemSummary,
    val inlineTextContent: String? = null,
    val inlineBinaryContent: ByteArray? = null,
    val fileManifest: FileManifestSummary? = null
) {
    fun wipeSensitiveContent() {
        ByteArrayUtils.wipe(inlineBinaryContent)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultItemDetail) return false
        return summary == other.summary &&
            inlineTextContent == other.inlineTextContent &&
            inlineBinaryContent.contentEquals(other.inlineBinaryContent) &&
            fileManifest == other.fileManifest
    }

    override fun hashCode(): Int {
        var result = summary.hashCode()
        result = 31 * result + (inlineTextContent?.hashCode() ?: 0)
        result = 31 * result + (inlineBinaryContent?.contentHashCode() ?: 0)
        result = 31 * result + (fileManifest?.hashCode() ?: 0)
        return result
    }
}

data class VaultFolder(
    val folderId: String,
    val vaultId: String,
    val parentFolderId: String?,
    val name: String,
    val description: String,
    val formatVersion: Int,
    val cryptoVersion: Int,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

data class ItemIntegrityReport(
    val itemId: String,
    val storageMode: StorageMode,
    val metadataAuthenticated: Boolean,
    val contentOrManifestAuthenticated: Boolean,
    val streamAuthenticated: Boolean,
    val isFullyValid: Boolean
)

enum class VaultMediaCategory(val labelFa: String) {
    ALL_AND_TEXT("همه و متنی"),
    IMAGES("گالری تصاویر"),
    VIDEOS("ویدئوها"),
    AUDIO("صوت"),
    DOCUMENTS("اسناد"),
    OTHERS("سایر فایل‌ها")
}

enum class VaultSortOrder(val labelFa: String) {
    UPDATED_DESC("جدیدترین"),
    UPDATED_ASC("قدیمی‌ترین"),
    TITLE_ASC("الفبایی"),
    SIZE_DESC("بزرگ‌ترین حجم")
}

enum class DocumentPreviewKind(val badgeLabel: String) {
    PDF("PDF"),
    TEXT("TXT"),
    CSV("CSV"),
    DOCX("DOCX"),
    XLSX("XLSX"),
    PPTX("PPTX"),
    OTHER("سند")
}

object VaultMediaMetadataKeys {
    const val MEDIA_WIDTH = "media_width"
    const val MEDIA_HEIGHT = "media_height"
    const val DURATION_MS = "duration_ms"
    const val PAGE_COUNT = "page_count"
    const val FILE_EXTENSION = "file_extension"
    const val HAS_THUMBNAIL = "has_thumbnail"
    const val AUDIO_ARTIST = "audio_artist"
}

data class VaultImportProgress(
    val currentIndex: Int,
    val totalCount: Int,
    val currentTitle: String,
    val stageLabel: String
)

data class VaultActiveShareInfo(
    val itemId: String,
    val itemTitle: String,
    val shareUriString: String,
    val expiresAtElapsedMs: Long
)

interface VaultMediaReadLease : java.io.Closeable {
    val itemId: String
    val mimeType: String
    val originalFileName: String?
    val totalPlaintextBytes: Long
    fun isActive(): Boolean
    fun openChunkReader(): com.example.core.crypto.VaultChunkedMediaReader
    fun invalidate()
}


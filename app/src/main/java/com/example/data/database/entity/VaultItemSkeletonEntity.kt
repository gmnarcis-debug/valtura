package com.example.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Encrypted vault item record (evolved cleanly from Phase 01 skeleton to Phase 03-A full storage core).
 *
 * ZERO plaintext sensitive metadata or content is allowed in SQLite columns.
 * Titles, filenames, MIME types, sizes, descriptions, notes, links, secrets,
 * and file manifests MUST be serialized and encrypted with AES-256-GCM.
 */
@Entity(
    tableName = "vault_items",
    indices = [
        Index(value = ["vault_id"]),
        Index(value = ["item_type"]),
        Index(value = ["folder_id"]),
        Index(value = ["is_deleted"])
    ]
)
data class VaultItemSkeletonEntity(
    @PrimaryKey
    @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "vault_id") val vaultId: String,
    @ColumnInfo(name = "item_type") val itemType: Int,
    @ColumnInfo(name = "format_version") val formatVersion: Int,
    @ColumnInfo(name = "encrypted_metadata_blob", typeAffinity = ColumnInfo.BLOB)
    val encryptedMetadataBlob: ByteArray,
    @ColumnInfo(name = "created_at_ms") val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at_ms") val updatedAtEpochMs: Long,
    @ColumnInfo(name = "folder_id") val folderId: String? = null,
    @ColumnInfo(name = "storage_mode", defaultValue = "0")
    val storageMode: Int = STORAGE_MODE_LEGACY_SKELETON,
    @ColumnInfo(name = "crypto_version", defaultValue = "1")
    val cryptoVersion: Int = CURRENT_CRYPTO_VERSION,
    @ColumnInfo(name = "encrypted_content_blob", typeAffinity = ColumnInfo.BLOB)
    val encryptedContentBlob: ByteArray? = null,
    @ColumnInfo(name = "encrypted_manifest_blob", typeAffinity = ColumnInfo.BLOB)
    val encryptedManifestBlob: ByteArray? = null,
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Boolean = false,
    @ColumnInfo(name = "deleted_at_ms") val deletedAtEpochMs: Long? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultItemSkeletonEntity) return false
        return itemId == other.itemId &&
            vaultId == other.vaultId &&
            itemType == other.itemType &&
            formatVersion == other.formatVersion &&
            encryptedMetadataBlob.contentEquals(other.encryptedMetadataBlob) &&
            createdAtEpochMs == other.createdAtEpochMs &&
            updatedAtEpochMs == other.updatedAtEpochMs &&
            folderId == other.folderId &&
            storageMode == other.storageMode &&
            cryptoVersion == other.cryptoVersion &&
            encryptedContentBlob.contentEquals(other.encryptedContentBlob) &&
            encryptedManifestBlob.contentEquals(other.encryptedManifestBlob) &&
            isDeleted == other.isDeleted &&
            deletedAtEpochMs == other.deletedAtEpochMs
    }

    override fun hashCode(): Int {
        var result = itemId.hashCode()
        result = 31 * result + vaultId.hashCode()
        result = 31 * result + itemType
        result = 31 * result + encryptedMetadataBlob.contentHashCode()
        result = 31 * result + (folderId?.hashCode() ?: 0)
        result = 31 * result + storageMode
        return result
    }

    companion object {
        const val STORAGE_MODE_LEGACY_SKELETON = 0
        const val STORAGE_MODE_INLINE_ENCRYPTED = 1
        const val STORAGE_MODE_FILE_BACKED_STREAM = 2

        const val CURRENT_FORMAT_VERSION = 2
        const val CURRENT_CRYPTO_VERSION = 1
    }
}

package com.example.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Stores encrypted Vaultora folder records.
 *
 * ZERO plaintext folder names or descriptions are stored in SQLite columns.
 * Sensitive folder fields live exclusively inside [encryptedMetadataBlob].
 */
@Entity(
    tableName = "vault_folders",
    indices = [
        Index(value = ["vault_id"]),
        Index(value = ["parent_folder_id"]),
        Index(value = ["is_deleted"])
    ]
)
data class VaultFolderEntity(
    @PrimaryKey
    @ColumnInfo(name = "folder_id") val folderId: String,
    @ColumnInfo(name = "vault_id") val vaultId: String,
    @ColumnInfo(name = "parent_folder_id") val parentFolderId: String? = null,
    @ColumnInfo(name = "format_version", defaultValue = "1") val formatVersion: Int = CURRENT_FORMAT_VERSION,
    @ColumnInfo(name = "crypto_version", defaultValue = "1") val cryptoVersion: Int = CURRENT_CRYPTO_VERSION,
    @ColumnInfo(name = "encrypted_metadata_blob", typeAffinity = ColumnInfo.BLOB)
    val encryptedMetadataBlob: ByteArray,
    @ColumnInfo(name = "created_at_ms") val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at_ms") val updatedAtEpochMs: Long,
    @ColumnInfo(name = "is_deleted", defaultValue = "0") val isDeleted: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultFolderEntity) return false
        return folderId == other.folderId &&
            vaultId == other.vaultId &&
            parentFolderId == other.parentFolderId &&
            formatVersion == other.formatVersion &&
            cryptoVersion == other.cryptoVersion &&
            encryptedMetadataBlob.contentEquals(other.encryptedMetadataBlob) &&
            createdAtEpochMs == other.createdAtEpochMs &&
            updatedAtEpochMs == other.updatedAtEpochMs &&
            isDeleted == other.isDeleted
    }

    override fun hashCode(): Int {
        var result = folderId.hashCode()
        result = 31 * result + vaultId.hashCode()
        result = 31 * result + (parentFolderId?.hashCode() ?: 0)
        result = 31 * result + encryptedMetadataBlob.contentHashCode()
        return result
    }

    companion object {
        const val CURRENT_FORMAT_VERSION = 1
        const val CURRENT_CRYPTO_VERSION = 1
    }
}

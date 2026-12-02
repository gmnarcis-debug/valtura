package com.example.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.database.entity.VaultFolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultFolderDao {
    @Query(
        "SELECT * FROM vault_folders WHERE vault_id = :vaultId AND is_deleted = 0 ORDER BY created_at_ms ASC"
    )
    fun observeFolders(vaultId: String): Flow<List<VaultFolderEntity>>

    @Query(
        "SELECT * FROM vault_folders WHERE vault_id = :vaultId AND is_deleted = 0 ORDER BY created_at_ms ASC"
    )
    suspend fun getAllActiveFolders(vaultId: String): List<VaultFolderEntity>

    @Query("SELECT * FROM vault_folders WHERE folder_id = :folderId AND is_deleted = 0 LIMIT 1")
    suspend fun getActiveById(folderId: String): VaultFolderEntity?

    @Query(
        "SELECT COUNT(*) FROM vault_folders WHERE vault_id = :vaultId AND parent_folder_id = :parentFolderId AND is_deleted = 0"
    )
    suspend fun countActiveChildFolders(vaultId: String, parentFolderId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: VaultFolderEntity)

    @Query("UPDATE vault_folders SET parent_folder_id = :newParentFolderId, updated_at_ms = :updatedAtMs WHERE folder_id = :folderId AND vault_id = :vaultId")
    suspend fun updateParentFolder(
        folderId: String,
        vaultId: String,
        newParentFolderId: String?,
        updatedAtMs: Long
    )

    @Query("DELETE FROM vault_folders WHERE folder_id = :folderId")
    suspend fun deleteById(folderId: String)

    @Query("DELETE FROM vault_folders WHERE folder_id IN (:folderIds)")
    suspend fun deleteByIds(folderIds: List<String>)
}

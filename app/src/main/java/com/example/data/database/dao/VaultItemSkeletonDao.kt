package com.example.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.database.entity.VaultItemSkeletonEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultItemSkeletonDao {
    @Query("SELECT COUNT(*) FROM vault_items WHERE vault_id = :vaultId AND is_deleted = 0")
    fun observeItemCount(vaultId: String): Flow<Int>

    @Query("SELECT * FROM vault_items WHERE vault_id = :vaultId AND is_deleted = 0 ORDER BY updated_at_ms DESC")
    fun observeItems(vaultId: String): Flow<List<VaultItemSkeletonEntity>>

    @Query("SELECT * FROM vault_items WHERE vault_id = :vaultId AND is_deleted = 0 ORDER BY updated_at_ms DESC")
    suspend fun getAllActiveItems(vaultId: String): List<VaultItemSkeletonEntity>

    @Query(
        "SELECT * FROM vault_items WHERE vault_id = :vaultId AND folder_id = :folderId AND is_deleted = 0 ORDER BY updated_at_ms DESC"
    )
    suspend fun getActiveItemsInFolder(vaultId: String, folderId: String): List<VaultItemSkeletonEntity>

    @Query(
        "SELECT * FROM vault_items WHERE vault_id = :vaultId AND folder_id IS NULL AND is_deleted = 0 ORDER BY updated_at_ms DESC"
    )
    suspend fun getActiveRootItems(vaultId: String): List<VaultItemSkeletonEntity>

    @Query(
        "SELECT COUNT(*) FROM vault_items WHERE vault_id = :vaultId AND folder_id = :folderId AND is_deleted = 0"
    )
    suspend fun countActiveItemsInFolder(vaultId: String, folderId: String): Int

    @Query("SELECT * FROM vault_items WHERE item_id = :itemId AND is_deleted = 0 LIMIT 1")
    suspend fun getById(itemId: String): VaultItemSkeletonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: VaultItemSkeletonEntity)

    @Query(
        "UPDATE vault_items SET folder_id = :targetFolderId, updated_at_ms = :updatedAtMs WHERE item_id = :itemId AND vault_id = :vaultId AND is_deleted = 0"
    )
    suspend fun updateItemFolder(
        itemId: String,
        vaultId: String,
        targetFolderId: String?,
        updatedAtMs: Long
    )

    @Query("DELETE FROM vault_items WHERE item_id = :itemId")
    suspend fun deleteById(itemId: String)

    @Query("DELETE FROM vault_items WHERE item_id IN (:itemIds)")
    suspend fun deleteByIds(itemIds: List<String>)
}

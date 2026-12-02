package com.example.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.database.entity.VaultConfigEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultConfigDao {
    @Query("SELECT * FROM vault_config WHERE id = ${VaultConfigEntity.PRIMARY_VAULT_ROW_ID} LIMIT 1")
    fun observePrimaryConfig(): Flow<VaultConfigEntity?>

    @Query("SELECT * FROM vault_config WHERE id = ${VaultConfigEntity.PRIMARY_VAULT_ROW_ID} LIMIT 1")
    suspend fun getPrimaryConfig(): VaultConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConfig(config: VaultConfigEntity)

    @Update
    suspend fun updateConfig(config: VaultConfigEntity)

    @Query("UPDATE vault_config SET auto_lock_timeout_ms = :timeoutMs, updated_at_ms = :updatedAtMs WHERE id = ${VaultConfigEntity.PRIMARY_VAULT_ROW_ID}")
    suspend fun updateAutoLockTimeout(timeoutMs: Long, updatedAtMs: Long)

    @Query("UPDATE vault_config SET recovery_pending_rotation = :pending, updated_at_ms = :updatedAtMs WHERE id = ${VaultConfigEntity.PRIMARY_VAULT_ROW_ID}")
    suspend fun updateRecoveryPendingRotation(pending: Boolean, updatedAtMs: Long)

    @Query("DELETE FROM vault_config")
    suspend fun deleteAll()
}

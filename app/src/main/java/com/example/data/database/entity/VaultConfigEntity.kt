package com.example.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Stores non-secret KDF parameters, non-secret salts, and AEAD-wrapped Master Key envelopes.
 * NEVER stores plaintext master password, raw Master Key, or raw Recovery Key.
 */
@Entity(tableName = "vault_config")
data class VaultConfigEntity(
    @PrimaryKey val id: Int = PRIMARY_VAULT_ROW_ID,
    @ColumnInfo(name = "vault_id") val vaultId: String,
    @ColumnInfo(name = "format_version") val formatVersion: Int,
    @ColumnInfo(name = "argon2_param_version") val argon2ParamVersion: Int,
    @ColumnInfo(name = "argon2_memory_kib") val argon2MemoryKiB: Int,
    @ColumnInfo(name = "argon2_iterations") val argon2Iterations: Int,
    @ColumnInfo(name = "argon2_parallelism") val argon2Parallelism: Int,
    @ColumnInfo(name = "password_salt", typeAffinity = ColumnInfo.BLOB) val passwordSalt: ByteArray,
    @ColumnInfo(name = "password_wrapped_mk", typeAffinity = ColumnInfo.BLOB) val passwordWrappedMasterKey: ByteArray,
    @ColumnInfo(name = "recovery_salt", typeAffinity = ColumnInfo.BLOB) val recoverySalt: ByteArray,
    @ColumnInfo(name = "recovery_wrapped_mk", typeAffinity = ColumnInfo.BLOB) val recoveryWrappedMasterKey: ByteArray,
    @ColumnInfo(name = "biometric_enabled") val biometricEnabled: Boolean,
    @ColumnInfo(name = "biometric_iv", typeAffinity = ColumnInfo.BLOB) val biometricIv: ByteArray? = null,
    @ColumnInfo(name = "biometric_wrapped_mk", typeAffinity = ColumnInfo.BLOB) val biometricWrappedMasterKey: ByteArray? = null,
    @ColumnInfo(name = "biometric_invalidated") val biometricInvalidated: Boolean = false,
    @ColumnInfo(name = "setup_completed", defaultValue = "1") val setupCompleted: Boolean = true,
    @ColumnInfo(name = "password_norm_version", defaultValue = "1") val passwordNormVersion: Int = 1,
    @ColumnInfo(name = "auto_lock_timeout_ms", defaultValue = "0") val autoLockTimeoutMs: Long = 0L,
    @ColumnInfo(name = "recovery_pending_rotation", defaultValue = "0") val recoveryPendingRotation: Boolean = false,
    @ColumnInfo(name = "created_at_ms") val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at_ms") val updatedAtEpochMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultConfigEntity) return false
        return id == other.id &&
            vaultId == other.vaultId &&
            formatVersion == other.formatVersion &&
            argon2ParamVersion == other.argon2ParamVersion &&
            argon2MemoryKiB == other.argon2MemoryKiB &&
            argon2Iterations == other.argon2Iterations &&
            argon2Parallelism == other.argon2Parallelism &&
            passwordSalt.contentEquals(other.passwordSalt) &&
            passwordWrappedMasterKey.contentEquals(other.passwordWrappedMasterKey) &&
            recoverySalt.contentEquals(other.recoverySalt) &&
            recoveryWrappedMasterKey.contentEquals(other.recoveryWrappedMasterKey) &&
            biometricEnabled == other.biometricEnabled &&
            biometricIv.contentEquals(other.biometricIv) &&
            biometricWrappedMasterKey.contentEquals(other.biometricWrappedMasterKey) &&
            biometricInvalidated == other.biometricInvalidated &&
            setupCompleted == other.setupCompleted &&
            passwordNormVersion == other.passwordNormVersion &&
            autoLockTimeoutMs == other.autoLockTimeoutMs &&
            recoveryPendingRotation == other.recoveryPendingRotation &&
            createdAtEpochMs == other.createdAtEpochMs &&
            updatedAtEpochMs == other.updatedAtEpochMs
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + vaultId.hashCode()
        result = 31 * result + formatVersion
        result = 31 * result + passwordWrappedMasterKey.contentHashCode()
        result = 31 * result + recoveryWrappedMasterKey.contentHashCode()
        return result
    }

    companion object {
        const val PRIMARY_VAULT_ROW_ID = 1
        const val CURRENT_FORMAT_VERSION = 1
    }
}

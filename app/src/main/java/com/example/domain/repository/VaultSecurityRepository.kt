package com.example.domain.repository

import com.example.core.common.SecurityResult
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.security.AutoLockTimeout
import com.example.domain.model.VaultStatus
import kotlinx.coroutines.flow.Flow
import javax.crypto.Cipher

data class StagedVaultSetup(
    val stagedVaultId: String,
    val displayRecoveryKey: String,
    val challengeSegmentIndicesZeroBased: List<Int>
)

interface VaultSecurityRepository {
    fun observeVaultStatus(): Flow<VaultStatus>

    /**
     * Phase 01 direct initialization API (retained for compatibility and core tests).
     */
    suspend fun initializeVault(
        masterPassword: CharArray,
        customArgon2Params: VaultKeyDerivation.Argon2Params? = null
    ): SecurityResult<String>

    /**
     * Phase 02 two-step staged setup:
     * 1) Validates password strength, generates MasterKey & RecoveryKey in RAM only.
     * 2) Commits to Room ONLY after RecoveryKey confirmation & cryptographic unwrap check succeed.
     */
    suspend fun stageVaultSetup(
        masterPassword: CharArray,
        customArgon2Params: VaultKeyDerivation.Argon2Params? = null
    ): SecurityResult<StagedVaultSetup>

    suspend fun confirmAndCommitVaultSetup(
        stagedVaultId: String,
        segmentAnswers: Map<Int, String>
    ): SecurityResult<Unit>

    suspend fun cancelStagedVaultSetup()

    suspend fun unlockWithPassword(password: CharArray): SecurityResult<Unit>

    suspend fun unlockWithRecoveryKey(formattedRecoveryKey: String): SecurityResult<Unit>

    suspend fun changeMasterPassword(
        currentPassword: CharArray,
        newPassword: CharArray
    ): SecurityResult<Unit>

    suspend fun resetMasterPasswordAfterRecovery(
        newPassword: CharArray
    ): SecurityResult<Unit>

    suspend fun updateAutoLockTimeout(timeout: AutoLockTimeout): SecurityResult<Unit>

    suspend fun prepareBiometricEnrollmentCipher(): SecurityResult<Cipher>

    suspend fun completeBiometricEnrollment(authenticatedCipher: Cipher): SecurityResult<Unit>

    suspend fun prepareBiometricUnlockCipher(): SecurityResult<Cipher>

    suspend fun completeBiometricUnlock(authenticatedCipher: Cipher): SecurityResult<Unit>

    suspend fun disableBiometricUnlock(): SecurityResult<Unit>

    suspend fun encryptAndStoreSkeletonRecord(
        itemType: Int,
        plaintextMetadataUtf8: ByteArray
    ): SecurityResult<String>

    suspend fun readAndDecryptSkeletonRecord(itemId: String): SecurityResult<ByteArray>

    suspend fun lockVault()
}

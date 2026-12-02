package com.example.domain.usecase

import com.example.core.common.SecurityResult
import com.example.domain.model.VaultStatus
import com.example.domain.repository.VaultSecurityRepository
import kotlinx.coroutines.flow.Flow
import javax.crypto.Cipher

class ObserveVaultStatusUseCase(
    private val repository: VaultSecurityRepository
) {
    operator fun invoke(): Flow<VaultStatus> = repository.observeVaultStatus()
}

class InitializeVaultUseCase(
    private val repository: VaultSecurityRepository
) {
    suspend operator fun invoke(masterPassword: CharArray): SecurityResult<String> =
        repository.initializeVault(masterPassword)
}

class UnlockVaultWithPasswordUseCase(
    private val repository: VaultSecurityRepository
) {
    suspend operator fun invoke(password: CharArray): SecurityResult<Unit> =
        repository.unlockWithPassword(password)
}

class UnlockVaultWithRecoveryKeyUseCase(
    private val repository: VaultSecurityRepository
) {
    suspend operator fun invoke(formattedRecoveryKey: String): SecurityResult<Unit> =
        repository.unlockWithRecoveryKey(formattedRecoveryKey)
}

class ChangeMasterPasswordUseCase(
    private val repository: VaultSecurityRepository
) {
    suspend operator fun invoke(
        currentPassword: CharArray,
        newPassword: CharArray
    ): SecurityResult<Unit> = repository.changeMasterPassword(currentPassword, newPassword)
}

class LockVaultUseCase(
    private val repository: VaultSecurityRepository
) {
    suspend operator fun invoke() = repository.lockVault()
}

class BiometricVaultUseCases(
    private val repository: VaultSecurityRepository
) {
    suspend fun prepareEnrollmentCipher(): SecurityResult<Cipher> =
        repository.prepareBiometricEnrollmentCipher()

    suspend fun completeEnrollment(cipher: Cipher): SecurityResult<Unit> =
        repository.completeBiometricEnrollment(cipher)

    suspend fun prepareUnlockCipher(): SecurityResult<Cipher> =
        repository.prepareBiometricUnlockCipher()

    suspend fun completeUnlock(cipher: Cipher): SecurityResult<Unit> =
        repository.completeBiometricUnlock(cipher)

    suspend fun disableBiometric(): SecurityResult<Unit> =
        repository.disableBiometricUnlock()
}

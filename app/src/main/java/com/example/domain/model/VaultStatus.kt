package com.example.domain.model

import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.security.AutoLockTimeout

data class VaultStatus(
    val isInitialized: Boolean,
    val isUnlocked: Boolean,
    val setupCompleted: Boolean = true,
    val vaultId: String? = null,
    val formatVersion: Int = 1,
    val argon2Params: VaultKeyDerivation.Argon2Params? = null,
    val biometricEnabled: Boolean = false,
    val biometricKeyInvalidated: Boolean = false,
    val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.IMMEDIATE,
    val recoveryPendingRotation: Boolean = false,
    val encryptedSkeletonItemsCount: Int = 0
)

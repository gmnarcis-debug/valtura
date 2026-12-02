package com.example.core.keymanagement

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import java.nio.charset.StandardCharsets

/**
 * Coordinates Master Key lifecycle:
 * - Vault creation (Master Key generation, password KEK via Argon2id, recovery KEK via HKDF)
 * - Master Key unwrapping via password or recovery key
 * - Password rotation (re-wrapping existing Master Key without re-encrypting vault items)
 * - Recovery Key rotation
 *
 * Raw Master Keys are NEVER written to persistent storage.
 */
class VaultKeyManager(
    private val cryptoEngine: VaultCryptoEngine = VaultCryptoEngine(),
    private val keyDerivation: VaultKeyDerivation = VaultKeyDerivation(),
    private val recoveryKeyManager: VaultRecoveryKeyManager = VaultRecoveryKeyManager()
) {

    data class ProvisionedVaultKeys(
        val vaultId: String,
        val masterKey: ByteArray,
        val argon2Params: VaultKeyDerivation.Argon2Params,
        val passwordNormVersion: Int,
        val passwordSalt: ByteArray,
        val passwordWrappedMasterKey: ByteArray,
        val recoverySalt: ByteArray,
        val recoveryWrappedMasterKey: ByteArray,
        val displayRecoveryKey: String
    ) {
        fun wipeSecrets() {
            ByteArrayUtils.wipe(masterKey)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ProvisionedVaultKeys) return false
            return vaultId == other.vaultId
        }

        override fun hashCode(): Int = vaultId.hashCode()
    }

    data class PasswordRewrapBundle(
        val passwordNormVersion: Int,
        val argon2Params: VaultKeyDerivation.Argon2Params,
        val newPasswordSalt: ByteArray,
        val newPasswordWrappedMasterKey: ByteArray
    )

    data class RecoveryKeyChallenge(
        val segmentIndicesZeroBased: List<Int>
    )

    fun createVaultKeys(
        vaultId: String,
        masterPassword: CharArray,
        argon2Params: VaultKeyDerivation.Argon2Params = VaultKeyDerivation.Argon2Params.STANDARD_PROFILE,
        passwordNormVersion: Int = PasswordNormalizer.CURRENT_VERSION
    ): SecurityResult<ProvisionedVaultKeys> {
        val normalizedPassword = PasswordNormalizer.normalize(masterPassword, passwordNormVersion)
        if (normalizedPassword.size < MIN_PASSWORD_LENGTH) {
            ByteArrayUtils.wipe(normalizedPassword)
            return SecurityResult.Error(SecurityError.ValidationFailed("PASSWORD_TOO_SHORT"))
        }

        val masterKey = ByteArrayUtils.generateRandomBytes(VaultCryptoEngine.KEY_SIZE_BYTES)
        val passwordSalt = keyDerivation.generateSalt()
        val recoverySalt = keyDerivation.generateSalt()
        val generatedRecovery = recoveryKeyManager.generateRecoveryKey()

        var passwordKek: ByteArray? = null
        var recoveryKek: ByteArray? = null

        return try {
            val passwordKekResult = keyDerivation.deriveKey(normalizedPassword, passwordSalt, argon2Params)
            passwordKek = when (passwordKekResult) {
                is SecurityResult.Success -> passwordKekResult.value
                is SecurityResult.Error -> {
                    ByteArrayUtils.wipe(masterKey)
                    return passwordKekResult
                }
            }

            val wrappedByPassword = cryptoEngine.encryptToBytes(
                plaintext = masterKey,
                key = passwordKek,
                aad = passwordWrapAad(vaultId)
            )
            val passwordWrappedBytes = when (wrappedByPassword) {
                is SecurityResult.Success -> wrappedByPassword.value
                is SecurityResult.Error -> {
                    ByteArrayUtils.wipe(masterKey)
                    return wrappedByPassword
                }
            }

            val recoveryKekResult = recoveryKeyManager.deriveRecoveryKek(
                rawRecoveryKey = generatedRecovery.rawKeyBytes,
                recoverySalt = recoverySalt,
                vaultId = vaultId
            )
            recoveryKek = when (recoveryKekResult) {
                is SecurityResult.Success -> recoveryKekResult.value
                is SecurityResult.Error -> {
                    ByteArrayUtils.wipe(masterKey)
                    return recoveryKekResult
                }
            }

            val wrappedByRecovery = cryptoEngine.encryptToBytes(
                plaintext = masterKey,
                key = recoveryKek,
                aad = recoveryWrapAad(vaultId)
            )
            val recoveryWrappedBytes = when (wrappedByRecovery) {
                is SecurityResult.Success -> wrappedByRecovery.value
                is SecurityResult.Error -> {
                    ByteArrayUtils.wipe(masterKey)
                    return wrappedByRecovery
                }
            }

            SecurityResult.Success(
                ProvisionedVaultKeys(
                    vaultId = vaultId,
                    masterKey = masterKey,
                    argon2Params = argon2Params,
                    passwordNormVersion = passwordNormVersion,
                    passwordSalt = passwordSalt,
                    passwordWrappedMasterKey = passwordWrappedBytes,
                    recoverySalt = recoverySalt,
                    recoveryWrappedMasterKey = recoveryWrappedBytes,
                    displayRecoveryKey = generatedRecovery.formattedKey
                )
            )
        } finally {
            ByteArrayUtils.wipe(normalizedPassword)
            ByteArrayUtils.wipe(passwordKek, recoveryKek)
            generatedRecovery.wipe()
        }
    }

    fun unwrapMasterKeyWithPassword(
        vaultId: String,
        password: CharArray,
        passwordSalt: ByteArray,
        argon2Params: VaultKeyDerivation.Argon2Params,
        passwordWrappedMasterKey: ByteArray,
        passwordNormVersion: Int = PasswordNormalizer.CURRENT_VERSION
    ): SecurityResult<ByteArray> {
        val normalizedPassword = PasswordNormalizer.normalize(password, passwordNormVersion)
        if (normalizedPassword.isEmpty()) {
            ByteArrayUtils.wipe(normalizedPassword)
            return SecurityResult.Error(SecurityError.InvalidPassword)
        }
        var kek: ByteArray? = null
        return try {
            val kekResult = keyDerivation.deriveKey(normalizedPassword, passwordSalt, argon2Params)
            kek = when (kekResult) {
                is SecurityResult.Success -> kekResult.value
                is SecurityResult.Error -> return kekResult
            }
            val unwrapped = cryptoEngine.decryptFromBytes(
                serializedEnvelope = passwordWrappedMasterKey,
                key = kek,
                aad = passwordWrapAad(vaultId)
            )
            when (unwrapped) {
                is SecurityResult.Success -> {
                    if (unwrapped.value.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
                        ByteArrayUtils.wipe(unwrapped.value)
                        SecurityResult.Error(SecurityError.CorruptedPayload)
                    } else {
                        unwrapped
                    }
                }
                is SecurityResult.Error -> {
                    if (unwrapped.error is SecurityError.AuthenticationFailed) {
                        SecurityResult.Error(SecurityError.InvalidPassword)
                    } else {
                        unwrapped
                    }
                }
            }
        } finally {
            ByteArrayUtils.wipe(normalizedPassword)
            ByteArrayUtils.wipe(kek)
        }
    }

    fun unwrapMasterKeyWithRecoveryKey(
        vaultId: String,
        formattedRecoveryKey: String,
        recoverySalt: ByteArray,
        recoveryWrappedMasterKey: ByteArray
    ): SecurityResult<ByteArray> {
        var rawRecoveryKey: ByteArray? = null
        var recoveryKek: ByteArray? = null
        return try {
            val parsedResult = recoveryKeyManager.parseAndValidate(formattedRecoveryKey)
            rawRecoveryKey = when (parsedResult) {
                is SecurityResult.Success -> parsedResult.value
                is SecurityResult.Error -> return parsedResult
            }
            val kekResult = recoveryKeyManager.deriveRecoveryKek(rawRecoveryKey, recoverySalt, vaultId)
            recoveryKek = when (kekResult) {
                is SecurityResult.Success -> kekResult.value
                is SecurityResult.Error -> return kekResult
            }
            val unwrapped = cryptoEngine.decryptFromBytes(
                serializedEnvelope = recoveryWrappedMasterKey,
                key = recoveryKek,
                aad = recoveryWrapAad(vaultId)
            )
            when (unwrapped) {
                is SecurityResult.Success -> {
                    if (unwrapped.value.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
                        ByteArrayUtils.wipe(unwrapped.value)
                        SecurityResult.Error(SecurityError.CorruptedPayload)
                    } else {
                        unwrapped
                    }
                }
                is SecurityResult.Error -> {
                    if (unwrapped.error is SecurityError.AuthenticationFailed) {
                        SecurityResult.Error(SecurityError.InvalidRecoveryKey)
                    } else {
                        unwrapped
                    }
                }
            }
        } finally {
            ByteArrayUtils.wipe(rawRecoveryKey, recoveryKek)
        }
    }

    /**
     * Re-wraps an already-verified Master Key under a new Master Password and fresh Salt.
     * Existing encrypted data remains intact because Master Key itself does not change.
     */
    fun rewrapMasterKeyWithNewPassword(
        vaultId: String,
        masterKey: ByteArray,
        newPassword: CharArray,
        argon2Params: VaultKeyDerivation.Argon2Params = VaultKeyDerivation.Argon2Params.STANDARD_PROFILE,
        passwordNormVersion: Int = PasswordNormalizer.CURRENT_VERSION
    ): SecurityResult<PasswordRewrapBundle> {
        if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        val normalizedNew = PasswordNormalizer.normalize(newPassword, passwordNormVersion)
        if (normalizedNew.size < MIN_PASSWORD_LENGTH) {
            ByteArrayUtils.wipe(normalizedNew)
            return SecurityResult.Error(SecurityError.ValidationFailed("PASSWORD_TOO_SHORT"))
        }
        val newSalt = keyDerivation.generateSalt()
        var newKek: ByteArray? = null
        return try {
            val kekResult = keyDerivation.deriveKey(normalizedNew, newSalt, argon2Params)
            newKek = when (kekResult) {
                is SecurityResult.Success -> kekResult.value
                is SecurityResult.Error -> return kekResult
            }
            val wrapped = cryptoEngine.encryptToBytes(
                plaintext = masterKey,
                key = newKek,
                aad = passwordWrapAad(vaultId)
            )
            when (wrapped) {
                is SecurityResult.Success -> SecurityResult.Success(
                    PasswordRewrapBundle(
                        passwordNormVersion = passwordNormVersion,
                        argon2Params = argon2Params,
                        newPasswordSalt = newSalt,
                        newPasswordWrappedMasterKey = wrapped.value
                    )
                )
                is SecurityResult.Error -> wrapped
            }
        } finally {
            ByteArrayUtils.wipe(normalizedNew)
            ByteArrayUtils.wipe(newKek)
        }
    }

    /**
     * Generates a 2-segment confirmation challenge from a formatted VLT1 Recovery Key.
     * Segments are 0-based indices into the 14 four-character Base32 groups (after "VLT1-").
     */
    fun createRecoveryKeyChallenge(formattedRecoveryKey: String): RecoveryKeyChallenge {
        val segments = extractRecoverySegments(formattedRecoveryKey)
        require(segments.size == VaultRecoveryKeyManager.EXPECTED_SEGMENT_COUNT) {
            "Invalid formatted recovery key segment count"
        }
        val pool = (0 until segments.size).toMutableList()
        val randomBytes = ByteArrayUtils.generateRandomBytes(2)
        val firstPos = (randomBytes[0].toInt() and 0xFF) % pool.size
        val firstIndex = pool.removeAt(firstPos)
        val secondPos = (randomBytes[1].toInt() and 0xFF) % pool.size
        val secondIndex = pool.removeAt(secondPos)
        return RecoveryKeyChallenge(listOf(firstIndex, secondIndex).sorted())
    }

    /**
     * Verifies BOTH the user's confirmation segments AND performs a real cryptographic
     * Master Key unwrap test using the recovery key before onboarding is allowed to complete.
     */
    fun verifyRecoveryKeySetup(
        provisioned: ProvisionedVaultKeys,
        challenge: RecoveryKeyChallenge,
        userAnswers: Map<Int, String>
    ): SecurityResult<Unit> {
        val segments = extractRecoverySegments(provisioned.displayRecoveryKey)
        if (segments.size != VaultRecoveryKeyManager.EXPECTED_SEGMENT_COUNT) {
            return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
        }
        val requiredIndices = challenge.segmentIndicesZeroBased
        if (requiredIndices.size != 2 ||
            requiredIndices.distinct().size != 2 ||
            requiredIndices.any { it !in segments.indices }
        ) {
            return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
        }
        for (idx in requiredIndices) {
            val expected = segments[idx]
            val actual = VaultRecoveryKeyManager.normalizeSegmentInput(userAnswers[idx].orEmpty())
            if (actual.length != VaultRecoveryKeyManager.EXPECTED_SEGMENT_LENGTH ||
                !ByteArrayUtils.constantTimeEquals(
                    expected.toByteArray(StandardCharsets.US_ASCII),
                    actual.toByteArray(StandardCharsets.US_ASCII)
                )
            ) {
                return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
            }
        }
        // Cryptographically prove the Recovery Key can actually unwrap the Master Key
        val testUnwrap = unwrapMasterKeyWithRecoveryKey(
            vaultId = provisioned.vaultId,
            formattedRecoveryKey = provisioned.displayRecoveryKey,
            recoverySalt = provisioned.recoverySalt,
            recoveryWrappedMasterKey = provisioned.recoveryWrappedMasterKey
        )
        return when (testUnwrap) {
            is SecurityResult.Error -> testUnwrap
            is SecurityResult.Success -> {
                val matches = ByteArrayUtils.constantTimeEquals(testUnwrap.value, provisioned.masterKey)
                ByteArrayUtils.wipe(testUnwrap.value)
                if (matches) SecurityResult.Success(Unit)
                else SecurityResult.Error(SecurityError.InvalidRecoveryKey)
            }
        }
    }

    private fun extractRecoverySegments(formattedRecoveryKey: String): List<String> =
        VaultRecoveryKeyManager.extractSegments(formattedRecoveryKey)

    private fun passwordWrapAad(vaultId: String): ByteArray =
        "vaultora:v1:mk-wrap:password:$vaultId".toByteArray(StandardCharsets.UTF_8)

    private fun recoveryWrapAad(vaultId: String): ByteArray =
        "vaultora:v1:mk-wrap:recovery:$vaultId".toByteArray(StandardCharsets.UTF_8)

    companion object {
        const val MIN_PASSWORD_LENGTH = 8
    }
}

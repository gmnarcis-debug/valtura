package com.example.core.keymanagement

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class VaultKeyManagementTest {

    private val cryptoEngine = VaultCryptoEngine()
    private val keyDerivation = VaultKeyDerivation()
    private val recoveryKeyManager = VaultRecoveryKeyManager()
    private val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, recoveryKeyManager)

    @Test
    fun `Argon2id 64 MiB default profile produces deterministic key for same input and distinct for different salts`() {
        val password = "StrongVaultPassword!2026".toCharArray()
        val salt1 = keyDerivation.generateSalt()
        val salt2 = keyDerivation.generateSalt()

        val k1a = (keyDerivation.deriveKey(password, salt1, VaultKeyDerivation.Argon2Params.STANDARD_PROFILE) as SecurityResult.Success).value
        val k1b = (keyDerivation.deriveKey(password, salt1, VaultKeyDerivation.Argon2Params.STANDARD_PROFILE) as SecurityResult.Success).value
        val k2 = (keyDerivation.deriveKey(password, salt2, VaultKeyDerivation.Argon2Params.STANDARD_PROFILE) as SecurityResult.Success).value

        assertEquals(32, k1a.size)
        assertArrayEquals(k1a, k1b)
        assertFalse(k1a.contentEquals(k2))
    }

    @Test
    fun `MasterKey creation, password unwrap, wrong password rejection, and password rotation`() {
        val vaultId = "vault-test-01"
        val initialPassword = "InitialMasterPassword#99".toCharArray()
        val wrongPassword = "WrongMasterPassword#00".toCharArray()
        val newPassword = "RotatedMasterPassword#77".toCharArray()

        // Use LOW_RAM_PROFILE (16 MiB) here for fast iteration while still validating full Argon2id pipeline
        val params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        val provisioned = (keyManager.createVaultKeys(vaultId, initialPassword, params) as SecurityResult.Success).value
        val originalMasterKey = provisioned.masterKey.copyOf()

        // Unwrap with correct password
        val unwrapped = keyManager.unwrapMasterKeyWithPassword(
            vaultId = vaultId,
            password = initialPassword,
            passwordSalt = provisioned.passwordSalt,
            argon2Params = params,
            passwordWrappedMasterKey = provisioned.passwordWrappedMasterKey
        )
        assertTrue(unwrapped is SecurityResult.Success)
        assertArrayEquals(originalMasterKey, (unwrapped as SecurityResult.Success).value)

        // Reject wrong password
        val wrongUnwrap = keyManager.unwrapMasterKeyWithPassword(
            vaultId = vaultId,
            password = wrongPassword,
            passwordSalt = provisioned.passwordSalt,
            argon2Params = params,
            passwordWrappedMasterKey = provisioned.passwordWrappedMasterKey
        )
        assertEquals(SecurityResult.Error(SecurityError.InvalidPassword), wrongUnwrap)

        // Rotate password while preserving exact same Master Key
        val rewrap = (keyManager.rewrapMasterKeyWithNewPassword(
            vaultId = vaultId,
            masterKey = originalMasterKey,
            newPassword = newPassword,
            argon2Params = params
        ) as SecurityResult.Success).value

        assertFalse(rewrap.newPasswordSalt.contentEquals(provisioned.passwordSalt))

        // Old password fails on new bundle
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidPassword),
            keyManager.unwrapMasterKeyWithPassword(
                vaultId = vaultId,
                password = initialPassword,
                passwordSalt = rewrap.newPasswordSalt,
                argon2Params = params,
                passwordWrappedMasterKey = rewrap.newPasswordWrappedMasterKey
            )
        )

        // New password recovers exact same Master Key
        val recoveredAfterRotation = (keyManager.unwrapMasterKeyWithPassword(
            vaultId = vaultId,
            password = newPassword,
            passwordSalt = rewrap.newPasswordSalt,
            argon2Params = params,
            passwordWrappedMasterKey = rewrap.newPasswordWrappedMasterKey
        ) as SecurityResult.Success).value
        assertArrayEquals(originalMasterKey, recoveredAfterRotation)
    }

    @Test
    fun `RecoveryKey generation, checksum validation, tampering detection, and MasterKey recovery`() {
        val vaultId = "vault-recovery-01"
        val password = "MainPassword@123".toCharArray()
        val params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE

        val provisioned = (keyManager.createVaultKeys(vaultId, password, params) as SecurityResult.Success).value
        val validRecoveryKey = provisioned.displayRecoveryKey
        assertTrue(validRecoveryKey.startsWith("VLT1-"))

        // Valid recovery key unwraps Master Key
        val recovered = keyManager.unwrapMasterKeyWithRecoveryKey(
            vaultId = vaultId,
            formattedRecoveryKey = validRecoveryKey,
            recoverySalt = provisioned.recoverySalt,
            recoveryWrappedMasterKey = provisioned.recoveryWrappedMasterKey
        )
        assertTrue(recovered is SecurityResult.Success)
        assertArrayEquals(provisioned.masterKey, (recovered as SecurityResult.Success).value)

        // Single character typo fails checksum immediately
        val chars = validRecoveryKey.toCharArray()
        val lastIdx = chars.lastIndex
        chars[lastIdx] = if (chars[lastIdx] == 'A') 'B' else 'A'
        val tamperedRecoveryKey = String(chars)
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidRecoveryKey),
            recoveryKeyManager.parseAndValidate(tamperedRecoveryKey)
        )

        // Unrelated valid recovery key fails GCM authentication
        val otherRecoveryKey = recoveryKeyManager.generateRecoveryKey().formattedKey
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidRecoveryKey),
            keyManager.unwrapMasterKeyWithRecoveryKey(
                vaultId = vaultId,
                formattedRecoveryKey = otherRecoveryKey,
                recoverySalt = provisioned.recoverySalt,
                recoveryWrappedMasterKey = provisioned.recoveryWrappedMasterKey
            )
        )
    }

    @Test
    fun `Keystore manager handles normal wrap-unwrap and simulated invalidation errors cleanly`() {
        val fakeBackend = FakeKeystoreBackend()
        val keystoreManager = VaultKeystoreManager(backend = fakeBackend)
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val vaultId = "vault-ks-01"

        val encCipher = (keystoreManager.prepareForBiometricEnrollment() as SecurityResult.Success).value
        val wrapped = (keystoreManager.wrapMasterKeyWithAuthenticatedCipher(vaultId, masterKey, encCipher) as SecurityResult.Success).value

        val decCipher = (keystoreManager.prepareForBiometricUnlock(wrapped.iv) as SecurityResult.Success).value
        val unwrapped = (keystoreManager.unwrapMasterKeyWithAuthenticatedCipher(vaultId, wrapped.ciphertextWithTag, decCipher) as SecurityResult.Success).value
        assertArrayEquals(masterKey, unwrapped)

        // Simulate biometric enrollment change causing KeyPermanentlyInvalidatedException
        fakeBackend.simulateInvalidation = true
        assertEquals(
            SecurityResult.Error(SecurityError.KeystoreInvalidated),
            keystoreManager.prepareForBiometricUnlock(wrapped.iv)
        )

        // Simulate hardware unavailable
        fakeBackend.simulateInvalidation = false
        fakeBackend.simulateUnavailable = true
        assertEquals(
            SecurityResult.Error(SecurityError.KeystoreUnavailable),
            keystoreManager.prepareForBiometricUnlock(wrapped.iv)
        )
    }

    private class FakeKeystoreBackend : KeystoreBackend {
        private var key: SecretKey? = null
        var simulateInvalidation: Boolean = false
        var simulateUnavailable: Boolean = false

        override fun hasKey(alias: String): SecurityResult<Boolean> =
            SecurityResult.Success(key != null)

        override fun generateBiometricKey(alias: String): SecurityResult<Unit> {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            key = gen.generateKey()
            return SecurityResult.Success(Unit)
        }

        override fun initEncryptCipher(alias: String): SecurityResult<Cipher> {
            val k = key ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k)
            return SecurityResult.Success(cipher)
        }

        override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> {
            if (simulateInvalidation) return SecurityResult.Error(SecurityError.KeystoreInvalidated)
            if (simulateUnavailable) return SecurityResult.Error(SecurityError.KeystoreUnavailable)
            val k = key ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            return SecurityResult.Success(cipher)
        }

        override fun deleteKey(alias: String): SecurityResult<Unit> {
            key = null
            return SecurityResult.Success(Unit)
        }
    }
}

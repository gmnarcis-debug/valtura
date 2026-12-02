package com.example.core.keystore

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the biometric-bound Android Keystore wrapping key.
 *
 * Security invariants:
 * - Never stores fingerprints or biometric templates.
 * - Never replaces the primary Argon2id + Master Password key path.
 * - Uses Keystore key solely to wrap/unwrap an encrypted bundle containing the Master Key.
 * - Requires user biometric authentication before cipher usage.
 * - Detects invalidated keys (e.g., new biometric enrolled) and falls back cleanly to Master Password.
 */
interface KeystoreBackend {
    fun hasKey(alias: String): SecurityResult<Boolean>
    fun generateBiometricKey(alias: String): SecurityResult<Unit>
    fun initEncryptCipher(alias: String): SecurityResult<Cipher>
    fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher>
    fun deleteKey(alias: String): SecurityResult<Unit>
}

class AndroidKeystoreBackend : KeystoreBackend {

    override fun hasKey(alias: String): SecurityResult<Boolean> {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            SecurityResult.Success(ks.containsAlias(alias))
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        }
    }

    override fun generateBiometricKey(alias: String): SecurityResult<Unit> {
        return try {
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE
            )
            val builder = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setUserAuthenticationParameters(
                    0,
                    KeyProperties.AUTH_BIOMETRIC_STRONG
                )
            } else {
                @Suppress("DEPRECATION")
                builder.setUserAuthenticationValidityDurationSeconds(-1)
            }

            keyGenerator.init(builder.build())
            keyGenerator.generateKey()
            SecurityResult.Success(Unit)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        }
    }

    override fun initEncryptCipher(alias: String): SecurityResult<Cipher> {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val secretKey = ks.getKey(alias, null) as? SecretKey
                ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            SecurityResult.Success(cipher)
        } catch (_: KeyPermanentlyInvalidatedException) {
            SecurityResult.Error(SecurityError.KeystoreInvalidated)
        } catch (_: UnrecoverableKeyException) {
            SecurityResult.Error(SecurityError.KeystoreInvalidated)
        } catch (_: KeyStoreException) {
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val secretKey = ks.getKey(alias, null) as? SecretKey
                ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            SecurityResult.Success(cipher)
        } catch (_: KeyPermanentlyInvalidatedException) {
            SecurityResult.Error(SecurityError.KeystoreInvalidated)
        } catch (_: UnrecoverableKeyException) {
            SecurityResult.Error(SecurityError.KeystoreInvalidated)
        } catch (_: KeyStoreException) {
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    override fun deleteKey(alias: String): SecurityResult<Unit> {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
            SecurityResult.Success(Unit)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

class VaultKeystoreManager(
    private val backend: KeystoreBackend = AndroidKeystoreBackend(),
    private val keyAlias: String = DEFAULT_BIOMETRIC_KEY_ALIAS
) {

    data class KeystoreWrappedMasterKey(
        val iv: ByteArray,
        val ciphertextWithTag: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is KeystoreWrappedMasterKey) return false
            return iv.contentEquals(other.iv) && ciphertextWithTag.contentEquals(other.ciphertextWithTag)
        }

        override fun hashCode(): Int {
            var result = iv.contentHashCode()
            result = 31 * result + ciphertextWithTag.contentHashCode()
            return result
        }
    }

    fun isBiometricKeyProvisioned(): SecurityResult<Boolean> = backend.hasKey(keyAlias)

    fun prepareForBiometricEnrollment(): SecurityResult<Cipher> {
        val deletePrev = backend.deleteKey(keyAlias)
        if (deletePrev is SecurityResult.Error) return deletePrev
        val genResult = backend.generateBiometricKey(keyAlias)
        if (genResult is SecurityResult.Error) return genResult
        return backend.initEncryptCipher(keyAlias)
    }

    fun prepareForBiometricUnlock(iv: ByteArray): SecurityResult<Cipher> {
        if (iv.size != VaultCryptoEngine.NONCE_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidNonceLength)
        }
        return backend.initDecryptCipher(keyAlias, iv)
    }

    fun wrapMasterKeyWithAuthenticatedCipher(
        vaultId: String,
        masterKey: ByteArray,
        authenticatedCipher: Cipher
    ): SecurityResult<KeystoreWrappedMasterKey> {
        if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        return try {
            authenticatedCipher.updateAAD(biometricWrapAad(vaultId))
            val encrypted = authenticatedCipher.doFinal(masterKey)
            val iv = authenticatedCipher.iv
                ?: return SecurityResult.Error(SecurityError.InternalCryptoError("MISSING_KEYSTORE_IV"))
            SecurityResult.Success(
                KeystoreWrappedMasterKey(
                    iv = iv,
                    ciphertextWithTag = encrypted
                )
            )
        } catch (_: UserNotAuthenticatedException) {
            SecurityResult.Error(SecurityError.BiometricCancelled)
        } catch (_: KeyPermanentlyInvalidatedException) {
            SecurityResult.Error(SecurityError.KeystoreInvalidated)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun unwrapMasterKeyWithAuthenticatedCipher(
        vaultId: String,
        wrappedCiphertextWithTag: ByteArray,
        authenticatedCipher: Cipher
    ): SecurityResult<ByteArray> {
        if (wrappedCiphertextWithTag.size < VaultCryptoEngine.TAG_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.CorruptedPayload)
        }
        return try {
            authenticatedCipher.updateAAD(biometricWrapAad(vaultId))
            val masterKey = authenticatedCipher.doFinal(wrappedCiphertextWithTag)
            if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
                SecurityResult.Error(SecurityError.CorruptedPayload)
            } else {
                SecurityResult.Success(masterKey)
            }
        } catch (_: AEADBadTagException) {
            SecurityResult.Error(SecurityError.AuthenticationFailed)
        } catch (_: UserNotAuthenticatedException) {
            SecurityResult.Error(SecurityError.BiometricCancelled)
        } catch (_: KeyPermanentlyInvalidatedException) {
            SecurityResult.Error(SecurityError.KeystoreInvalidated)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun revokeBiometricKey(): SecurityResult<Unit> = backend.deleteKey(keyAlias)

    private fun biometricWrapAad(vaultId: String): ByteArray =
        "vaultora:v1:mk-wrap:biometric:$vaultId".toByteArray(StandardCharsets.UTF_8)

    companion object {
        const val DEFAULT_BIOMETRIC_KEY_ALIAS = "vaultora_biometric_master_wrap_v1"
    }
}

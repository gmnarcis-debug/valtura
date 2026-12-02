package com.example.core.crypto

import androidx.annotation.VisibleForTesting
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Production AES-256-GCM cryptographic engine backed by standard JCA Cipher.
 *
 * Specifications:
 * - Cipher: AES/GCM/NoPadding
 * - Key size: 256 bits (32 bytes)
 * - Nonce size: 96 bits (12 bytes), generated via CSPRNG per encryption
 * - Authentication tag: 128 bits (16 bytes)
 * - Envelope v1 layout: [version (1B) | nonce (12B) | ciphertext || tag (>=16B)]
 */
class VaultCryptoEngine {

    data class EncryptedEnvelope(
        val version: Byte,
        val nonce: ByteArray,
        val ciphertextWithTag: ByteArray
    ) {
        fun toByteArray(): ByteArray {
            val buffer = ByteBuffer.allocate(1 + nonce.size + ciphertextWithTag.size)
            buffer.put(version)
            buffer.put(nonce)
            buffer.put(ciphertextWithTag)
            return buffer.array()
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EncryptedEnvelope) return false
            return version == other.version &&
                nonce.contentEquals(other.nonce) &&
                ciphertextWithTag.contentEquals(other.ciphertextWithTag)
        }

        override fun hashCode(): Int {
            var result = version.toInt()
            result = 31 * result + nonce.contentHashCode()
            result = 31 * result + ciphertextWithTag.contentHashCode()
            return result
        }

        companion object {
            fun fromByteArray(bytes: ByteArray): SecurityResult<EncryptedEnvelope> {
                val minSize = 1 + NONCE_SIZE_BYTES + TAG_SIZE_BYTES
                if (bytes.size < minSize) {
                    return SecurityResult.Error(SecurityError.CorruptedPayload)
                }
                val version = bytes[0]
                if (version != FORMAT_VERSION_V1) {
                    return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
                }
                val nonce = bytes.copyOfRange(1, 1 + NONCE_SIZE_BYTES)
                val ciphertextWithTag = bytes.copyOfRange(1 + NONCE_SIZE_BYTES, bytes.size)
                return SecurityResult.Success(
                    EncryptedEnvelope(
                        version = version,
                        nonce = nonce,
                        ciphertextWithTag = ciphertextWithTag
                    )
                )
            }
        }
    }

    fun encrypt(
        plaintext: ByteArray,
        key: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): SecurityResult<EncryptedEnvelope> {
        if (key.size != KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        val nonce = ByteArrayUtils.generateRandomBytes(NONCE_SIZE_BYTES)
        return encryptWithNonceInternal(plaintext, key, nonce, aad)
    }

    fun encryptToBytes(
        plaintext: ByteArray,
        key: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): SecurityResult<ByteArray> = encrypt(plaintext, key, aad).map { it.toByteArray() }

    fun decrypt(
        envelope: EncryptedEnvelope,
        key: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): SecurityResult<ByteArray> {
        if (key.size != KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        if (envelope.version != FORMAT_VERSION_V1) {
            return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
        }
        if (envelope.nonce.size != NONCE_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidNonceLength)
        }
        if (envelope.ciphertextWithTag.size < TAG_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.CorruptedPayload)
        }

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val keySpec = SecretKeySpec(key, ALGORITHM_AES)
            val gcmSpec = GCMParameterSpec(TAG_SIZE_BITS, envelope.nonce)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            val plaintext = cipher.doFinal(envelope.ciphertextWithTag)
            SecurityResult.Success(plaintext)
        } catch (_: AEADBadTagException) {
            SecurityResult.Error(SecurityError.AuthenticationFailed)
        } catch (e: Exception) {
            SecurityResult.Error(
                SecurityError.InternalCryptoError(e::class.java.simpleName)
            )
        }
    }

    fun decryptFromBytes(
        serializedEnvelope: ByteArray,
        key: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): SecurityResult<ByteArray> {
        return EncryptedEnvelope.fromByteArray(serializedEnvelope).flatMap { envelope ->
            decrypt(envelope, key, aad)
        }
    }

    @VisibleForTesting
    internal fun encryptWithNonceForTestVector(
        plaintext: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray = ByteArray(0)
    ): SecurityResult<EncryptedEnvelope> {
        if (key.size != KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        if (nonce.size != NONCE_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidNonceLength)
        }
        return encryptWithNonceInternal(plaintext, key, nonce.copyOf(), aad)
    }

    private fun encryptWithNonceInternal(
        plaintext: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray
    ): SecurityResult<EncryptedEnvelope> {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val keySpec = SecretKeySpec(key, ALGORITHM_AES)
            val gcmSpec = GCMParameterSpec(TAG_SIZE_BITS, nonce)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            val ciphertextWithTag = cipher.doFinal(plaintext)
            SecurityResult.Success(
                EncryptedEnvelope(
                    version = FORMAT_VERSION_V1,
                    nonce = nonce,
                    ciphertextWithTag = ciphertextWithTag
                )
            )
        } catch (e: Exception) {
            SecurityResult.Error(
                SecurityError.InternalCryptoError(e::class.java.simpleName)
            )
        }
    }

    companion object {
        const val ALGORITHM_AES = "AES"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_SIZE_BYTES = 32
        const val NONCE_SIZE_BYTES = 12
        const val TAG_SIZE_BYTES = 16
        const val TAG_SIZE_BITS = 128
        const val FORMAT_VERSION_V1: Byte = 0x01
    }
}

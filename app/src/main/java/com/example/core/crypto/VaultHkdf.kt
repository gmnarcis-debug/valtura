package com.example.core.crypto

import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import java.nio.charset.StandardCharsets

/**
 * RFC 5869 HKDF-SHA256 key derivation with strict domain separation.
 * Derives independent subkeys from a Vault Master Key or high-entropy Recovery Key.
 */
class VaultHkdf {

    enum class KeyDomain(val label: String) {
        ITEM_METADATA("vaultora:v1:domain:item-metadata"),
        ITEM_CONTENT("vaultora:v1:domain:item-content"),
        FILE_STREAM("vaultora:v1:domain:file-stream"),
        RECOVERY_KEK("vaultora:v1:domain:recovery-kek"),
        KEY_CHECK("vaultora:v1:domain:key-check"),
        FUTURE_BACKUP("vaultora:v1:domain:future-backup")
    }

    fun deriveKey(
        ikm: ByteArray,
        salt: ByteArray = ByteArray(0),
        info: ByteArray,
        outputLengthBytes: Int = DEFAULT_KEY_LENGTH_BYTES
    ): SecurityResult<ByteArray> {
        if (ikm.isEmpty()) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        if (outputLengthBytes <= 0 || outputLengthBytes > 255 * 32) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        return try {
            val hkdf = HKDFBytesGenerator(SHA256Digest())
            val effectiveSalt = if (salt.isEmpty()) null else salt
            hkdf.init(HKDFParameters(ikm, effectiveSalt, info))
            val okm = ByteArray(outputLengthBytes)
            hkdf.generateBytes(okm, 0, outputLengthBytes)
            SecurityResult.Success(okm)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun deriveDomainKey(
        masterKey: ByteArray,
        domain: KeyDomain,
        contextId: String = "",
        salt: ByteArray = ByteArray(0),
        outputLengthBytes: Int = DEFAULT_KEY_LENGTH_BYTES
    ): SecurityResult<ByteArray> {
        if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        val infoString = if (contextId.isBlank()) {
            domain.label
        } else {
            "${domain.label}:$contextId"
        }
        val infoBytes = infoString.toByteArray(StandardCharsets.UTF_8)
        return deriveKey(
            ikm = masterKey,
            salt = salt,
            info = infoBytes,
            outputLengthBytes = outputLengthBytes
        )
    }

    companion object {
        const val DEFAULT_KEY_LENGTH_BYTES = 32
    }
}

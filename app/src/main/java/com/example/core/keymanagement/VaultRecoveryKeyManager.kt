package com.example.core.keymanagement

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import java.security.MessageDigest
import java.util.Locale

/**
 * Manages high-entropy, password-independent Recovery Keys.
 *
 * Format v1:
 * - Raw entropy: 256 bits (32 random bytes from CSPRNG)
 * - Payload: [version (1B = 0x01) | key (32B) | sha256_checksum (2B)] = 35 bytes
 * - Human representation: VLT1-XXXX-XXXX-... (Base32 RFC 4648 without padding, 14 groups of 4)
 *
 * Raw recovery keys are NEVER persisted on disk. Only the HKDF-derived KEK wraps the Master Key.
 */
class VaultRecoveryKeyManager(
    private val hkdf: VaultHkdf = VaultHkdf()
) {

    data class GeneratedRecoveryKey(
        val formattedKey: String,
        val rawKeyBytes: ByteArray
    ) {
        fun wipe() {
            ByteArrayUtils.wipe(rawKeyBytes)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is GeneratedRecoveryKey) return false
            return formattedKey == other.formattedKey && rawKeyBytes.contentEquals(other.rawKeyBytes)
        }

        override fun hashCode(): Int {
            var result = formattedKey.hashCode()
            result = 31 * result + rawKeyBytes.contentHashCode()
            return result
        }
    }

    fun generateRecoveryKey(): GeneratedRecoveryKey {
        val rawKey = ByteArrayUtils.generateRandomBytes(RECOVERY_KEY_BYTES)
        val payload = buildVersionedPayload(FORMAT_VERSION_V1, rawKey)
        val encoded = base32Encode(payload)
        ByteArrayUtils.wipe(payload)
        val grouped = encoded.chunked(4).joinToString("-")
        return GeneratedRecoveryKey(
            formattedKey = "$PREFIX_V1-$grouped",
            rawKeyBytes = rawKey
        )
    }

    fun parseAndValidate(formattedKey: String): SecurityResult<ByteArray> {
        val compactUpper = toAsciiDigits(formattedKey)
            .replace(WHITESPACE_REGEX, "")
            .uppercase(Locale.US)
        if (!compactUpper.startsWith("$PREFIX_V1-")) {
            return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
        }
        val body = compactUpper.removePrefix("$PREFIX_V1-").replace("-", "")
        if (body.length != EXPECTED_BASE32_LENGTH) {
            return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
        }
        val decoded = base32Decode(body) ?: return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
        return try {
            if (decoded.size != PAYLOAD_TOTAL_BYTES) {
                return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
            }
            if (decoded[0] != FORMAT_VERSION_V1) {
                return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
            }
            val rawKey = decoded.copyOfRange(1, 1 + RECOVERY_KEY_BYTES)
            val embeddedChecksum = decoded.copyOfRange(1 + RECOVERY_KEY_BYTES, PAYLOAD_TOTAL_BYTES)
            val expectedChecksum = computeChecksum(FORMAT_VERSION_V1, rawKey)
            if (!ByteArrayUtils.constantTimeEquals(embeddedChecksum, expectedChecksum)) {
                ByteArrayUtils.wipe(rawKey)
                return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
            }
            SecurityResult.Success(rawKey)
        } finally {
            ByteArrayUtils.wipe(decoded)
        }
    }

    fun deriveRecoveryKek(
        rawRecoveryKey: ByteArray,
        recoverySalt: ByteArray,
        vaultId: String
    ): SecurityResult<ByteArray> {
        if (rawRecoveryKey.size != RECOVERY_KEY_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidRecoveryKey)
        }
        if (recoverySalt.size < 16) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INVALID_RECOVERY_SALT"))
        }
        return hkdf.deriveDomainKey(
            masterKey = rawRecoveryKey,
            domain = VaultHkdf.KeyDomain.RECOVERY_KEK,
            contextId = vaultId,
            salt = recoverySalt,
            outputLengthBytes = VaultCryptoEngine.KEY_SIZE_BYTES
        )
    }

    private fun buildVersionedPayload(version: Byte, rawKey: ByteArray): ByteArray {
        val checksum = computeChecksum(version, rawKey)
        val out = ByteArray(PAYLOAD_TOTAL_BYTES)
        out[0] = version
        System.arraycopy(rawKey, 0, out, 1, RECOVERY_KEY_BYTES)
        System.arraycopy(checksum, 0, out, 1 + RECOVERY_KEY_BYTES, CHECKSUM_BYTES)
        return out
    }

    private fun computeChecksum(version: Byte, rawKey: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(version)
        digest.update(rawKey)
        return digest.digest().copyOfRange(0, CHECKSUM_BYTES)
    }

    private fun base32Encode(data: ByteArray): String {
        val output = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (byte in data) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val index = (buffer ushr (bitsLeft - 5)) and 0x1F
                bitsLeft -= 5
                output.append(BASE32_ALPHABET[index])
            }
        }
        if (bitsLeft > 0) {
            val index = (buffer shl (5 - bitsLeft)) and 0x1F
            output.append(BASE32_ALPHABET[index])
        }
        return output.toString()
    }

    private fun base32Decode(encoded: String): ByteArray? {
        val out = ByteArray((encoded.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var count = 0
        for (ch in encoded) {
            val value = BASE32_ALPHABET.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out[count++] = ((buffer ushr (bitsLeft - 8)) and 0xFF).toByte()
                bitsLeft -= 8
            }
        }
        return if (count == out.size) out else null
    }

    companion object {
        private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        private const val PREFIX_V1 = "VLT1"
        private const val FORMAT_VERSION_V1: Byte = 0x01
        const val RECOVERY_KEY_BYTES = 32
        private const val CHECKSUM_BYTES = 2
        private const val PAYLOAD_TOTAL_BYTES = 1 + RECOVERY_KEY_BYTES + CHECKSUM_BYTES // 35 bytes
        private const val EXPECTED_BASE32_LENGTH = 56 // 35 * 8 / 5 = 56
        const val EXPECTED_SEGMENT_COUNT = 14
        const val EXPECTED_SEGMENT_LENGTH = 4

        private val WHITESPACE_REGEX = Regex("[\\s\\u200B-\\u200F\\uFEFF]+")

        fun normalizeSegmentInput(raw: String): String {
            return toAsciiDigits(raw)
                .replace(WHITESPACE_REGEX, "")
                .replace("-", "")
                .uppercase(Locale.US)
        }

        fun extractSegments(formattedRecoveryKey: String): List<String> {
            val parts = toAsciiDigits(formattedRecoveryKey)
                .replace(WHITESPACE_REGEX, "")
                .uppercase(Locale.US)
                .split("-")
                .filter { it.isNotEmpty() }
            return if (parts.isNotEmpty() && parts[0] == PREFIX_V1) parts.drop(1) else emptyList()
        }

        private fun toAsciiDigits(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    in '۰'..'۹' -> sb.append(('0'.code + (ch - '۰')).toChar())
                    in '٠'..'٩' -> sb.append(('0'.code + (ch - '٠')).toChar())
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}

package com.example.core.common

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays

object ByteArrayUtils {

    private val secureRandom = SecureRandom()

    fun generateRandomBytes(length: Int): ByteArray {
        require(length > 0) { "Random length must be positive" }
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    /**
     * Best-effort zeroization of mutable byte arrays in JVM memory.
     * Note: JVM GC/JIT may still retain prior copies briefly; callers should
     * minimize copies and avoid immutable Strings for secret material.
     */
    fun wipe(vararg arrays: ByteArray?) {
        for (array in arrays) {
            if (array != null) {
                Arrays.fill(array, 0.toByte())
            }
        }
    }

    fun wipe(vararg chars: CharArray?) {
        for (array in chars) {
            if (array != null) {
                Arrays.fill(array, '\u0000')
            }
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        return MessageDigest.isEqual(a, b)
    }

    /**
     * Encodes a CharArray into UTF-8 bytes without creating an immutable String.
     * Caller MUST wipe the returned ByteArray after use.
     */
    fun charsToUtf8Bytes(chars: CharArray): ByteArray {
        val charBuffer = CharBuffer.wrap(chars)
        val byteBuffer: ByteBuffer = StandardCharsets.UTF_8.encode(charBuffer)
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        if (byteBuffer.hasArray()) {
            Arrays.fill(byteBuffer.array(), 0.toByte())
        }
        return bytes
    }

    fun toHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    fun fromHex(hex: String): ByteArray {
        val cleaned = hex.trim()
        require(cleaned.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(cleaned.length / 2) { index ->
            val hi = Character.digit(cleaned[index * 2], 16)
            val lo = Character.digit(cleaned[index * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character" }
            ((hi shl 4) or lo).toByte()
        }
    }
}

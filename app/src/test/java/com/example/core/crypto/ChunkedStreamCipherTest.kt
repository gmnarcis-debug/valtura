package com.example.core.crypto

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class ChunkedStreamCipherTest {

    private val streamCipher = ChunkedStreamCipher()

    @Test
    fun `multi-chunk large stream encrypts and decrypts cleanly`() = runTest {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val payloadSize = 260 * 1024 + 317 // > 4 chunks at 64 KiB, > 65 chunks at 4 KiB
        val plaintext = ByteArray(payloadSize) { idx -> ((idx * 31) and 0xFF).toByte() }

        val encryptedOut = ByteArrayOutputStream()
        val encRes = streamCipher.encryptStream(
            input = ByteArrayInputStream(plaintext),
            output = encryptedOut,
            masterKey = masterKey,
            chunkSize = 4096
        )
        assertTrue(encRes is SecurityResult.Success)
        val meta = (encRes as SecurityResult.Success).value
        assertEquals(payloadSize.toLong(), meta.totalPlaintextBytes)
        assertTrue(meta.totalChunks > 60)

        val decryptedOut = ByteArrayOutputStream()
        val decRes = streamCipher.decryptStream(
            input = ByteArrayInputStream(encryptedOut.toByteArray()),
            output = decryptedOut,
            masterKey = masterKey,
            expectedFileId = meta.fileId
        )
        assertTrue(decRes is SecurityResult.Success)
        assertArrayEquals(plaintext, decryptedOut.toByteArray())
    }

    @Test
    fun `empty stream encrypts and authenticates single final chunk`() = runTest {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val encryptedOut = ByteArrayOutputStream()
        val encRes = streamCipher.encryptStream(
            input = ByteArrayInputStream(ByteArray(0)),
            output = encryptedOut,
            masterKey = masterKey,
            chunkSize = 1024
        )
        assertTrue(encRes is SecurityResult.Success)
        assertEquals(1L, (encRes as SecurityResult.Success).value.totalChunks)

        val decryptedOut = ByteArrayOutputStream()
        val decRes = streamCipher.decryptStream(
            input = ByteArrayInputStream(encryptedOut.toByteArray()),
            output = decryptedOut,
            masterKey = masterKey
        )
        assertTrue(decRes is SecurityResult.Success)
        assertEquals(0, decryptedOut.size())
    }

    @Test
    fun `chunk reordering, truncation, and trailing append are detected`() = runTest {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val plaintext = ByteArray(3500) { it.toByte() } // 4 chunks at 1024 bytes
        val encryptedOut = ByteArrayOutputStream()

        val encRes = streamCipher.encryptStream(
            input = ByteArrayInputStream(plaintext),
            output = encryptedOut,
            masterKey = masterKey,
            chunkSize = 1024
        )
        assertTrue(encRes is SecurityResult.Success)
        val encryptedBytes = encryptedOut.toByteArray()

        // Parse header + frames so we can construct real chunk attacks
        val header = encryptedBytes.copyOfRange(0, ChunkedStreamCipher.HEADER_SIZE_BYTES)
        val frames = parseFrames(encryptedBytes.copyOfRange(ChunkedStreamCipher.HEADER_SIZE_BYTES, encryptedBytes.size))
        assertEquals(4, frames.size)

        // Attack 1: Swap chunk 0 and chunk 1 (reordering)
        val reordered = ByteArrayOutputStream().apply {
            write(header)
            writeFrame(this, frames[1])
            writeFrame(this, frames[0])
            writeFrame(this, frames[2])
            writeFrame(this, frames[3])
        }.toByteArray()
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            streamCipher.decryptStream(ByteArrayInputStream(reordered), ByteArrayOutputStream(), masterKey)
        )

        // Attack 2: Drop final chunk (truncation)
        val truncated = ByteArrayOutputStream().apply {
            write(header)
            writeFrame(this, frames[0])
            writeFrame(this, frames[1])
            writeFrame(this, frames[2])
        }.toByteArray()
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            streamCipher.decryptStream(ByteArrayInputStream(truncated), ByteArrayOutputStream(), masterKey)
        )

        // Attack 3: Append extra frame after final chunk
        val appended = ByteArrayOutputStream().apply {
            write(encryptedBytes)
            writeFrame(this, frames[0])
        }.toByteArray()
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            streamCipher.decryptStream(ByteArrayInputStream(appended), ByteArrayOutputStream(), masterKey)
        )

        // Attack 4: Wrong masterKey
        val wrongKey = ByteArrayUtils.generateRandomBytes(32)
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            streamCipher.decryptStream(ByteArrayInputStream(encryptedBytes), ByteArrayOutputStream(), wrongKey)
        )
    }

    private fun parseFrames(body: ByteArray): List<ByteArray> {
        val buf = ByteBuffer.wrap(body)
        val frames = mutableListOf<ByteArray>()
        while (buf.hasRemaining()) {
            val len = buf.int
            val frame = ByteArray(len)
            buf.get(frame)
            frames.add(frame)
        }
        return frames
    }

    private fun writeFrame(out: ByteArrayOutputStream, frame: ByteArray) {
        val lenBytes = ByteBuffer.allocate(4).putInt(frame.size).array()
        out.write(lenBytes)
        out.write(frame)
    }
}

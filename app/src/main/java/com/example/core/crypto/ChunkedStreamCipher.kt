package com.example.core.crypto

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * Chunked authenticated stream encryption for large vault media and files.
 *
 * Prevents loading large files completely into RAM by streaming fixed-size chunks.
 * Each chunk binds:
 * - formatVersion (1 byte)
 * - fileId (16 bytes)
 * - chunkIndex (8 bytes)
 * - isFinal (1 byte)
 * into AES-256-GCM AAD, detecting chunk reordering, deletion, truncation, or cross-file substitution.
 */
class ChunkedStreamCipher(
    private val cryptoEngine: VaultCryptoEngine = VaultCryptoEngine(),
    private val hkdf: VaultHkdf = VaultHkdf()
) {

    data class EncryptedStreamMetadata(
        val fileId: ByteArray,
        val chunkSize: Int,
        val totalChunks: Long,
        val totalPlaintextBytes: Long
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EncryptedStreamMetadata) return false
            return fileId.contentEquals(other.fileId) &&
                chunkSize == other.chunkSize &&
                totalChunks == other.totalChunks &&
                totalPlaintextBytes == other.totalPlaintextBytes
        }

        override fun hashCode(): Int {
            var result = fileId.contentHashCode()
            result = 31 * result + chunkSize
            result = 31 * result + totalChunks.hashCode()
            result = 31 * result + totalPlaintextBytes.hashCode()
            return result
        }
    }

    suspend fun encryptStream(
        input: InputStream,
        output: OutputStream,
        masterKey: ByteArray,
        fileId: ByteArray = ByteArrayUtils.generateRandomBytes(FILE_ID_SIZE_BYTES),
        chunkSize: Int = DEFAULT_CHUNK_SIZE_BYTES
    ): SecurityResult<EncryptedStreamMetadata> {
        if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        if (fileId.size != FILE_ID_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INVALID_FILE_ID"))
        }
        if (chunkSize !in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INVALID_CHUNK_SIZE"))
        }

        val fileKeyResult = hkdf.deriveDomainKey(
            masterKey = masterKey,
            domain = VaultHkdf.KeyDomain.FILE_STREAM,
            contextId = ByteArrayUtils.toHex(fileId)
        )
        val fileKey = when (fileKeyResult) {
            is SecurityResult.Success -> fileKeyResult.value
            is SecurityResult.Error -> return fileKeyResult
        }

        val buffer = ByteArray(chunkSize)
        var chunkIndex = 0L
        var totalPlaintextBytes = 0L

        return try {
            val dataOut = DataOutputStream(output)
            // Write 32-byte header: Magic(4) + Version(1) + ChunkSize(4) + FileId(16) + Reserved(7)
            dataOut.write(MAGIC_HEADER)
            dataOut.writeByte(FORMAT_VERSION_V1.toInt())
            dataOut.writeInt(chunkSize)
            dataOut.write(fileId)
            dataOut.write(ByteArray(RESERVED_HEADER_BYTES))

            // Read with 1-byte lookahead or buffered read so we know deterministically when EOF is reached
            var currentChunkBytes = readFullyUpTo(input, buffer)
            if (currentChunkBytes == 0) {
                // Empty file -> write single final authenticated 0-byte chunk
                val aad = buildChunkAad(FORMAT_VERSION_V1, fileId, 0L, isFinal = true)
                val enc = cryptoEngine.encrypt(ByteArray(0), fileKey, aad)
                when (enc) {
                    is SecurityResult.Error -> return enc
                    is SecurityResult.Success -> writeChunkFrame(dataOut, enc.value)
                }
                chunkIndex = 1L
            } else {
                while (currentChunkBytes > 0) {
                    currentCoroutineContext().ensureActive()
                    val nextBuffer = ByteArray(chunkSize)
                    val nextChunkBytes = readFullyUpTo(input, nextBuffer)
                    val isFinal = nextChunkBytes == 0

                    val plaintextChunk = if (currentChunkBytes == buffer.size) {
                        buffer
                    } else {
                        buffer.copyOf(currentChunkBytes)
                    }

                    val aad = buildChunkAad(FORMAT_VERSION_V1, fileId, chunkIndex, isFinal)
                    val enc = cryptoEngine.encrypt(plaintextChunk, fileKey, aad)
                    if (plaintextChunk !== buffer) {
                        ByteArrayUtils.wipe(plaintextChunk)
                    }
                    when (enc) {
                        is SecurityResult.Error -> {
                            ByteArrayUtils.wipe(nextBuffer)
                            return enc
                        }
                        is SecurityResult.Success -> writeChunkFrame(dataOut, enc.value)
                    }

                    totalPlaintextBytes += currentChunkBytes
                    chunkIndex++

                    if (isFinal) {
                        ByteArrayUtils.wipe(nextBuffer)
                        break
                    } else {
                        System.arraycopy(nextBuffer, 0, buffer, 0, nextChunkBytes)
                        ByteArrayUtils.wipe(nextBuffer)
                        currentChunkBytes = nextChunkBytes
                    }
                }
            }
            dataOut.flush()
            SecurityResult.Success(
                EncryptedStreamMetadata(
                    fileId = fileId.copyOf(),
                    chunkSize = chunkSize,
                    totalChunks = chunkIndex,
                    totalPlaintextBytes = totalPlaintextBytes
                )
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        } finally {
            ByteArrayUtils.wipe(fileKey, buffer)
        }
    }

    suspend fun decryptStream(
        input: InputStream,
        output: OutputStream,
        masterKey: ByteArray,
        expectedFileId: ByteArray? = null
    ): SecurityResult<EncryptedStreamMetadata> {
        if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        val dataIn = DataInputStream(input)
        val headerMagic = ByteArray(MAGIC_HEADER.size)
        val fileId = ByteArray(FILE_ID_SIZE_BYTES)
        val reserved = ByteArray(RESERVED_HEADER_BYTES)

        return try {
            dataIn.readFully(headerMagic)
            if (!headerMagic.contentEquals(MAGIC_HEADER)) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val version = dataIn.readByte()
            if (version != FORMAT_VERSION_V1) {
                return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
            }
            val chunkSize = dataIn.readInt()
            if (chunkSize !in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            dataIn.readFully(fileId)
            if (expectedFileId != null && !ByteArrayUtils.constantTimeEquals(fileId, expectedFileId)) {
                return SecurityResult.Error(SecurityError.AuthenticationFailed)
            }
            dataIn.readFully(reserved)

            val fileKeyResult = hkdf.deriveDomainKey(
                masterKey = masterKey,
                domain = VaultHkdf.KeyDomain.FILE_STREAM,
                contextId = ByteArrayUtils.toHex(fileId)
            )
            val fileKey = when (fileKeyResult) {
                is SecurityResult.Success -> fileKeyResult.value
                is SecurityResult.Error -> return fileKeyResult
            }

            try {
                var chunkIndex = 0L
                var totalPlaintextBytes = 0L
                var sawFinalChunk = false
                val maxEncryptedFrameSize =
                    VaultCryptoEngine.NONCE_SIZE_BYTES + chunkSize + VaultCryptoEngine.TAG_SIZE_BYTES

                while (true) {
                    currentCoroutineContext().ensureActive()
                    val firstByte = dataIn.read()
                    if (firstByte == -1) {
                        break
                    }
                    if (sawFinalChunk) {
                        // Trailing data (even 1..3 bytes) after final chunk indicates tampering/append attack
                        return SecurityResult.Error(SecurityError.AuthenticationFailed)
                    }
                    val b1 = dataIn.read()
                    val b2 = dataIn.read()
                    val b3 = dataIn.read()
                    if (b1 == -1 || b2 == -1 || b3 == -1) {
                        return SecurityResult.Error(SecurityError.CorruptedPayload)
                    }
                    val frameLength =
                        ((firstByte and 0xFF) shl 24) or
                            ((b1 and 0xFF) shl 16) or
                            ((b2 and 0xFF) shl 8) or
                            (b3 and 0xFF)
                    if (frameLength < VaultCryptoEngine.NONCE_SIZE_BYTES + VaultCryptoEngine.TAG_SIZE_BYTES ||
                        frameLength > maxEncryptedFrameSize
                    ) {
                        return SecurityResult.Error(SecurityError.CorruptedPayload)
                    }

                    val frameBytes = ByteArray(frameLength)
                    dataIn.readFully(frameBytes)
                    val nonce = frameBytes.copyOfRange(0, VaultCryptoEngine.NONCE_SIZE_BYTES)
                    val ciphertextWithTag = frameBytes.copyOfRange(
                        VaultCryptoEngine.NONCE_SIZE_BYTES,
                        frameBytes.size
                    )
                    val envelope = VaultCryptoEngine.EncryptedEnvelope(
                        version = version,
                        nonce = nonce,
                        ciphertextWithTag = ciphertextWithTag
                    )

                    // Determine if this chunk is final or non-final by authenticating with isFinal = false first,
                    // or checking EOF? Wait: never trust stream EOF alone! Try authenticating with isFinal=false;
                    // if we're actually at EOF or it's the final chunk, try isFinal=true.
                    // Because a valid stream has ONLY the last chunk encrypted with isFinal=true,
                    // if it decrypts with isFinal=true, we require immediate EOF right after.
                    val nonFinalAad = buildChunkAad(version, fileId, chunkIndex, isFinal = false)
                    val nonFinalAttempt = cryptoEngine.decrypt(envelope, fileKey, nonFinalAad)
                    val plaintext = when (nonFinalAttempt) {
                        is SecurityResult.Success -> nonFinalAttempt.value
                        is SecurityResult.Error -> {
                            val finalAad = buildChunkAad(version, fileId, chunkIndex, isFinal = true)
                            val finalAttempt = cryptoEngine.decrypt(envelope, fileKey, finalAad)
                            when (finalAttempt) {
                                is SecurityResult.Success -> {
                                    sawFinalChunk = true
                                    finalAttempt.value
                                }
                                is SecurityResult.Error -> return finalAttempt
                            }
                        }
                    }

                    try {
                        output.write(plaintext)
                        totalPlaintextBytes += plaintext.size
                    } finally {
                        ByteArrayUtils.wipe(plaintext)
                    }
                    chunkIndex++
                }

                if (!sawFinalChunk) {
                    // Truncated stream (missing final chunk)
                    return SecurityResult.Error(SecurityError.AuthenticationFailed)
                }

                output.flush()
                SecurityResult.Success(
                    EncryptedStreamMetadata(
                        fileId = fileId.copyOf(),
                        chunkSize = chunkSize,
                        totalChunks = chunkIndex,
                        totalPlaintextBytes = totalPlaintextBytes
                    )
                )
            } finally {
                ByteArrayUtils.wipe(fileKey)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: EOFException) {
            SecurityResult.Error(SecurityError.CorruptedPayload)
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    private fun readFullyUpTo(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    private fun writeChunkFrame(
        out: DataOutputStream,
        envelope: VaultCryptoEngine.EncryptedEnvelope
    ) {
        val frameSize = envelope.nonce.size + envelope.ciphertextWithTag.size
        out.writeInt(frameSize)
        out.write(envelope.nonce)
        out.write(envelope.ciphertextWithTag)
    }

    private fun buildChunkAad(
        version: Byte,
        fileId: ByteArray,
        chunkIndex: Long,
        isFinal: Boolean
    ): ByteArray {
        val buffer = ByteBuffer.allocate(1 + FILE_ID_SIZE_BYTES + Long.SIZE_BYTES + 1)
        buffer.put(version)
        buffer.put(fileId)
        buffer.putLong(chunkIndex)
        buffer.put(if (isFinal) 1.toByte() else 0.toByte())
        return buffer.array()
    }

    companion object {
        private val MAGIC_HEADER = "VLTR".toByteArray(StandardCharsets.US_ASCII)
        const val FORMAT_VERSION_V1: Byte = 0x01
        const val FILE_ID_SIZE_BYTES = 16
        private const val RESERVED_HEADER_BYTES = 7
        const val DEFAULT_CHUNK_SIZE_BYTES = 64 * 1024 // 64 KiB
        const val MIN_CHUNK_SIZE_BYTES = 1024 // 1 KiB (supports focused unit tests)
        const val MAX_CHUNK_SIZE_BYTES = 4 * 1024 * 1024 // 4 MiB
        const val HEADER_SIZE_BYTES = 32
    }
}

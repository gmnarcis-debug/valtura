package com.example.core.crypto

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityResult
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Random-access authenticated chunk reader for `.vltr` files written by [ChunkedStreamCipher].
 *
 * Security invariants:
 * - Never decrypts the full media file into RAM or writes plaintext to disk.
 * - Verifies `"VLTR"` header magic, format version, `chunkSize`, constant-time `fileId`,
 *   and exact expected `.vltr` file length on open (detecting truncation or appended bytes).
 * - Each accessed chunk is individually authenticated via AES-256-GCM with AAD binding
 *   `[formatVersion | fileId | chunkIndex | isFinal]`.
 * - Checks [isLeaseActive] before every read/seek and wipes [fileKey] + the single-chunk buffer on close.
 */
class VaultChunkedMediaReader(
    private val encryptedFile: File,
    private val manifest: VaultPayloadCodec.EncryptedFileManifestPayload,
    fileKey: ByteArray,
    private val cryptoEngine: VaultCryptoEngine = VaultCryptoEngine(),
    private val isLeaseActive: () -> Boolean = { true }
) : Closeable {

    private val localFileKey: ByteArray = fileKey.copyOf()
    private val closed = AtomicBoolean(false)
    private val lock = Any()

    private var raf: RandomAccessFile? = null
    private var cachedChunkIndex: Long = -1L
    private var cachedChunkPlaintext: ByteArray? = null

    val totalPlaintextBytes: Long = manifest.totalPlaintextBytes

    init {
        if (localFileKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            ByteArrayUtils.wipe(localFileKey)
            throw IOException("INVALID_FILE_KEY_LENGTH")
        }
        try {
            openAndValidateHeader()
        } catch (e: Exception) {
            close()
            if (e is IOException) throw e else throw IOException("VAULT_MEDIA_OPEN_FAILED", e)
        }
    }

    private fun openAndValidateHeader() {
        if (!isLeaseActive()) {
            throw IOException("VAULT_SESSION_INACTIVE")
        }
        if (manifest.chunkSize !in ChunkedStreamCipher.MIN_CHUNK_SIZE_BYTES..ChunkedStreamCipher.MAX_CHUNK_SIZE_BYTES ||
            manifest.totalChunks <= 0L ||
            manifest.totalPlaintextBytes < 0L
        ) {
            throw IOException("VAULT_INVALID_MANIFEST")
        }
        val expectedChunks = if (manifest.totalPlaintextBytes == 0L) {
            1L
        } else {
            ((manifest.totalPlaintextBytes - 1L) / manifest.chunkSize.toLong()) + 1L
        }
        if (manifest.totalChunks != expectedChunks) {
            throw IOException("VAULT_MANIFEST_CHUNK_MISMATCH")
        }
        if (!encryptedFile.exists() || !encryptedFile.isFile) {
            throw IOException("VAULT_BLOB_MISSING")
        }
        val expectedLength = expectedEncryptedFileLength(manifest)
        val channel = RandomAccessFile(encryptedFile, "r")
        raf = channel
        val actualLength = channel.length()
        if (actualLength != expectedLength) {
            throw IOException("VAULT_FILE_SIZE_MISMATCH")
        }
        val headerMagic = ByteArray(4)
        channel.readFully(headerMagic)
        if (!headerMagic.contentEquals(MAGIC_HEADER)) {
            throw IOException("VAULT_HEADER_MAGIC_MISMATCH")
        }
        val version = channel.readByte()
        if (version != ChunkedStreamCipher.FORMAT_VERSION_V1) {
            throw IOException("VAULT_UNSUPPORTED_VERSION")
        }
        val chunkSize = channel.readInt()
        if (chunkSize != manifest.chunkSize) {
            throw IOException("VAULT_CHUNK_SIZE_MISMATCH")
        }
        val headerFileId = ByteArray(ChunkedStreamCipher.FILE_ID_SIZE_BYTES)
        channel.readFully(headerFileId)
        if (!ByteArrayUtils.constantTimeEquals(headerFileId, manifest.fileId)) {
            throw IOException("VAULT_FILE_ID_MISMATCH")
        }
    }

    fun readAt(position: Long, destination: ByteArray, destOffset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position < 0L || destOffset < 0 || length < 0 || destOffset + length > destination.size) {
            throw IOException("INVALID_READ_BOUNDS")
        }
        synchronized(lock) {
            if (closed.get() || !isLeaseActive()) {
                wipeAndCloseInternal()
                throw IOException("VAULT_PLAYBACK_LOCKED")
            }
            if (position >= manifest.totalPlaintextBytes) {
                return -1
            }

            var totalRead = 0
            var cursor = position
            var outPos = destOffset
            val maxReadable = min(length.toLong(), manifest.totalPlaintextBytes - position).toInt()

            while (totalRead < maxReadable) {
                if (closed.get() || !isLeaseActive()) {
                    wipeAndCloseInternal()
                    throw IOException("VAULT_PLAYBACK_LOCKED")
                }
                val chunkIndex = cursor / manifest.chunkSize
                val offsetInChunk = (cursor % manifest.chunkSize).toInt()
                val chunkBytes = loadChunkLocked(chunkIndex)
                if (offsetInChunk >= chunkBytes.size) {
                    throw IOException("VAULT_CHUNK_SHORT_READ")
                }
                val toCopy = min(maxReadable - totalRead, chunkBytes.size - offsetInChunk)
                System.arraycopy(chunkBytes, offsetInChunk, destination, outPos, toCopy)
                totalRead += toCopy
                cursor += toCopy
                outPos += toCopy
            }
            return totalRead
        }
    }

    private fun loadChunkLocked(chunkIndex: Long): ByteArray {
        cachedChunkPlaintext?.let { existing ->
            if (cachedChunkIndex == chunkIndex) return existing
        }

        val channel = raf ?: throw IOException("VAULT_READER_CLOSED")
        if (chunkIndex < 0L || chunkIndex >= manifest.totalChunks) {
            throw IOException("VAULT_CHUNK_INDEX_OUT_OF_RANGE")
        }

        val frameOffset = chunkFileOffset(chunkIndex, manifest.chunkSize)
        val expectedPlaintextLen = expectedPlaintextSizeForChunk(chunkIndex, manifest)
        val expectedFrameLen =
            VaultCryptoEngine.NONCE_SIZE_BYTES + expectedPlaintextLen + VaultCryptoEngine.TAG_SIZE_BYTES

        channel.seek(frameOffset)
        val frameLength = channel.readInt()
        if (frameLength != expectedFrameLen) {
            throw IOException("VAULT_FRAME_LENGTH_TAMPERED")
        }

        val frameBytes = ByteArray(frameLength)
        channel.readFully(frameBytes)
        val nonce = frameBytes.copyOfRange(0, VaultCryptoEngine.NONCE_SIZE_BYTES)
        val ciphertextWithTag = frameBytes.copyOfRange(
            VaultCryptoEngine.NONCE_SIZE_BYTES,
            frameBytes.size
        )
        ByteArrayUtils.wipe(frameBytes)

        val isFinal = chunkIndex == manifest.totalChunks - 1L
        val aad = buildChunkAad(
            version = ChunkedStreamCipher.FORMAT_VERSION_V1,
            fileId = manifest.fileId,
            chunkIndex = chunkIndex,
            isFinal = isFinal
        )
        val envelope = VaultCryptoEngine.EncryptedEnvelope(
            version = ChunkedStreamCipher.FORMAT_VERSION_V1,
            nonce = nonce,
            ciphertextWithTag = ciphertextWithTag
        )
        val decrypted = when (val res = cryptoEngine.decrypt(envelope, localFileKey, aad)) {
            is SecurityResult.Success -> res.value
            is SecurityResult.Error -> throw IOException("VAULT_CHUNK_AUTH_FAILED")
        }
        if (decrypted.size != expectedPlaintextLen) {
            ByteArrayUtils.wipe(decrypted)
            throw IOException("VAULT_CHUNK_PLAINTEXT_SIZE_MISMATCH")
        }

        ByteArrayUtils.wipe(cachedChunkPlaintext)
        cachedChunkPlaintext = decrypted
        cachedChunkIndex = chunkIndex
        return decrypted
    }

    override fun close() {
        synchronized(lock) {
            wipeAndCloseInternal()
        }
    }

    private fun wipeAndCloseInternal() {
        closed.set(true)
        cachedChunkIndex = -1L
        ByteArrayUtils.wipe(cachedChunkPlaintext)
        cachedChunkPlaintext = null
        ByteArrayUtils.wipe(localFileKey)
        runCatching { raf?.close() }
        raf = null
    }

    private fun buildChunkAad(
        version: Byte,
        fileId: ByteArray,
        chunkIndex: Long,
        isFinal: Boolean
    ): ByteArray {
        val buffer = ByteBuffer.allocate(1 + ChunkedStreamCipher.FILE_ID_SIZE_BYTES + Long.SIZE_BYTES + 1)
        buffer.put(version)
        buffer.put(fileId)
        buffer.putLong(chunkIndex)
        buffer.put(if (isFinal) 1.toByte() else 0.toByte())
        return buffer.array()
    }

    companion object {
        private val MAGIC_HEADER = "VLTR".toByteArray(StandardCharsets.US_ASCII)
        private const val FRAME_OVERHEAD_BYTES =
            4L + VaultCryptoEngine.NONCE_SIZE_BYTES + VaultCryptoEngine.TAG_SIZE_BYTES

        fun chunkFileOffset(chunkIndex: Long, chunkSize: Int): Long {
            return ChunkedStreamCipher.HEADER_SIZE_BYTES.toLong() +
                chunkIndex * (chunkSize.toLong() + FRAME_OVERHEAD_BYTES)
        }

        fun expectedPlaintextSizeForChunk(
            chunkIndex: Long,
            manifest: VaultPayloadCodec.EncryptedFileManifestPayload
        ): Int {
            if (manifest.totalPlaintextBytes == 0L) return 0
            val isFinal = chunkIndex == manifest.totalChunks - 1L
            return if (!isFinal) {
                manifest.chunkSize
            } else {
                (manifest.totalPlaintextBytes - (manifest.totalChunks - 1L) * manifest.chunkSize.toLong()).toInt()
            }
        }

        fun expectedEncryptedFileLength(manifest: VaultPayloadCodec.EncryptedFileManifestPayload): Long {
            val fullChunks = (manifest.totalChunks - 1L).coerceAtLeast(0L)
            val lastPlaintextLen = expectedPlaintextSizeForChunk(manifest.totalChunks - 1L, manifest).toLong()
            return ChunkedStreamCipher.HEADER_SIZE_BYTES.toLong() +
                fullChunks * (manifest.chunkSize.toLong() + FRAME_OVERHEAD_BYTES) +
                (FRAME_OVERHEAD_BYTES + lastPlaintextLen)
        }
    }
}

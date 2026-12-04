package com.example.core.crypto

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * Versioned, deterministic binary payload codecs for encrypted Vaultora storage records.
 *
 * All sensitive fields (titles, descriptions, original filenames, MIME types, content sizes,
 * folder names, inline contents, and stream file manifests) are encoded here BEFORE AES-256-GCM
 * encryption, ensuring SQLite columns and filesystem paths never carry plaintext secrets.
 */
object VaultPayloadCodec {

    private val MAGIC_ITEM_METADATA = "VMET".toByteArray(StandardCharsets.US_ASCII)
    private val MAGIC_FOLDER_METADATA = "VFLD".toByteArray(StandardCharsets.US_ASCII)
    private val MAGIC_INLINE_CONTENT = "VCNT".toByteArray(StandardCharsets.US_ASCII)
    private val MAGIC_FILE_MANIFEST = "VMNF".toByteArray(StandardCharsets.US_ASCII)

    const val SCHEMA_VERSION_1 = 1
    const val INLINE_KIND_UTF8_TEXT = 1
    const val INLINE_KIND_BINARY = 2

    private const val MAX_TITLE_BYTES = 4 * 1024
    private const val MAX_DESCRIPTION_BYTES = 32 * 1024
    private const val MAX_FILENAME_BYTES = 1024
    private const val MAX_MIME_BYTES = 256
    private const val MAX_EXTRA_ATTR_COUNT = 64
    private const val MAX_ATTR_ENTRY_BYTES = 4 * 1024
    private const val MAX_INLINE_CONTENT_BYTES = 4 * 1024 * 1024 // 4 MiB ceiling for DB inline
    private const val MAX_RELATIVE_PATH_BYTES = 512

    data class ItemMetadataPayload(
        val schemaVersion: Int = SCHEMA_VERSION_1,
        val trueItemType: Int,
        val title: String,
        val description: String = "",
        val originalFileName: String? = null,
        val mimeType: String? = null,
        val contentSizeBytes: Long = 0L,
        val sensitiveCreatedAtMs: Long,
        val sensitiveUpdatedAtMs: Long,
        val extraAttributes: Map<String, String> = emptyMap()
    )

    data class FolderMetadataPayload(
        val schemaVersion: Int = SCHEMA_VERSION_1,
        val name: String,
        val description: String = ""
    )

    data class InlineContentPayload(
        val schemaVersion: Int = SCHEMA_VERSION_1,
        val contentKind: Int,
        val payloadBytes: ByteArray
    ) {
        fun wipe() {
            ByteArrayUtils.wipe(payloadBytes)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is InlineContentPayload) return false
            return schemaVersion == other.schemaVersion &&
                contentKind == other.contentKind &&
                payloadBytes.contentEquals(other.payloadBytes)
        }

        override fun hashCode(): Int {
            var result = schemaVersion
            result = 31 * result + contentKind
            result = 31 * result + payloadBytes.contentHashCode()
            return result
        }
    }

    data class EncryptedFileManifestPayload(
        val schemaVersion: Int = SCHEMA_VERSION_1,
        val fileId: ByteArray,
        val relativeEncryptedPath: String,
        val chunkSize: Int,
        val totalChunks: Long,
        val totalPlaintextBytes: Long,
        val plaintextSha256: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EncryptedFileManifestPayload) return false
            return schemaVersion == other.schemaVersion &&
                fileId.contentEquals(other.fileId) &&
                relativeEncryptedPath == other.relativeEncryptedPath &&
                chunkSize == other.chunkSize &&
                totalChunks == other.totalChunks &&
                totalPlaintextBytes == other.totalPlaintextBytes &&
                plaintextSha256.contentEquals(other.plaintextSha256)
        }

        override fun hashCode(): Int {
            var result = schemaVersion
            result = 31 * result + fileId.contentHashCode()
            result = 31 * result + relativeEncryptedPath.hashCode()
            result = 31 * result + chunkSize
            result = 31 * result + totalChunks.hashCode()
            result = 31 * result + totalPlaintextBytes.hashCode()
            result = 31 * result + plaintextSha256.contentHashCode()
            return result
        }
    }

    fun encodeItemMetadata(payload: ItemMetadataPayload): SecurityResult<ByteArray> {
        if (payload.schemaVersion != SCHEMA_VERSION_1) {
            return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
        }
        if (payload.extraAttributes.size > MAX_EXTRA_ATTR_COUNT) {
            return SecurityResult.Error(SecurityError.ValidationFailed("TOO_MANY_ATTRIBUTES"))
        }
        return try {
            val baos = ByteArrayOutputStream()
            val out = DataOutputStream(baos)
            out.write(MAGIC_ITEM_METADATA)
            out.writeInt(payload.schemaVersion)
            out.writeInt(payload.trueItemType)
            writeBoundedString(out, payload.title, MAX_TITLE_BYTES)
            writeBoundedString(out, payload.description, MAX_DESCRIPTION_BYTES)
            writeNullableBoundedString(out, payload.originalFileName, MAX_FILENAME_BYTES)
            writeNullableBoundedString(out, payload.mimeType, MAX_MIME_BYTES)
            out.writeLong(payload.contentSizeBytes)
            out.writeLong(payload.sensitiveCreatedAtMs)
            out.writeLong(payload.sensitiveUpdatedAtMs)
            val sortedEntries = payload.extraAttributes.entries.sortedBy { it.key }
            out.writeInt(sortedEntries.size)
            for ((k, v) in sortedEntries) {
                writeBoundedString(out, k, MAX_ATTR_ENTRY_BYTES)
                writeBoundedString(out, v, MAX_ATTR_ENTRY_BYTES)
            }
            out.flush()
            SecurityResult.Success(baos.toByteArray())
        } catch (e: IllegalArgumentException) {
            SecurityResult.Error(SecurityError.ValidationFailed(e.message ?: "INVALID_METADATA"))
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun decodeItemMetadata(bytes: ByteArray): SecurityResult<ItemMetadataPayload> {
        return try {
            val inp = DataInputStream(ByteArrayInputStream(bytes))
            val magic = ByteArray(4)
            inp.readFully(magic)
            if (!magic.contentEquals(MAGIC_ITEM_METADATA)) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val version = inp.readInt()
            if (version != SCHEMA_VERSION_1) {
                return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
            }
            val trueType = inp.readInt()
            val title = readBoundedString(inp, MAX_TITLE_BYTES)
            val description = readBoundedString(inp, MAX_DESCRIPTION_BYTES)
            val originalFileName = readNullableBoundedString(inp, MAX_FILENAME_BYTES)
            val mimeType = readNullableBoundedString(inp, MAX_MIME_BYTES)
            val contentSizeBytes = inp.readLong()
            if (contentSizeBytes < 0L) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val sensitiveCreatedAtMs = inp.readLong()
            val sensitiveUpdatedAtMs = inp.readLong()
            val attrCount = inp.readInt()
            if (attrCount !in 0..MAX_EXTRA_ATTR_COUNT) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val attrs = LinkedHashMap<String, String>(attrCount)
            repeat(attrCount) {
                val k = readBoundedString(inp, MAX_ATTR_ENTRY_BYTES)
                val v = readBoundedString(inp, MAX_ATTR_ENTRY_BYTES)
                attrs[k] = v
            }
            if (inp.available() != 0) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            SecurityResult.Success(
                ItemMetadataPayload(
                    schemaVersion = version,
                    trueItemType = trueType,
                    title = title,
                    description = description,
                    originalFileName = originalFileName,
                    mimeType = mimeType,
                    contentSizeBytes = contentSizeBytes,
                    sensitiveCreatedAtMs = sensitiveCreatedAtMs,
                    sensitiveUpdatedAtMs = sensitiveUpdatedAtMs,
                    extraAttributes = attrs
                )
            )
        } catch (_: Exception) {
            SecurityResult.Error(SecurityError.CorruptedPayload)
        }
    }

    fun encodeFolderMetadata(payload: FolderMetadataPayload): SecurityResult<ByteArray> {
        if (payload.schemaVersion != SCHEMA_VERSION_1) {
            return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
        }
        return try {
            val baos = ByteArrayOutputStream()
            val out = DataOutputStream(baos)
            out.write(MAGIC_FOLDER_METADATA)
            out.writeInt(payload.schemaVersion)
            writeBoundedString(out, payload.name, MAX_TITLE_BYTES)
            writeBoundedString(out, payload.description, MAX_DESCRIPTION_BYTES)
            out.flush()
            SecurityResult.Success(baos.toByteArray())
        } catch (e: IllegalArgumentException) {
            SecurityResult.Error(SecurityError.ValidationFailed(e.message ?: "INVALID_FOLDER"))
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun decodeFolderMetadata(bytes: ByteArray): SecurityResult<FolderMetadataPayload> {
        return try {
            val inp = DataInputStream(ByteArrayInputStream(bytes))
            val magic = ByteArray(4)
            inp.readFully(magic)
            if (!magic.contentEquals(MAGIC_FOLDER_METADATA)) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val version = inp.readInt()
            if (version != SCHEMA_VERSION_1) {
                return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
            }
            val name = readBoundedString(inp, MAX_TITLE_BYTES)
            val description = readBoundedString(inp, MAX_DESCRIPTION_BYTES)
            if (inp.available() != 0) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            SecurityResult.Success(
                FolderMetadataPayload(
                    schemaVersion = version,
                    name = name,
                    description = description
                )
            )
        } catch (_: Exception) {
            SecurityResult.Error(SecurityError.CorruptedPayload)
        }
    }

    fun encodeInlineContent(payload: InlineContentPayload): SecurityResult<ByteArray> {
        if (payload.schemaVersion != SCHEMA_VERSION_1) {
            return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
        }
        if (payload.payloadBytes.size > MAX_INLINE_CONTENT_BYTES) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INLINE_CONTENT_TOO_LARGE"))
        }
        return try {
            val baos = ByteArrayOutputStream(16 + payload.payloadBytes.size)
            val out = DataOutputStream(baos)
            out.write(MAGIC_INLINE_CONTENT)
            out.writeInt(payload.schemaVersion)
            out.writeInt(payload.contentKind)
            out.writeInt(payload.payloadBytes.size)
            out.write(payload.payloadBytes)
            out.flush()
            SecurityResult.Success(baos.toByteArray())
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun decodeInlineContent(bytes: ByteArray): SecurityResult<InlineContentPayload> {
        return try {
            val inp = DataInputStream(ByteArrayInputStream(bytes))
            val magic = ByteArray(4)
            inp.readFully(magic)
            if (!magic.contentEquals(MAGIC_INLINE_CONTENT)) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val version = inp.readInt()
            if (version != SCHEMA_VERSION_1) {
                return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
            }
            val kind = inp.readInt()
            val len = inp.readInt()
            if (len !in 0..MAX_INLINE_CONTENT_BYTES) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val payloadBytes = ByteArray(len)
            inp.readFully(payloadBytes)
            if (inp.available() != 0) {
                ByteArrayUtils.wipe(payloadBytes)
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            SecurityResult.Success(
                InlineContentPayload(
                    schemaVersion = version,
                    contentKind = kind,
                    payloadBytes = payloadBytes
                )
            )
        } catch (_: Exception) {
            SecurityResult.Error(SecurityError.CorruptedPayload)
        }
    }

    fun encodeFileManifest(payload: EncryptedFileManifestPayload): SecurityResult<ByteArray> {
        if (payload.schemaVersion != SCHEMA_VERSION_1) {
            return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
        }
        if (payload.fileId.size != ChunkedStreamCipher.FILE_ID_SIZE_BYTES ||
            payload.plaintextSha256.size != 32 ||
            payload.totalChunks <= 0L ||
            payload.totalPlaintextBytes < 0L
        ) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INVALID_FILE_MANIFEST"))
        }
        return try {
            val baos = ByteArrayOutputStream()
            val out = DataOutputStream(baos)
            out.write(MAGIC_FILE_MANIFEST)
            out.writeInt(payload.schemaVersion)
            out.writeInt(payload.fileId.size)
            out.write(payload.fileId)
            writeBoundedString(out, payload.relativeEncryptedPath, MAX_RELATIVE_PATH_BYTES)
            out.writeInt(payload.chunkSize)
            out.writeLong(payload.totalChunks)
            out.writeLong(payload.totalPlaintextBytes)
            out.writeInt(payload.plaintextSha256.size)
            out.write(payload.plaintextSha256)
            out.flush()
            SecurityResult.Success(baos.toByteArray())
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    fun decodeFileManifest(bytes: ByteArray): SecurityResult<EncryptedFileManifestPayload> {
        return try {
            val inp = DataInputStream(ByteArrayInputStream(bytes))
            val magic = ByteArray(4)
            inp.readFully(magic)
            if (!magic.contentEquals(MAGIC_FILE_MANIFEST)) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val version = inp.readInt()
            if (version != SCHEMA_VERSION_1) {
                return SecurityResult.Error(SecurityError.UnsupportedFormatVersion)
            }
            val fileIdLen = inp.readInt()
            if (fileIdLen != ChunkedStreamCipher.FILE_ID_SIZE_BYTES) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val fileId = ByteArray(fileIdLen)
            inp.readFully(fileId)
            val relativeEncryptedPath = readBoundedString(inp, MAX_RELATIVE_PATH_BYTES)
            val chunkSize = inp.readInt()
            val totalChunks = inp.readLong()
            val totalPlaintextBytes = inp.readLong()
            val hashLen = inp.readInt()
            if (hashLen != 32 || totalChunks <= 0L || totalPlaintextBytes < 0L ||
                chunkSize !in ChunkedStreamCipher.MIN_CHUNK_SIZE_BYTES..ChunkedStreamCipher.MAX_CHUNK_SIZE_BYTES
            ) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val expectedChunks = if (totalPlaintextBytes == 0L) {
                1L
            } else {
                ((totalPlaintextBytes - 1L) / chunkSize.toLong()) + 1L
            }
            if (totalChunks != expectedChunks) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            val sha256 = ByteArray(hashLen)
            inp.readFully(sha256)
            if (inp.available() != 0) {
                return SecurityResult.Error(SecurityError.CorruptedPayload)
            }
            SecurityResult.Success(
                EncryptedFileManifestPayload(
                    schemaVersion = version,
                    fileId = fileId,
                    relativeEncryptedPath = relativeEncryptedPath,
                    chunkSize = chunkSize,
                    totalChunks = totalChunks,
                    totalPlaintextBytes = totalPlaintextBytes,
                    plaintextSha256 = sha256
                )
            )
        } catch (_: Exception) {
            SecurityResult.Error(SecurityError.CorruptedPayload)
        }
    }

    private fun writeBoundedString(out: DataOutputStream, value: String, maxBytes: Int) {
        val utf8 = value.toByteArray(StandardCharsets.UTF_8)
        require(utf8.size <= maxBytes) { "STRING_EXCEEDS_MAX_BYTES" }
        out.writeInt(utf8.size)
        out.write(utf8)
    }

    private fun writeNullableBoundedString(out: DataOutputStream, value: String?, maxBytes: Int) {
        if (value == null) {
            out.writeBoolean(false)
        } else {
            out.writeBoolean(true)
            writeBoundedString(out, value, maxBytes)
        }
    }

    private fun readBoundedString(inp: DataInputStream, maxBytes: Int): String {
        val len = inp.readInt()
        require(len in 0..maxBytes) { "INVALID_STRING_LENGTH" }
        val buf = ByteArray(len)
        inp.readFully(buf)
        return String(buf, StandardCharsets.UTF_8)
    }

    private fun readNullableBoundedString(inp: DataInputStream, maxBytes: Int): String? {
        val present = inp.readBoolean()
        return if (present) readBoundedString(inp, maxBytes) else null
    }
}

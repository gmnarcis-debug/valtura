package com.example.data.storage

import android.content.Context
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultPayloadCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Manages encrypted binary blob files inside app-private internal storage.
 *
 * Security invariants:
 * - Files live strictly in `filesDir/vaultora_blobs/` with random UUID names (never original names).
 * - Writes occur to a `.tmp` file first and atomically move to `.vltr` only after authenticated
 *   stream encryption finishes without cancellation or I/O error.
 * - Large streams are hashed incrementally via SHA-256 while streaming through [ChunkedStreamCipher],
 *   never buffering the entire file in RAM.
 */
class VaultEncryptedFileStore(
    private val appContext: Context,
    private val streamCipher: ChunkedStreamCipher
) {

    private fun blobsDirectory(): File {
        val dir = File(appContext.filesDir, BLOB_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            runCatching { noMedia.createNewFile() }
        }
        return dir
    }

    fun resolveBlobFile(relativeEncryptedPath: String): File? {
        val normalized = relativeEncryptedPath.trim()
        if (normalized.isEmpty() || normalized.contains('/') || normalized.contains('\\') || normalized.contains("..")) {
            return null
        }
        val dir = blobsDirectory()
        val candidate = File(dir, normalized)
        return if (candidate.parentFile?.canonicalPath == dir.canonicalPath) candidate else null
    }

    suspend fun writeEncryptedStream(
        input: InputStream,
        masterKey: ByteArray,
        chunkSize: Int = ChunkedStreamCipher.DEFAULT_CHUNK_SIZE_BYTES
    ): SecurityResult<VaultPayloadCodec.EncryptedFileManifestPayload> {
        val dir = blobsDirectory()
        val randomStem = UUID.randomUUID().toString()
        val finalName = "blob_${randomStem}.vltr"
        val tempFile = File(dir, "tmp_${randomStem}.tmp")
        val finalFile = File(dir, finalName)
        val fileId = ByteArrayUtils.generateRandomBytes(ChunkedStreamCipher.FILE_ID_SIZE_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")

        return try {
            currentCoroutineContext().ensureActive()
            val hashingInput = HashingInputStream(BufferedInputStream(input), digest)
            val encryptResult = FileOutputStream(tempFile).use { fos ->
                BufferedOutputStream(fos).use { bos ->
                    val res = streamCipher.encryptStream(
                        input = hashingInput,
                        output = bos,
                        masterKey = masterKey,
                        fileId = fileId,
                        chunkSize = chunkSize
                    )
                    if (res is SecurityResult.Success) {
                        bos.flush()
                        fos.fd.sync()
                    }
                    res
                }
            }

            currentCoroutineContext().ensureActive()

            when (encryptResult) {
                is SecurityResult.Error -> {
                    tempFile.delete()
                    encryptResult
                }
                is SecurityResult.Success -> {
                    val meta = encryptResult.value
                    val renamed = tempFile.renameTo(finalFile)
                    if (!renamed) {
                        tempFile.copyTo(finalFile, overwrite = true)
                        tempFile.delete()
                    }
                    SecurityResult.Success(
                        VaultPayloadCodec.EncryptedFileManifestPayload(
                            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                            fileId = meta.fileId,
                            relativeEncryptedPath = finalName,
                            chunkSize = meta.chunkSize,
                            totalChunks = meta.totalChunks,
                            totalPlaintextBytes = meta.totalPlaintextBytes,
                            plaintextSha256 = digest.digest()
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            finalFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            finalFile.delete()
            SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
        } finally {
            ByteArrayUtils.wipe(fileId)
        }
    }

    suspend fun readDecryptedStream(
        manifest: VaultPayloadCodec.EncryptedFileManifestPayload,
        masterKey: ByteArray,
        output: OutputStream
    ): SecurityResult<Long> {
        val file = resolveBlobFile(manifest.relativeEncryptedPath)
            ?: return SecurityResult.Error(SecurityError.CorruptedPayload)
        if (!file.exists() || !file.isFile) {
            return SecurityResult.Error(SecurityError.IntegrityCheckFailed)
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val hashingOutput = HashingOutputStream(output, digest)

        return try {
            currentCoroutineContext().ensureActive()
            val decryptResult = FileInputStream(file).use { fis ->
                BufferedInputStream(fis).use { bis ->
                    streamCipher.decryptStream(
                        input = bis,
                        output = hashingOutput,
                        masterKey = masterKey,
                        expectedFileId = manifest.fileId
                    )
                }
            }
            when (decryptResult) {
                is SecurityResult.Error -> decryptResult
                is SecurityResult.Success -> {
                    val streamMeta = decryptResult.value
                    val actualHash = digest.digest()
                    val matchesMeta =
                        streamMeta.chunkSize == manifest.chunkSize &&
                            streamMeta.totalChunks == manifest.totalChunks &&
                            streamMeta.totalPlaintextBytes == manifest.totalPlaintextBytes &&
                            ByteArrayUtils.constantTimeEquals(actualHash, manifest.plaintextSha256)
                    if (!matchesMeta) {
                        SecurityResult.Error(SecurityError.IntegrityCheckFailed)
                    } else {
                        SecurityResult.Success(streamMeta.totalPlaintextBytes)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SecurityResult.Error(SecurityError.IntegrityCheckFailed)
        }
    }

    suspend fun verifyEncryptedStreamIntegrity(
        manifest: VaultPayloadCodec.EncryptedFileManifestPayload,
        masterKey: ByteArray
    ): SecurityResult<Boolean> {
        val file = resolveBlobFile(manifest.relativeEncryptedPath)
            ?: return SecurityResult.Success(false)
        if (!file.exists() || !file.isFile) {
            return SecurityResult.Success(false)
        }
        val nullSink = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        return when (readDecryptedStream(manifest, masterKey, nullSink)) {
            is SecurityResult.Success -> SecurityResult.Success(true)
            is SecurityResult.Error -> SecurityResult.Success(false)
        }
    }

    fun deleteEncryptedBlob(relativeEncryptedPath: String): Boolean {
        val file = resolveBlobFile(relativeEncryptedPath) ?: return false
        return if (file.exists()) file.delete() else true
    }

    fun listEncryptedBlobNames(): List<String> {
        val dir = blobsDirectory()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".vltr") }
            ?.map { it.name }
            ?: emptyList()
    }

    fun calculateEncryptedStorageBytes(): Long {
        val dir = blobsDirectory()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".vltr") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun openRandomAccessReader(
        manifest: VaultPayloadCodec.EncryptedFileManifestPayload,
        fileKey: ByteArray,
        cryptoEngine: com.example.core.crypto.VaultCryptoEngine,
        isLeaseActive: () -> Boolean
    ): com.example.core.crypto.VaultChunkedMediaReader {
        val file = resolveBlobFile(manifest.relativeEncryptedPath)
            ?: throw java.io.IOException("INVALID_BLOB_PATH")
        return com.example.core.crypto.VaultChunkedMediaReader(
            encryptedFile = file,
            manifest = manifest,
            fileKey = fileKey,
            cryptoEngine = cryptoEngine,
            isLeaseActive = isLeaseActive
        )
    }

    fun ephemeralPdfDirectory(): File {
        val dir = File(appContext.cacheDir, CACHE_PDF_EPHEMERAL_SUBDIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun ephemeralShareDirectory(): File {
        val dir = File(appContext.cacheDir, CACHE_SHARE_EPHEMERAL_SUBDIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun cleanupEphemeralPdfCache() {
        runCatching {
            val pdfDir = File(appContext.cacheDir, CACHE_PDF_EPHEMERAL_SUBDIR)
            if (pdfDir.exists()) {
                pdfDir.deleteRecursively()
            }
        }
    }

    fun cleanupEphemeralShareCache() {
        runCatching {
            val shareDir = File(appContext.cacheDir, CACHE_SHARE_EPHEMERAL_SUBDIR)
            if (shareDir.exists()) {
                shareDir.deleteRecursively()
            }
        }
    }

    fun cleanupCacheAndStaleTempFiles(includeShareCache: Boolean = true) {
        runCatching {
            val dir = blobsDirectory()
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".tmp")) {
                    file.delete()
                }
            }
        }
        runCatching {
            val tmpCacheDir = File(appContext.cacheDir, CACHE_TEMP_SUBDIR)
            if (tmpCacheDir.exists()) {
                tmpCacheDir.deleteRecursively()
            }
        }
        cleanupEphemeralPdfCache()
        if (includeShareCache) {
            cleanupEphemeralShareCache()
        }
    }

    private class HashingInputStream(
        input: InputStream,
        private val digest: MessageDigest
    ) : FilterInputStream(input) {
        override fun read(): Int {
            val b = super.read()
            if (b != -1) {
                digest.update(b.toByte())
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) {
                digest.update(b, off, count)
            }
            return count
        }
    }

    private class HashingOutputStream(
        output: OutputStream,
        private val digest: MessageDigest
    ) : FilterOutputStream(output) {
        override fun write(b: Int) {
            digest.update(b.toByte())
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len > 0) {
                digest.update(b, off, len)
            }
            out.write(b, off, len)
        }
    }

    companion object {
        const val BLOB_DIR_NAME = "vaultora_blobs"
        const val CACHE_TEMP_SUBDIR = "vault_tmp"
        const val CACHE_PDF_EPHEMERAL_SUBDIR = "vault_pdf_ephemeral"
        const val CACHE_SHARE_EPHEMERAL_SUBDIR = "vault_share_ephemeral"
    }
}

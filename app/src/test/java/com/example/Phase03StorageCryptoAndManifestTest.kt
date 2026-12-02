package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.crypto.VaultPayloadCodec
import com.example.data.storage.VaultEncryptedFileStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03StorageCryptoAndManifestTest {

    private lateinit var context: Context
    private val cryptoEngine = VaultCryptoEngine()
    private val hkdf = VaultHkdf()
    private val streamCipher = ChunkedStreamCipher(cryptoEngine, hkdf)
    private lateinit var fileStore: VaultEncryptedFileStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        fileStore = VaultEncryptedFileStore(context, streamCipher)
    }

    @After
    fun tearDown() {
        File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).deleteRecursively()
        File(context.cacheDir, VaultEncryptedFileStore.CACHE_TEMP_SUBDIR).deleteRecursively()
    }

    @Test
    fun `payload codecs round-trip cleanly and reject invalid magic version and bounds`() {
        val meta = VaultPayloadCodec.ItemMetadataPayload(
            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
            trueItemType = 1,
            title = "سند محرمانه مالی",
            description = "یادداشت رمزنگاری‌شده",
            originalFileName = "secret_statement.pdf",
            mimeType = "application/pdf",
            contentSizeBytes = 12345L,
            sensitiveCreatedAtMs = 1000L,
            sensitiveUpdatedAtMs = 2000L,
            extraAttributes = mapOf("tag" to "bank")
        )
        val encodedMeta = (VaultPayloadCodec.encodeItemMetadata(meta) as SecurityResult.Success).value
        val decodedMeta = VaultPayloadCodec.decodeItemMetadata(encodedMeta)
        assertEquals(SecurityResult.Success(meta), decodedMeta)

        // Corrupt magic
        val badMagic = encodedMeta.copyOf().also { it[0] = 'X'.code.toByte() }
        assertEquals(
            SecurityResult.Error(SecurityError.CorruptedPayload),
            VaultPayloadCodec.decodeItemMetadata(badMagic)
        )

        // Unsupported version
        val badVersion = encodedMeta.copyOf().also { it[7] = 99 }
        assertEquals(
            SecurityResult.Error(SecurityError.UnsupportedFormatVersion),
            VaultPayloadCodec.decodeItemMetadata(badVersion)
        )

        // Folder codec
        val folder = VaultPayloadCodec.FolderMetadataPayload(name = "اسناد شخصی", description = "محرمانه")
        val encFolder = (VaultPayloadCodec.encodeFolderMetadata(folder) as SecurityResult.Success).value
        assertEquals(SecurityResult.Success(folder), VaultPayloadCodec.decodeFolderMetadata(encFolder))

        // Inline content codec
        val inline = VaultPayloadCodec.InlineContentPayload(
            contentKind = VaultPayloadCodec.INLINE_KIND_UTF8_TEXT,
            payloadBytes = "محتوای حساس".toByteArray(StandardCharsets.UTF_8)
        )
        val encInline = (VaultPayloadCodec.encodeInlineContent(inline) as SecurityResult.Success).value
        assertEquals(SecurityResult.Success(inline), VaultPayloadCodec.decodeInlineContent(encInline))
    }

    @Test
    fun `per-item metadata and content encryption uses distinct nonces domain separation and AAD binding`() {
        val masterKey = ByteArray(32) { (it + 7).toByte() }
        val vaultId = "vault-a"
        val itemId = "item-123"

        val metaKey = (hkdf.deriveDomainKey(masterKey, VaultHkdf.KeyDomain.ITEM_METADATA, "$vaultId:$itemId") as SecurityResult.Success).value
        val contentKey = (hkdf.deriveDomainKey(masterKey, VaultHkdf.KeyDomain.ITEM_CONTENT, "$vaultId:$itemId") as SecurityResult.Success).value
        assertFalse(metaKey.contentEquals(contentKey))

        val plaintext = "اطلاعات بسیار محرمانه والتورا".toByteArray(StandardCharsets.UTF_8)
        val aad = "vaultora:v2:item-meta:$vaultId:$itemId:1:1".toByteArray(StandardCharsets.UTF_8)

        val enc1 = (cryptoEngine.encrypt(plaintext, metaKey, aad) as SecurityResult.Success).value
        val enc2 = (cryptoEngine.encrypt(plaintext, metaKey, aad) as SecurityResult.Success).value
        // Distinct 96-bit random nonces
        assertFalse(enc1.nonce.contentEquals(enc2.nonce))
        assertNotEquals(enc1, enc2)

        // Wrong domain key fails
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            cryptoEngine.decrypt(enc1, contentKey, aad)
        )

        // Wrong AAD fails
        val wrongAad = "vaultora:v2:item-meta:$vaultId:other-item:1:1".toByteArray(StandardCharsets.UTF_8)
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            cryptoEngine.decrypt(enc1, metaKey, wrongAad)
        )

        // Tampered ciphertext fails
        val tamperedCt = enc1.toByteArray().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte() }
        assertEquals(
            SecurityResult.Error(SecurityError.AuthenticationFailed),
            cryptoEngine.decryptFromBytes(tamperedCt, metaKey, aad)
        )

        // Unsupported envelope version fails
        val badEnvelopeVer = enc1.toByteArray().also { it[0] = 0x7F }
        assertEquals(
            SecurityResult.Error(SecurityError.UnsupportedFormatVersion),
            cryptoEngine.decryptFromBytes(badEnvelopeVer, metaKey, aad)
        )
    }

    @Test
    fun `encrypted stream file store enforces manifest sha256 chunk counts and opaque filenames`() = runTest {
        val masterKey = ByteArray(32) { (it * 3 + 1).toByte() }
        // 150 KiB test stream with 4 KiB chunks -> 38 chunks
        val originalBytes = ByteArray(150 * 1024) { ((it * 31) and 0xFF).toByte() }

        val manifest = (fileStore.writeEncryptedStream(
            input = ByteArrayInputStream(originalBytes),
            masterKey = masterKey,
            chunkSize = 4096
        ) as SecurityResult.Success).value

        assertEquals(150L * 1024L, manifest.totalPlaintextBytes)
        assertEquals(38L, manifest.totalChunks)
        assertTrue(manifest.relativeEncryptedPath.startsWith("blob_"))
        assertTrue(manifest.relativeEncryptedPath.endsWith(".vltr"))

        val resolved = fileStore.resolveBlobFile(manifest.relativeEncryptedPath)!!
        assertTrue(resolved.exists())

        // Verify streaming integrity check passes without loading full plaintext in memory
        assertEquals(
            SecurityResult.Success(true),
            fileStore.verifyEncryptedStreamIntegrity(manifest, masterKey)
        )

        // Round-trip decrypt matches original byte-for-byte
        val out = ByteArrayOutputStream()
        val decRes = fileStore.readDecryptedStream(manifest, masterKey, out)
        assertEquals(SecurityResult.Success(150L * 1024L), decRes)
        assertArrayEquals(originalBytes, out.toByteArray())

        // Tamper manifest totalChunks -> fails integrity
        val badChunkManifest = manifest.copy(totalChunks = manifest.totalChunks + 1L)
        assertEquals(
            SecurityResult.Error(SecurityError.IntegrityCheckFailed),
            fileStore.readDecryptedStream(badChunkManifest, masterKey, ByteArrayOutputStream())
        )
        assertEquals(
            SecurityResult.Success(false),
            fileStore.verifyEncryptedStreamIntegrity(badChunkManifest, masterKey)
        )

        // Tamper SHA-256 -> fails integrity
        val badHashManifest = manifest.copy(
            plaintextSha256 = manifest.plaintextSha256.copyOf().also { it[0] = (it[0].toInt() xor 0x55).toByte() }
        )
        assertEquals(
            SecurityResult.Error(SecurityError.IntegrityCheckFailed),
            fileStore.readDecryptedStream(badHashManifest, masterKey, ByteArrayOutputStream())
        )

        // Tamper underlying encrypted file byte -> fails integrity
        val fileBytes = resolved.readBytes()
        fileBytes[fileBytes.size - 10] = (fileBytes[fileBytes.size - 10].toInt() xor 0xFF).toByte()
        resolved.writeBytes(fileBytes)
        assertEquals(
            SecurityResult.Success(false),
            fileStore.verifyEncryptedStreamIntegrity(manifest, masterKey)
        )

        // Delete blob and verify cleanup
        assertTrue(fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath))
        assertFalse(resolved.exists())
    }

    @Test
    fun `cache and stale temp file cleanup removes leftovers safely`() {
        val tmpDir = File(context.cacheDir, VaultEncryptedFileStore.CACHE_TEMP_SUBDIR).apply { mkdirs() }
        val leakedCache = File(tmpDir, "temp_preview.dat").apply { writeText("temp") }
        val blobDir = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).apply { mkdirs() }
        val staleTmp = File(blobDir, "tmp_incomplete.tmp").apply { writeText("partial") }

        fileStore.cleanupCacheAndStaleTempFiles()

        assertFalse(leakedCache.exists())
        assertFalse(staleTmp.exists())
    }
}

package com.example.data.repository

import androidx.room.withTransaction
import com.example.core.common.ByteArrayUtils
import com.example.core.common.DispatchersProvider
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultChunkedMediaReader
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.crypto.VaultPayloadCodec
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.dao.VaultFolderDao
import com.example.data.database.dao.VaultItemSkeletonDao
import com.example.data.database.entity.VaultFolderEntity
import com.example.data.database.entity.VaultItemSkeletonEntity
import com.example.data.storage.VaultEncryptedFileStore
import com.example.domain.model.FileManifestSummary
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemMetadata
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaReadLease
import com.example.domain.repository.VaultStorageRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

class VaultStorageRepositoryImpl(
    private val database: VaultDatabase,
    private val itemDao: VaultItemSkeletonDao,
    private val folderDao: VaultFolderDao,
    private val fileStore: VaultEncryptedFileStore,
    private val cryptoEngine: VaultCryptoEngine,
    private val hkdf: VaultHkdf,
    private val sessionManager: VaultSessionManager,
    private val dispatchers: DispatchersProvider
) : VaultStorageRepository {

    private val storageWriteMutex = Mutex()
    private val _changeVersion = MutableStateFlow(0L)
    private val activeMediaLeases = CopyOnWriteArraySet<VaultMediaReadLease>()

    fun invalidateAllMediaLeases() {
        val snapshot = activeMediaLeases.toList()
        activeMediaLeases.clear()
        snapshot.forEach { lease ->
            runCatching { lease.invalidate() }
        }
    }

    private fun invalidateLeasesForItems(itemIds: Collection<String>) {
        if (itemIds.isEmpty()) return
        val idSet = itemIds.toHashSet()
        val matching = activeMediaLeases.filter { it.itemId in idSet }
        matching.forEach { lease ->
            runCatching { lease.invalidate() }
        }
    }

    /**
     * Safely prunes unreferenced `.vltr` blobs (e.g., leftovers from an OS kill between file
     * write and DB transaction commit) ONLY while unlocked and ONLY when every active DB
     * stream manifest decrypts cleanly so tampered/unreadable manifests never trigger deletion.
     */
    suspend fun reconcileOrphanEncryptedBlobs(): Int {
        val result = runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                storageWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    val allItems = withContext(dispatchers.io) { itemDao.getAllActiveItems(vaultId) }
                    val referencedNames = HashSet<String>()
                    for (item in allItems) {
                        if (StorageMode.fromCode(item.storageMode) == StorageMode.FILE_BACKED_STREAM &&
                            item.encryptedManifestBlob != null
                        ) {
                            when (val manifestRes = decryptFileManifest(item, masterKey)) {
                                is SecurityResult.Success -> referencedNames.add(manifestRes.value.relativeEncryptedPath)
                                is SecurityResult.Error -> return@withLock SecurityResult.Success(0)
                            }
                        }
                    }
                    val pruned = withContext(dispatchers.io) {
                        var count = 0
                        fileStore.listEncryptedBlobNames().forEach { name ->
                            if (!referencedNames.contains(name) && fileStore.deleteEncryptedBlob(name)) {
                                count++
                            }
                        }
                        count
                    }
                    SecurityResult.Success(pruned)
                }
            }
        }
        return (result as? SecurityResult.Success)?.value ?: 0
    }

    override fun observeStorageChangeVersion(): Flow<Long> = _changeVersion.asStateFlow()

    override suspend fun createTextItem(
        title: String,
        content: String,
        description: String,
        folderId: String?,
        itemType: VaultItemType,
        extraAttributes: Map<String, String>
    ): SecurityResult<VaultItemDetail> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_TITLE"))
        }
        val cleanDesc = description.trim()
        val contentUtf8 = content.toByteArray(StandardCharsets.UTF_8)

        return try {
            runSessionGuarded { vaultId, masterKey ->
                withContext(dispatchers.default) {
                    storageWriteMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        if (folderId != null) {
                            val folder = withContext(dispatchers.io) { folderDao.getActiveById(folderId) }
                            if (folder == null || folder.vaultId != vaultId) {
                                return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                            }
                        }

                        val itemId = UUID.randomUUID().toString()
                        val now = System.currentTimeMillis()
                        val formatVersion = VaultItemSkeletonEntity.CURRENT_FORMAT_VERSION
                        val cryptoVersion = VaultItemSkeletonEntity.CURRENT_CRYPTO_VERSION
                        val storageMode = VaultItemSkeletonEntity.STORAGE_MODE_INLINE_ENCRYPTED

                        val metadataPayload = VaultPayloadCodec.ItemMetadataPayload(
                            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                            trueItemType = itemType.code,
                            title = cleanTitle,
                            description = cleanDesc,
                            originalFileName = null,
                            mimeType = "text/plain; charset=utf-8",
                            contentSizeBytes = contentUtf8.size.toLong(),
                            sensitiveCreatedAtMs = now,
                            sensitiveUpdatedAtMs = now,
                            extraAttributes = extraAttributes
                        )
                        val inlinePayload = VaultPayloadCodec.InlineContentPayload(
                            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                            contentKind = VaultPayloadCodec.INLINE_KIND_UTF8_TEXT,
                            payloadBytes = contentUtf8.copyOf()
                        )

                        val encodedMeta = when (val r = VaultPayloadCodec.encodeItemMetadata(metadataPayload)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> {
                                inlinePayload.wipe()
                                return@withLock r
                            }
                        }
                        val encodedContent = when (val r = VaultPayloadCodec.encodeInlineContent(inlinePayload)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(encodedMeta)
                                inlinePayload.wipe()
                                return@withLock r
                            }
                        }
                        inlinePayload.wipe()

                        val metaKey = when (val k = deriveItemMetadataKey(masterKey, vaultId, itemId, formatVersion)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(encodedMeta, encodedContent)
                                return@withLock k
                            }
                        }
                        val contentKey = when (val k = deriveItemContentKey(masterKey, vaultId, itemId)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(metaKey, encodedMeta, encodedContent)
                                return@withLock k
                            }
                        }

                        try {
                            currentCoroutineContext().ensureActive()
                            val metaAad = buildItemMetadataAad(vaultId, itemId, itemType.code, formatVersion, cryptoVersion)
                            val contentAad = buildItemContentAad(vaultId, itemId, storageMode, formatVersion, cryptoVersion)

                            val encMeta = when (val r = cryptoEngine.encryptToBytes(encodedMeta, metaKey, metaAad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withLock r
                            }
                            val encContent = when (val r = cryptoEngine.encryptToBytes(encodedContent, contentKey, contentAad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withLock r
                            }

                            val entity = VaultItemSkeletonEntity(
                                itemId = itemId,
                                vaultId = vaultId,
                                itemType = itemType.code,
                                formatVersion = formatVersion,
                                encryptedMetadataBlob = encMeta,
                                createdAtEpochMs = now,
                                updatedAtEpochMs = now,
                                folderId = folderId,
                                storageMode = storageMode,
                                cryptoVersion = cryptoVersion,
                                encryptedContentBlob = encContent,
                                encryptedManifestBlob = null,
                                isDeleted = false,
                                deletedAtEpochMs = null
                            )

                            withContext(dispatchers.io) {
                                database.withTransaction {
                                    currentCoroutineContext().ensureActive()
                                    itemDao.upsertItem(entity)
                                }
                            }
                            bumpChangeVersion()
                            SecurityResult.Success(
                                VaultItemDetail(
                                    summary = entityToSummary(entity, metadataPayload),
                                    inlineTextContent = content,
                                    inlineBinaryContent = null,
                                    fileManifest = null
                                )
                            )
                        } finally {
                            ByteArrayUtils.wipe(metaKey, contentKey, encodedMeta, encodedContent)
                        }
                    }
                }
            }
        } finally {
            ByteArrayUtils.wipe(contentUtf8)
        }
    }

    override suspend fun createStreamFileItem(
        title: String,
        description: String,
        originalFileName: String?,
        mimeType: String?,
        folderId: String?,
        itemType: VaultItemType,
        extraAttributes: Map<String, String>,
        inputStreamProvider: () -> InputStream
    ): SecurityResult<VaultItemSummary> = createMediaFileItem(
        title = title,
        description = description,
        originalFileName = originalFileName,
        mimeType = mimeType,
        folderId = folderId,
        itemType = itemType,
        extraAttributes = extraAttributes,
        thumbnailBytes = null,
        inputStreamProvider = inputStreamProvider
    )

    override suspend fun createMediaFileItem(
        title: String,
        description: String,
        originalFileName: String?,
        mimeType: String?,
        folderId: String?,
        itemType: VaultItemType,
        extraAttributes: Map<String, String>,
        thumbnailBytes: ByteArray?,
        inputStreamProvider: () -> InputStream
    ): SecurityResult<VaultItemSummary> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            ByteArrayUtils.wipe(thumbnailBytes)
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_TITLE"))
        }
        val cleanDesc = description.trim()

        return try {
            runSessionGuarded { vaultId, masterKey ->
                withContext(dispatchers.default) {
                    storageWriteMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        if (folderId != null) {
                            val folder = withContext(dispatchers.io) { folderDao.getActiveById(folderId) }
                            if (folder == null || folder.vaultId != vaultId) {
                                return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                            }
                        }

                        val itemId = UUID.randomUUID().toString()
                        val now = System.currentTimeMillis()
                        val formatVersion = VaultItemSkeletonEntity.CURRENT_FORMAT_VERSION
                        val cryptoVersion = VaultItemSkeletonEntity.CURRENT_CRYPTO_VERSION
                        val storageMode = VaultItemSkeletonEntity.STORAGE_MODE_FILE_BACKED_STREAM

                        val manifestPayload = withContext(dispatchers.io) {
                            inputStreamProvider().use { stream ->
                                fileStore.writeEncryptedStream(
                                    input = stream,
                                    masterKey = masterKey
                                )
                            }
                        }
                        val manifest = when (manifestPayload) {
                            is SecurityResult.Success -> manifestPayload.value
                            is SecurityResult.Error -> return@withLock manifestPayload
                        }

                        val metadataPayload = VaultPayloadCodec.ItemMetadataPayload(
                            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                            trueItemType = itemType.code,
                            title = cleanTitle,
                            description = cleanDesc,
                            originalFileName = originalFileName?.trim()?.takeIf { it.isNotEmpty() },
                            mimeType = mimeType?.trim()?.takeIf { it.isNotEmpty() },
                            contentSizeBytes = manifest.totalPlaintextBytes,
                            sensitiveCreatedAtMs = now,
                            sensitiveUpdatedAtMs = now,
                            extraAttributes = extraAttributes
                        )

                        val encodedMeta = when (val r = VaultPayloadCodec.encodeItemMetadata(metadataPayload)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> {
                                fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                                return@withLock r
                            }
                        }
                        val encodedManifest = when (val r = VaultPayloadCodec.encodeFileManifest(manifest)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(encodedMeta)
                                fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                                return@withLock r
                            }
                        }

                        var encodedThumb: ByteArray? = null
                        if (thumbnailBytes != null && thumbnailBytes.isNotEmpty()) {
                            val thumbInline = VaultPayloadCodec.InlineContentPayload(
                                schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                                contentKind = VaultPayloadCodec.INLINE_KIND_BINARY,
                                payloadBytes = thumbnailBytes.copyOf()
                            )
                            val thumbEncRes = VaultPayloadCodec.encodeInlineContent(thumbInline)
                            thumbInline.wipe()
                            when (thumbEncRes) {
                                is SecurityResult.Success -> encodedThumb = thumbEncRes.value
                                is SecurityResult.Error -> {
                                    ByteArrayUtils.wipe(encodedMeta, encodedManifest)
                                    fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                                    return@withLock thumbEncRes
                                }
                            }
                        }

                        val metaKey = when (val k = deriveItemMetadataKey(masterKey, vaultId, itemId, formatVersion)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(encodedMeta, encodedManifest, encodedThumb)
                                fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                                return@withLock k
                            }
                        }
                        val manifestKey = when (val k = deriveFileManifestKey(masterKey, vaultId, itemId)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(metaKey, encodedMeta, encodedManifest, encodedThumb)
                                fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                                return@withLock k
                            }
                        }
                        val thumbKey = if (encodedThumb != null) {
                            when (val k = deriveItemContentKey(masterKey, vaultId, itemId)) {
                                is SecurityResult.Success -> k.value
                                is SecurityResult.Error -> {
                                    ByteArrayUtils.wipe(metaKey, manifestKey, encodedMeta, encodedManifest, encodedThumb)
                                    fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                                    return@withLock k
                                }
                            }
                        } else {
                            null
                        }

                        var dbCommitted = false
                        try {
                            currentCoroutineContext().ensureActive()
                            val metaAad = buildItemMetadataAad(vaultId, itemId, itemType.code, formatVersion, cryptoVersion)
                            val manifestAad = buildFileManifestAad(vaultId, itemId, formatVersion, cryptoVersion)

                            val encMeta = when (val r = cryptoEngine.encryptToBytes(encodedMeta, metaKey, metaAad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withLock r
                            }
                            val encManifest = when (val r = cryptoEngine.encryptToBytes(encodedManifest, manifestKey, manifestAad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withLock r
                            }
                            val encThumb = if (encodedThumb != null && thumbKey != null) {
                                val thumbAad = buildItemContentAad(vaultId, itemId, storageMode, formatVersion, cryptoVersion)
                                when (val r = cryptoEngine.encryptToBytes(encodedThumb, thumbKey, thumbAad)) {
                                    is SecurityResult.Success -> r.value
                                    is SecurityResult.Error -> return@withLock r
                                }
                            } else {
                                null
                            }

                            val entity = VaultItemSkeletonEntity(
                                itemId = itemId,
                                vaultId = vaultId,
                                itemType = itemType.code,
                                formatVersion = formatVersion,
                                encryptedMetadataBlob = encMeta,
                                createdAtEpochMs = now,
                                updatedAtEpochMs = now,
                                folderId = folderId,
                                storageMode = storageMode,
                                cryptoVersion = cryptoVersion,
                                encryptedContentBlob = encThumb,
                                encryptedManifestBlob = encManifest,
                                isDeleted = false,
                                deletedAtEpochMs = null
                            )

                            withContext(dispatchers.io) {
                                database.withTransaction {
                                    currentCoroutineContext().ensureActive()
                                    itemDao.upsertItem(entity)
                                }
                            }
                            dbCommitted = true
                            bumpChangeVersion()
                            SecurityResult.Success(entityToSummary(entity, metadataPayload))
                        } finally {
                            if (!dbCommitted) {
                                fileStore.deleteEncryptedBlob(manifest.relativeEncryptedPath)
                            }
                            ByteArrayUtils.wipe(metaKey, manifestKey, thumbKey, encodedMeta, encodedManifest, encodedThumb)
                        }
                    }
                }
            }
        } finally {
            ByteArrayUtils.wipe(thumbnailBytes)
        }
    }

    override suspend fun getItem(itemId: String): SecurityResult<VaultItemDetail> =
        runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                currentCoroutineContext().ensureActive()
                val entity = withContext(dispatchers.io) { itemDao.getById(itemId) }
                    ?: return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                if (entity.vaultId != vaultId) {
                    return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                }

                val metadataPayload = when (val metaRes = decryptItemMetadata(entity, masterKey)) {
                    is SecurityResult.Success -> metaRes.value
                    is SecurityResult.Error -> return@withContext metaRes
                }
                val summary = entityToSummary(entity, metadataPayload)

                when (StorageMode.fromCode(entity.storageMode)) {
                    StorageMode.LEGACY_SKELETON -> {
                        SecurityResult.Success(
                            VaultItemDetail(
                                summary = summary,
                                inlineTextContent = metadataPayload.description.takeIf { it.isNotEmpty() },
                                inlineBinaryContent = null,
                                fileManifest = null
                            )
                        )
                    }
                    StorageMode.INLINE_ENCRYPTED -> {
                        val contentBlob = entity.encryptedContentBlob
                            ?: return@withContext SecurityResult.Error(SecurityError.CorruptedPayload)
                        val contentKey = when (val k = deriveItemContentKey(masterKey, vaultId, itemId)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> return@withContext k
                        }
                        val aad = buildItemContentAad(
                            vaultId = vaultId,
                            itemId = itemId,
                            storageMode = entity.storageMode,
                            formatVersion = entity.formatVersion,
                            cryptoVersion = entity.cryptoVersion
                        )
                        val decryptedContentBytes = try {
                            when (val r = cryptoEngine.decryptFromBytes(contentBlob, contentKey, aad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withContext r
                            }
                        } finally {
                            ByteArrayUtils.wipe(contentKey)
                        }

                        val decodedInline = try {
                            when (val r = VaultPayloadCodec.decodeInlineContent(decryptedContentBytes)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withContext r
                            }
                        } finally {
                            ByteArrayUtils.wipe(decryptedContentBytes)
                        }

                        if (decodedInline.contentKind == VaultPayloadCodec.INLINE_KIND_UTF8_TEXT) {
                            val text = String(decodedInline.payloadBytes, StandardCharsets.UTF_8)
                            decodedInline.wipe()
                            SecurityResult.Success(
                                VaultItemDetail(
                                    summary = summary,
                                    inlineTextContent = text,
                                    inlineBinaryContent = null,
                                    fileManifest = null
                                )
                            )
                        } else {
                            SecurityResult.Success(
                                VaultItemDetail(
                                    summary = summary,
                                    inlineTextContent = null,
                                    inlineBinaryContent = decodedInline.payloadBytes,
                                    fileManifest = null
                                )
                            )
                        }
                    }
                    StorageMode.FILE_BACKED_STREAM -> {
                        val manifest = when (val m = decryptFileManifest(entity, masterKey)) {
                            is SecurityResult.Success -> m.value
                            is SecurityResult.Error -> return@withContext m
                        }
                        val thumbBytes = if (entity.encryptedContentBlob != null) {
                            when (val t = decryptThumbnailBlob(entity, masterKey)) {
                                is SecurityResult.Success -> t.value
                                is SecurityResult.Error -> return@withContext t
                            }
                        } else {
                            null
                        }
                        SecurityResult.Success(
                            VaultItemDetail(
                                summary = summary,
                                inlineTextContent = null,
                                inlineBinaryContent = thumbBytes,
                                fileManifest = FileManifestSummary(
                                    chunkSize = manifest.chunkSize,
                                    totalChunks = manifest.totalChunks,
                                    totalPlaintextBytes = manifest.totalPlaintextBytes
                                )
                            )
                        )
                    }
                }
            }
        }

    override suspend fun getItemThumbnail(itemId: String): SecurityResult<ByteArray?> =
        runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                currentCoroutineContext().ensureActive()
                val entity = withContext(dispatchers.io) { itemDao.getById(itemId) }
                    ?: return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                if (entity.vaultId != vaultId) {
                    return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                }
                if (entity.encryptedContentBlob == null ||
                    StorageMode.fromCode(entity.storageMode) != StorageMode.FILE_BACKED_STREAM
                ) {
                    return@withContext SecurityResult.Success(null)
                }
                decryptThumbnailBlob(entity, masterKey)
            }
        }

    override suspend fun decryptFileItemToStream(
        itemId: String,
        output: OutputStream
    ): SecurityResult<Long> = runSessionGuarded { vaultId, masterKey ->
        withContext(dispatchers.default) {
            currentCoroutineContext().ensureActive()
            val entity = withContext(dispatchers.io) { itemDao.getById(itemId) }
                ?: return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
            if (entity.vaultId != vaultId) {
                return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
            }
            if (StorageMode.fromCode(entity.storageMode) != StorageMode.FILE_BACKED_STREAM) {
                return@withContext SecurityResult.Error(SecurityError.ValidationFailed("NOT_STREAM_ITEM"))
            }

            // Authenticate metadata too so metadata tampering blocks stream access
            when (val metaRes = decryptItemMetadata(entity, masterKey)) {
                is SecurityResult.Error -> return@withContext metaRes
                is SecurityResult.Success -> Unit
            }

            val manifest = when (val m = decryptFileManifest(entity, masterKey)) {
                is SecurityResult.Success -> m.value
                is SecurityResult.Error -> return@withContext m
            }

            withContext(dispatchers.io) {
                fileStore.readDecryptedStream(manifest, masterKey, output)
            }
        }
    }

    override suspend fun openMediaReadLease(itemId: String): SecurityResult<VaultMediaReadLease> =
        runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                currentCoroutineContext().ensureActive()
                val entity = withContext(dispatchers.io) { itemDao.getById(itemId) }
                    ?: return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                if (entity.vaultId != vaultId) {
                    return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                }
                if (StorageMode.fromCode(entity.storageMode) != StorageMode.FILE_BACKED_STREAM) {
                    return@withContext SecurityResult.Error(SecurityError.ValidationFailed("NOT_STREAM_ITEM"))
                }

                val meta = when (val metaRes = decryptItemMetadata(entity, masterKey)) {
                    is SecurityResult.Success -> metaRes.value
                    is SecurityResult.Error -> return@withContext metaRes
                }
                val manifest = when (val m = decryptFileManifest(entity, masterKey)) {
                    is SecurityResult.Success -> m.value
                    is SecurityResult.Error -> return@withContext m
                }
                val expectedGeneration = sessionManager.currentGeneration()
                if (!sessionManager.isUnlocked()) {
                    return@withContext SecurityResult.Error(SecurityError.VaultLocked)
                }

                val fileKey = when (
                    val k = hkdf.deriveDomainKey(
                        masterKey = masterKey,
                        domain = VaultHkdf.KeyDomain.FILE_STREAM,
                        contextId = ByteArrayUtils.toHex(manifest.fileId)
                    )
                ) {
                    is SecurityResult.Success -> k.value
                    is SecurityResult.Error -> return@withContext k
                }

                // Validate header & exact encrypted file size immediately on lease open
                val validationTestReader = try {
                    withContext(dispatchers.io) {
                        fileStore.openRandomAccessReader(
                            manifest = manifest,
                            fileKey = fileKey,
                            cryptoEngine = cryptoEngine,
                            isLeaseActive = {
                                sessionManager.isUnlocked() &&
                                    sessionManager.currentGeneration() == expectedGeneration
                            }
                        )
                    }
                } catch (_: Exception) {
                    ByteArrayUtils.wipe(fileKey)
                    return@withContext SecurityResult.Error(SecurityError.IntegrityCheckFailed)
                }
                validationTestReader.close()

                val lease = ManagedMediaReadLease(
                    itemId = itemId,
                    mimeType = meta.mimeType ?: "application/octet-stream",
                    originalFileName = meta.originalFileName,
                    manifest = manifest,
                    derivedFileKey = fileKey,
                    expectedSessionGeneration = expectedGeneration
                )
                activeMediaLeases.add(lease)
                SecurityResult.Success(lease)
            }
        }

    override suspend fun getItems(
        folderId: String?,
        includeAllFolders: Boolean
    ): SecurityResult<List<VaultItemSummary>> = runSessionGuarded { vaultId, masterKey ->
        withContext(dispatchers.default) {
            currentCoroutineContext().ensureActive()
            val entities = withContext(dispatchers.io) {
                when {
                    includeAllFolders -> itemDao.getAllActiveItems(vaultId)
                    folderId == null -> itemDao.getActiveRootItems(vaultId)
                    else -> itemDao.getActiveItemsInFolder(vaultId, folderId)
                }
            }
            val summaries = ArrayList<VaultItemSummary>(entities.size)
            for (entity in entities) {
                currentCoroutineContext().ensureActive()
                val meta = when (val r = decryptItemMetadata(entity, masterKey)) {
                    is SecurityResult.Success -> r.value
                    is SecurityResult.Error -> return@withContext r
                }
                summaries.add(entityToSummary(entity, meta))
            }
            SecurityResult.Success(summaries)
        }
    }

    override suspend fun updateTextItem(
        itemId: String,
        title: String,
        content: String,
        description: String,
        folderId: String?,
        extraAttributes: Map<String, String>
    ): SecurityResult<VaultItemDetail> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_TITLE"))
        }
        val cleanDesc = description.trim()
        val contentUtf8 = content.toByteArray(StandardCharsets.UTF_8)

        return try {
            runSessionGuarded { vaultId, masterKey ->
                withContext(dispatchers.default) {
                    storageWriteMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        val existing = withContext(dispatchers.io) { itemDao.getById(itemId) }
                            ?: return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                        if (existing.vaultId != vaultId) {
                            return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                        }
                        if (StorageMode.fromCode(existing.storageMode) == StorageMode.FILE_BACKED_STREAM) {
                            return@withLock SecurityResult.Error(SecurityError.ValidationFailed("CANNOT_UPDATE_STREAM_AS_TEXT"))
                        }

                        if (folderId != null) {
                            val folder = withContext(dispatchers.io) { folderDao.getActiveById(folderId) }
                            if (folder == null || folder.vaultId != vaultId) {
                                return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                            }
                        }

                        val oldMeta = when (val r = decryptItemMetadata(existing, masterKey)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> return@withLock r
                        }

                        val now = System.currentTimeMillis()
                        val formatVersion = VaultItemSkeletonEntity.CURRENT_FORMAT_VERSION
                        val cryptoVersion = VaultItemSkeletonEntity.CURRENT_CRYPTO_VERSION
                        val storageMode = VaultItemSkeletonEntity.STORAGE_MODE_INLINE_ENCRYPTED

                        val newMetaPayload = VaultPayloadCodec.ItemMetadataPayload(
                            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                            trueItemType = oldMeta.trueItemType,
                            title = cleanTitle,
                            description = cleanDesc,
                            originalFileName = oldMeta.originalFileName,
                            mimeType = oldMeta.mimeType ?: "text/plain; charset=utf-8",
                            contentSizeBytes = contentUtf8.size.toLong(),
                            sensitiveCreatedAtMs = oldMeta.sensitiveCreatedAtMs,
                            sensitiveUpdatedAtMs = now,
                            extraAttributes = extraAttributes.ifEmpty { oldMeta.extraAttributes }
                        )
                        val newInlinePayload = VaultPayloadCodec.InlineContentPayload(
                            schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                            contentKind = VaultPayloadCodec.INLINE_KIND_UTF8_TEXT,
                            payloadBytes = contentUtf8.copyOf()
                        )

                        val encodedMeta = when (val r = VaultPayloadCodec.encodeItemMetadata(newMetaPayload)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> {
                                newInlinePayload.wipe()
                                return@withLock r
                            }
                        }
                        val encodedContent = when (val r = VaultPayloadCodec.encodeInlineContent(newInlinePayload)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(encodedMeta)
                                newInlinePayload.wipe()
                                return@withLock r
                            }
                        }
                        newInlinePayload.wipe()

                        val metaKey = when (val k = deriveItemMetadataKey(masterKey, vaultId, itemId, formatVersion)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(encodedMeta, encodedContent)
                                return@withLock k
                            }
                        }
                        val contentKey = when (val k = deriveItemContentKey(masterKey, vaultId, itemId)) {
                            is SecurityResult.Success -> k.value
                            is SecurityResult.Error -> {
                                ByteArrayUtils.wipe(metaKey, encodedMeta, encodedContent)
                                return@withLock k
                            }
                        }

                        try {
                            currentCoroutineContext().ensureActive()
                            val metaAad = buildItemMetadataAad(vaultId, itemId, oldMeta.trueItemType, formatVersion, cryptoVersion)
                            val contentAad = buildItemContentAad(vaultId, itemId, storageMode, formatVersion, cryptoVersion)

                            val encMeta = when (val r = cryptoEngine.encryptToBytes(encodedMeta, metaKey, metaAad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withLock r
                            }
                            val encContent = when (val r = cryptoEngine.encryptToBytes(encodedContent, contentKey, contentAad)) {
                                is SecurityResult.Success -> r.value
                                is SecurityResult.Error -> return@withLock r
                            }

                            val updatedEntity = existing.copy(
                                itemType = oldMeta.trueItemType,
                                formatVersion = formatVersion,
                                encryptedMetadataBlob = encMeta,
                                updatedAtEpochMs = now,
                                folderId = folderId,
                                storageMode = storageMode,
                                cryptoVersion = cryptoVersion,
                                encryptedContentBlob = encContent
                            )

                            withContext(dispatchers.io) {
                                database.withTransaction {
                                    currentCoroutineContext().ensureActive()
                                    itemDao.upsertItem(updatedEntity)
                                }
                            }
                            bumpChangeVersion()
                            SecurityResult.Success(
                                VaultItemDetail(
                                    summary = entityToSummary(updatedEntity, newMetaPayload),
                                    inlineTextContent = content,
                                    inlineBinaryContent = null,
                                    fileManifest = null
                                )
                            )
                        } finally {
                            ByteArrayUtils.wipe(metaKey, contentKey, encodedMeta, encodedContent)
                        }
                    }
                }
            }
        } finally {
            ByteArrayUtils.wipe(contentUtf8)
        }
    }

    override suspend fun updateItemMetadata(
        itemId: String,
        title: String,
        description: String,
        folderId: String?,
        extraAttributes: Map<String, String>?
    ): SecurityResult<VaultItemSummary> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_TITLE"))
        }
        val cleanDesc = description.trim()

        return runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                storageWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    val existing = withContext(dispatchers.io) { itemDao.getById(itemId) }
                        ?: return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                    if (existing.vaultId != vaultId) {
                        return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                    }
                    if (folderId != null) {
                        val folder = withContext(dispatchers.io) { folderDao.getActiveById(folderId) }
                        if (folder == null || folder.vaultId != vaultId) {
                            return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                        }
                    }

                    val oldMeta = when (val r = decryptItemMetadata(existing, masterKey)) {
                        is SecurityResult.Success -> r.value
                        is SecurityResult.Error -> return@withLock r
                    }

                    val now = System.currentTimeMillis()
                    val formatVersion = VaultItemSkeletonEntity.CURRENT_FORMAT_VERSION
                    val cryptoVersion = VaultItemSkeletonEntity.CURRENT_CRYPTO_VERSION

                    val newMetaPayload = oldMeta.copy(
                        schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                        title = cleanTitle,
                        description = cleanDesc,
                        sensitiveUpdatedAtMs = now,
                        extraAttributes = extraAttributes ?: oldMeta.extraAttributes
                    )
                    val encodedMeta = when (val r = VaultPayloadCodec.encodeItemMetadata(newMetaPayload)) {
                        is SecurityResult.Success -> r.value
                        is SecurityResult.Error -> return@withLock r
                    }
                    val metaKey = when (val k = deriveItemMetadataKey(masterKey, vaultId, itemId, formatVersion)) {
                        is SecurityResult.Success -> k.value
                        is SecurityResult.Error -> {
                            ByteArrayUtils.wipe(encodedMeta)
                            return@withLock k
                        }
                    }

                    try {
                        currentCoroutineContext().ensureActive()
                        val metaAad = buildItemMetadataAad(
                            vaultId = vaultId,
                            itemId = itemId,
                            itemType = oldMeta.trueItemType,
                            formatVersion = formatVersion,
                            cryptoVersion = cryptoVersion
                        )
                        val encMeta = when (val r = cryptoEngine.encryptToBytes(encodedMeta, metaKey, metaAad)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> return@withLock r
                        }
                        val updatedEntity = existing.copy(
                            itemType = oldMeta.trueItemType,
                            formatVersion = formatVersion,
                            encryptedMetadataBlob = encMeta,
                            updatedAtEpochMs = now,
                            folderId = folderId,
                            cryptoVersion = cryptoVersion
                        )
                        withContext(dispatchers.io) {
                            database.withTransaction {
                                currentCoroutineContext().ensureActive()
                                itemDao.upsertItem(updatedEntity)
                            }
                        }
                        bumpChangeVersion()
                        SecurityResult.Success(entityToSummary(updatedEntity, newMetaPayload))
                    } finally {
                        ByteArrayUtils.wipe(metaKey, encodedMeta)
                    }
                }
            }
        }
    }

    override suspend fun moveItem(itemId: String, targetFolderId: String?): SecurityResult<Unit> =
        moveItems(listOf(itemId), targetFolderId)

    override suspend fun moveItems(itemIds: List<String>, targetFolderId: String?): SecurityResult<Unit> =
        runSessionGuarded { vaultId, _ ->
            if (itemIds.isEmpty()) {
                return@runSessionGuarded SecurityResult.Success(Unit)
            }
            val uniqueIds = itemIds.distinct()
            withContext(dispatchers.io) {
                storageWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    if (targetFolderId != null) {
                        val folder = folderDao.getActiveById(targetFolderId)
                        if (folder == null || folder.vaultId != vaultId) {
                            return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                        }
                    }
                    for (id in uniqueIds) {
                        val existing = itemDao.getById(id)
                            ?: return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                        if (existing.vaultId != vaultId) {
                            return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                        }
                    }
                    val now = System.currentTimeMillis()
                    database.withTransaction {
                        currentCoroutineContext().ensureActive()
                        uniqueIds.forEach { id ->
                            itemDao.updateItemFolder(
                                itemId = id,
                                vaultId = vaultId,
                                targetFolderId = targetFolderId,
                                updatedAtMs = now
                            )
                        }
                    }
                    bumpChangeVersion()
                    SecurityResult.Success(Unit)
                }
            }
        }

    override suspend fun deleteItem(itemId: String): SecurityResult<Unit> =
        deleteItems(listOf(itemId))

    override suspend fun deleteItems(itemIds: List<String>): SecurityResult<Unit> =
        runSessionGuarded { vaultId, masterKey ->
            if (itemIds.isEmpty()) {
                return@runSessionGuarded SecurityResult.Success(Unit)
            }
            val uniqueIds = itemIds.distinct()
            withContext(dispatchers.default) {
                storageWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    val entities = ArrayList<VaultItemSkeletonEntity>(uniqueIds.size)
                    for (id in uniqueIds) {
                        val existing = withContext(dispatchers.io) { itemDao.getById(id) }
                            ?: return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                        if (existing.vaultId != vaultId) {
                            return@withLock SecurityResult.Error(SecurityError.ItemNotFound)
                        }
                        entities.add(existing)
                    }

                    val blobsToDelete = ArrayList<String>()
                    entities.forEach { existing ->
                        if (StorageMode.fromCode(existing.storageMode) == StorageMode.FILE_BACKED_STREAM &&
                            existing.encryptedManifestBlob != null
                        ) {
                            val manifestRes = decryptFileManifest(existing, masterKey)
                            if (manifestRes is SecurityResult.Success) {
                                blobsToDelete.add(manifestRes.value.relativeEncryptedPath)
                            }
                        }
                    }

                    invalidateLeasesForItems(uniqueIds)
                    withContext(dispatchers.io) {
                        database.withTransaction {
                            currentCoroutineContext().ensureActive()
                            itemDao.deleteByIds(uniqueIds)
                        }
                        withContext(NonCancellable) {
                            blobsToDelete.forEach { fileStore.deleteEncryptedBlob(it) }
                            fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = false)
                        }
                    }
                    bumpChangeVersion()
                    SecurityResult.Success(Unit)
                }
            }
        }

    override suspend fun verifyItemIntegrity(itemId: String): SecurityResult<ItemIntegrityReport> =
        runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                currentCoroutineContext().ensureActive()
                val entity = withContext(dispatchers.io) { itemDao.getById(itemId) }
                    ?: return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                if (entity.vaultId != vaultId) {
                    return@withContext SecurityResult.Error(SecurityError.ItemNotFound)
                }

                val mode = StorageMode.fromCode(entity.storageMode)
                val metaValid = decryptItemMetadata(entity, masterKey) is SecurityResult.Success

                var contentOrManifestValid = false
                var streamValid = false

                when (mode) {
                    StorageMode.LEGACY_SKELETON -> {
                        contentOrManifestValid = metaValid
                        streamValid = true
                    }
                    StorageMode.INLINE_ENCRYPTED -> {
                        val contentBlob = entity.encryptedContentBlob
                        if (contentBlob != null) {
                            val contentKeyRes = deriveItemContentKey(masterKey, vaultId, itemId)
                            if (contentKeyRes is SecurityResult.Success) {
                                val contentKey = contentKeyRes.value
                                try {
                                    val aad = buildItemContentAad(
                                        vaultId,
                                        itemId,
                                        entity.storageMode,
                                        entity.formatVersion,
                                        entity.cryptoVersion
                                    )
                                    val dec = cryptoEngine.decryptFromBytes(contentBlob, contentKey, aad)
                                    if (dec is SecurityResult.Success) {
                                        val decoded = VaultPayloadCodec.decodeInlineContent(dec.value)
                                        ByteArrayUtils.wipe(dec.value)
                                        if (decoded is SecurityResult.Success) {
                                            decoded.value.wipe()
                                            contentOrManifestValid = true
                                        }
                                    }
                                } finally {
                                    ByteArrayUtils.wipe(contentKey)
                                }
                            }
                        }
                        streamValid = true
                    }
                    StorageMode.FILE_BACKED_STREAM -> {
                        val manifestRes = decryptFileManifest(entity, masterKey)
                        val thumbValid = if (entity.encryptedContentBlob != null) {
                            val t = decryptThumbnailBlob(entity, masterKey)
                            if (t is SecurityResult.Success) {
                                ByteArrayUtils.wipe(t.value)
                                true
                            } else {
                                false
                            }
                        } else {
                            true
                        }
                        if (manifestRes is SecurityResult.Success && thumbValid) {
                            contentOrManifestValid = true
                            val streamRes = withContext(dispatchers.io) {
                                fileStore.verifyEncryptedStreamIntegrity(manifestRes.value, masterKey)
                            }
                            streamValid = streamRes is SecurityResult.Success && streamRes.value
                        }
                    }
                }

                val allValid = metaValid && contentOrManifestValid && streamValid
                SecurityResult.Success(
                    ItemIntegrityReport(
                        itemId = itemId,
                        storageMode = mode,
                        metadataAuthenticated = metaValid,
                        contentOrManifestAuthenticated = contentOrManifestValid,
                        streamAuthenticated = streamValid,
                        isFullyValid = allValid
                    )
                )
            }
        }

    override suspend fun createFolder(
        name: String,
        description: String,
        parentFolderId: String?
    ): SecurityResult<VaultFolder> {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_FOLDER_NAME"))
        }
        val cleanDesc = description.trim()

        return runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                storageWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    if (parentFolderId != null) {
                        val parent = withContext(dispatchers.io) { folderDao.getActiveById(parentFolderId) }
                        if (parent == null || parent.vaultId != vaultId) {
                            return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                        }
                    }

                    val folderId = UUID.randomUUID().toString()
                    val now = System.currentTimeMillis()
                    val formatVersion = VaultFolderEntity.CURRENT_FORMAT_VERSION
                    val cryptoVersion = VaultFolderEntity.CURRENT_CRYPTO_VERSION

                    val payload = VaultPayloadCodec.FolderMetadataPayload(
                        schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                        name = cleanName,
                        description = cleanDesc
                    )
                    val encoded = when (val r = VaultPayloadCodec.encodeFolderMetadata(payload)) {
                        is SecurityResult.Success -> r.value
                        is SecurityResult.Error -> return@withLock r
                    }
                    val folderKey = when (val k = deriveFolderMetadataKey(masterKey, vaultId, folderId)) {
                        is SecurityResult.Success -> k.value
                        is SecurityResult.Error -> {
                            ByteArrayUtils.wipe(encoded)
                            return@withLock k
                        }
                    }

                    try {
                        currentCoroutineContext().ensureActive()
                        val aad = buildFolderMetadataAad(vaultId, folderId, formatVersion, cryptoVersion)
                        val encBlob = when (val r = cryptoEngine.encryptToBytes(encoded, folderKey, aad)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> return@withLock r
                        }
                        val entity = VaultFolderEntity(
                            folderId = folderId,
                            vaultId = vaultId,
                            parentFolderId = parentFolderId,
                            formatVersion = formatVersion,
                            cryptoVersion = cryptoVersion,
                            encryptedMetadataBlob = encBlob,
                            createdAtEpochMs = now,
                            updatedAtEpochMs = now,
                            isDeleted = false
                        )
                        withContext(dispatchers.io) {
                            database.withTransaction {
                                currentCoroutineContext().ensureActive()
                                folderDao.upsertFolder(entity)
                            }
                        }
                        bumpChangeVersion()
                        SecurityResult.Success(entityToFolder(entity, payload))
                    } finally {
                        ByteArrayUtils.wipe(folderKey, encoded)
                    }
                }
            }
        }
    }

    override suspend fun renameFolder(
        folderId: String,
        newName: String,
        newDescription: String?
    ): SecurityResult<VaultFolder> {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) {
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_FOLDER_NAME"))
        }

        return runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                storageWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    val existing = withContext(dispatchers.io) { folderDao.getActiveById(folderId) }
                        ?: return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                    if (existing.vaultId != vaultId) {
                        return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                    }

                    val oldMeta = when (val r = decryptFolderMetadata(existing, masterKey)) {
                        is SecurityResult.Success -> r.value
                        is SecurityResult.Error -> return@withLock r
                    }

                    val updatedPayload = VaultPayloadCodec.FolderMetadataPayload(
                        schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                        name = cleanName,
                        description = newDescription?.trim() ?: oldMeta.description
                    )
                    val encoded = when (val r = VaultPayloadCodec.encodeFolderMetadata(updatedPayload)) {
                        is SecurityResult.Success -> r.value
                        is SecurityResult.Error -> return@withLock r
                    }
                    val folderKey = when (val k = deriveFolderMetadataKey(masterKey, vaultId, folderId)) {
                        is SecurityResult.Success -> k.value
                        is SecurityResult.Error -> {
                            ByteArrayUtils.wipe(encoded)
                            return@withLock k
                        }
                    }

                    try {
                        currentCoroutineContext().ensureActive()
                        val now = System.currentTimeMillis()
                        val formatVersion = VaultFolderEntity.CURRENT_FORMAT_VERSION
                        val cryptoVersion = VaultFolderEntity.CURRENT_CRYPTO_VERSION
                        val aad = buildFolderMetadataAad(vaultId, folderId, formatVersion, cryptoVersion)
                        val encBlob = when (val r = cryptoEngine.encryptToBytes(encoded, folderKey, aad)) {
                            is SecurityResult.Success -> r.value
                            is SecurityResult.Error -> return@withLock r
                        }
                        val updatedEntity = existing.copy(
                            formatVersion = formatVersion,
                            cryptoVersion = cryptoVersion,
                            encryptedMetadataBlob = encBlob,
                            updatedAtEpochMs = now
                        )
                        withContext(dispatchers.io) {
                            database.withTransaction {
                                currentCoroutineContext().ensureActive()
                                folderDao.upsertFolder(updatedEntity)
                            }
                        }
                        bumpChangeVersion()
                        SecurityResult.Success(entityToFolder(updatedEntity, updatedPayload))
                    } finally {
                        ByteArrayUtils.wipe(folderKey, encoded)
                    }
                }
            }
        }
    }

    override suspend fun moveFolder(
        folderId: String,
        newParentFolderId: String?
    ): SecurityResult<Unit> = runSessionGuarded { vaultId, _ ->
        withContext(dispatchers.io) {
            storageWriteMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (folderId == newParentFolderId) {
                    return@withLock SecurityResult.Error(SecurityError.FolderCycleDetected)
                }
                val allFolders = folderDao.getAllActiveFolders(vaultId).associateBy { it.folderId }
                if (!allFolders.containsKey(folderId)) {
                    return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                }
                if (newParentFolderId != null) {
                    if (!allFolders.containsKey(newParentFolderId)) {
                        return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                    }
                    // Walk upward from newParentFolderId to detect cycles (A -> B -> A)
                    val visited = HashSet<String>()
                    var cursor: String? = newParentFolderId
                    while (cursor != null) {
                        if (cursor == folderId) {
                            return@withLock SecurityResult.Error(SecurityError.FolderCycleDetected)
                        }
                        if (!visited.add(cursor)) {
                            return@withLock SecurityResult.Error(SecurityError.FolderCycleDetected)
                        }
                        cursor = allFolders[cursor]?.parentFolderId
                    }
                }

                val now = System.currentTimeMillis()
                database.withTransaction {
                    currentCoroutineContext().ensureActive()
                    folderDao.updateParentFolder(
                        folderId = folderId,
                        vaultId = vaultId,
                        newParentFolderId = newParentFolderId,
                        updatedAtMs = now
                    )
                }
                bumpChangeVersion()
                SecurityResult.Success(Unit)
            }
        }
    }

    override suspend fun getFolders(): SecurityResult<List<VaultFolder>> =
        runSessionGuarded { vaultId, masterKey ->
            withContext(dispatchers.default) {
                currentCoroutineContext().ensureActive()
                val entities = withContext(dispatchers.io) { folderDao.getAllActiveFolders(vaultId) }
                val folders = ArrayList<VaultFolder>(entities.size)
                for (entity in entities) {
                    currentCoroutineContext().ensureActive()
                    val meta = when (val r = decryptFolderMetadata(entity, masterKey)) {
                        is SecurityResult.Success -> r.value
                        is SecurityResult.Error -> return@withContext r
                    }
                    folders.add(entityToFolder(entity, meta))
                }
                SecurityResult.Success(folders)
            }
        }

    override suspend fun deleteFolder(
        folderId: String,
        deleteContents: Boolean
    ): SecurityResult<Unit> = runSessionGuarded { vaultId, masterKey ->
        withContext(dispatchers.default) {
            storageWriteMutex.withLock {
                currentCoroutineContext().ensureActive()
                val allFolders = withContext(dispatchers.io) { folderDao.getAllActiveFolders(vaultId) }
                val folderMap = allFolders.associateBy { it.folderId }
                if (!folderMap.containsKey(folderId)) {
                    return@withLock SecurityResult.Error(SecurityError.FolderNotFound)
                }

                val childCount = withContext(dispatchers.io) {
                    folderDao.countActiveChildFolders(vaultId, folderId)
                }
                val itemCount = withContext(dispatchers.io) {
                    itemDao.countActiveItemsInFolder(vaultId, folderId)
                }
                if ((childCount > 0 || itemCount > 0) && !deleteContents) {
                    return@withLock SecurityResult.Error(SecurityError.FolderNotEmpty)
                }

                // Collect subtree folder IDs safely with visited guard
                val folderSubtreeIds = collectSubtreeFolderIds(folderId, allFolders)
                val allVaultItems = withContext(dispatchers.io) { itemDao.getAllActiveItems(vaultId) }
                val subtreeSet = folderSubtreeIds.toHashSet()
                val itemsToDelete = allVaultItems.filter { it.folderId != null && it.folderId in subtreeSet }

                if (itemsToDelete.isNotEmpty() && !deleteContents) {
                    return@withLock SecurityResult.Error(SecurityError.FolderNotEmpty)
                }

                val blobsToDelete = ArrayList<String>()
                for (item in itemsToDelete) {
                    if (StorageMode.fromCode(item.storageMode) == StorageMode.FILE_BACKED_STREAM &&
                        item.encryptedManifestBlob != null
                    ) {
                        val manifestRes = decryptFileManifest(item, masterKey)
                        if (manifestRes is SecurityResult.Success) {
                            blobsToDelete.add(manifestRes.value.relativeEncryptedPath)
                        }
                    }
                }

                invalidateLeasesForItems(itemsToDelete.map { it.itemId })
                withContext(dispatchers.io) {
                    database.withTransaction {
                        currentCoroutineContext().ensureActive()
                        if (itemsToDelete.isNotEmpty()) {
                            itemDao.deleteByIds(itemsToDelete.map { it.itemId })
                        }
                        folderDao.deleteByIds(folderSubtreeIds)
                    }
                    withContext(NonCancellable) {
                        blobsToDelete.forEach { fileStore.deleteEncryptedBlob(it) }
                        fileStore.cleanupCacheAndStaleTempFiles(includeShareCache = false)
                    }
                }
                bumpChangeVersion()
                SecurityResult.Success(Unit)
            }
        }
    }

    private fun collectSubtreeFolderIds(
        rootFolderId: String,
        allFolders: List<VaultFolderEntity>
    ): List<String> {
        val childrenByParent = allFolders.groupBy { it.parentFolderId }
        val result = ArrayList<String>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootFolderId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            result.add(current)
            childrenByParent[current]?.forEach { child ->
                if (!visited.contains(child.folderId)) {
                    queue.add(child.folderId)
                }
            }
        }
        return result
    }

    private suspend fun <T> runSessionGuarded(
        block: suspend (vaultId: String, masterKey: ByteArray) -> SecurityResult<T>
    ): SecurityResult<T> {
        return try {
            sessionManager.withMasterKey(block)
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                throw e
            }
            SecurityResult.Error(SecurityError.OperationCancelled)
        }
    }

    private fun decryptItemMetadata(
        entity: VaultItemSkeletonEntity,
        masterKey: ByteArray
    ): SecurityResult<VaultPayloadCodec.ItemMetadataPayload> {
        val metaKey = when (
            val k = deriveItemMetadataKey(masterKey, entity.vaultId, entity.itemId, entity.formatVersion)
        ) {
            is SecurityResult.Success -> k.value
            is SecurityResult.Error -> return k
        }
        return try {
            val aad = if (entity.formatVersion == 1 &&
                entity.storageMode == VaultItemSkeletonEntity.STORAGE_MODE_LEGACY_SKELETON
            ) {
                "vaultora:v1:item-meta:${entity.itemId}:${entity.itemType}".toByteArray(StandardCharsets.UTF_8)
            } else {
                buildItemMetadataAad(
                    vaultId = entity.vaultId,
                    itemId = entity.itemId,
                    itemType = entity.itemType,
                    formatVersion = entity.formatVersion,
                    cryptoVersion = entity.cryptoVersion
                )
            }
            val plaintext = when (val r = cryptoEngine.decryptFromBytes(entity.encryptedMetadataBlob, metaKey, aad)) {
                is SecurityResult.Success -> r.value
                is SecurityResult.Error -> return r
            }
            try {
                if (entity.formatVersion == 1 &&
                    entity.storageMode == VaultItemSkeletonEntity.STORAGE_MODE_LEGACY_SKELETON
                ) {
                    val decoded = VaultPayloadCodec.decodeItemMetadata(plaintext)
                    if (decoded is SecurityResult.Success) {
                        decoded
                    } else {
                        val legacyText = String(plaintext, StandardCharsets.UTF_8)
                        SecurityResult.Success(
                            VaultPayloadCodec.ItemMetadataPayload(
                                schemaVersion = VaultPayloadCodec.SCHEMA_VERSION_1,
                                trueItemType = entity.itemType,
                                title = "رکورد نسخه اولیه",
                                description = legacyText,
                                contentSizeBytes = plaintext.size.toLong(),
                                sensitiveCreatedAtMs = entity.createdAtEpochMs,
                                sensitiveUpdatedAtMs = entity.updatedAtEpochMs
                            )
                        )
                    }
                } else {
                    VaultPayloadCodec.decodeItemMetadata(plaintext)
                }
            } finally {
                ByteArrayUtils.wipe(plaintext)
            }
        } finally {
            ByteArrayUtils.wipe(metaKey)
        }
    }

    private fun decryptFileManifest(
        entity: VaultItemSkeletonEntity,
        masterKey: ByteArray
    ): SecurityResult<VaultPayloadCodec.EncryptedFileManifestPayload> {
        val manifestBlob = entity.encryptedManifestBlob
            ?: return SecurityResult.Error(SecurityError.CorruptedPayload)
        val manifestKey = when (val k = deriveFileManifestKey(masterKey, entity.vaultId, entity.itemId)) {
            is SecurityResult.Success -> k.value
            is SecurityResult.Error -> return k
        }
        return try {
            val aad = buildFileManifestAad(
                vaultId = entity.vaultId,
                itemId = entity.itemId,
                formatVersion = entity.formatVersion,
                cryptoVersion = entity.cryptoVersion
            )
            val plaintext = when (val r = cryptoEngine.decryptFromBytes(manifestBlob, manifestKey, aad)) {
                is SecurityResult.Success -> r.value
                is SecurityResult.Error -> return r
            }
            try {
                VaultPayloadCodec.decodeFileManifest(plaintext)
            } finally {
                ByteArrayUtils.wipe(plaintext)
            }
        } finally {
            ByteArrayUtils.wipe(manifestKey)
        }
    }

    private fun decryptFolderMetadata(
        entity: VaultFolderEntity,
        masterKey: ByteArray
    ): SecurityResult<VaultPayloadCodec.FolderMetadataPayload> {
        val folderKey = when (val k = deriveFolderMetadataKey(masterKey, entity.vaultId, entity.folderId)) {
            is SecurityResult.Success -> k.value
            is SecurityResult.Error -> return k
        }
        return try {
            val aad = buildFolderMetadataAad(
                vaultId = entity.vaultId,
                folderId = entity.folderId,
                formatVersion = entity.formatVersion,
                cryptoVersion = entity.cryptoVersion
            )
            val plaintext = when (val r = cryptoEngine.decryptFromBytes(entity.encryptedMetadataBlob, folderKey, aad)) {
                is SecurityResult.Success -> r.value
                is SecurityResult.Error -> return r
            }
            try {
                VaultPayloadCodec.decodeFolderMetadata(plaintext)
            } finally {
                ByteArrayUtils.wipe(plaintext)
            }
        } finally {
            ByteArrayUtils.wipe(folderKey)
        }
    }

    private fun deriveItemMetadataKey(
        masterKey: ByteArray,
        vaultId: String,
        itemId: String,
        formatVersion: Int
    ): SecurityResult<ByteArray> {
        val contextId = if (formatVersion == 1) itemId else "$vaultId:$itemId"
        return hkdf.deriveDomainKey(
            masterKey = masterKey,
            domain = VaultHkdf.KeyDomain.ITEM_METADATA,
            contextId = contextId
        )
    }

    private fun deriveItemContentKey(
        masterKey: ByteArray,
        vaultId: String,
        itemId: String
    ): SecurityResult<ByteArray> = hkdf.deriveDomainKey(
        masterKey = masterKey,
        domain = VaultHkdf.KeyDomain.ITEM_CONTENT,
        contextId = "$vaultId:$itemId"
    )

    private fun deriveFileManifestKey(
        masterKey: ByteArray,
        vaultId: String,
        itemId: String
    ): SecurityResult<ByteArray> = hkdf.deriveDomainKey(
        masterKey = masterKey,
        domain = VaultHkdf.KeyDomain.ITEM_CONTENT,
        contextId = "manifest:$vaultId:$itemId"
    )

    private fun deriveFolderMetadataKey(
        masterKey: ByteArray,
        vaultId: String,
        folderId: String
    ): SecurityResult<ByteArray> = hkdf.deriveDomainKey(
        masterKey = masterKey,
        domain = VaultHkdf.KeyDomain.ITEM_METADATA,
        contextId = "folder:$vaultId:$folderId"
    )

    private fun buildItemMetadataAad(
        vaultId: String,
        itemId: String,
        itemType: Int,
        formatVersion: Int,
        cryptoVersion: Int
    ): ByteArray =
        "vaultora:v$formatVersion:item-meta:$vaultId:$itemId:$itemType:$cryptoVersion"
            .toByteArray(StandardCharsets.UTF_8)

    private fun buildItemContentAad(
        vaultId: String,
        itemId: String,
        storageMode: Int,
        formatVersion: Int,
        cryptoVersion: Int
    ): ByteArray =
        "vaultora:v$formatVersion:item-content:$vaultId:$itemId:$storageMode:$cryptoVersion"
            .toByteArray(StandardCharsets.UTF_8)

    private fun buildFileManifestAad(
        vaultId: String,
        itemId: String,
        formatVersion: Int,
        cryptoVersion: Int
    ): ByteArray =
        "vaultora:v$formatVersion:file-manifest:$vaultId:$itemId:$cryptoVersion"
            .toByteArray(StandardCharsets.UTF_8)

    private fun buildFolderMetadataAad(
        vaultId: String,
        folderId: String,
        formatVersion: Int,
        cryptoVersion: Int
    ): ByteArray =
        "vaultora:v$formatVersion:folder-meta:$vaultId:$folderId:$cryptoVersion"
            .toByteArray(StandardCharsets.UTF_8)

    private fun entityToSummary(
        entity: VaultItemSkeletonEntity,
        meta: VaultPayloadCodec.ItemMetadataPayload
    ): VaultItemSummary = VaultItemSummary(
        itemId = entity.itemId,
        vaultId = entity.vaultId,
        folderId = entity.folderId,
        itemType = VaultItemType.fromCode(meta.trueItemType),
        storageMode = StorageMode.fromCode(entity.storageMode),
        formatVersion = entity.formatVersion,
        cryptoVersion = entity.cryptoVersion,
        metadata = VaultItemMetadata(
            title = meta.title,
            description = meta.description,
            originalFileName = meta.originalFileName,
            mimeType = meta.mimeType,
            contentSizeBytes = meta.contentSizeBytes,
            sensitiveCreatedAtMs = meta.sensitiveCreatedAtMs,
            sensitiveUpdatedAtMs = meta.sensitiveUpdatedAtMs,
            extraAttributes = meta.extraAttributes
        ),
        createdAtEpochMs = entity.createdAtEpochMs,
        updatedAtEpochMs = entity.updatedAtEpochMs
    )

    private fun entityToFolder(
        entity: VaultFolderEntity,
        meta: VaultPayloadCodec.FolderMetadataPayload
    ): VaultFolder = VaultFolder(
        folderId = entity.folderId,
        vaultId = entity.vaultId,
        parentFolderId = entity.parentFolderId,
        name = meta.name,
        description = meta.description,
        formatVersion = entity.formatVersion,
        cryptoVersion = entity.cryptoVersion,
        createdAtEpochMs = entity.createdAtEpochMs,
        updatedAtEpochMs = entity.updatedAtEpochMs
    )

    private fun decryptThumbnailBlob(
        entity: VaultItemSkeletonEntity,
        masterKey: ByteArray
    ): SecurityResult<ByteArray?> {
        val blob = entity.encryptedContentBlob ?: return SecurityResult.Success(null)
        val thumbKey = when (val k = deriveItemContentKey(masterKey, entity.vaultId, entity.itemId)) {
            is SecurityResult.Success -> k.value
            is SecurityResult.Error -> return k
        }
        return try {
            val aad = buildItemContentAad(
                vaultId = entity.vaultId,
                itemId = entity.itemId,
                storageMode = entity.storageMode,
                formatVersion = entity.formatVersion,
                cryptoVersion = entity.cryptoVersion
            )
            val decrypted = when (val r = cryptoEngine.decryptFromBytes(blob, thumbKey, aad)) {
                is SecurityResult.Success -> r.value
                is SecurityResult.Error -> return r
            }
            try {
                when (val decoded = VaultPayloadCodec.decodeInlineContent(decrypted)) {
                    is SecurityResult.Success -> SecurityResult.Success(decoded.value.payloadBytes)
                    is SecurityResult.Error -> decoded
                }
            } finally {
                ByteArrayUtils.wipe(decrypted)
            }
        } finally {
            ByteArrayUtils.wipe(thumbKey)
        }
    }

    private inner class ManagedMediaReadLease(
        override val itemId: String,
        override val mimeType: String,
        override val originalFileName: String?,
        private val manifest: VaultPayloadCodec.EncryptedFileManifestPayload,
        private val derivedFileKey: ByteArray,
        private val expectedSessionGeneration: Long
    ) : VaultMediaReadLease {
        private val invalidated = AtomicBoolean(false)

        override val totalPlaintextBytes: Long = manifest.totalPlaintextBytes

        override fun isActive(): Boolean {
            return !invalidated.get() &&
                sessionManager.isUnlocked() &&
                sessionManager.currentGeneration() == expectedSessionGeneration
        }

        override fun openChunkReader(): VaultChunkedMediaReader {
            if (!isActive()) {
                invalidate()
                throw java.io.IOException("VAULT_MEDIA_LEASE_INACTIVE")
            }
            return fileStore.openRandomAccessReader(
                manifest = manifest,
                fileKey = derivedFileKey,
                cryptoEngine = cryptoEngine,
                isLeaseActive = { isActive() }
            )
        }

        override fun invalidate() {
            if (invalidated.compareAndSet(false, true)) {
                ByteArrayUtils.wipe(derivedFileKey)
                activeMediaLeases.remove(this)
            }
        }

        override fun close() {
            invalidate()
        }
    }

    private fun bumpChangeVersion() {
        _changeVersion.value = _changeVersion.value + 1L
    }
}

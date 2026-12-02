package com.example.domain.repository

import com.example.core.common.SecurityResult
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaReadLease
import kotlinx.coroutines.flow.Flow
import java.io.InputStream
import java.io.OutputStream

interface VaultStorageRepository {

    /**
     * Emits a non-secret monotonic revision counter whenever encrypted vault storage mutates,
     * allowing active UI layers to refresh via session-gated queries without leaking plaintext.
     */
    fun observeStorageChangeVersion(): Flow<Long>

    suspend fun createTextItem(
        title: String,
        content: String,
        description: String = "",
        folderId: String? = null,
        itemType: VaultItemType = VaultItemType.TEXT_ENTRY,
        extraAttributes: Map<String, String> = emptyMap()
    ): SecurityResult<VaultItemDetail>

    suspend fun createStreamFileItem(
        title: String,
        description: String = "",
        originalFileName: String? = null,
        mimeType: String? = null,
        folderId: String? = null,
        itemType: VaultItemType = VaultItemType.GENERAL_FILE,
        extraAttributes: Map<String, String> = emptyMap(),
        inputStreamProvider: () -> InputStream
    ): SecurityResult<VaultItemSummary>

    suspend fun createMediaFileItem(
        title: String,
        description: String = "",
        originalFileName: String? = null,
        mimeType: String? = null,
        folderId: String? = null,
        itemType: VaultItemType,
        extraAttributes: Map<String, String> = emptyMap(),
        thumbnailBytes: ByteArray? = null,
        inputStreamProvider: () -> InputStream
    ): SecurityResult<VaultItemSummary>

    suspend fun getItem(itemId: String): SecurityResult<VaultItemDetail>

    suspend fun getItemThumbnail(itemId: String): SecurityResult<ByteArray?>

    suspend fun decryptFileItemToStream(
        itemId: String,
        output: OutputStream
    ): SecurityResult<Long>

    suspend fun openMediaReadLease(itemId: String): SecurityResult<VaultMediaReadLease>

    suspend fun getItems(
        folderId: String? = null,
        includeAllFolders: Boolean = true
    ): SecurityResult<List<VaultItemSummary>>

    suspend fun updateTextItem(
        itemId: String,
        title: String,
        content: String,
        description: String = "",
        folderId: String? = null,
        extraAttributes: Map<String, String> = emptyMap()
    ): SecurityResult<VaultItemDetail>

    suspend fun updateItemMetadata(
        itemId: String,
        title: String,
        description: String = "",
        folderId: String? = null,
        extraAttributes: Map<String, String>? = null
    ): SecurityResult<VaultItemSummary>

    suspend fun moveItem(
        itemId: String,
        targetFolderId: String?
    ): SecurityResult<Unit>

    suspend fun moveItems(
        itemIds: List<String>,
        targetFolderId: String?
    ): SecurityResult<Unit>

    suspend fun deleteItem(itemId: String): SecurityResult<Unit>

    suspend fun deleteItems(itemIds: List<String>): SecurityResult<Unit>

    suspend fun verifyItemIntegrity(itemId: String): SecurityResult<ItemIntegrityReport>

    suspend fun createFolder(
        name: String,
        description: String = "",
        parentFolderId: String? = null
    ): SecurityResult<VaultFolder>

    suspend fun renameFolder(
        folderId: String,
        newName: String,
        newDescription: String? = null
    ): SecurityResult<VaultFolder>

    suspend fun moveFolder(
        folderId: String,
        newParentFolderId: String?
    ): SecurityResult<Unit>

    suspend fun getFolders(): SecurityResult<List<VaultFolder>>

    suspend fun deleteFolder(
        folderId: String,
        deleteContents: Boolean = false
    ): SecurityResult<Unit>
}

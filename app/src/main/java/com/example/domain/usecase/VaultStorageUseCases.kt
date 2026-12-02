package com.example.domain.usecase

import com.example.core.common.SecurityResult
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.repository.VaultStorageRepository
import kotlinx.coroutines.flow.Flow
import java.io.InputStream
import java.io.OutputStream

class ObserveStorageChangeUseCase(
    private val repository: VaultStorageRepository
) {
    operator fun invoke(): Flow<Long> = repository.observeStorageChangeVersion()
}

class CreateVaultItemUseCase(
    private val repository: VaultStorageRepository
) {
    suspend fun createText(
        title: String,
        content: String,
        description: String = "",
        folderId: String? = null,
        itemType: VaultItemType = VaultItemType.TEXT_ENTRY,
        extraAttributes: Map<String, String> = emptyMap()
    ): SecurityResult<VaultItemDetail> = repository.createTextItem(
        title = title,
        content = content,
        description = description,
        folderId = folderId,
        itemType = itemType,
        extraAttributes = extraAttributes
    )

    suspend fun createFileStream(
        title: String,
        description: String = "",
        originalFileName: String? = null,
        mimeType: String? = null,
        folderId: String? = null,
        itemType: VaultItemType = VaultItemType.GENERAL_FILE,
        extraAttributes: Map<String, String> = emptyMap(),
        inputStreamProvider: () -> InputStream
    ): SecurityResult<VaultItemSummary> = repository.createStreamFileItem(
        title = title,
        description = description,
        originalFileName = originalFileName,
        mimeType = mimeType,
        folderId = folderId,
        itemType = itemType,
        extraAttributes = extraAttributes,
        inputStreamProvider = inputStreamProvider
    )

    suspend fun createMediaFile(
        title: String,
        description: String = "",
        originalFileName: String? = null,
        mimeType: String? = null,
        folderId: String? = null,
        itemType: VaultItemType,
        extraAttributes: Map<String, String> = emptyMap(),
        thumbnailBytes: ByteArray? = null,
        inputStreamProvider: () -> InputStream
    ): SecurityResult<VaultItemSummary> = repository.createMediaFileItem(
        title = title,
        description = description,
        originalFileName = originalFileName,
        mimeType = mimeType,
        folderId = folderId,
        itemType = itemType,
        extraAttributes = extraAttributes,
        thumbnailBytes = thumbnailBytes,
        inputStreamProvider = inputStreamProvider
    )
}

class GetVaultItemUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(itemId: String): SecurityResult<VaultItemDetail> =
        repository.getItem(itemId)

    suspend fun getThumbnail(itemId: String): SecurityResult<ByteArray?> =
        repository.getItemThumbnail(itemId)

    suspend fun decryptStreamTo(itemId: String, output: OutputStream): SecurityResult<Long> =
        repository.decryptFileItemToStream(itemId, output)

    suspend fun openMediaReadLease(itemId: String) =
        repository.openMediaReadLease(itemId)
}

class GetVaultItemsUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        folderId: String? = null,
        includeAllFolders: Boolean = true
    ): SecurityResult<List<VaultItemSummary>> =
        repository.getItems(folderId = folderId, includeAllFolders = includeAllFolders)
}

class UpdateVaultItemUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        itemId: String,
        title: String,
        content: String,
        description: String = "",
        folderId: String? = null,
        extraAttributes: Map<String, String> = emptyMap()
    ): SecurityResult<VaultItemDetail> = repository.updateTextItem(
        itemId = itemId,
        title = title,
        content = content,
        description = description,
        folderId = folderId,
        extraAttributes = extraAttributes
    )

    suspend fun updateMetadata(
        itemId: String,
        title: String,
        description: String = "",
        folderId: String? = null,
        extraAttributes: Map<String, String>? = null
    ): SecurityResult<VaultItemSummary> = repository.updateItemMetadata(
        itemId = itemId,
        title = title,
        description = description,
        folderId = folderId,
        extraAttributes = extraAttributes
    )
}

class DeleteVaultItemUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(itemId: String): SecurityResult<Unit> =
        repository.deleteItem(itemId)

    suspend fun deleteBatch(itemIds: List<String>): SecurityResult<Unit> =
        repository.deleteItems(itemIds)
}

class MoveVaultItemUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        itemId: String,
        targetFolderId: String?
    ): SecurityResult<Unit> = repository.moveItem(itemId, targetFolderId)

    suspend fun moveBatch(
        itemIds: List<String>,
        targetFolderId: String?
    ): SecurityResult<Unit> = repository.moveItems(itemIds, targetFolderId)
}

class CreateVaultFolderUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        name: String,
        description: String = "",
        parentFolderId: String? = null
    ): SecurityResult<VaultFolder> = repository.createFolder(name, description, parentFolderId)
}

class RenameVaultFolderUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        folderId: String,
        newName: String,
        newDescription: String? = null
    ): SecurityResult<VaultFolder> = repository.renameFolder(folderId, newName, newDescription)
}

class MoveVaultFolderUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        folderId: String,
        newParentFolderId: String?
    ): SecurityResult<Unit> = repository.moveFolder(folderId, newParentFolderId)
}

class GetVaultFoldersUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(): SecurityResult<List<VaultFolder>> =
        repository.getFolders()
}

class DeleteVaultFolderUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(
        folderId: String,
        deleteContents: Boolean = false
    ): SecurityResult<Unit> = repository.deleteFolder(folderId, deleteContents)
}

class VerifyVaultItemIntegrityUseCase(
    private val repository: VaultStorageRepository
) {
    suspend operator fun invoke(itemId: String): SecurityResult<ItemIntegrityReport> =
        repository.verifyItemIntegrity(itemId)
}

data class VaultStorageUseCases(
    val observeChanges: ObserveStorageChangeUseCase,
    val createItem: CreateVaultItemUseCase,
    val getItem: GetVaultItemUseCase,
    val getItems: GetVaultItemsUseCase,
    val updateItem: UpdateVaultItemUseCase,
    val deleteItem: DeleteVaultItemUseCase,
    val moveItem: MoveVaultItemUseCase,
    val createFolder: CreateVaultFolderUseCase,
    val renameFolder: RenameVaultFolderUseCase,
    val moveFolder: MoveVaultFolderUseCase,
    val getFolders: GetVaultFoldersUseCase,
    val deleteFolder: DeleteVaultFolderUseCase,
    val verifyIntegrity: VerifyVaultItemIntegrityUseCase
)

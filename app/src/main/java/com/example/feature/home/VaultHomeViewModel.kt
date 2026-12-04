package com.example.feature.home

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.ByteArrayUtils
import com.example.core.common.PersianFormatter
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.keymanagement.PasswordStrengthEvaluator
import com.example.core.security.AutoLockTimeout
import com.example.data.storage.VaultMediaImportExportManager
import com.example.domain.model.BiometricAvailability
import com.example.domain.model.DocumentPreviewKind
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.StorageMode
import com.example.domain.model.VaultActiveShareInfo
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultImportProgress
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.VaultMediaCategory
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.domain.model.VaultMediaReadLease
import com.example.domain.model.VaultSortOrder
import com.example.domain.model.VaultStatus
import com.example.feature.common.SecurityErrorMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import java.util.Locale

sealed interface FolderFilter {
    data object All : FolderFilter
    data object RootOnly : FolderFilter
    data class Specific(val folderId: String) : FolderFilter
}

data class OpenedImageViewerState(
    val summary: VaultItemSummary,
    val bitmap: Bitmap? = null,
    val isLoading: Boolean = false
)

data class OpenedVideoViewerState(
    val summary: VaultItemSummary,
    val lease: VaultMediaReadLease
)

data class OpenedAudioPlayerState(
    val summary: VaultItemSummary,
    val lease: VaultMediaReadLease
)

data class OpenedDocumentViewerState(
    val summary: VaultItemSummary,
    val previewKind: DocumentPreviewKind,
    val textPreview: VaultMediaImportExportManager.TextPreviewPayload? = null,
    val pdfSession: VaultMediaImportExportManager.PdfPreviewSession? = null,
    val isLoading: Boolean = false
)

data class VaultHomeUiState(
    val vaultStatus: VaultStatus = VaultStatus(isInitialized = true, isUnlocked = true),
    val biometricAvailability: BiometricAvailability = BiometricAvailability.UNSUPPORTED,
    val isProcessing: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val folders: List<VaultFolder> = emptyList(),
    val allItems: List<VaultItemSummary> = emptyList(),
    val visibleItems: List<VaultItemSummary> = emptyList(),
    val selectedFolderFilter: FolderFilter = FolderFilter.All,
    val openedItemDetail: VaultItemDetail? = null,
    val integrityReport: ItemIntegrityReport? = null,
    val pendingNonEmptyFolderDelete: VaultFolder? = null,
    // Phase 03-B additions with defaults for backward compatibility
    val selectedMediaCategory: VaultMediaCategory = VaultMediaCategory.ALL_AND_TEXT,
    val searchQuery: String = "",
    val sortOrder: VaultSortOrder = VaultSortOrder.UPDATED_DESC,
    val categoryCounts: Map<VaultMediaCategory, Int> = emptyMap(),
    val selectedItemIds: Set<String> = emptySet(),
    val isMultiSelectMode: Boolean = false,
    val thumbnailBytesMap: Map<String, ByteArray> = emptyMap(),
    val importProgress: VaultImportProgress? = null,
    val activeShareInfo: VaultActiveShareInfo? = null,
    val openedImageState: OpenedImageViewerState? = null,
    val openedVideoState: OpenedVideoViewerState? = null,
    val openedAudioState: OpenedAudioPlayerState? = null,
    val openedDocumentState: OpenedDocumentViewerState? = null,
    val pendingShareWarningItem: VaultItemSummary? = null,
    val pendingExportItem: VaultItemSummary? = null,
    val totalContentSizeBytes: Long = 0L,
    val totalEncryptedStorageBytes: Long = 0L
)

class VaultHomeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VaultServiceLocator.provideSecurityRepository(application)
    private val storageUseCases = VaultServiceLocator.provideStorageUseCases(application)
    private val mediaManager = VaultServiceLocator.provideMediaImportExportManager(application)
    private val thumbnailCache = VaultServiceLocator.thumbnailMemoryCache
    private val sessionManager = VaultServiceLocator.sessionManager
    private val biometricHelper = VaultServiceLocator.biometricHelper
    private val panicLock = VaultServiceLocator.panicLock

    private val _localState = MutableStateFlow(LocalHomeState())
    private val _storageState = MutableStateFlow(LocalStorageState())
    private val _shareIntentEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    val shareIntentEvents: SharedFlow<Intent> = _shareIntentEvents.asSharedFlow()

    private val inFlightThumbnailIds = Collections.synchronizedSet(HashSet<String>())
    private val importMutex = Mutex()
    private val activeImportJobs = Collections.synchronizedSet(HashSet<Job>())
    private var exportJob: Job? = null
    private var shareExpiryJob: Job? = null

    val uiState: StateFlow<VaultHomeUiState> = combine(
        repository.observeVaultStatus(),
        _localState,
        _storageState,
        mediaManager.activeShare
    ) { status, local, storage, activeShare ->
        val effectiveFolders = if (status.isUnlocked) storage.folders else emptyList()
        val effectiveAllItems = if (status.isUnlocked) storage.allItems else emptyList()
        val effectiveFilter = when (val f = storage.selectedFolderFilter) {
            is FolderFilter.Specific -> {
                if (effectiveFolders.any { it.folderId == f.folderId }) f else FolderFilter.All
            }
            else -> f
        }
        val folderScopedItems = when (effectiveFilter) {
            FolderFilter.All -> effectiveAllItems
            FolderFilter.RootOnly -> effectiveAllItems.filter { it.folderId == null }
            is FolderFilter.Specific -> effectiveAllItems.filter { it.folderId == effectiveFilter.folderId }
        }

        val counts = mapOf(
            VaultMediaCategory.ALL_AND_TEXT to folderScopedItems.size,
            VaultMediaCategory.IMAGES to folderScopedItems.count { it.itemType == VaultItemType.IMAGE },
            VaultMediaCategory.VIDEOS to folderScopedItems.count { it.itemType == VaultItemType.VIDEO },
            VaultMediaCategory.AUDIO to folderScopedItems.count { it.itemType == VaultItemType.AUDIO },
            VaultMediaCategory.DOCUMENTS to folderScopedItems.count { it.itemType == VaultItemType.DOCUMENT },
            VaultMediaCategory.OTHERS to folderScopedItems.count { it.itemType == VaultItemType.GENERAL_FILE }
        )

        val categoryFiltered = when (storage.selectedMediaCategory) {
            VaultMediaCategory.ALL_AND_TEXT -> folderScopedItems
            VaultMediaCategory.IMAGES -> folderScopedItems.filter { it.itemType == VaultItemType.IMAGE }
            VaultMediaCategory.VIDEOS -> folderScopedItems.filter { it.itemType == VaultItemType.VIDEO }
            VaultMediaCategory.AUDIO -> folderScopedItems.filter { it.itemType == VaultItemType.AUDIO }
            VaultMediaCategory.DOCUMENTS -> folderScopedItems.filter { it.itemType == VaultItemType.DOCUMENT }
            VaultMediaCategory.OTHERS -> folderScopedItems.filter { it.itemType == VaultItemType.GENERAL_FILE }
        }

        val trimmedQuery = storage.searchQuery.trim()
        val searchedItems = if (trimmedQuery.isEmpty()) {
            categoryFiltered
        } else {
            val q = trimmedQuery.lowercase(Locale.getDefault())
            categoryFiltered.filter { item ->
                item.metadata.title.lowercase(Locale.getDefault()).contains(q) ||
                    item.metadata.description.lowercase(Locale.getDefault()).contains(q) ||
                    (item.metadata.originalFileName?.lowercase(Locale.getDefault())?.contains(q) == true) ||
                    (item.metadata.extraAttributes[VaultMediaMetadataKeys.FILE_EXTENSION]
                        ?.lowercase(Locale.getDefault())?.contains(q) == true)
            }
        }

        val sortedItems = when (storage.sortOrder) {
            VaultSortOrder.UPDATED_DESC -> searchedItems.sortedByDescending { it.updatedAtEpochMs }
            VaultSortOrder.UPDATED_ASC -> searchedItems.sortedBy { it.updatedAtEpochMs }
            VaultSortOrder.TITLE_ASC -> searchedItems.sortedBy {
                it.metadata.title.lowercase(Locale.getDefault())
            }
            VaultSortOrder.SIZE_DESC -> searchedItems.sortedByDescending {
                it.metadata.contentSizeBytes
            }
        }

        val validIds = effectiveAllItems.mapTo(HashSet()) { it.itemId }
        val activeSelection = if (status.isUnlocked) {
            storage.selectedItemIds.intersect(validIds)
        } else {
            emptySet()
        }
        val totalPlainBytes = if (status.isUnlocked) {
            effectiveAllItems.sumOf { it.metadata.contentSizeBytes }
        } else 0L

        VaultHomeUiState(
            vaultStatus = status,
            biometricAvailability = biometricHelper.checkAvailability(getApplication()),
            isProcessing = local.isProcessing,
            statusMessage = local.statusMessage,
            errorMessage = local.errorMessage,
            folders = effectiveFolders,
            allItems = effectiveAllItems,
            visibleItems = sortedItems,
            selectedFolderFilter = effectiveFilter,
            openedItemDetail = if (status.isUnlocked) storage.openedItemDetail else null,
            integrityReport = if (status.isUnlocked) storage.integrityReport else null,
            pendingNonEmptyFolderDelete = if (status.isUnlocked) storage.pendingNonEmptyFolderDelete else null,
            selectedMediaCategory = storage.selectedMediaCategory,
            searchQuery = if (status.isUnlocked) storage.searchQuery else "",
            sortOrder = storage.sortOrder,
            categoryCounts = counts,
            selectedItemIds = activeSelection,
            isMultiSelectMode = status.isUnlocked && storage.isMultiSelectMode,
            thumbnailBytesMap = if (status.isUnlocked) storage.thumbnailBytesMap else emptyMap(),
            importProgress = if (status.isUnlocked) storage.importProgress else null,
            activeShareInfo = activeShare,
            openedImageState = if (status.isUnlocked) storage.openedImageState else null,
            openedVideoState = if (status.isUnlocked) storage.openedVideoState else null,
            openedAudioState = if (status.isUnlocked) storage.openedAudioState else null,
            openedDocumentState = if (status.isUnlocked) storage.openedDocumentState else null,
            pendingShareWarningItem = if (status.isUnlocked) storage.pendingShareWarningItem else null,
            pendingExportItem = if (status.isUnlocked) storage.pendingExportItem else null,
            totalContentSizeBytes = totalPlainBytes,
            totalEncryptedStorageBytes = if (status.isUnlocked) storage.encryptedStorageBytes else 0L
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = VaultHomeUiState(
            biometricAvailability = biometricHelper.checkAvailability(application)
        )
    )

    private val unregisterCleaner = panicLock.registerSensitiveStateCleaner {
        clearSensitiveUiState(includeShareCache = true)
    }

    init {
        viewModelScope.launch {
            repository.observeVaultStatus()
                .map { it.isUnlocked }
                .distinctUntilChanged()
                .collectLatest { isUnlocked ->
                    if (isUnlocked) {
                        mediaManager.cleanupShareIfExpired()
                        (VaultServiceLocator.provideStorageRepository(getApplication())
                            as? com.example.data.repository.VaultStorageRepositoryImpl)
                            ?.reconcileOrphanEncryptedBlobs()
                    }
                }
        }

        viewModelScope.launch {
            combine(
                repository.observeVaultStatus(),
                storageUseCases.observeChanges()
            ) { status, _ -> status.isUnlocked }
                .collectLatest { isUnlocked ->
                    if (isUnlocked) {
                        refreshStorageSnapshot()
                    } else {
                        clearDecryptedStorageOnly(includeShareCache = false)
                    }
                }
        }
    }

    private data class LocalHomeState(
        val isProcessing: Boolean = false,
        val statusMessage: String? = null,
        val errorMessage: String? = null
    )

    private data class LocalStorageState(
        val folders: List<VaultFolder> = emptyList(),
        val allItems: List<VaultItemSummary> = emptyList(),
        val selectedFolderFilter: FolderFilter = FolderFilter.All,
        val openedItemDetail: VaultItemDetail? = null,
        val integrityReport: ItemIntegrityReport? = null,
        val pendingNonEmptyFolderDelete: VaultFolder? = null,
        val selectedMediaCategory: VaultMediaCategory = VaultMediaCategory.ALL_AND_TEXT,
        val searchQuery: String = "",
        val sortOrder: VaultSortOrder = VaultSortOrder.UPDATED_DESC,
        val selectedItemIds: Set<String> = emptySet(),
        val isMultiSelectMode: Boolean = false,
        val thumbnailBytesMap: Map<String, ByteArray> = emptyMap(),
        val importProgress: VaultImportProgress? = null,
        val openedImageState: OpenedImageViewerState? = null,
        val openedVideoState: OpenedVideoViewerState? = null,
        val openedAudioState: OpenedAudioPlayerState? = null,
        val openedDocumentState: OpenedDocumentViewerState? = null,
        val pendingShareWarningItem: VaultItemSummary? = null,
        val pendingExportItem: VaultItemSummary? = null,
        val encryptedStorageBytes: Long = 0L
    )

    private fun closeActiveViewersInternal(state: LocalStorageState) {
        state.openedItemDetail?.wipeSensitiveContent()
        state.openedVideoState?.lease?.invalidate()
        state.openedAudioState?.lease?.invalidate()
        runCatching { state.openedDocumentState?.pdfSession?.close() }
        // Thumbnail bytes copies owned by UI state are wiped after state emission drops references
    }

    private fun clearDecryptedStorageOnly(includeShareCache: Boolean = false) {
        val jobsSnapshot = synchronized(activeImportJobs) { activeImportJobs.toList() }
        jobsSnapshot.forEach { it.cancel(CancellationException("VAULT_LOCKED")) }
        activeImportJobs.clear()
        exportJob?.cancel(CancellationException("VAULT_LOCKED"))
        exportJob = null
        inFlightThumbnailIds.clear()

        val previous = _storageState.value
        _storageState.value = LocalStorageState()
        closeActiveViewersInternal(previous)
        previous.thumbnailBytesMap.values.forEach { ByteArrayUtils.wipe(it) }
        thumbnailCache.wipeAll()
        mediaManager.cleanupAllTransientCaches(includeShare = includeShareCache)
    }

    private fun clearSensitiveUiState(includeShareCache: Boolean = true) {
        _localState.value = LocalHomeState()
        clearDecryptedStorageOnly(includeShareCache = includeShareCache)
    }

    private suspend fun refreshStorageSnapshot() {
        val foldersResult = storageUseCases.getFolders()
        val itemsResult = storageUseCases.getItems(includeAllFolders = true)
        if (foldersResult is SecurityResult.Success && itemsResult is SecurityResult.Success) {
            val items = itemsResult.value
            val byId = items.associateBy { it.itemId }
            _storageState.update { current ->
                val validThumbs = current.thumbnailBytesMap.filterKeys { byId.containsKey(it) }
                current.copy(
                    folders = foldersResult.value,
                    allItems = items,
                    thumbnailBytesMap = validThumbs,
                    encryptedStorageBytes = mediaManager.totalEncryptedBlobBytes(),
                    openedImageState = current.openedImageState?.let { st ->
                        byId[st.summary.itemId]?.let { st.copy(summary = it) }
                    },
                    openedVideoState = current.openedVideoState?.let { st ->
                        byId[st.summary.itemId]?.let { st.copy(summary = it) } ?: run {
                            st.lease.invalidate()
                            null
                        }
                    },
                    openedAudioState = current.openedAudioState?.let { st ->
                        byId[st.summary.itemId]?.let { st.copy(summary = it) } ?: run {
                            st.lease.invalidate()
                            null
                        }
                    },
                    openedDocumentState = current.openedDocumentState?.let { st ->
                        byId[st.summary.itemId]?.let { st.copy(summary = it) } ?: run {
                            runCatching { st.pdfSession?.close() }
                            null
                        }
                    }
                )
            }
        } else if (foldersResult is SecurityResult.Error || itemsResult is SecurityResult.Error) {
            clearDecryptedStorageOnly(includeShareCache = false)
        }
    }

    fun selectFolderFilter(filter: FolderFilter) {
        _storageState.value = _storageState.value.copy(selectedFolderFilter = filter)
    }

    fun selectMediaCategory(category: VaultMediaCategory) {
        _storageState.value = _storageState.value.copy(selectedMediaCategory = category)
    }

    fun updateSearchQuery(query: String) {
        _storageState.value = _storageState.value.copy(searchQuery = query)
    }

    fun updateSortOrder(sortOrder: VaultSortOrder) {
        _storageState.value = _storageState.value.copy(sortOrder = sortOrder)
    }

    fun toggleMultiSelectMode(enabled: Boolean? = null) {
        val current = _storageState.value
        val next = enabled ?: !current.isMultiSelectMode
        _storageState.value = current.copy(
            isMultiSelectMode = next,
            selectedItemIds = if (next) current.selectedItemIds else emptySet()
        )
    }

    fun toggleItemSelection(itemId: String) {
        val current = _storageState.value
        val nextSet = if (itemId in current.selectedItemIds) {
            current.selectedItemIds - itemId
        } else {
            current.selectedItemIds + itemId
        }
        _storageState.value = current.copy(
            isMultiSelectMode = nextSet.isNotEmpty() || current.isMultiSelectMode,
            selectedItemIds = nextSet
        )
    }

    fun selectAllVisible() {
        val ids = uiState.value.visibleItems.mapTo(HashSet()) { it.itemId }
        _storageState.value = _storageState.value.copy(
            isMultiSelectMode = ids.isNotEmpty(),
            selectedItemIds = ids
        )
    }

    fun clearSelection() {
        _storageState.value = _storageState.value.copy(
            isMultiSelectMode = false,
            selectedItemIds = emptySet()
        )
    }

    fun loadThumbnailIfNeeded(item: VaultItemSummary) {
        if (!sessionManager.isUnlocked()) return
        if (item.storageMode != StorageMode.FILE_BACKED_STREAM) return
        val hasThumb = item.metadata.extraAttributes[VaultMediaMetadataKeys.HAS_THUMBNAIL] == "true"
        if (!hasThumb) return
        if (_storageState.value.thumbnailBytesMap.containsKey(item.itemId)) return
        if (!inFlightThumbnailIds.add(item.itemId)) return

        val sessionGen = sessionManager.currentGeneration()
        val cached = thumbnailCache.get(sessionGen, item.itemId)
        if (cached != null) {
            inFlightThumbnailIds.remove(item.itemId)
            var stored = false
            _storageState.update { current ->
                if (sessionManager.isUnlocked() && !current.thumbnailBytesMap.containsKey(item.itemId)) {
                    stored = true
                    current.copy(thumbnailBytesMap = current.thumbnailBytesMap + (item.itemId to cached))
                } else {
                    current
                }
            }
            if (!stored) {
                ByteArrayUtils.wipe(cached)
            }
            return
        }

        viewModelScope.launch {
            try {
                when (val res = storageUseCases.getItem.getThumbnail(item.itemId)) {
                    is SecurityResult.Success -> {
                        val bytes = res.value
                        if (bytes != null && bytes.isNotEmpty() &&
                            sessionManager.isUnlocked() &&
                            sessionManager.currentGeneration() == sessionGen
                        ) {
                            thumbnailCache.put(sessionGen, item.itemId, bytes)
                            var stored = false
                            _storageState.update { current ->
                                if (!current.thumbnailBytesMap.containsKey(item.itemId)) {
                                    stored = true
                                    current.copy(thumbnailBytesMap = current.thumbnailBytesMap + (item.itemId to bytes))
                                } else {
                                    current
                                }
                            }
                            if (!stored) {
                                ByteArrayUtils.wipe(bytes)
                            }
                        } else {
                            ByteArrayUtils.wipe(bytes)
                        }
                    }
                    is SecurityResult.Error -> Unit
                }
            } finally {
                inFlightThumbnailIds.remove(item.itemId)
            }
        }
    }

    fun importMediaUris(
        uris: List<Uri>,
        targetType: VaultItemType,
        folderId: String?
    ) {
        if (uris.isEmpty()) return
        val job = viewModelScope.launch {
            importMutex.withLock {
                _localState.update {
                    it.copy(
                        errorMessage = null,
                        statusMessage = null
                    )
                }
                var successCount = 0
                var lastError: SecurityError? = null

                try {
                    uris.forEachIndexed { index, uri ->
                        val inspected = mediaManager.inspectUri(uri)
                        _storageState.update {
                            it.copy(
                                importProgress = VaultImportProgress(
                                    currentIndex = index + 1,
                                    totalCount = uris.size,
                                    currentTitle = inspected.displayName,
                                    stageLabel = "در حال آماده‌سازی..."
                                )
                            )
                        }
                        when (
                            val res = mediaManager.importUri(
                                uri = uri,
                                targetType = targetType,
                                folderId = folderId,
                                onStageUpdate = { stage ->
                                    _storageState.update { current ->
                                        val prev = current.importProgress
                                        if (prev != null) {
                                            current.copy(importProgress = prev.copy(stageLabel = stage))
                                        } else {
                                            current
                                        }
                                    }
                                }
                            )
                        ) {
                            is SecurityResult.Success -> {
                                successCount++
                                refreshStorageSnapshot()
                            }
                            is SecurityResult.Error -> lastError = res.error
                        }
                    }
                    refreshStorageSnapshot()
                    if (successCount > 0) {
                        val importedCategory = categoryForItemType(targetType)
                        _storageState.update { current ->
                            // Keep ALL_AND_TEXT so previously imported items of any type never disappear;
                            // if user was viewing another specific category filter, broaden to ALL_AND_TEXT
                            // so both old items and newly imported items are visible together.
                            val nextCategory = when {
                                current.selectedMediaCategory == VaultMediaCategory.ALL_AND_TEXT ->
                                    VaultMediaCategory.ALL_AND_TEXT
                                importedCategory != null && current.selectedMediaCategory == importedCategory ->
                                    importedCategory
                                else ->
                                    VaultMediaCategory.ALL_AND_TEXT
                            }
                            current.copy(selectedMediaCategory = nextCategory)
                        }
                    }
                    _localState.update {
                        it.copy(
                            statusMessage = if (successCount > 0) {
                                PersianFormatter.toPersianDigits("$successCount فایل با رمزنگاری AES-256-GCM وارد گاوصندوق شد.")
                            } else null,
                            errorMessage = if (lastError != null) {
                                SecurityErrorMapper.toPersianMessage(lastError)
                            } else null
                        )
                    }
                } catch (c: CancellationException) {
                    if (c.message == "USER_CANCELLED_IMPORT") {
                        _localState.update {
                            it.copy(
                                statusMessage = "واردسازی لغو شد و فایل ناتمامی روی حافظه باقی نماند.",
                                errorMessage = null
                            )
                        }
                    }
                } finally {
                    _storageState.update { it.copy(importProgress = null) }
                }
            }
        }
        activeImportJobs.add(job)
        job.invokeOnCompletion {
            activeImportJobs.remove(job)
        }
    }

    private fun categoryForItemType(itemType: VaultItemType): VaultMediaCategory? = when (itemType) {
        VaultItemType.IMAGE -> VaultMediaCategory.IMAGES
        VaultItemType.VIDEO -> VaultMediaCategory.VIDEOS
        VaultItemType.AUDIO -> VaultMediaCategory.AUDIO
        VaultItemType.DOCUMENT -> VaultMediaCategory.DOCUMENTS
        VaultItemType.GENERAL_FILE -> VaultMediaCategory.OTHERS
        else -> null
    }

    fun cancelImport() {
        val jobsSnapshot = synchronized(activeImportJobs) { activeImportJobs.toList() }
        jobsSnapshot.forEach { it.cancel(CancellationException("USER_CANCELLED_IMPORT")) }
        activeImportJobs.clear()
        _storageState.update { it.copy(importProgress = null) }
        mediaManager.cleanupAllTransientCaches(includeShare = false)
    }

    fun openMediaOrTextItem(item: VaultItemSummary) {
        if (!sessionManager.isUnlocked()) return
        if (item.storageMode != StorageMode.FILE_BACKED_STREAM) {
            openItem(item.itemId)
            return
        }

        when (item.itemType) {
            VaultItemType.IMAGE -> openImageViewer(item)
            VaultItemType.VIDEO -> openVideoViewer(item)
            VaultItemType.AUDIO -> openAudioPlayer(item)
            VaultItemType.DOCUMENT, VaultItemType.GENERAL_FILE -> openDocumentViewer(item)
            else -> openItem(item.itemId)
        }
    }

    private fun openImageViewer(item: VaultItemSummary) {
        closeMediaViewer()
        _storageState.value = _storageState.value.copy(
            openedImageState = OpenedImageViewerState(summary = item, bitmap = null, isLoading = true),
            integrityReport = null
        )
        viewModelScope.launch {
            when (val res = mediaManager.decodeEncryptedImageForDisplay(item.itemId)) {
                is SecurityResult.Success -> {
                    val current = _storageState.value.openedImageState
                    if (current?.summary?.itemId == item.itemId && sessionManager.isUnlocked()) {
                        _storageState.value = _storageState.value.copy(
                            openedImageState = current.copy(bitmap = res.value, isLoading = false)
                        )
                    } else {
                        res.value.recycle()
                    }
                }
                is SecurityResult.Error -> {
                    _storageState.value = _storageState.value.copy(openedImageState = null)
                    _localState.value = _localState.value.copy(
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    private fun openVideoViewer(item: VaultItemSummary) {
        closeMediaViewer()
        _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null)
        viewModelScope.launch {
            when (val res = storageUseCases.getItem.openMediaReadLease(item.itemId)) {
                is SecurityResult.Success -> {
                    if (sessionManager.isUnlocked()) {
                        _storageState.value = _storageState.value.copy(
                            openedVideoState = OpenedVideoViewerState(summary = item, lease = res.value),
                            integrityReport = null
                        )
                    } else {
                        res.value.invalidate()
                    }
                    _localState.value = _localState.value.copy(isProcessing = false)
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    private fun openAudioPlayer(item: VaultItemSummary) {
        closeMediaViewer()
        _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null)
        viewModelScope.launch {
            when (val res = storageUseCases.getItem.openMediaReadLease(item.itemId)) {
                is SecurityResult.Success -> {
                    if (sessionManager.isUnlocked()) {
                        _storageState.value = _storageState.value.copy(
                            openedAudioState = OpenedAudioPlayerState(summary = item, lease = res.value),
                            integrityReport = null
                        )
                    } else {
                        res.value.invalidate()
                    }
                    _localState.value = _localState.value.copy(isProcessing = false)
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    private fun openDocumentViewer(item: VaultItemSummary) {
        closeMediaViewer()
        val ext = item.metadata.extraAttributes[VaultMediaMetadataKeys.FILE_EXTENSION]
            ?: item.metadata.originalFileName?.substringAfterLast('.', "")
        val kind = VaultMediaImportExportManager.classifyDocumentKind(item.metadata.mimeType, ext)

        _storageState.value = _storageState.value.copy(
            openedDocumentState = OpenedDocumentViewerState(
                summary = item,
                previewKind = kind,
                isLoading = kind == DocumentPreviewKind.PDF ||
                    kind == DocumentPreviewKind.TEXT ||
                    kind == DocumentPreviewKind.CSV
            ),
            integrityReport = null
        )

        if (kind == DocumentPreviewKind.DOCX ||
            kind == DocumentPreviewKind.XLSX ||
            kind == DocumentPreviewKind.PPTX ||
            kind == DocumentPreviewKind.OTHER
        ) {
            return
        }

        viewModelScope.launch {
            when (kind) {
                DocumentPreviewKind.PDF -> {
                    when (val res = mediaManager.openEphemeralPdfPreview(item.itemId)) {
                        is SecurityResult.Success -> {
                            val cur = _storageState.value.openedDocumentState
                            if (cur?.summary?.itemId == item.itemId && sessionManager.isUnlocked()) {
                                _storageState.value = _storageState.value.copy(
                                    openedDocumentState = cur.copy(
                                        pdfSession = res.value,
                                        isLoading = false
                                    )
                                )
                            } else {
                                res.value.close()
                            }
                        }
                        is SecurityResult.Error -> {
                            val cur = _storageState.value.openedDocumentState
                            if (cur?.summary?.itemId == item.itemId) {
                                _storageState.value = _storageState.value.copy(
                                    openedDocumentState = cur.copy(isLoading = false)
                                )
                            }
                            _localState.value = _localState.value.copy(
                                errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                            )
                        }
                    }
                }
                DocumentPreviewKind.TEXT, DocumentPreviewKind.CSV -> {
                    when (val res = mediaManager.loadTextOrCsvPreview(
                        itemId = item.itemId,
                        isCsv = kind == DocumentPreviewKind.CSV
                    )) {
                        is SecurityResult.Success -> {
                            val cur = _storageState.value.openedDocumentState
                            if (cur?.summary?.itemId == item.itemId && sessionManager.isUnlocked()) {
                                _storageState.value = _storageState.value.copy(
                                    openedDocumentState = cur.copy(
                                        textPreview = res.value,
                                        isLoading = false
                                    )
                                )
                            }
                        }
                        is SecurityResult.Error -> {
                            val cur = _storageState.value.openedDocumentState
                            if (cur?.summary?.itemId == item.itemId) {
                                _storageState.value = _storageState.value.copy(
                                    openedDocumentState = cur.copy(isLoading = false)
                                )
                            }
                            _localState.value = _localState.value.copy(
                                errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                            )
                        }
                    }
                }
                DocumentPreviewKind.DOCX,
                DocumentPreviewKind.XLSX,
                DocumentPreviewKind.PPTX,
                DocumentPreviewKind.OTHER -> Unit
            }
        }
    }

    fun closeMediaViewer() {
        val current = _storageState.value
        val oldVideo = current.openedVideoState
        val oldAudio = current.openedAudioState
        val oldDoc = current.openedDocumentState
        _storageState.value = current.copy(
            openedImageState = null,
            openedVideoState = null,
            openedAudioState = null,
            openedDocumentState = null,
            integrityReport = null
        )
        oldVideo?.lease?.invalidate()
        oldAudio?.lease?.invalidate()
        runCatching { oldDoc?.pdfSession?.close() }
        mediaManager.cleanupAllTransientCaches(includeShare = false)
    }

    fun updateMediaMetadata(
        itemId: String,
        title: String,
        description: String,
        folderId: String?
    ) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (
                val res = storageUseCases.updateItem.updateMetadata(
                    itemId = itemId,
                    title = title,
                    description = description,
                    folderId = folderId
                )
            ) {
                is SecurityResult.Success -> {
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "مشخصات «${res.value.metadata.title}» با موفقیت به‌روزرسانی شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun moveSelectedItems(targetFolderId: String?) {
        val ids = _storageState.value.selectedItemIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.moveItem.moveBatch(ids, targetFolderId)) {
                is SecurityResult.Success -> {
                    clearSelection()
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = PersianFormatter.toPersianDigits("${ids.size} مورد به پوشه مقصد منتقل شد."),
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun deleteSelectedItems() {
        val ids = _storageState.value.selectedItemIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.deleteItem.deleteBatch(ids)) {
                is SecurityResult.Success -> {
                    val idSet = ids.toSet()
                    ids.forEach { thumbnailCache.removeItemAcrossSessions(it) }
                    val cur = _storageState.value
                    val removedThumbs = cur.thumbnailBytesMap.filterKeys { it in idSet }.values
                    if (cur.openedItemDetail?.summary?.itemId in idSet) closeOpenedItem()
                    if (cur.openedImageState?.summary?.itemId in idSet ||
                        cur.openedVideoState?.summary?.itemId in idSet ||
                        cur.openedAudioState?.summary?.itemId in idSet ||
                        cur.openedDocumentState?.summary?.itemId in idSet
                    ) {
                        closeMediaViewer()
                    }
                    _storageState.value = _storageState.value.copy(
                        isMultiSelectMode = false,
                        selectedItemIds = emptySet(),
                        thumbnailBytesMap = _storageState.value.thumbnailBytesMap - idSet
                    )
                    removedThumbs.forEach { ByteArrayUtils.wipe(it) }
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = PersianFormatter.toPersianDigits("${ids.size} مورد به‌صورت دائمی حذف شد."),
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun requestSafExport(item: VaultItemSummary) {
        _storageState.value = _storageState.value.copy(pendingExportItem = item)
    }

    fun clearPendingExport() {
        _storageState.value = _storageState.value.copy(pendingExportItem = null)
    }

    fun exportPendingItemToUri(destinationUri: Uri?) {
        val target = _storageState.value.pendingExportItem
        _storageState.value = _storageState.value.copy(pendingExportItem = null)
        if (target == null || destinationUri == null) return

        exportJob?.cancel(CancellationException("SUPERSEDED_EXPORT"))
        exportJob = viewModelScope.launch {
            _localState.value = _localState.value.copy(
                isProcessing = true,
                errorMessage = null,
                statusMessage = null
            )
            try {
                when (val res = mediaManager.exportItemToSafUri(target.itemId, destinationUri)) {
                    is SecurityResult.Success -> {
                        _localState.value = _localState.value.copy(
                            isProcessing = false,
                            statusMessage = "خروجی امن «${target.metadata.title}» (${PersianFormatter.formatByteSize(res.value)}) ذخیره شد.",
                            errorMessage = null
                        )
                    }
                    is SecurityResult.Error -> {
                        _localState.value = _localState.value.copy(
                            isProcessing = false,
                            errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                        )
                    }
                }
            } catch (c: CancellationException) {
                if (c.message == "USER_CANCELLED_EXPORT") {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "ذخیره خروجی لغو شد.",
                        errorMessage = null
                    )
                }
            } finally {
                exportJob = null
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel(CancellationException("USER_CANCELLED_EXPORT"))
        exportJob = null
    }

    fun requestShareWithWarning(item: VaultItemSummary) {
        _storageState.value = _storageState.value.copy(pendingShareWarningItem = item)
    }

    fun dismissShareWarning() {
        _storageState.value = _storageState.value.copy(pendingShareWarningItem = null)
    }

    fun confirmAndPrepareShare(item: VaultItemSummary) {
        _storageState.value = _storageState.value.copy(pendingShareWarningItem = null)
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null)
            when (val res = mediaManager.prepareEphemeralShare(item)) {
                is SecurityResult.Success -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "نسخه موقت برای اشتراک‌گذاری ایجاد شد و پس از ۶۰ ثانیه منقضی می‌شود."
                    )
                    shareExpiryJob?.cancel()
                    shareExpiryJob = viewModelScope.launch {
                        delay(VaultMediaImportExportManager.SHARE_TTL_MS + 500L)
                        mediaManager.cleanupShareIfExpired()
                    }
                    _shareIntentEvents.tryEmit(res.value.shareIntent)
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun revokeActiveShareNow() {
        shareExpiryJob?.cancel()
        shareExpiryJob = null
        mediaManager.revokeAndCleanupShare()
        _localState.value = _localState.value.copy(
            statusMessage = "دسترسی اشتراک‌گذاری لغو و نسخه موقت پاک‌سازی شد.",
            errorMessage = null
        )
    }

    fun createFolder(name: String, description: String) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            val parentId = (_storageState.value.selectedFolderFilter as? FolderFilter.Specific)?.folderId
            when (val res = storageUseCases.createFolder(name = name, description = description, parentFolderId = parentId)) {
                is SecurityResult.Success -> {
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "پوشه رمزنگاری‌شده «${res.value.name}» ایجاد شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun renameFolder(folderId: String, newName: String, newDescription: String) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.renameFolder(folderId, newName, newDescription)) {
                is SecurityResult.Success -> {
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "نام پوشه به «${res.value.name}» تغییر یافت.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun moveFolder(folderId: String, newParentFolderId: String?) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.moveFolder(folderId, newParentFolderId)) {
                is SecurityResult.Success -> {
                    val movedName = _storageState.value.folders
                        .firstOrNull { it.folderId == folderId }
                        ?.name
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = if (movedName != null) {
                            "پوشه «$movedName» به مسیر جدید منتقل شد."
                        } else {
                            "پوشه به مسیر جدید منتقل شد."
                        },
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun requestDeleteFolder(folder: VaultFolder, confirmWithContents: Boolean = false) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.deleteFolder(folder.folderId, deleteContents = confirmWithContents)) {
                is SecurityResult.Success -> {
                    _storageState.value = _storageState.value.copy(
                        pendingNonEmptyFolderDelete = null,
                        selectedFolderFilter = FolderFilter.All
                    )
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = if (confirmWithContents) {
                            "پوشه «${folder.name}» و تمامی محتویات آن حذف شد."
                        } else {
                            "پوشه خالی «${folder.name}» حذف شد."
                        },
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    if (res.error == SecurityError.FolderNotEmpty) {
                        _storageState.value = _storageState.value.copy(pendingNonEmptyFolderDelete = folder)
                        _localState.value = _localState.value.copy(isProcessing = false)
                    } else {
                        _storageState.value = _storageState.value.copy(pendingNonEmptyFolderDelete = null)
                        _localState.value = _localState.value.copy(
                            isProcessing = false,
                            errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                        )
                    }
                }
            }
        }
    }

    fun dismissNonEmptyFolderDeletePrompt() {
        _storageState.value = _storageState.value.copy(pendingNonEmptyFolderDelete = null)
    }

    fun createTextItem(title: String, content: String, description: String, folderId: String?) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (
                val res = storageUseCases.createItem.createText(
                    title = title,
                    content = content,
                    description = description,
                    folderId = folderId
                )
            ) {
                is SecurityResult.Success -> {
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "آیتم «${res.value.summary.metadata.title}» با AES-256-GCM رمزنگاری و ذخیره شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun openItem(itemId: String) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null)
            when (val res = storageUseCases.getItem(itemId)) {
                is SecurityResult.Success -> {
                    _storageState.value.openedItemDetail?.wipeSensitiveContent()
                    _storageState.value = _storageState.value.copy(
                        openedItemDetail = res.value,
                        integrityReport = null
                    )
                    _localState.value = _localState.value.copy(isProcessing = false)
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun closeOpenedItem() {
        _storageState.value.openedItemDetail?.wipeSensitiveContent()
        _storageState.value = _storageState.value.copy(
            openedItemDetail = null,
            integrityReport = null
        )
    }

    fun updateTextItem(itemId: String, title: String, content: String, description: String, folderId: String?) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.updateItem(itemId, title, content, description, folderId)) {
                is SecurityResult.Success -> {
                    _storageState.value.openedItemDetail?.wipeSensitiveContent()
                    _storageState.value = _storageState.value.copy(
                        openedItemDetail = res.value,
                        integrityReport = null
                    )
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "آیتم «${res.value.summary.metadata.title}» با کلید و نانس جدید رمزنگاری و به‌روزرسانی شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun verifyOpenedItemIntegrity(itemId: String) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null)
            when (val res = storageUseCases.verifyIntegrity(itemId)) {
                is SecurityResult.Success -> {
                    _storageState.value = _storageState.value.copy(integrityReport = res.value)
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = if (res.value.isFullyValid) {
                            "اصالت رمزنگاری متادیتا و محتوا با موفقیت تایید شد."
                        } else {
                            null
                        },
                        errorMessage = if (!res.value.isFullyValid) {
                            "یکپارچگی آیتم تایید نشد."
                        } else {
                            null
                        }
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun moveItem(itemId: String, targetFolderId: String?) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.moveItem(itemId, targetFolderId)) {
                is SecurityResult.Success -> {
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "آیتم به پوشه جدید منتقل شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun deleteItem(itemId: String) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            when (val res = storageUseCases.deleteItem(itemId)) {
                is SecurityResult.Success -> {
                    thumbnailCache.removeItemAcrossSessions(itemId)
                    val cur = _storageState.value
                    val removedThumb = cur.thumbnailBytesMap[itemId]
                    if (cur.openedItemDetail?.summary?.itemId == itemId) {
                        closeOpenedItem()
                    }
                    if (cur.openedImageState?.summary?.itemId == itemId ||
                        cur.openedVideoState?.summary?.itemId == itemId ||
                        cur.openedAudioState?.summary?.itemId == itemId ||
                        cur.openedDocumentState?.summary?.itemId == itemId
                    ) {
                        closeMediaViewer()
                    }
                    _storageState.value = _storageState.value.copy(
                        thumbnailBytesMap = _storageState.value.thumbnailBytesMap - itemId,
                        selectedItemIds = _storageState.value.selectedItemIds - itemId
                    )
                    ByteArrayUtils.wipe(removedThumb)
                    refreshStorageSnapshot()
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "آیتم و فایل‌های رمزنگاری‌شده مرتبط از گاوصندوق حذف شدند.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun evaluatePasswordStrength(password: String): PasswordStrengthEvaluator.EvaluationResult {
        val chars = password.toCharArray()
        return try {
            PasswordStrengthEvaluator.evaluate(chars)
        } finally {
            ByteArrayUtils.wipe(chars)
        }
    }

    fun updateAutoLockTimeout(timeout: AutoLockTimeout) {
        viewModelScope.launch {
            when (val res = repository.updateAutoLockTimeout(timeout)) {
                is SecurityResult.Success -> {
                    _localState.value = _localState.value.copy(
                        statusMessage = "زمان‌بندی قفل خودکار روی «${timeout.labelFa}» تنظیم شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        errorMessage = SecurityErrorMapper.toPersianMessage(res.error)
                    )
                }
            }
        }
    }

    fun enableBiometric(activity: FragmentActivity) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null)
            when (val prep = repository.prepareBiometricEnrollmentCipher()) {
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(prep.error)
                    )
                }
                is SecurityResult.Success -> {
                    _localState.value = _localState.value.copy(isProcessing = false)
                    biometricHelper.authenticateWithCipher(
                        activity = activity,
                        cipher = prep.value,
                        title = "اتصال اثر انگشت به والتورا",
                        subtitle = "کلید محافظت‌شده در Android Keystore ایجاد می‌شود",
                        negativeButtonText = "انصراف"
                    ) { authResult ->
                        when (authResult) {
                            is SecurityResult.Success -> {
                                viewModelScope.launch {
                                    when (val done = repository.completeBiometricEnrollment(authResult.value)) {
                                        is SecurityResult.Success -> {
                                            _localState.value = _localState.value.copy(
                                                statusMessage = "ورود بیومتریک با Android Keystore فعال شد.",
                                                errorMessage = null
                                            )
                                        }
                                        is SecurityResult.Error -> {
                                            _localState.value = _localState.value.copy(
                                                errorMessage = SecurityErrorMapper.toPersianMessage(done.error)
                                            )
                                        }
                                    }
                                }
                            }
                            is SecurityResult.Error -> {
                                _localState.value = _localState.value.copy(
                                    errorMessage = SecurityErrorMapper.toPersianMessage(authResult.error)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun disableBiometric() {
        viewModelScope.launch {
            repository.disableBiometricUnlock()
            _localState.value = _localState.value.copy(
                statusMessage = "ورود بیومتریک غیرفعال و کلید Keystore حذف شد.",
                errorMessage = null
            )
        }
    }

    fun changeMasterPassword(currentPassword: CharArray, newPassword: CharArray) {
        viewModelScope.launch {
            _localState.value = _localState.value.copy(isProcessing = true, errorMessage = null, statusMessage = null)
            val result = try {
                repository.changeMasterPassword(currentPassword, newPassword)
            } finally {
                ByteArrayUtils.wipe(currentPassword, newPassword)
            }
            when (result) {
                is SecurityResult.Success -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        statusMessage = "رمز اصلی با موفقیت تغییر یافت و کلید مادر حفظ شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(result.error)
                    )
                }
            }
        }
    }

    fun lockNow() {
        viewModelScope.launch {
            clearSensitiveUiState(includeShareCache = true)
            repository.lockVault()
        }
    }

    fun triggerPanicLock() {
        viewModelScope.launch {
            panicLock.triggerPanicLock()
        }
    }

    override fun onCleared() {
        unregisterCleaner()
        clearDecryptedStorageOnly(includeShareCache = true)
        super.onCleared()
    }
}

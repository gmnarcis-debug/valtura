package com.example.core.common

import android.content.Context
import com.example.core.biometric.BiometricPromptHelper
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.AuthRateLimiter
import com.example.core.security.VaultAutoLockManager
import com.example.core.security.VaultPanicLock
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.data.repository.VaultStorageRepositoryImpl
import com.example.data.storage.VaultEncryptedFileStore
import com.example.data.storage.VaultMediaImportExportManager
import com.example.data.storage.VaultThumbnailMemoryCache
import com.example.domain.repository.VaultSecurityRepository
import com.example.domain.repository.VaultStorageRepository
import com.example.domain.usecase.CreateVaultFolderUseCase
import com.example.domain.usecase.CreateVaultItemUseCase
import com.example.domain.usecase.DeleteVaultFolderUseCase
import com.example.domain.usecase.DeleteVaultItemUseCase
import com.example.domain.usecase.GetVaultFoldersUseCase
import com.example.domain.usecase.GetVaultItemUseCase
import com.example.domain.usecase.GetVaultItemsUseCase
import com.example.domain.usecase.MoveVaultFolderUseCase
import com.example.domain.usecase.MoveVaultItemUseCase
import com.example.domain.usecase.ObserveStorageChangeUseCase
import com.example.domain.usecase.RenameVaultFolderUseCase
import com.example.domain.usecase.UpdateVaultItemUseCase
import com.example.domain.usecase.VaultStorageUseCases
import com.example.domain.usecase.VerifyVaultItemIntegrityUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight manual constructor-injection container for Vaultora.
 * Preserves Phase 01 & 02 components while wiring Phase 03-A & 03-B storage & media managers.
 */
object VaultServiceLocator {

    @Volatile
    private var repositoryInstance: VaultSecurityRepository? = null

    @Volatile
    private var storageRepositoryInstance: VaultStorageRepository? = null

    @Volatile
    private var fileStoreInstance: VaultEncryptedFileStore? = null

    @Volatile
    private var mediaManagerInstance: VaultMediaImportExportManager? = null

    private val panicMediaCleanerRegistered = AtomicBoolean(false)

    private val appSupervisorScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + dispatchers.main)
    }

    val clock: MonotonicClock by lazy { SystemMonotonicClock }
    val dispatchers: DispatchersProvider by lazy { DefaultDispatchersProvider() }
    val cryptoEngine: VaultCryptoEngine by lazy { VaultCryptoEngine() }
    val hkdf: VaultHkdf by lazy { VaultHkdf() }
    val chunkedStreamCipher: ChunkedStreamCipher by lazy { ChunkedStreamCipher(cryptoEngine, hkdf) }
    val keyDerivation: VaultKeyDerivation by lazy { VaultKeyDerivation() }
    val recoveryKeyManager: VaultRecoveryKeyManager by lazy { VaultRecoveryKeyManager(hkdf) }
    val keyManager: VaultKeyManager by lazy {
        VaultKeyManager(cryptoEngine, keyDerivation, recoveryKeyManager)
    }
    val keystoreManager: VaultKeystoreManager by lazy { VaultKeystoreManager() }
    val biometricHelper: BiometricPromptHelper by lazy { BiometricPromptHelper() }
    val sessionManager: VaultSessionManager by lazy { VaultSessionManager(hkdf, clock) }
    val rateLimiter: AuthRateLimiter by lazy { AuthRateLimiter(clock) }
    val autoLockManager: VaultAutoLockManager by lazy {
        VaultAutoLockManager(
            sessionManager = sessionManager,
            clock = clock,
            scope = appSupervisorScope
        )
    }
    val panicLock: VaultPanicLock by lazy { VaultPanicLock(sessionManager) }
    val thumbnailMemoryCache: VaultThumbnailMemoryCache by lazy { VaultThumbnailMemoryCache() }

    private fun ensurePanicMediaCleanerRegistered() {
        if (panicMediaCleanerRegistered.compareAndSet(false, true)) {
            sessionManager.registerOnLockCleaner {
                thumbnailMemoryCache.wipeAll()
                (storageRepositoryInstance as? VaultStorageRepositoryImpl)?.invalidateAllMediaLeases()
                mediaManagerInstance?.cleanupAllTransientCaches(includeShare = false)
                fileStoreInstance?.cleanupCacheAndStaleTempFiles(includeShareCache = false)
            }
            panicLock.registerSensitiveStateCleaner {
                thumbnailMemoryCache.wipeAll()
                (storageRepositoryInstance as? VaultStorageRepositoryImpl)?.invalidateAllMediaLeases()
                mediaManagerInstance?.cleanupAllTransientCaches(includeShare = true)
                fileStoreInstance?.cleanupCacheAndStaleTempFiles(includeShareCache = true)
            }
        }
    }

    fun provideFileStore(context: Context): VaultEncryptedFileStore {
        return fileStoreInstance ?: synchronized(this) {
            fileStoreInstance ?: VaultEncryptedFileStore(
                appContext = context.applicationContext,
                streamCipher = chunkedStreamCipher
            ).also { fileStoreInstance = it }
        }
    }

    fun provideSecurityRepository(context: Context): VaultSecurityRepository {
        return repositoryInstance ?: synchronized(this) {
            repositoryInstance ?: run {
                val appContext = context.applicationContext
                val db = VaultDatabase.getInstance(appContext)
                VaultSecurityRepositoryImpl(
                    appContext = appContext,
                    configDao = db.vaultConfigDao(),
                    itemSkeletonDao = db.vaultItemSkeletonDao(),
                    keyManager = keyManager,
                    keyDerivation = keyDerivation,
                    cryptoEngine = cryptoEngine,
                    keystoreManager = keystoreManager,
                    sessionManager = sessionManager,
                    dispatchers = dispatchers,
                    rateLimiter = rateLimiter,
                    autoLockManager = autoLockManager,
                    database = db
                ).also { repositoryInstance = it }
            }
        }
    }

    fun provideStorageRepository(context: Context): VaultStorageRepository {
        ensurePanicMediaCleanerRegistered()
        return storageRepositoryInstance ?: synchronized(this) {
            storageRepositoryInstance ?: run {
                val appContext = context.applicationContext
                val db = VaultDatabase.getInstance(appContext)
                val fileStore = provideFileStore(appContext)
                VaultStorageRepositoryImpl(
                    database = db,
                    itemDao = db.vaultItemSkeletonDao(),
                    folderDao = db.vaultFolderDao(),
                    fileStore = fileStore,
                    cryptoEngine = cryptoEngine,
                    hkdf = hkdf,
                    sessionManager = sessionManager,
                    dispatchers = dispatchers
                ).also { storageRepositoryInstance = it }
            }
        }
    }

    fun provideStorageUseCases(context: Context): VaultStorageUseCases {
        val repo = provideStorageRepository(context)
        return VaultStorageUseCases(
            observeChanges = ObserveStorageChangeUseCase(repo),
            createItem = CreateVaultItemUseCase(repo),
            getItem = GetVaultItemUseCase(repo),
            getItems = GetVaultItemsUseCase(repo),
            updateItem = UpdateVaultItemUseCase(repo),
            deleteItem = DeleteVaultItemUseCase(repo),
            moveItem = MoveVaultItemUseCase(repo),
            createFolder = CreateVaultFolderUseCase(repo),
            renameFolder = RenameVaultFolderUseCase(repo),
            moveFolder = MoveVaultFolderUseCase(repo),
            getFolders = GetVaultFoldersUseCase(repo),
            deleteFolder = DeleteVaultFolderUseCase(repo),
            verifyIntegrity = VerifyVaultItemIntegrityUseCase(repo)
        )
    }

    fun provideMediaImportExportManager(context: Context): VaultMediaImportExportManager {
        ensurePanicMediaCleanerRegistered()
        return mediaManagerInstance ?: synchronized(this) {
            mediaManagerInstance ?: run {
                val appContext = context.applicationContext
                VaultMediaImportExportManager(
                    appContext = appContext,
                    storageRepository = provideStorageRepository(appContext),
                    fileStore = provideFileStore(appContext),
                    sessionManager = sessionManager,
                    dispatchers = dispatchers,
                    clock = clock
                ).also { mediaManagerInstance = it }
            }
        }
    }

    fun cleanupTransientArtifactsOnStartup(context: Context) {
        provideFileStore(context).cleanupCacheAndStaleTempFiles(includeShareCache = true)
        thumbnailMemoryCache.wipeAll()
    }

    fun onAppForegroundedCleanup(context: Context) {
        mediaManagerInstance?.let { manager ->
            manager.cleanupShareIfExpired()
            if (!sessionManager.isUnlocked()) {
                manager.cleanupAllTransientCaches(includeShare = true)
                thumbnailMemoryCache.wipeAll()
            }
        } ?: provideFileStore(context).cleanupEphemeralPdfCache()
    }
}

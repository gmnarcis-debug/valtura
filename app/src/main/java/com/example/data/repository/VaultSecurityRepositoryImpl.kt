package com.example.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.core.common.ByteArrayUtils
import com.example.core.common.DispatchersProvider
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.PasswordNormalizer
import com.example.core.keymanagement.PasswordStrengthEvaluator
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.AuthRateLimiter
import com.example.core.security.AutoLockTimeout
import com.example.core.security.VaultAutoLockManager
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.dao.VaultConfigDao
import com.example.data.database.dao.VaultItemSkeletonDao
import com.example.data.database.entity.VaultConfigEntity
import com.example.data.database.entity.VaultItemSkeletonEntity
import com.example.domain.model.VaultStatus
import com.example.domain.repository.StagedVaultSetup
import com.example.domain.repository.VaultSecurityRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.crypto.Cipher

@OptIn(ExperimentalCoroutinesApi::class)
class VaultSecurityRepositoryImpl(
    private val appContext: Context,
    private val configDao: VaultConfigDao,
    private val itemSkeletonDao: VaultItemSkeletonDao,
    private val keyManager: VaultKeyManager,
    private val keyDerivation: VaultKeyDerivation,
    private val cryptoEngine: VaultCryptoEngine,
    private val keystoreManager: VaultKeystoreManager,
    private val sessionManager: VaultSessionManager,
    private val dispatchers: DispatchersProvider,
    private val rateLimiter: AuthRateLimiter = AuthRateLimiter(),
    private val autoLockManager: VaultAutoLockManager? = null,
    private val database: VaultDatabase? = null
) : VaultSecurityRepository {

    private val authMutex = Mutex()
    private val stagingMutex = Mutex()

    private var stagedProvisionedKeys: VaultKeyManager.ProvisionedVaultKeys? = null
    private var stagedChallenge: VaultKeyManager.RecoveryKeyChallenge? = null

    override fun observeVaultStatus(): Flow<VaultStatus> {
        val countFlow = configDao.observePrimaryConfig().flatMapLatest { config ->
            if (config == null) flowOf(0) else itemSkeletonDao.observeItemCount(config.vaultId)
        }
        return combine(
            configDao.observePrimaryConfig(),
            sessionManager.sessionState,
            countFlow
        ) { config, sessionState, itemCount ->
            if (config == null) {
                VaultStatus(
                    isInitialized = false,
                    isUnlocked = false,
                    setupCompleted = false
                )
            } else {
                val timeout = AutoLockTimeout.fromDurationMs(config.autoLockTimeoutMs)
                autoLockManager?.updateTimeoutPolicy(timeout)
                VaultStatus(
                    isInitialized = true,
                    isUnlocked = sessionState is VaultSessionManager.SessionState.Unlocked,
                    setupCompleted = config.setupCompleted,
                    vaultId = config.vaultId,
                    formatVersion = config.formatVersion,
                    argon2Params = config.toArgon2Params(),
                    biometricEnabled = config.biometricEnabled,
                    biometricKeyInvalidated = config.biometricInvalidated,
                    autoLockTimeout = timeout,
                    recoveryPendingRotation = config.recoveryPendingRotation,
                    encryptedSkeletonItemsCount = itemCount
                )
            }
        }
    }

    override suspend fun initializeVault(
        masterPassword: CharArray,
        customArgon2Params: VaultKeyDerivation.Argon2Params?
    ): SecurityResult<String> = withContext(dispatchers.default) {
        val existing = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
        if (existing != null) {
            return@withContext SecurityResult.Error(SecurityError.VaultAlreadyInitialized)
        }

        val vaultId = UUID.randomUUID().toString()
        val params = customArgon2Params ?: keyDerivation.recommendParams(appContext)
        val provisionedResult = keyManager.createVaultKeys(
            vaultId = vaultId,
            masterPassword = masterPassword,
            argon2Params = params,
            passwordNormVersion = PasswordNormalizer.CURRENT_VERSION
        )
        val provisioned = when (provisionedResult) {
            is SecurityResult.Success -> provisionedResult.value
            is SecurityResult.Error -> return@withContext provisionedResult
        }

        val now = System.currentTimeMillis()
        val entity = VaultConfigEntity(
            id = VaultConfigEntity.PRIMARY_VAULT_ROW_ID,
            vaultId = vaultId,
            formatVersion = VaultConfigEntity.CURRENT_FORMAT_VERSION,
            argon2ParamVersion = params.paramVersion,
            argon2MemoryKiB = params.memoryKiB,
            argon2Iterations = params.iterations,
            argon2Parallelism = params.parallelism,
            passwordSalt = provisioned.passwordSalt,
            passwordWrappedMasterKey = provisioned.passwordWrappedMasterKey,
            recoverySalt = provisioned.recoverySalt,
            recoveryWrappedMasterKey = provisioned.recoveryWrappedMasterKey,
            biometricEnabled = false,
            biometricIv = null,
            biometricWrappedMasterKey = null,
            biometricInvalidated = false,
            setupCompleted = true,
            passwordNormVersion = provisioned.passwordNormVersion,
            autoLockTimeoutMs = AutoLockTimeout.IMMEDIATE.durationMs,
            recoveryPendingRotation = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )

        return@withContext try {
            withContext(dispatchers.io) {
                configDao.upsertConfig(entity)
            }
            val sessionOpen = sessionManager.openSession(
                vaultId = vaultId,
                masterKey = provisioned.masterKey,
                wipeCallerCopy = true
            )
            when (sessionOpen) {
                is SecurityResult.Success -> SecurityResult.Success(provisioned.displayRecoveryKey)
                is SecurityResult.Error -> sessionOpen
            }
        } catch (e: Exception) {
            provisioned.wipeSecrets()
            SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
        }
    }

    override suspend fun stageVaultSetup(
        masterPassword: CharArray,
        customArgon2Params: VaultKeyDerivation.Argon2Params?
    ): SecurityResult<StagedVaultSetup> = withContext(dispatchers.default) {
        val existing = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
        if (existing != null && existing.setupCompleted) {
            return@withContext SecurityResult.Error(SecurityError.VaultAlreadyInitialized)
        }

        val strength = PasswordStrengthEvaluator.evaluate(masterPassword)
        if (!strength.isAcceptable) {
            return@withContext SecurityResult.Error(SecurityError.WeakPassword(strength.feedbackFa))
        }

        val vaultId = UUID.randomUUID().toString()
        val params = customArgon2Params ?: keyDerivation.recommendParams(appContext)
        val provisionedResult = keyManager.createVaultKeys(
            vaultId = vaultId,
            masterPassword = masterPassword,
            argon2Params = params,
            passwordNormVersion = PasswordNormalizer.CURRENT_VERSION
        )
        val provisioned = when (provisionedResult) {
            is SecurityResult.Success -> provisionedResult.value
            is SecurityResult.Error -> return@withContext provisionedResult
        }

        val challenge = keyManager.createRecoveryKeyChallenge(provisioned.displayRecoveryKey)
        stagingMutex.withLock {
            stagedProvisionedKeys?.wipeSecrets()
            stagedProvisionedKeys = provisioned
            stagedChallenge = challenge
        }

        SecurityResult.Success(
            StagedVaultSetup(
                stagedVaultId = vaultId,
                displayRecoveryKey = provisioned.displayRecoveryKey,
                challengeSegmentIndicesZeroBased = challenge.segmentIndicesZeroBased
            )
        )
    }

    override suspend fun confirmAndCommitVaultSetup(
        stagedVaultId: String,
        segmentAnswers: Map<Int, String>
    ): SecurityResult<Unit> = withContext(dispatchers.default) {
        val (provisioned, challenge) = stagingMutex.withLock {
            stagedProvisionedKeys to stagedChallenge
        }
        if (provisioned == null || challenge == null || provisioned.vaultId != stagedVaultId) {
            return@withContext SecurityResult.Error(SecurityError.SetupNotConfirmed)
        }

        val verifyResult = keyManager.verifyRecoveryKeySetup(
            provisioned = provisioned,
            challenge = challenge,
            userAnswers = segmentAnswers
        )
        if (verifyResult is SecurityResult.Error) {
            return@withContext verifyResult
        }

        val now = System.currentTimeMillis()
        val entity = VaultConfigEntity(
            id = VaultConfigEntity.PRIMARY_VAULT_ROW_ID,
            vaultId = provisioned.vaultId,
            formatVersion = VaultConfigEntity.CURRENT_FORMAT_VERSION,
            argon2ParamVersion = provisioned.argon2Params.paramVersion,
            argon2MemoryKiB = provisioned.argon2Params.memoryKiB,
            argon2Iterations = provisioned.argon2Params.iterations,
            argon2Parallelism = provisioned.argon2Params.parallelism,
            passwordSalt = provisioned.passwordSalt,
            passwordWrappedMasterKey = provisioned.passwordWrappedMasterKey,
            recoverySalt = provisioned.recoverySalt,
            recoveryWrappedMasterKey = provisioned.recoveryWrappedMasterKey,
            biometricEnabled = false,
            biometricIv = null,
            biometricWrappedMasterKey = null,
            biometricInvalidated = false,
            setupCompleted = true,
            passwordNormVersion = provisioned.passwordNormVersion,
            autoLockTimeoutMs = AutoLockTimeout.IMMEDIATE.durationMs,
            recoveryPendingRotation = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )

        return@withContext try {
            withContext(dispatchers.io) {
                configDao.upsertConfig(entity)
            }
            autoLockManager?.updateTimeoutPolicy(AutoLockTimeout.IMMEDIATE)
            val sessionOpen = sessionManager.openSession(
                vaultId = provisioned.vaultId,
                masterKey = provisioned.masterKey,
                wipeCallerCopy = true
            )
            stagingMutex.withLock {
                stagedProvisionedKeys?.wipeSecrets()
                stagedProvisionedKeys = null
                stagedChallenge = null
            }
            sessionOpen
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.StorageError(e::class.java.simpleName))
        }
    }

    override suspend fun cancelStagedVaultSetup() {
        stagingMutex.withLock {
            stagedProvisionedKeys?.wipeSecrets()
            stagedProvisionedKeys = null
            stagedChallenge = null
        }
    }

    override suspend fun unlockWithPassword(password: CharArray): SecurityResult<Unit> {
        if (!authMutex.tryLock()) {
            return SecurityResult.Error(SecurityError.ConcurrentAuthInProgress)
        }
        return try {
            withContext(dispatchers.default) {
                when (val rateCheck = rateLimiter.checkAllowed()) {
                    is SecurityResult.Error -> return@withContext rateCheck
                    is SecurityResult.Success -> Unit
                }

                val config = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
                    ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)

                if (!config.setupCompleted) {
                    return@withContext SecurityResult.Error(SecurityError.SetupNotConfirmed)
                }

                val unwrapResult = keyManager.unwrapMasterKeyWithPassword(
                    vaultId = config.vaultId,
                    password = password,
                    passwordSalt = config.passwordSalt,
                    argon2Params = config.toArgon2Params(),
                    passwordWrappedMasterKey = config.passwordWrappedMasterKey,
                    passwordNormVersion = config.passwordNormVersion
                )
                when (unwrapResult) {
                    is SecurityResult.Success -> {
                        rateLimiter.recordSuccess()
                        autoLockManager?.updateTimeoutPolicy(
                            AutoLockTimeout.fromDurationMs(config.autoLockTimeoutMs)
                        )
                        sessionManager.openSession(
                            vaultId = config.vaultId,
                            masterKey = unwrapResult.value,
                            wipeCallerCopy = true
                        )
                    }
                    is SecurityResult.Error -> {
                        if (unwrapResult.error is SecurityError.InvalidPassword) {
                            rateLimiter.recordFailure()
                        }
                        unwrapResult
                    }
                }
            }
        } finally {
            authMutex.unlock()
        }
    }

    override suspend fun unlockWithRecoveryKey(formattedRecoveryKey: String): SecurityResult<Unit> {
        if (!authMutex.tryLock()) {
            return SecurityResult.Error(SecurityError.ConcurrentAuthInProgress)
        }
        return try {
            withContext(dispatchers.default) {
                val config = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
                    ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)

                val unwrapResult = keyManager.unwrapMasterKeyWithRecoveryKey(
                    vaultId = config.vaultId,
                    formattedRecoveryKey = formattedRecoveryKey,
                    recoverySalt = config.recoverySalt,
                    recoveryWrappedMasterKey = config.recoveryWrappedMasterKey
                )
                when (unwrapResult) {
                    is SecurityResult.Success -> {
                        rateLimiter.recordSuccess()
                        autoLockManager?.updateTimeoutPolicy(
                            AutoLockTimeout.fromDurationMs(config.autoLockTimeoutMs)
                        )
                        sessionManager.openSession(
                            vaultId = config.vaultId,
                            masterKey = unwrapResult.value,
                            wipeCallerCopy = true
                        )
                    }
                    is SecurityResult.Error -> unwrapResult
                }
            }
        } finally {
            authMutex.unlock()
        }
    }

    override suspend fun changeMasterPassword(
        currentPassword: CharArray,
        newPassword: CharArray
    ): SecurityResult<Unit> = withContext(dispatchers.default) {
        val strength = PasswordStrengthEvaluator.evaluate(newPassword)
        if (!strength.isAcceptable) {
            return@withContext SecurityResult.Error(SecurityError.WeakPassword(strength.feedbackFa))
        }

        val config = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
            ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)

        val currentMkResult = keyManager.unwrapMasterKeyWithPassword(
            vaultId = config.vaultId,
            password = currentPassword,
            passwordSalt = config.passwordSalt,
            argon2Params = config.toArgon2Params(),
            passwordWrappedMasterKey = config.passwordWrappedMasterKey,
            passwordNormVersion = config.passwordNormVersion
        )
        val masterKey = when (currentMkResult) {
            is SecurityResult.Success -> currentMkResult.value
            is SecurityResult.Error -> return@withContext currentMkResult
        }

        return@withContext try {
            val params = keyDerivation.recommendParams(appContext)
            val rewrapResult = keyManager.rewrapMasterKeyWithNewPassword(
                vaultId = config.vaultId,
                masterKey = masterKey,
                newPassword = newPassword,
                argon2Params = params,
                passwordNormVersion = PasswordNormalizer.CURRENT_VERSION
            )
            when (rewrapResult) {
                is SecurityResult.Success -> {
                    val bundle = rewrapResult.value
                    val updated = config.copy(
                        argon2ParamVersion = bundle.argon2Params.paramVersion,
                        argon2MemoryKiB = bundle.argon2Params.memoryKiB,
                        argon2Iterations = bundle.argon2Params.iterations,
                        argon2Parallelism = bundle.argon2Params.parallelism,
                        passwordNormVersion = bundle.passwordNormVersion,
                        passwordSalt = bundle.newPasswordSalt,
                        passwordWrappedMasterKey = bundle.newPasswordWrappedMasterKey,
                        recoveryPendingRotation = false,
                        updatedAtEpochMs = System.currentTimeMillis()
                    )
                    persistConfigAtomically(updated)
                    SecurityResult.Success(Unit)
                }
                is SecurityResult.Error -> rewrapResult
            }
        } finally {
            ByteArrayUtils.wipe(masterKey)
        }
    }

    override suspend fun resetMasterPasswordAfterRecovery(
        newPassword: CharArray
    ): SecurityResult<Unit> = withContext(dispatchers.default) {
        val strength = PasswordStrengthEvaluator.evaluate(newPassword)
        if (!strength.isAcceptable) {
            return@withContext SecurityResult.Error(SecurityError.WeakPassword(strength.feedbackFa))
        }

        val config = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
            ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)

        sessionManager.withMasterKey { vaultId, masterKey ->
            val params = keyDerivation.recommendParams(appContext)
            val rewrapResult = keyManager.rewrapMasterKeyWithNewPassword(
                vaultId = vaultId,
                masterKey = masterKey,
                newPassword = newPassword,
                argon2Params = params,
                passwordNormVersion = PasswordNormalizer.CURRENT_VERSION
            )
            when (rewrapResult) {
                is SecurityResult.Success -> {
                    val bundle = rewrapResult.value
                    val updated = config.copy(
                        argon2ParamVersion = bundle.argon2Params.paramVersion,
                        argon2MemoryKiB = bundle.argon2Params.memoryKiB,
                        argon2Iterations = bundle.argon2Params.iterations,
                        argon2Parallelism = bundle.argon2Params.parallelism,
                        passwordNormVersion = bundle.passwordNormVersion,
                        passwordSalt = bundle.newPasswordSalt,
                        passwordWrappedMasterKey = bundle.newPasswordWrappedMasterKey,
                        recoveryPendingRotation = false,
                        updatedAtEpochMs = System.currentTimeMillis()
                    )
                    persistConfigAtomically(updated)
                    SecurityResult.Success(Unit)
                }
                is SecurityResult.Error -> rewrapResult
            }
        }
    }

    override suspend fun updateAutoLockTimeout(timeout: AutoLockTimeout): SecurityResult<Unit> =
        withContext(dispatchers.io) {
            val config = configDao.getPrimaryConfig()
                ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)
            configDao.updateAutoLockTimeout(timeout.durationMs, System.currentTimeMillis())
            autoLockManager?.updateTimeoutPolicy(timeout)
            SecurityResult.Success(Unit)
        }

    override suspend fun prepareBiometricEnrollmentCipher(): SecurityResult<Cipher> =
        withContext(dispatchers.io) {
            if (!sessionManager.isUnlocked()) {
                return@withContext SecurityResult.Error(SecurityError.VaultLocked)
            }
            keystoreManager.prepareForBiometricEnrollment()
        }

    override suspend fun completeBiometricEnrollment(
        authenticatedCipher: Cipher
    ): SecurityResult<Unit> = withContext(dispatchers.io) {
        val config = configDao.getPrimaryConfig()
            ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)

        sessionManager.withMasterKey { vaultId, masterKey ->
            val wrapResult = keystoreManager.wrapMasterKeyWithAuthenticatedCipher(
                vaultId = vaultId,
                masterKey = masterKey,
                authenticatedCipher = authenticatedCipher
            )
            when (wrapResult) {
                is SecurityResult.Success -> {
                    val updated = config.copy(
                        biometricEnabled = true,
                        biometricIv = wrapResult.value.iv,
                        biometricWrappedMasterKey = wrapResult.value.ciphertextWithTag,
                        biometricInvalidated = false,
                        updatedAtEpochMs = System.currentTimeMillis()
                    )
                    persistConfigAtomically(updated)
                    SecurityResult.Success(Unit)
                }
                is SecurityResult.Error -> wrapResult
            }
        }
    }

    override suspend fun prepareBiometricUnlockCipher(): SecurityResult<Cipher> =
        withContext(dispatchers.io) {
            val config = configDao.getPrimaryConfig()
                ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)
            val iv = config.biometricIv
            if (!config.biometricEnabled || iv == null || config.biometricWrappedMasterKey == null) {
                return@withContext SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            }
            val cipherResult = keystoreManager.prepareForBiometricUnlock(iv)
            if (cipherResult is SecurityResult.Error &&
                cipherResult.error is SecurityError.KeystoreInvalidated
            ) {
                persistConfigAtomically(
                    config.copy(
                        biometricEnabled = false,
                        biometricIv = null,
                        biometricWrappedMasterKey = null,
                        biometricInvalidated = true,
                        updatedAtEpochMs = System.currentTimeMillis()
                    )
                )
            }
            cipherResult
        }

    override suspend fun completeBiometricUnlock(
        authenticatedCipher: Cipher
    ): SecurityResult<Unit> {
        if (!authMutex.tryLock()) {
            return SecurityResult.Error(SecurityError.ConcurrentAuthInProgress)
        }
        return try {
            withContext(dispatchers.io) {
                val config = configDao.getPrimaryConfig()
                    ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)
                val wrapped = config.biometricWrappedMasterKey
                    ?: return@withContext SecurityResult.Error(SecurityError.KeystoreNotConfigured)

                val unwrapResult = keystoreManager.unwrapMasterKeyWithAuthenticatedCipher(
                    vaultId = config.vaultId,
                    wrappedCiphertextWithTag = wrapped,
                    authenticatedCipher = authenticatedCipher
                )
                when (unwrapResult) {
                    is SecurityResult.Success -> {
                        rateLimiter.recordSuccess()
                        autoLockManager?.updateTimeoutPolicy(
                            AutoLockTimeout.fromDurationMs(config.autoLockTimeoutMs)
                        )
                        sessionManager.openSession(
                            vaultId = config.vaultId,
                            masterKey = unwrapResult.value,
                            wipeCallerCopy = true
                        )
                    }
                    is SecurityResult.Error -> {
                        if (unwrapResult.error is SecurityError.KeystoreInvalidated) {
                            persistConfigAtomically(
                                config.copy(
                                    biometricEnabled = false,
                                    biometricIv = null,
                                    biometricWrappedMasterKey = null,
                                    biometricInvalidated = true,
                                    updatedAtEpochMs = System.currentTimeMillis()
                                )
                            )
                        }
                        unwrapResult
                    }
                }
            }
        } finally {
            authMutex.unlock()
        }
    }

    override suspend fun disableBiometricUnlock(): SecurityResult<Unit> =
        withContext(dispatchers.io) {
            keystoreManager.revokeBiometricKey()
            val config = configDao.getPrimaryConfig()
                ?: return@withContext SecurityResult.Success(Unit)
            persistConfigAtomically(
                config.copy(
                    biometricEnabled = false,
                    biometricIv = null,
                    biometricWrappedMasterKey = null,
                    biometricInvalidated = false,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
            SecurityResult.Success(Unit)
        }

    override suspend fun encryptAndStoreSkeletonRecord(
        itemType: Int,
        plaintextMetadataUtf8: ByteArray
    ): SecurityResult<String> = withContext(dispatchers.default) {
        val itemId = UUID.randomUUID().toString()
        val metadataKeyResult = sessionManager.deriveSubkey(
            domain = VaultHkdf.KeyDomain.ITEM_METADATA,
            contextId = itemId
        )
        val metadataKey = when (metadataKeyResult) {
            is SecurityResult.Success -> metadataKeyResult.value
            is SecurityResult.Error -> return@withContext metadataKeyResult
        }

        val aad = "vaultora:v1:item-meta:$itemId:$itemType".toByteArray(StandardCharsets.UTF_8)
        return@withContext try {
            val encResult = cryptoEngine.encryptToBytes(
                plaintext = plaintextMetadataUtf8,
                key = metadataKey,
                aad = aad
            )
            when (encResult) {
                is SecurityResult.Success -> {
                    val config = withContext(dispatchers.io) { configDao.getPrimaryConfig() }
                        ?: return@withContext SecurityResult.Error(SecurityError.VaultNotInitialized)
                    val now = System.currentTimeMillis()
                    withContext(dispatchers.io) {
                        itemSkeletonDao.upsertItem(
                            VaultItemSkeletonEntity(
                                itemId = itemId,
                                vaultId = config.vaultId,
                                itemType = itemType,
                                formatVersion = 1,
                                encryptedMetadataBlob = encResult.value,
                                createdAtEpochMs = now,
                                updatedAtEpochMs = now
                            )
                        )
                    }
                    SecurityResult.Success(itemId)
                }
                is SecurityResult.Error -> encResult
            }
        } finally {
            ByteArrayUtils.wipe(metadataKey)
        }
    }

    override suspend fun readAndDecryptSkeletonRecord(itemId: String): SecurityResult<ByteArray> =
        withContext(dispatchers.default) {
            val entity = withContext(dispatchers.io) { itemSkeletonDao.getById(itemId) }
                ?: return@withContext SecurityResult.Error(SecurityError.CorruptedPayload)

            val metadataKeyResult = sessionManager.deriveSubkey(
                domain = VaultHkdf.KeyDomain.ITEM_METADATA,
                contextId = entity.itemId
            )
            val metadataKey = when (metadataKeyResult) {
                is SecurityResult.Success -> metadataKeyResult.value
                is SecurityResult.Error -> return@withContext metadataKeyResult
            }

            val aad = "vaultora:v1:item-meta:${entity.itemId}:${entity.itemType}"
                .toByteArray(StandardCharsets.UTF_8)
            return@withContext try {
                cryptoEngine.decryptFromBytes(
                    serializedEnvelope = entity.encryptedMetadataBlob,
                    key = metadataKey,
                    aad = aad
                )
            } finally {
                ByteArrayUtils.wipe(metadataKey)
            }
        }

    override suspend fun lockVault() {
        sessionManager.lock()
    }

    private suspend fun persistConfigAtomically(updated: VaultConfigEntity) {
        withContext(dispatchers.io) {
            val db = database
            if (db != null) {
                db.withTransaction {
                    configDao.updateConfig(updated)
                }
            } else {
                configDao.updateConfig(updated)
            }
        }
    }

    private fun VaultConfigEntity.toArgon2Params(): VaultKeyDerivation.Argon2Params =
        VaultKeyDerivation.Argon2Params(
            paramVersion = argon2ParamVersion,
            memoryKiB = argon2MemoryKiB,
            iterations = argon2Iterations,
            parallelism = argon2Parallelism,
            outputLengthBytes = VaultKeyDerivation.Argon2Params.DEFAULT_OUTPUT_BYTES
        )
}

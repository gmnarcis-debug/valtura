package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.DispatchersProvider
import com.example.core.common.MonotonicClock
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.PasswordNormalizer
import com.example.core.keymanagement.PasswordStrengthEvaluator
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.AuthRateLimiter
import com.example.core.security.AutoLockTimeout
import com.example.core.security.VaultAutoLockManager
import com.example.core.security.VaultPanicLock
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase02SecurityAndAuthTest {

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var db: VaultDatabase
    private lateinit var fakeClock: FakeMonotonicClock
    private lateinit var keystoreBackend: FakeKeystoreBackend
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var rateLimiter: AuthRateLimiter
    private lateinit var autoLockManager: VaultAutoLockManager
    private lateinit var panicLock: VaultPanicLock
    private lateinit var autoLockScope: CoroutineScope
    private lateinit var repository: VaultSecurityRepositoryImpl

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_phase2_test_${System.nanoTime()}.db"
        fakeClock = FakeMonotonicClock(10_000L)
        keystoreBackend = FakeKeystoreBackend()
        openStack()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        context.deleteDatabase(dbFileName)
    }

    private fun openStack(maxSessionLifetimeMs: Long = VaultSessionManager.DEFAULT_MAX_SESSION_LIFETIME_MS) {
        db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        val cryptoEngine = VaultCryptoEngine()
        val hkdf = VaultHkdf()
        val keyDerivation = VaultKeyDerivation()
        val recoveryKeyManager = VaultRecoveryKeyManager(hkdf)
        val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, recoveryKeyManager)
        sessionManager = VaultSessionManager(
            hkdf = hkdf,
            clock = fakeClock,
            maxSessionLifetimeMs = maxSessionLifetimeMs
        )
        rateLimiter = AuthRateLimiter(fakeClock)
        autoLockScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        autoLockManager = VaultAutoLockManager(
            sessionManager = sessionManager,
            clock = fakeClock,
            scope = autoLockScope
        )
        panicLock = VaultPanicLock(sessionManager)
        repository = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = db.vaultConfigDao(),
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = keyManager,
            keyDerivation = keyDerivation,
            cryptoEngine = cryptoEngine,
            keystoreManager = VaultKeystoreManager(keystoreBackend),
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            rateLimiter = rateLimiter,
            autoLockManager = autoLockManager,
            database = db
        )
    }

    @Test
    fun `staged onboarding blocks incomplete setup and commits only after valid recovery confirmation`() = runTest {
        val password = "Strong!Vault#Password99".toCharArray()
        val stageRes = repository.stageVaultSetup(
            masterPassword = password.copyOf(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        )
        assertTrue(stageRes is SecurityResult.Success)
        val staged = (stageRes as SecurityResult.Success).value

        // Before confirmation: DB must have NO config row and status must NOT be initialized
        assertNull(db.vaultConfigDao().getPrimaryConfig())
        val statusBeforeConfirm = repository.observeVaultStatus().first()
        assertFalse(statusBeforeConfirm.isInitialized)
        assertFalse(statusBeforeConfirm.setupCompleted)
        assertFalse(statusBeforeConfirm.isUnlocked)

        // Wrong segment answers must fail and keep vault uninitialized
        val wrongAnswers = staged.challengeSegmentIndicesZeroBased.associateWith { "ZZZZ" }
        val wrongConfirm = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, wrongAnswers)
        assertTrue(wrongConfirm is SecurityResult.Error)
        assertNull(db.vaultConfigDao().getPrimaryConfig())
        assertFalse(sessionManager.isUnlocked())

        // Correct segment answers must unwrap Master Key cryptographically, persist setupCompleted=true, and unlock
        val segments = staged.displayRecoveryKey.split("-").drop(1)
        val rightAnswers = staged.challengeSegmentIndicesZeroBased.associateWith { idx -> segments[idx] }
        val commitRes = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, rightAnswers)
        assertTrue(commitRes is SecurityResult.Success)

        val statusAfterConfirm = repository.observeVaultStatus().first()
        assertTrue(statusAfterConfirm.isInitialized)
        assertTrue(statusAfterConfirm.setupCompleted)
        assertTrue(statusAfterConfirm.isUnlocked)

        // Re-confirming after commit fails because staging was wiped
        val replayCommit = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, rightAnswers)
        assertEquals(SecurityResult.Error(SecurityError.SetupNotConfirmed), replayCommit)
    }

    @Test
    fun `cancelling staged onboarding wipes staging and leaves no vault in database`() = runTest {
        val stageRes = repository.stageVaultSetup(
            masterPassword = "Valid!Pass1234".toCharArray(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val staged = stageRes.value
        val segments = staged.displayRecoveryKey.split("-").drop(1)
        val answers = staged.challengeSegmentIndicesZeroBased.associateWith { segments[it] }

        repository.cancelStagedVaultSetup()
        val commitAfterCancel = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, answers)
        assertEquals(SecurityResult.Error(SecurityError.SetupNotConfirmed), commitAfterCancel)
        assertNull(db.vaultConfigDao().getPrimaryConfig())
    }

    @Test
    fun `weak passwords are rejected and Persian Unicode NFC normalization works deterministically`() = runTest {
        val weakCandidates = listOf("12345678", "aaaaaaaa", "abcdefgh", "short", "11112222")
        for (weak in weakCandidates) {
            assertFalse("Expected $weak to fail strength check", PasswordStrengthEvaluator.evaluate(weak.toCharArray()).isAcceptable)
            val res = repository.stageVaultSetup(
                masterPassword = weak.toCharArray(),
                customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            )
            assertTrue("Expected WeakPassword for $weak", res is SecurityResult.Error && res.error is SecurityError.WeakPassword)
        }

        // Persian + decomposed NFD sequence (e + combining acute) vs composed NFC
        val nfdPassword = Normalizer.normalize("رمز-امن-والتورا-e\u0301#۱۴۰۵", Normalizer.Form.NFD)
        val nfcPassword = Normalizer.normalize("رمز-امن-والتورا-e\u0301#۱۴۰۵", Normalizer.Form.NFC)
        assertNotEquals(nfdPassword, nfcPassword)

        val stageRes = repository.stageVaultSetup(
            masterPassword = nfdPassword.toCharArray(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val segments = stageRes.value.displayRecoveryKey.split("-").drop(1)
        val answers = stageRes.value.challengeSegmentIndicesZeroBased.associateWith { segments[it] }
        assertTrue(repository.confirmAndCommitVaultSetup(stageRes.value.stagedVaultId, answers) is SecurityResult.Success)
        assertEquals(PasswordNormalizer.VERSION_NFC_V1, db.vaultConfigDao().getPrimaryConfig()?.passwordNormVersion)

        repository.lockVault()
        // Unlocking with NFC form of the exact same Unicode Persian password must succeed
        assertTrue(repository.unlockWithPassword(nfcPassword.toCharArray()) is SecurityResult.Success)
    }

    @Test
    fun `recovery unlocks preserves encrypted items and interrupted recovery leaves vault safe`() = runTest {
        val pass1 = "Initial#Pass2026!".toCharArray()
        val pass2 = "Recovered@NewPass#2026!".toCharArray()
        val stageRes = repository.stageVaultSetup(
            masterPassword = pass1.copyOf(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val recoveryKey = stageRes.value.displayRecoveryKey
        val segments = recoveryKey.split("-").drop(1)
        val answers = stageRes.value.challengeSegmentIndicesZeroBased.associateWith { segments[it] }
        assertTrue(repository.confirmAndCommitVaultSetup(stageRes.value.stagedVaultId, answers) is SecurityResult.Success)

        val secretPayload = "اطلاعات بسیار محرمانه کاربر".toByteArray(StandardCharsets.UTF_8)
        val itemId = (repository.encryptAndStoreSkeletonRecord(1, secretPayload) as SecurityResult.Success).value
        repository.lockVault()

        // Invalid recovery key rejected
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidRecoveryKey),
            repository.unlockWithRecoveryKey("VLT1-AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-GGGG-HHHH-IIII-JJJJ-KKKK-LLLL")
        )

        // Interrupted recovery: unlock with recovery key then abort/lock before resetting password
        assertTrue(repository.unlockWithRecoveryKey(recoveryKey) is SecurityResult.Success)
        repository.lockVault() // simulates back/cancel/process kill before new password is set
        db.close()
        openStack()

        assertFalse(sessionManager.isUnlocked())
        assertTrue(repository.unlockWithPassword(pass1.copyOf()) is SecurityResult.Success)
        repository.lockVault()

        // Full recovery: unlock with recovery key -> set new password -> old password fails, new works, data decrypts
        assertTrue(repository.unlockWithRecoveryKey(recoveryKey) is SecurityResult.Success)
        assertTrue(repository.resetMasterPasswordAfterRecovery(pass2.copyOf()) is SecurityResult.Success)

        repository.lockVault()
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidPassword),
            repository.unlockWithPassword(pass1.copyOf())
        )
        assertTrue(repository.unlockWithPassword(pass2.copyOf()) is SecurityResult.Success)
        val decrypted = repository.readAndDecryptSkeletonRecord(itemId)
        assertTrue(decrypted is SecurityResult.Success)
        assertArrayEquals(secretPayload, (decrypted as SecurityResult.Success).value)
    }

    @Test
    fun `monotonic rate limiter enforces bounded cooldowns and resets cleanly without permanent lockout`() = runTest {
        val correctPass = "Correct!Pass9876".toCharArray()
        val stageRes = repository.stageVaultSetup(
            masterPassword = correctPass.copyOf(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val segments = stageRes.value.displayRecoveryKey.split("-").drop(1)
        val answers = stageRes.value.challengeSegmentIndicesZeroBased.associateWith { segments[it] }
        assertTrue(repository.confirmAndCommitVaultSetup(stageRes.value.stagedVaultId, answers) is SecurityResult.Success)
        repository.lockVault()

        // Failures 1 & 2 -> InvalidPassword, no cooldown yet
        assertEquals(SecurityResult.Error(SecurityError.InvalidPassword), repository.unlockWithPassword("WrongPass1!".toCharArray()))
        assertEquals(0L, rateLimiter.getRemainingLockoutSeconds())
        assertEquals(SecurityResult.Error(SecurityError.InvalidPassword), repository.unlockWithPassword("WrongPass2!".toCharArray()))
        assertEquals(0L, rateLimiter.getRemainingLockoutSeconds())

        // Failure 3 triggers 15s monotonic cooldown
        assertEquals(SecurityResult.Error(SecurityError.InvalidPassword), repository.unlockWithPassword("WrongPass3!".toCharArray()))
        assertEquals(15L, rateLimiter.getRemainingLockoutSeconds())

        // Attempt during cooldown must be blocked immediately with RateLimited
        val blocked = repository.unlockWithPassword(correctPass.copyOf())
        assertTrue(blocked is SecurityResult.Error && blocked.error is SecurityError.RateLimited)

        // Advance clock by 14_999ms -> still blocked
        fakeClock.advanceBy(14_999L)
        val stillBlocked = repository.unlockWithPassword(correctPass.copyOf())
        assertTrue(stillBlocked is SecurityResult.Error && stillBlocked.error is SecurityError.RateLimited)

        // Advance remaining 1ms -> allowed again and success resets counter
        fakeClock.advanceBy(1L)
        assertEquals(SecurityResult.Success(Unit), repository.unlockWithPassword(correctPass.copyOf()))
        assertEquals(0L, rateLimiter.getRemainingLockoutSeconds())

        // Even many failures cap at 180s and never permanently lock data
        repository.lockVault()
        repeat(6) {
            fakeClock.advanceBy(200_000L)
            repository.unlockWithPassword("StillWrong#1".toCharArray())
        }
        assertTrue(rateLimiter.getRemainingLockoutSeconds() <= 180L)
        fakeClock.advanceBy(180_000L)
        assertTrue(repository.unlockWithPassword(correctPass.copyOf()) is SecurityResult.Success)
    }

    @Test
    fun `concurrent unlock attempts are guarded cleanly`() = runTest {
        val correctPass = "Concurrent#Test!2026".toCharArray()
        assertTrue(
            repository.initializeVault(
                correctPass.copyOf(),
                VaultKeyDerivation.Argon2Params.STANDARD_PROFILE
            ) is SecurityResult.Success
        )
        repository.lockVault()

        val firstHoldingAuthMutex = CompletableDeferred<Unit>()
        val releaseFirstAttempt = CompletableDeferred<Unit>()
        val realConfigDao = db.vaultConfigDao()
        val barrierConfigDao = object : com.example.data.database.dao.VaultConfigDao by realConfigDao {
            override suspend fun getPrimaryConfig(): com.example.data.database.entity.VaultConfigEntity? {
                firstHoldingAuthMutex.complete(Unit)
                releaseFirstAttempt.await()
                return realConfigDao.getPrimaryConfig()
            }
        }
        val barrierRepo = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = barrierConfigDao,
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = VaultKeyManager(VaultCryptoEngine(), VaultKeyDerivation(), VaultRecoveryKeyManager(VaultHkdf())),
            keyDerivation = VaultKeyDerivation(),
            cryptoEngine = VaultCryptoEngine(),
            keystoreManager = VaultKeystoreManager(keystoreBackend),
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            rateLimiter = rateLimiter,
            autoLockManager = autoLockManager,
            database = db
        )

        val firstAttempt = async(Dispatchers.Default) {
            barrierRepo.unlockWithPassword(correctPass.copyOf())
        }
        firstHoldingAuthMutex.await()

        // While firstAttempt deterministically holds authMutex, a concurrent unlock MUST be rejected
        val secondAttempt = barrierRepo.unlockWithPassword(correctPass.copyOf())
        assertEquals(SecurityResult.Error(SecurityError.ConcurrentAuthInProgress), secondAttempt)

        releaseFirstAttempt.complete(Unit)
        val firstRes = firstAttempt.await()
        assertTrue(firstRes is SecurityResult.Success)

        // Once authMutex is released, subsequent unlock succeeds cleanly
        barrierRepo.lockVault()
        val thirdAttempt = barrierRepo.unlockWithPassword(correctPass.copyOf())
        assertTrue(thirdAttempt is SecurityResult.Success)
    }

    @Test
    fun `auto lock manager locks immediately or after monotonic elapsed delay on foreground`() = runTest {
        assertTrue(
            repository.initializeVault(
                "AutoLock#Strong99".toCharArray(),
                VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            ) is SecurityResult.Success
        )
        var autoLockedNotified = false
        autoLockManager.setOnAutoLockedListener { autoLockedNotified = true }

        // Timed 15s policy
        assertTrue(repository.updateAutoLockTimeout(AutoLockTimeout.SECONDS_15) is SecurityResult.Success)
        assertEquals(AutoLockTimeout.SECONDS_15, repository.observeVaultStatus().first().autoLockTimeout)

        // Return after 10s (< 15s) -> stays unlocked
        autoLockManager.onAppBackgrounded()
        fakeClock.advanceBy(10_000L)
        assertFalse(autoLockManager.onAppForegrounded())
        assertTrue(sessionManager.isUnlocked())
        assertFalse(autoLockedNotified)

        // Return after 16s (>= 15s) -> locks cleanly even if coroutine timer was suspended by Doze
        autoLockManager.onAppBackgrounded()
        fakeClock.advanceBy(16_000L)
        assertTrue(autoLockManager.onAppForegrounded())
        assertFalse(sessionManager.isUnlocked())
        assertTrue(autoLockedNotified)

        // Immediate mode on screen off
        assertTrue(repository.unlockWithPassword("AutoLock#Strong99".toCharArray()) is SecurityResult.Success)
        assertTrue(repository.updateAutoLockTimeout(AutoLockTimeout.IMMEDIATE) is SecurityResult.Success)
        autoLockManager.onScreenOff()
        withContext(Dispatchers.Default) {
            withTimeout(2_000L) {
                sessionManager.sessionState.first { it is VaultSessionManager.SessionState.Locked }
            }
        }
        assertFalse(sessionManager.isUnlocked())
    }

    @Test
    fun `panic lock immediately cancels active crypto job wipes state and increments panic epoch`() = runTest {
        assertTrue(
            repository.initializeVault(
                "Panic#Lock!2026".toCharArray(),
                VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            ) is SecurityResult.Success
        )
        var sensitiveUiCleared = false
        panicLock.registerSensitiveStateCleaner {
            sensitiveUiCleared = true
        }

        val jobStarted = CompletableDeferred<Unit>()
        var capturedJob: Job? = null
        val backgroundCryptoJob = launch(Dispatchers.Default) {
            sessionManager.withMasterKey { _, _ ->
                capturedJob = coroutineContext[Job]
                jobStarted.complete(Unit)
                delay(30_000L)
                SecurityResult.Success(Unit)
            }
        }
        jobStarted.await()

        val initialEpoch = panicLock.panicEpoch.value
        panicLock.triggerPanicLock()
        backgroundCryptoJob.join()

        assertFalse(sessionManager.isUnlocked())
        assertTrue(capturedJob?.isCancelled == true)
        assertTrue(sensitiveUiCleared)
        assertEquals(initialEpoch + 1L, panicLock.panicEpoch.value)
        assertEquals(
            SecurityResult.Error(SecurityError.VaultLocked),
            sessionManager.deriveSubkey(VaultHkdf.KeyDomain.ITEM_CONTENT, "after-panic")
        )
    }

    @Test
    fun `session expires when monotonic lifetime elapses`() = runTest {
        db.close()
        openStack(maxSessionLifetimeMs = 5_000L)
        assertTrue(
            repository.initializeVault(
                "Session!Expire99".toCharArray(),
                VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            ) is SecurityResult.Success
        )
        assertTrue(sessionManager.isUnlocked())

        fakeClock.advanceBy(4_999L)
        assertTrue(sessionManager.checkExpiration())

        fakeClock.advanceBy(1L)
        val afterExpiry = sessionManager.deriveSubkey(VaultHkdf.KeyDomain.ITEM_METADATA, "expired")
        assertEquals(SecurityResult.Error(SecurityError.SessionExpired), afterExpiry)
        assertFalse(sessionManager.isUnlocked())
    }

    @Test
    fun `real Room MIGRATION_1_2 preserves existing v1 vault_config and encrypted vault_items without destructive migration`() = runTest {
        db.close()
        context.deleteDatabase(dbFileName)

        // Provision an actual v1 vault using v1 SQLite schema directly to verify MIGRATION_1_2
        val cryptoEngine = VaultCryptoEngine()
        val hkdf = VaultHkdf()
        val keyDerivation = VaultKeyDerivation()
        val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, VaultRecoveryKeyManager(hkdf))
        val v1VaultId = "11111111-2222-3333-4444-555555555555"
        val v1Password = "PhaseOne#LegacyPass9".toCharArray()
        val provisioned = (keyManager.createVaultKeys(
            vaultId = v1VaultId,
            masterPassword = v1Password.copyOf(),
            argon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE,
            passwordNormVersion = 1
        ) as SecurityResult.Success).value

        // Encrypt a v1 skeleton item with MK
        val itemId = "item-v1-legacy-01"
        val metaKey = (hkdf.deriveDomainKey(provisioned.masterKey, VaultHkdf.KeyDomain.ITEM_METADATA, itemId) as SecurityResult.Success).value
        val sampleMeta = """{"title":"میراث فاز یک"}""".toByteArray(StandardCharsets.UTF_8)
        val aad = "vaultora:v1:item-meta:$itemId:1".toByteArray(StandardCharsets.UTF_8)
        val encBlob = (cryptoEngine.encryptToBytes(sampleMeta, metaKey, aad) as SecurityResult.Success).value

        val dbFile = context.getDatabasePath(dbFileName)
        dbFile.parentFile?.mkdirs()
        val rawV1Db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawV1Db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `vault_config` (
                `id` INTEGER NOT NULL,
                `vault_id` TEXT NOT NULL,
                `format_version` INTEGER NOT NULL,
                `argon2_param_version` INTEGER NOT NULL,
                `argon2_memory_kib` INTEGER NOT NULL,
                `argon2_iterations` INTEGER NOT NULL,
                `argon2_parallelism` INTEGER NOT NULL,
                `password_salt` BLOB NOT NULL,
                `password_wrapped_mk` BLOB NOT NULL,
                `recovery_salt` BLOB NOT NULL,
                `recovery_wrapped_mk` BLOB NOT NULL,
                `biometric_enabled` INTEGER NOT NULL,
                `biometric_iv` BLOB,
                `biometric_wrapped_mk` BLOB,
                `biometric_invalidated` INTEGER NOT NULL,
                `created_at_ms` INTEGER NOT NULL,
                `updated_at_ms` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        rawV1Db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `vault_items` (
                `item_id` TEXT NOT NULL,
                `vault_id` TEXT NOT NULL,
                `item_type` INTEGER NOT NULL,
                `format_version` INTEGER NOT NULL,
                `encrypted_metadata_blob` BLOB NOT NULL,
                `created_at_ms` INTEGER NOT NULL,
                `updated_at_ms` INTEGER NOT NULL,
                PRIMARY KEY(`item_id`)
            )
            """.trimIndent()
        )
        rawV1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_vault_items_vault_id` ON `vault_items` (`vault_id`)")
        rawV1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_vault_items_item_type` ON `vault_items` (`item_type`)")

        rawV1Db.execSQL(
            """
            INSERT INTO `vault_config` (
                id, vault_id, format_version, argon2_param_version, argon2_memory_kib,
                argon2_iterations, argon2_parallelism, password_salt, password_wrapped_mk,
                recovery_salt, recovery_wrapped_mk, biometric_enabled, biometric_iv,
                biometric_wrapped_mk, biometric_invalidated, created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(
                1, v1VaultId, 1,
                provisioned.argon2Params.paramVersion,
                provisioned.argon2Params.memoryKiB,
                provisioned.argon2Params.iterations,
                provisioned.argon2Params.parallelism,
                provisioned.passwordSalt,
                provisioned.passwordWrappedMasterKey,
                provisioned.recoverySalt,
                provisioned.recoveryWrappedMasterKey,
                0, null, null, 0,
                1000L, 1000L
            )
        )
        rawV1Db.execSQL(
            """
            INSERT INTO `vault_items` (
                item_id, vault_id, item_type, format_version, encrypted_metadata_blob, created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(itemId, v1VaultId, 1, 1, encBlob, 1000L, 1000L)
        )
        rawV1Db.version = 1
        rawV1Db.close()
        provisioned.wipeSecrets()

        // Open Room v2 with real MIGRATION_1_2 (no destructive fallback!)
        openStack()
        val migratedConfig = db.vaultConfigDao().getPrimaryConfig()
        assertNotNull(migratedConfig)
        assertEquals(v1VaultId, migratedConfig!!.vaultId)
        assertTrue(migratedConfig.setupCompleted)
        assertEquals(1, migratedConfig.passwordNormVersion)
        assertEquals(0L, migratedConfig.autoLockTimeoutMs)
        assertFalse(migratedConfig.recoveryPendingRotation)

        // Unlock with v1 password & decrypt v1 encrypted item cleanly after migration
        assertTrue(repository.unlockWithPassword(v1Password.copyOf()) is SecurityResult.Success)
        val decryptedLegacyItem = repository.readAndDecryptSkeletonRecord(itemId)
        assertTrue(decryptedLegacyItem is SecurityResult.Success)
        assertArrayEquals(sampleMeta, (decryptedLegacyItem as SecurityResult.Success).value)
    }

    @Test
    fun `biometric unlock works when enrolled and resets cleanly on keystore invalidation`() = runTest {
        val pass = "Biometric!Phase2Pass".toCharArray()
        assertTrue(
            repository.initializeVault(
                pass.copyOf(),
                VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            ) is SecurityResult.Success
        )
        val enrollCipher = (repository.prepareBiometricEnrollmentCipher() as SecurityResult.Success).value
        assertTrue(repository.completeBiometricEnrollment(enrollCipher) is SecurityResult.Success)

        repository.lockVault()
        val unlockCipher = (repository.prepareBiometricUnlockCipher() as SecurityResult.Success).value
        assertTrue(repository.completeBiometricUnlock(unlockCipher) is SecurityResult.Success)
        assertTrue(sessionManager.isUnlocked())

        repository.lockVault()
        keystoreBackend.simulateInvalidated = true
        assertEquals(SecurityResult.Error(SecurityError.KeystoreInvalidated), repository.prepareBiometricUnlockCipher())
        assertTrue(repository.observeVaultStatus().first().biometricKeyInvalidated)
        assertFalse(repository.observeVaultStatus().first().biometricEnabled)
        assertTrue(repository.unlockWithPassword(pass.copyOf()) is SecurityResult.Success)
    }

    private class FakeMonotonicClock(initialMs: Long = 0L) : MonotonicClock {
        private var currentMs = initialMs
        override fun elapsedRealtimeMs(): Long = currentMs
        fun advanceBy(deltaMs: Long) {
            currentMs += deltaMs
        }
    }

    private class FakeKeystoreBackend : KeystoreBackend {
        private var key: SecretKey? = null
        var simulateInvalidated = false

        override fun hasKey(alias: String): SecurityResult<Boolean> =
            SecurityResult.Success(key != null)

        override fun generateBiometricKey(alias: String): SecurityResult<Unit> {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            key = gen.generateKey()
            return SecurityResult.Success(Unit)
        }

        override fun initEncryptCipher(alias: String): SecurityResult<Cipher> {
            val k = key ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k)
            return SecurityResult.Success(cipher)
        }

        override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> {
            if (simulateInvalidated) return SecurityResult.Error(SecurityError.KeystoreInvalidated)
            val k = key ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            return SecurityResult.Success(cipher)
        }

        override fun deleteKey(alias: String): SecurityResult<Unit> {
            key = null
            return SecurityResult.Success(Unit)
        }
    }
}

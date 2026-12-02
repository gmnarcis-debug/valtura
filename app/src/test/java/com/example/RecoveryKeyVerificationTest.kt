package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.DispatchersProvider
import com.example.core.common.MonotonicClock
import com.example.core.common.PersianFormatter
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.AuthRateLimiter
import com.example.core.security.VaultAutoLockManager
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.feature.onboarding.SetupStep
import com.example.feature.onboarding.SetupVaultScreen
import com.example.feature.onboarding.SetupVaultViewModel
import com.example.ui.theme.VaultoraTheme
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RecoveryKeyVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var db: VaultDatabase
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var recoveryKeyManager: VaultRecoveryKeyManager
    private lateinit var keyManager: VaultKeyManager
    private lateinit var repository: VaultSecurityRepositoryImpl

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_recovery_verify_test_${System.nanoTime()}.db"
        db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val cryptoEngine = VaultCryptoEngine()
        val hkdf = VaultHkdf()
        val keyDerivation = VaultKeyDerivation()
        recoveryKeyManager = VaultRecoveryKeyManager(hkdf)
        keyManager = VaultKeyManager(cryptoEngine, keyDerivation, recoveryKeyManager)
        val clock = object : MonotonicClock {
            override fun elapsedRealtimeMs(): Long = 10_000L
        }
        sessionManager = VaultSessionManager(hkdf = hkdf, clock = clock)
        val autoLockManager = VaultAutoLockManager(
            sessionManager = sessionManager,
            clock = clock,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        )
        repository = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = db.vaultConfigDao(),
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = keyManager,
            keyDerivation = keyDerivation,
            cryptoEngine = cryptoEngine,
            keystoreManager = VaultKeystoreManager(FakeKeystoreBackend()),
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            rateLimiter = AuthRateLimiter(clock),
            autoLockManager = autoLockManager,
            database = db
        )
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        context.deleteDatabase(dbFileName)
    }

    @Test
    fun `correct answers for random two challenge segments confirm setup and generated key unlocks vault`() = runTest {
        val originalPass = "Recovery!Flow#Check99".toCharArray()
        val stageResult = repository.stageVaultSetup(
            masterPassword = originalPass.copyOf(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val staged = stageResult.value

        assertEquals(2, staged.challengeSegmentIndicesZeroBased.size)
        assertEquals(2, staged.challengeSegmentIndicesZeroBased.distinct().size)
        assertTrue(staged.challengeSegmentIndicesZeroBased.all { it in 0 until 14 })

        val segments = VaultRecoveryKeyManager.extractSegments(staged.displayRecoveryKey)
        assertEquals(14, segments.size)

        val answers = staged.challengeSegmentIndicesZeroBased.associateWith { idx -> segments[idx] }
        val commitResult = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, answers)
        assertTrue("Expected recovery key confirmation to succeed", commitResult is SecurityResult.Success)
        assertTrue(sessionManager.isUnlocked())

        val secretData = "گواهینامه رمزنگاری‌شده والتورا".toByteArray(StandardCharsets.UTF_8)
        val itemId = (repository.encryptAndStoreSkeletonRecord(1, secretData) as SecurityResult.Success).value

        // Confirm the exact generated recovery key can unlock the vault after locking
        repository.lockVault()
        assertFalse(sessionManager.isUnlocked())
        val recoveryUnlock = repository.unlockWithRecoveryKey(staged.displayRecoveryKey)
        assertTrue("Generated and confirmed recovery key must unlock the vault", recoveryUnlock is SecurityResult.Success)
        assertTrue(sessionManager.isUnlocked())

        val decrypted = repository.readAndDecryptSkeletonRecord(itemId) as SecurityResult.Success
        assertArrayEquals(secretData, decrypted.value)
    }

    @Test
    fun `wrong segment answers and VLT1 prefix entered as first segment are rejected`() = runTest {
        val stageResult = repository.stageVaultSetup(
            masterPassword = "Strong!Vault#Password77".toCharArray(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val staged = stageResult.value
        val segments = VaultRecoveryKeyManager.extractSegments(staged.displayRecoveryKey)
        val (firstIdx, secondIdx) = staged.challengeSegmentIndicesZeroBased

        // Case 1: first wrong, second right
        val wrongFirst = repository.confirmAndCommitVaultSetup(
            staged.stagedVaultId,
            mapOf(firstIdx to "ZZZZ", secondIdx to segments[secondIdx])
        )
        assertEquals(SecurityResult.Error(SecurityError.InvalidRecoveryKey), wrongFirst)

        // Case 2: first right, second wrong
        val wrongSecond = repository.confirmAndCommitVaultSetup(
            staged.stagedVaultId,
            mapOf(firstIdx to segments[firstIdx], secondIdx to "2222")
        )
        assertEquals(SecurityResult.Error(SecurityError.InvalidRecoveryKey), wrongSecond)

        // Case 3: off-by-one mistake where user treats VLT1 as segment #1
        val vltAsSegment = repository.confirmAndCommitVaultSetup(
            staged.stagedVaultId,
            mapOf(firstIdx to "VLT1", secondIdx to segments[secondIdx])
        )
        assertEquals(SecurityResult.Error(SecurityError.InvalidRecoveryKey), vltAsSegment)

        assertNull(db.vaultConfigDao().getPrimaryConfig())
        assertFalse(sessionManager.isUnlocked())
    }

    @Test
    fun `swapped map insertion order succeeds while swapped segment values on wrong indices fail`() = runTest {
        val provisioned = (keyManager.createVaultKeys(
            vaultId = "swap-order-vault",
            masterPassword = "Order!Independence#88".toCharArray(),
            argon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success).value
        val segments = VaultRecoveryKeyManager.extractSegments(provisioned.displayRecoveryKey)

        // Pick two indices whose 4-char segments are guaranteed distinct
        val firstIdx = 2
        val secondIdx = (3 until 14).first { segments[it] != segments[firstIdx] }
        val challenge = VaultKeyManager.RecoveryKeyChallenge(listOf(firstIdx, secondIdx))

        // Correct keys inserted in reverse order (secondIdx first, firstIdx second) -> MUST succeed
        val reversedInsertionMap = linkedMapOf(
            secondIdx to segments[secondIdx],
            firstIdx to segments[firstIdx]
        )
        assertTrue(
            keyManager.verifyRecoveryKeySetup(provisioned, challenge, reversedInsertionMap) is SecurityResult.Success
        )

        // Challenge indices passed in unsorted order with correct key-value map -> MUST succeed
        val reversedChallenge = VaultKeyManager.RecoveryKeyChallenge(listOf(secondIdx, firstIdx))
        assertTrue(
            keyManager.verifyRecoveryKeySetup(
                provisioned,
                reversedChallenge,
                mapOf(firstIdx to segments[firstIdx], secondIdx to segments[secondIdx])
            ) is SecurityResult.Success
        )

        // Swapped values placed under wrong segment indices -> MUST fail
        val wrongIndexValues = mapOf(
            firstIdx to segments[secondIdx],
            secondIdx to segments[firstIdx]
        )
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidRecoveryKey),
            keyManager.verifyRecoveryKeySetup(provisioned, challenge, wrongIndexValues)
        )
        provisioned.wipeSecrets()
    }

    @Test
    fun `first segment index 0 and last segment index 13 verify cleanly without off-by-one`() {
        val provisioned = (keyManager.createVaultKeys(
            vaultId = "boundary-segments-vault",
            masterPassword = "Boundary#Check!2026".toCharArray(),
            argon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success).value

        val segments = VaultRecoveryKeyManager.extractSegments(provisioned.displayRecoveryKey)
        assertEquals(14, segments.size)
        assertNotEquals("VLT1", segments.first())
        assertEquals(
            provisioned.displayRecoveryKey.split("-").drop(1),
            segments
        )

        val boundaryChallenge = VaultKeyManager.RecoveryKeyChallenge(listOf(0, 13))
        val validBoundaryAnswers = mapOf(
            0 to segments[0],
            13 to segments[13]
        )
        assertTrue(
            keyManager.verifyRecoveryKeySetup(provisioned, boundaryChallenge, validBoundaryAnswers) is SecurityResult.Success
        )

        // Off-by-one answers (treating VLT1 as #1, so #14 becomes #13's neighbor) must fail
        val offByOneAnswers = mapOf(
            0 to "VLT1",
            13 to segments[12]
        )
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidRecoveryKey),
            keyManager.verifyRecoveryKeySetup(provisioned, boundaryChallenge, offByOneAnswers)
        )
        provisioned.wipeSecrets()
    }

    @Test
    fun `normalization handles spaces hyphens lowercase newlines ZWNJ and Persian digits`() = runTest {
        val stageResult = repository.stageVaultSetup(
            masterPassword = "Norm!Test#PersianDigits9".toCharArray(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        ) as SecurityResult.Success
        val staged = stageResult.value
        val segments = VaultRecoveryKeyManager.extractSegments(staged.displayRecoveryKey)

        fun makeMessyInput(segment: String): String {
            val lowered = segment.lowercase()
            val persianDigits = PersianFormatter.toPersianDigits(lowered)
            return " \u200C${persianDigits.substring(0, 2)} - ${persianDigits.substring(2)}\n "
        }

        val messyAnswers = staged.challengeSegmentIndicesZeroBased.associateWith { idx ->
            makeMessyInput(segments[idx])
        }
        val commitResult = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, messyAnswers)
        assertTrue("Messy normalized input must pass verification", commitResult is SecurityResult.Success)

        // Also test full recovery key normalization on unlockWithRecoveryKey (lowercase, spaces, newlines, Persian digits)
        repository.lockVault()
        val messyFullKey = PersianFormatter.toPersianDigits(
            staged.displayRecoveryKey
                .lowercase()
                .replace("-", " - ")
        ).let { " \n$it\n\u200C " }

        val unlockWithMessyFullKey = repository.unlockWithRecoveryKey(messyFullKey)
        assertTrue("Messy full recovery key must unlock vault", unlockWithMessyFullKey is SecurityResult.Success)
    }

    @Test
    fun `multiple generated recovery keys covering Base32 letters and digits verify and unwrap cleanly`() {
        val observedLetters = mutableSetOf<Char>()
        val observedDigits = mutableSetOf<Char>()

        repeat(24) { round ->
            val provisioned = (keyManager.createVaultKeys(
                vaultId = "multi-key-$round",
                masterPassword = "Multi!Key#Round$round".toCharArray(),
                argon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            ) as SecurityResult.Success).value

            val displayKey = provisioned.displayRecoveryKey
            assertTrue(displayKey.startsWith("VLT1-"))

            val segments = VaultRecoveryKeyManager.extractSegments(displayKey)
            assertEquals("Must have exactly 14 payload segments excluding VLT1", 14, segments.size)
            assertTrue(segments.all { it.length == 4 })
            segments.joinToString("").forEach { ch ->
                if (ch in 'A'..'Z') observedLetters.add(ch)
                if (ch in '2'..'7') observedDigits.add(ch)
            }

            val challenge = keyManager.createRecoveryKeyChallenge(displayKey)
            assertEquals(2, challenge.segmentIndicesZeroBased.size)
            assertTrue(challenge.segmentIndicesZeroBased.all { it in 0..13 })

            val answers = challenge.segmentIndicesZeroBased.associateWith { idx ->
                val raw = segments[idx]
                if (round % 2 == 0) PersianFormatter.toPersianDigits(raw.lowercase()) else raw
            }
            val verified = keyManager.verifyRecoveryKeySetup(provisioned, challenge, answers)
            assertTrue("Round $round verification failed", verified is SecurityResult.Success)

            val unwrapped = keyManager.unwrapMasterKeyWithRecoveryKey(
                vaultId = provisioned.vaultId,
                formattedRecoveryKey = displayKey,
                recoverySalt = provisioned.recoverySalt,
                recoveryWrappedMasterKey = provisioned.recoveryWrappedMasterKey
            ) as SecurityResult.Success
            assertArrayEquals(provisioned.masterKey, unwrapped.value)

            com.example.core.common.ByteArrayUtils.wipe(unwrapped.value)
            provisioned.wipeSecrets()
        }

        assertTrue("Expected diverse Base32 letters across generated keys", observedLetters.size >= 20)
        assertEquals("Expected all Base32 digits 2..7 across generated keys", ('2'..'7').toSet(), observedDigits)
    }

    @Test
    fun `SetupVaultScreen shows numbered segments 1 to 14 and confirms with normalized messy input`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val singletonDb = VaultDatabase.getInstance(app)
        kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            singletonDb.clearAllTables()
        }

        val viewModel = SetupVaultViewModel(app)
        var completionCallbackTriggered = false

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    VaultoraTheme {
                        SetupVaultScreen(
                            viewModel = viewModel,
                            onBackToWelcome = {},
                            onSetupCompleted = { completionCallbackTriggered = true }
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Step 1: Create strong master password
            composeRule.onNodeWithTag("setup_password_input")
                .performScrollTo()
                .performTextInput("UiRecovery!Strong#2026")
            composeRule.onNodeWithTag("setup_confirm_password_input")
                .performScrollTo()
                .performTextInput("UiRecovery!Strong#2026")
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("setup_create_password_button")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()

            val deadline = System.currentTimeMillis() + 20_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                composeRule.mainClock.advanceTimeByFrame()
                val st = viewModel.uiState.value
                if (st.step == SetupStep.SHOW_RECOVERY_KEY || (!st.isProcessing && st.errorMessage != null)) {
                    break
                }
                Thread.sleep(20L)
            }
            val postSubmitState = viewModel.uiState.value
            assertNull("Unexpected setup error: ${postSubmitState.errorMessage}", postSubmitState.errorMessage)
            assertEquals("Expected SHOW_RECOVERY_KEY, got $postSubmitState", SetupStep.SHOW_RECOVERY_KEY, postSubmitState.step)
            composeRule.waitForIdle()

            val staged = viewModel.uiState.value.stagedSetup!!
            val segments = VaultRecoveryKeyManager.extractSegments(staged.displayRecoveryKey)
            assertEquals(14, segments.size)

            // Verify raw recovery key and all 14 numbered segment badges (1..14, excluding VLT1)
            composeRule.onNodeWithTag("setup_recovery_key_text")
                .performScrollTo()
                .assertIsDisplayed()
            for (idx in 0 until 14) {
                val badgeTag = "setup_recovery_segment_${idx + 1}"
                val expectedHumanLabel = "بخش ${PersianFormatter.toPersianDigits(idx + 1)}"
                composeRule.onNodeWithTag(badgeTag)
                    .performScrollTo()
                    .assertIsDisplayed()
                composeRule.onNode(
                    androidx.compose.ui.test.hasParent(androidx.compose.ui.test.hasTestTag(badgeTag)) and
                        androidx.compose.ui.test.hasText(expectedHumanLabel),
                    useUnmergedTree = true
                ).assertIsDisplayed()
                composeRule.onNode(
                    androidx.compose.ui.test.hasParent(androidx.compose.ui.test.hasTestTag(badgeTag)) and
                        androidx.compose.ui.test.hasText(segments[idx]),
                    useUnmergedTree = true
                ).assertIsDisplayed()
            }

            // Proceed to confirmation step
            composeRule.onNodeWithTag("setup_proceed_confirm_button")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                viewModel.uiState.value.step == SetupStep.CONFIRM_RECOVERY_KEY
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("setup_confirm_complete_button")
                .performScrollTo()
                .assertIsNotEnabled()

            // Verify UI labels use 1-based numbers and enter messy lowercase + space + hyphen + Persian digits
            staged.challengeSegmentIndicesZeroBased.forEach { idx ->
                val expectedHumanNum = PersianFormatter.toPersianDigits(idx + 1)
                composeRule.onNodeWithText("بخش شماره $expectedHumanNum از ۱۴ (۴ کاراکتر)")
                    .performScrollTo()
                    .assertIsDisplayed()

                val segment = segments[idx]
                val messyTyped = " ${segment.take(2).lowercase()}-${PersianFormatter.toPersianDigits(segment.drop(2))}"
                composeRule.onNodeWithTag("confirm_segment_input_$idx")
                    .performScrollTo()
                    .performTextInput(messyTyped)
            }
            composeRule.waitForIdle()

            // Field onValueChange must normalize & retain all 4 characters (no premature clipping)
            staged.challengeSegmentIndicesZeroBased.forEach { idx ->
                composeRule.onNodeWithTag("confirm_segment_input_$idx")
                    .assertTextContains(segments[idx], substring = true)
            }

            composeRule.onNodeWithTag("setup_confirm_complete_button")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()

            val confirmDeadline = System.currentTimeMillis() + 20_000L
            while (System.currentTimeMillis() < confirmDeadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                composeRule.mainClock.advanceTimeByFrame()
                val st = viewModel.uiState.value
                if ((st.setupComplete && completionCallbackTriggered) || (!st.isProcessing && st.errorMessage != null)) {
                    break
                }
                Thread.sleep(20L)
            }
            composeRule.waitForIdle()

            assertTrue(completionCallbackTriggered)
            assertNull(viewModel.uiState.value.errorMessage)

            // End-to-end check: lock and unlock with the exact displayed recovery key via repository
            val singletonRepo = VaultServiceLocator.provideSecurityRepository(app)
            kotlinx.coroutines.runBlocking {
                singletonRepo.lockVault()
                val unlockResult = singletonRepo.unlockWithRecoveryKey(staged.displayRecoveryKey)
                assertTrue(
                    "Displayed recovery key confirmed in UI must unlock the real vault",
                    unlockResult is SecurityResult.Success
                )
            }
        } finally {
            kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                VaultServiceLocator.panicLock.triggerPanicLock()
                singletonDb.clearAllTables()
            }
        }
    }

    private class FakeKeystoreBackend : KeystoreBackend {
        private var key: SecretKey? = null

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

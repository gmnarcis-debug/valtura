package com.example

import android.content.Intent
import android.os.Build
import android.os.Looper
import android.view.WindowManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.security.AutoLockTimeout
import com.example.domain.model.VaultStatus
import com.example.domain.repository.StagedVaultSetup
import com.example.domain.repository.VaultSecurityRepository
import com.example.feature.navigation.VaultAppRoot
import com.example.ui.theme.VaultoraTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03CRootAndBlackScreenFixTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `MainActivity cold launch clears FLAG_SECURE only under debug emulator preview environment`() {
        val originalHardware = Build.HARDWARE
        val originalProduct = Build.PRODUCT
        val originalFingerprint = Build.FINGERPRINT
        try {
            ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", "ranchu")
            ReflectionHelpers.setStaticField(Build::class.java, "PRODUCT", "sdk_gphone64_x86_64")
            ReflectionHelpers.setStaticField(
                Build::class.java,
                "FINGERPRINT",
                "google/sdk_gphone64_x86_64/emu64xa:16/BP22/1:userdebug/dev-keys"
            )

            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val flags = controller.get().window.attributes.flags
            assertFalse(
                "Debug emulator preview must omit FLAG_SECURE so streaming capture does not black out UI",
                (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            )
            controller.pause().stop().destroy()
        } finally {
            ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", originalHardware)
            ReflectionHelpers.setStaticField(Build::class.java, "PRODUCT", originalProduct)
            ReflectionHelpers.setStaticField(Build::class.java, "FINGERPRINT", originalFingerprint)
        }
    }

    @Test
    fun `MainActivity enforces FLAG_SECURE on physical device build properties even in debug build`() {
        val originalHardware = Build.HARDWARE
        val originalProduct = Build.PRODUCT
        val originalFingerprint = Build.FINGERPRINT
        val originalModel = Build.MODEL
        val originalDevice = Build.DEVICE
        val originalBrand = Build.BRAND
        try {
            ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", "qcom")
            ReflectionHelpers.setStaticField(Build::class.java, "PRODUCT", "oriole")
            ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "Pixel 6")
            ReflectionHelpers.setStaticField(Build::class.java, "DEVICE", "oriole")
            ReflectionHelpers.setStaticField(Build::class.java, "BRAND", "google")
            ReflectionHelpers.setStaticField(
                Build::class.java,
                "FINGERPRINT",
                "google/oriole/oriole:14/AP2A.240805.005/12025142:user/release-keys"
            )

            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val flags = controller.get().window.attributes.flags
            assertTrue(
                "Physical device must always enforce FLAG_SECURE",
                (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            )
            controller.pause().stop().destroy()
        } finally {
            ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", originalHardware)
            ReflectionHelpers.setStaticField(Build::class.java, "PRODUCT", originalProduct)
            ReflectionHelpers.setStaticField(Build::class.java, "FINGERPRINT", originalFingerprint)
            ReflectionHelpers.setStaticField(Build::class.java, "MODEL", originalModel)
            ReflectionHelpers.setStaticField(Build::class.java, "DEVICE", originalDevice)
            ReflectionHelpers.setStaticField(Build::class.java, "BRAND", originalBrand)
        }
    }

    @Test
    fun `VaultoraApplication registers ACTION_SCREEN_OFF receiver and locks active session on broadcast`() = runTest {
        val app = ApplicationProvider.getApplicationContext<VaultoraApplication>()
        val registered = Shadows.shadowOf(app).registeredReceivers
        val screenOffWrappers = registered.filter {
            it.intentFilter.hasAction(Intent.ACTION_SCREEN_OFF)
        }
        assertTrue(
            "VaultoraApplication must register a receiver for Intent.ACTION_SCREEN_OFF",
            screenOffWrappers.isNotEmpty()
        )

        val masterKey = ByteArray(32) { (it + 1).toByte() }
        VaultServiceLocator.autoLockManager.updateTimeoutPolicy(AutoLockTimeout.IMMEDIATE)
        assertTrue(
            VaultServiceLocator.sessionManager.openSession(
                vaultId = "screen-off-audit-vault",
                masterKey = masterKey,
                wipeCallerCopy = true
            ) is SecurityResult.Success
        )
        assertTrue(VaultServiceLocator.sessionManager.isUnlocked())

        val actionIntent = Intent(Intent.ACTION_SCREEN_OFF)
        screenOffWrappers.forEach { wrapper ->
            wrapper.broadcastReceiver.onReceive(app, actionIntent)
        }

        val deadline = System.currentTimeMillis() + 2_000L
        while (VaultServiceLocator.sessionManager.isUnlocked() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        assertFalse(VaultServiceLocator.sessionManager.isUnlocked())
    }

    @Test
    fun `VaultAppRoot renders visible Persian Loading state before repository emits`() {
        val neverEmittingRepo = FakeVaultSecurityRepository(emptyFlow())
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultAppRoot(
                        activity = null,
                        repositoryProvider = { neverEmittingRepo }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("vault_root_loading").assertIsDisplayed()
        composeRule.onNodeWithText("والتورا").assertIsDisplayed()
        composeRule.onNodeWithText("در حال راه‌اندازی هسته امنیتی...").assertIsDisplayed()
    }

    @Test
    fun `VaultAppRoot renders visible Error state on startup failure and recovers on Retry`() {
        val attempts = AtomicInteger(0)
        val readyFlow = MutableStateFlow(
            VaultStatus(isInitialized = false, isUnlocked = false, setupCompleted = false)
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultAppRoot(
                        activity = null,
                        repositoryProvider = {
                            if (attempts.getAndIncrement() == 0) {
                                FakeVaultSecurityRepository(
                                    flow { throw IllegalStateException("Simulated Room startup error") }
                                )
                            } else {
                                FakeVaultSecurityRepository(readyFlow)
                            }
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("vault_root_error").assertIsDisplayed()
        composeRule.onNodeWithText("خطا در آماده‌سازی گاوصندوق").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_root_retry_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitForIdle()

        composeRule.onNodeWithText("والتورا").assertIsDisplayed()
        composeRule.onNodeWithTag("welcome_create_vault_button")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `VaultAppRoot routes uninitialized vault to WelcomeScreen and navigates to Setup`() {
        val repo = FakeVaultSecurityRepository(
            MutableStateFlow(VaultStatus(isInitialized = false, isUnlocked = false, setupCompleted = false))
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultAppRoot(
                        activity = null,
                        repositoryProvider = { repo }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("والتورا").assertIsDisplayed()
        composeRule.onNodeWithTag("welcome_create_vault_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("راه‌اندازی گاوصندوق جدید").assertIsDisplayed()
    }

    @Test
    fun `VaultAppRoot routes initialized locked vault directly to AuthScreen without bouncing to Welcome`() {
        val repo = FakeVaultSecurityRepository(
            MutableStateFlow(
                VaultStatus(
                    isInitialized = true,
                    isUnlocked = false,
                    setupCompleted = true,
                    vaultId = "test-vault-id"
                )
            )
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultAppRoot(
                        activity = null,
                        repositoryProvider = { repo }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("والتورا قفل است").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_unlock_button").assertIsDisplayed()
    }

    @Test
    fun `VaultAppRoot routes unlocked vault directly to VaultHomeScreen`() {
        val repo = FakeVaultSecurityRepository(
            MutableStateFlow(
                VaultStatus(
                    isInitialized = true,
                    isUnlocked = true,
                    setupCompleted = true,
                    vaultId = "test-vault-id"
                )
            )
        )
        // Ensure service locator session matches test context cleanly
        VaultServiceLocator.provideSecurityRepository(ApplicationProvider.getApplicationContext())

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultAppRoot(
                        activity = null,
                        repositoryProvider = { repo }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("گاوصندوق والتورا باز است").assertIsDisplayed()
        composeRule.onNodeWithTag("home_panic_lock_button").assertIsDisplayed()
    }

    private class FakeVaultSecurityRepository(
        private val statusFlow: Flow<VaultStatus>
    ) : VaultSecurityRepository {
        override fun observeVaultStatus(): Flow<VaultStatus> = statusFlow

        override suspend fun initializeVault(
            masterPassword: CharArray,
            customArgon2Params: VaultKeyDerivation.Argon2Params?
        ): SecurityResult<String> = SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun stageVaultSetup(
            masterPassword: CharArray,
            customArgon2Params: VaultKeyDerivation.Argon2Params?
        ): SecurityResult<StagedVaultSetup> = SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun confirmAndCommitVaultSetup(
            stagedVaultId: String,
            segmentAnswers: Map<Int, String>
        ): SecurityResult<Unit> = SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun cancelStagedVaultSetup() = Unit

        override suspend fun unlockWithPassword(password: CharArray): SecurityResult<Unit> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun unlockWithRecoveryKey(formattedRecoveryKey: String): SecurityResult<Unit> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun changeMasterPassword(
            currentPassword: CharArray,
            newPassword: CharArray
        ): SecurityResult<Unit> = SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun resetMasterPasswordAfterRecovery(newPassword: CharArray): SecurityResult<Unit> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun updateAutoLockTimeout(timeout: AutoLockTimeout): SecurityResult<Unit> =
            SecurityResult.Success(Unit)

        override suspend fun prepareBiometricEnrollmentCipher(): SecurityResult<Cipher> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun completeBiometricEnrollment(authenticatedCipher: Cipher): SecurityResult<Unit> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun prepareBiometricUnlockCipher(): SecurityResult<Cipher> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun completeBiometricUnlock(authenticatedCipher: Cipher): SecurityResult<Unit> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun disableBiometricUnlock(): SecurityResult<Unit> =
            SecurityResult.Success(Unit)

        override suspend fun encryptAndStoreSkeletonRecord(
            itemType: Int,
            plaintextMetadataUtf8: ByteArray
        ): SecurityResult<String> = SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun readAndDecryptSkeletonRecord(itemId: String): SecurityResult<ByteArray> =
            SecurityResult.Error(SecurityError.VaultLocked)

        override suspend fun lockVault() = Unit
    }
}

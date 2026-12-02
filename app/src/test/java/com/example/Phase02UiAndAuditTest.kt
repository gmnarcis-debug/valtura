package com.example

import android.content.Context
import android.content.pm.PackageManager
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
import com.example.core.common.VaultServiceLocator
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.feature.onboarding.WelcomeScreen
import com.example.ui.theme.VaultoraTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase02UiAndAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `welcome screen renders Persian RTL branding and tagline and handles click`() {
        var clicked = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    WelcomeScreen(onCreateVaultClick = { clicked = true })
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("والتورا").assertIsDisplayed()
        composeRule.onNodeWithText("Vaultora • Your Private Digital World").assertIsDisplayed()
        composeRule.onNodeWithTag("welcome_create_vault_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(clicked)
    }

    @Test
    fun `MainActivity enforces FLAG_SECURE for Recent Apps privacy`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val flags = activity.window.attributes.flags
        assertTrue(
            "MainActivity must enforce FLAG_SECURE",
            (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        )
        controller.pause().stop().destroy()
    }

    @Test
    fun `manifest has zero INTERNET permission for strict offline guarantee`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        @Suppress("DEPRECATION")
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val requested = packageInfo.requestedPermissions?.toList().orEmpty()
        assertFalse(
            "Offline vault must never declare INTERNET permission",
            requested.contains(android.Manifest.permission.INTERNET)
        )
    }

    @Test
    fun `panic lock locks service locator session and advances navigation panic epoch`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = VaultServiceLocator.provideSecurityRepository(context)
        val status = repo.stageVaultSetup(
            masterPassword = "Ui!Test#Vault2026".toCharArray(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        )
        if (status is com.example.core.common.SecurityResult.Success) {
            val segments = status.value.displayRecoveryKey.split("-").drop(1)
            val answers = status.value.challengeSegmentIndicesZeroBased.associateWith { segments[it] }
            repo.confirmAndCommitVaultSetup(status.value.stagedVaultId, answers)
        }

        val epochBefore = VaultServiceLocator.panicLock.panicEpoch.value
        VaultServiceLocator.panicLock.triggerPanicLock()

        assertFalse(VaultServiceLocator.sessionManager.isUnlocked())
        assertTrue(VaultServiceLocator.panicLock.panicEpoch.value > epochBefore)
    }

    @Test
    fun `secure password field toggles visibility transformation without crashing`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    val valueState = androidx.compose.runtime.remember {
                        androidx.compose.runtime.mutableStateOf("SecretPass#1")
                    }
                    com.example.feature.common.SecurePasswordTextField(
                        value = valueState.value,
                        onValueChange = { valueState.value = it },
                        label = "رمز اصلی",
                        testTag = "test_pwd_field"
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_pwd_field").assertIsDisplayed()
        composeRule.onNodeWithTag("test_pwd_field_toggle_visibility").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_pwd_field_toggle_visibility").performClick()
        composeRule.waitForIdle()
    }
}

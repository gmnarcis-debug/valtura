package com.example.feature.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.PersianFormatter
import com.example.domain.model.BiometricAvailability
import com.example.feature.common.SecurePasswordTextField
import com.example.feature.common.VaultBadgePill
import com.example.feature.common.VaultFeedbackBanner
import com.example.feature.common.VaultSurfaceCard
import com.example.feature.common.VaultoraEmblemLogo

@Composable
fun AuthScreen(
    viewModel: AuthViewModel,
    activity: FragmentActivity?,
    onForgotPasswordClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf("") }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f),
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(innerPadding),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                VaultoraEmblemLogo(
                    size = 90.dp,
                    animatedGlow = uiState.isAuthenticating
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VaultBadgePill(
                        text = "کلیدها در حافظه پاک‌سازی شده‌اند",
                        icon = Icons.Filled.Lock,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "والتورا قفل است",
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "برای گشودن نشست امن، رمز اصلی یا اثر انگشت خود را تایید کنید",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                AnimatedVisibility(visible = uiState.biometricKeyInvalidated) {
                    VaultFeedbackBanner(
                        message = "اطلاعات بیومتریک دستگاه تغییر کرده و کلید اثر انگشت باطل شده است. با رمز اصلی وارد شوید و در صورت نیاز بیومتریک را دوباره فعال کنید.",
                        isError = true
                    )
                }

                AnimatedVisibility(visible = uiState.errorMessage != null) {
                    uiState.errorMessage?.let { msg ->
                        VaultFeedbackBanner(message = msg, isError = true)
                    }
                }

                VaultSurfaceCard(
                    emphasized = true,
                    contentPadding = 22.dp
                ) {
                    SecurePasswordTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = "رمز اصلی",
                        testTag = "auth_password_input",
                        enabled = !uiState.isAuthenticating && uiState.rateLimitSecondsRemaining == 0L
                    )

                    Button(
                        onClick = {
                            val chars = password.toCharArray()
                            password = ""
                            viewModel.unlockWithPassword(chars)
                        },
                        enabled = !uiState.isAuthenticating && uiState.rateLimitSecondsRemaining == 0L,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("auth_unlock_button")
                    ) {
                        when {
                            uiState.isAuthenticating -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("در حال مشتق‌سازی کلید و تایید...")
                            }
                            uiState.rateLimitSecondsRemaining > 0L -> {
                                Text(
                                    PersianFormatter.toPersianDigits(
                                        "محدودیت امنیتی (${uiState.rateLimitSecondsRemaining} ثانیه)"
                                    )
                                )
                            }
                            else -> {
                                Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("بازگشایی گاوصندوق", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    if (uiState.biometricEnabled &&
                        uiState.biometricAvailability == BiometricAvailability.AVAILABLE
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        OutlinedButton(
                            onClick = {
                                if (activity != null) {
                                    viewModel.unlockWithBiometric(activity)
                                }
                            },
                            enabled = !uiState.isAuthenticating,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("auth_biometric_button")
                        ) {
                            Icon(
                                Icons.Filled.Fingerprint,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("ورود سریع با اثر انگشت (Keystore)")
                        }
                    }
                }

                TextButton(
                    onClick = onForgotPasswordClick,
                    enabled = !uiState.isAuthenticating,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("auth_forgot_password_button")
                ) {
                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("رمز را فراموش کرده‌اید؟ بازیابی با کلید بازیابی")
                }
            }
        }
    }
}

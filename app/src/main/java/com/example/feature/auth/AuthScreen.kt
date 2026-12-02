package com.example.feature.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.PersianFormatter
import com.example.domain.model.BiometricAvailability
import com.example.feature.common.SecurePasswordTextField
import com.example.feature.common.VaultFeedbackBanner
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
                .padding(innerPadding),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                VaultoraEmblemLogo(size = 84.dp)

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "والتورا قفل است",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "برای دسترسی به نشست امن، هویت خود را تایید کنید",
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

                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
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
                            shape = RoundedCornerShape(16.dp),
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
                                            "صبر کنید (${uiState.rateLimitSecondsRemaining} ثانیه)"
                                        )
                                    )
                                }
                                else -> {
                                    Icon(Icons.Filled.LockOpen, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("بازگشایی گاوصندوق")
                                }
                            }
                        }

                        if (uiState.biometricEnabled &&
                            uiState.biometricAvailability == BiometricAvailability.AVAILABLE
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (activity != null) {
                                        viewModel.unlockWithBiometric(activity)
                                    }
                                },
                                enabled = !uiState.isAuthenticating,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("auth_biometric_button")
                            ) {
                                Icon(Icons.Filled.Fingerprint, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("ورود با اثر انگشت (Keystore)")
                            }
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

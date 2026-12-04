package com.example.feature.recovery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.PersianFormatter
import com.example.feature.common.PasswordStrengthIndicator
import com.example.feature.common.SecurePasswordTextField
import com.example.feature.common.VaultFeedbackBanner
import com.example.feature.common.VaultSectionHeader
import com.example.feature.common.VaultStepIndicator
import com.example.feature.common.VaultSurfaceCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.VaultTheme

@Composable
fun RecoveryScreen(
    viewModel: RecoveryViewModel,
    onCancelRecovery: () -> Unit,
    onRecoveryCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.recoveryComplete) {
        if (uiState.recoveryComplete) {
            onRecoveryCompleted()
        }
    }

    BackHandler {
        viewModel.abortRecovery(onCancelled = onCancelRecovery)
    }

    val currentStepNum = if (uiState.step == RecoveryStep.ENTER_RECOVERY_KEY) 1 else 2

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        IconButton(
                            onClick = {
                                viewModel.abortRecovery(onCancelled = onCancelRecovery)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("recovery_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "بازگشت"
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "بازیابی دسترسی با کلید بازیابی",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = PersianFormatter.toPersianDigits("مرحله $currentStepNum از ۲"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                VaultStepIndicator(
                    currentStep = currentStepNum,
                    totalSteps = 2,
                    stepLabels = listOf("احراز کلید بازیابی", "تعیین رمز جدید")
                )

                uiState.errorMessage?.let { err ->
                    VaultFeedbackBanner(message = err, isError = true)
                }

                AnimatedContent(targetState = uiState.step, label = "recoveryStep") { step ->
                    when (step) {
                        RecoveryStep.ENTER_RECOVERY_KEY -> EnterRecoveryKeyCard(
                            isProcessing = uiState.isProcessing,
                            onSubmitKey = viewModel::verifyRecoveryKey
                        )
                        RecoveryStep.SET_NEW_PASSWORD -> SetNewPasswordAfterRecoveryCard(
                            isProcessing = uiState.isProcessing,
                            evaluateStrength = viewModel::evaluatePasswordStrength,
                            onSaveNewPassword = viewModel::setNewMasterPassword
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EnterRecoveryKeyCard(
    isProcessing: Boolean,
    onSubmitKey: (String) -> Unit
) {
    var recoveryKeyText by remember { mutableStateOf("") }

    VaultSurfaceCard(emphasized = true) {
        VaultSectionHeader(
            title = "وارد کردن کلید بازیابی",
            subtitle = "۵۶ کاراکتر با پیشوند VLT1-",
            icon = Icons.Filled.Key,
            iconTint = VaultTheme.extra.gold
        )

        Text(
            text = "کلید بازیابی ۵۶ کاراکتری خود (شروع‌شده با VLT1-) را وارد کنید. پس از تایید، کلید مادر بدون آسیب به داده‌های قبلی بازیابی می‌شود.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            OutlinedTextField(
                value = recoveryKeyText,
                onValueChange = { recoveryKeyText = it },
                label = { Text("VLT1-XXXX-XXXX-...") },
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily
                ),
                minLines = 3,
                enabled = !isProcessing,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                ),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("recovery_key_input")
            )
        }

        Button(
            onClick = {
                val key = recoveryKeyText
                recoveryKeyText = ""
                onSubmitKey(key)
            },
            enabled = !isProcessing && recoveryKeyText.isNotBlank(),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .minimumInteractiveComponentSize()
                .testTag("recovery_verify_key_button")
        ) {
            if (isProcessing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("در حال بررسی و بازگشایی کلید مادر...")
            } else {
                Text("بررسی کلید بازیابی", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun SetNewPasswordAfterRecoveryCard(
    isProcessing: Boolean,
    evaluateStrength: (String) -> com.example.core.keymanagement.PasswordStrengthEvaluator.EvaluationResult,
    onSaveNewPassword: (CharArray, CharArray) -> Unit
) {
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    val strength = remember(newPassword) { evaluateStrength(newPassword) }

    VaultSurfaceCard(emphasized = true) {
        VaultSectionHeader(
            title = "تعیین رمز اصلی جدید",
            subtitle = "بازرمزنگاری اتمیک بدون تغییر داده‌های گاوصندوق",
            icon = Icons.Filled.LockReset
        )

        VaultFeedbackBanner(
            message = "کلید مادر تایید شد! اکنون رمز اصلی جدیدی انتخاب کنید؛ تمامی فایل‌ها و اطلاعات قبلی شما دست‌نخورده باقی می‌مانند.",
            isError = false
        )

        SecurePasswordTextField(
            value = newPassword,
            onValueChange = { newPassword = it },
            label = "رمز اصلی جدید",
            testTag = "recovery_new_password_input",
            enabled = !isProcessing
        )

        if (newPassword.isNotEmpty()) {
            PasswordStrengthIndicator(evaluation = strength)
        }

        SecurePasswordTextField(
            value = confirmPassword,
            onValueChange = { confirmPassword = it },
            label = "تکرار رمز اصلی جدید",
            testTag = "recovery_confirm_password_input",
            enabled = !isProcessing,
            isError = confirmPassword.isNotEmpty() && confirmPassword != newPassword
        )

        Button(
            onClick = {
                val p = newPassword.toCharArray()
                val c = confirmPassword.toCharArray()
                newPassword = ""
                confirmPassword = ""
                onSaveNewPassword(p, c)
            },
            enabled = !isProcessing && strength.isAcceptable && confirmPassword.isNotEmpty(),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .minimumInteractiveComponentSize()
                .testTag("recovery_save_new_password_button")
        ) {
            if (isProcessing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("در حال ثبت اتمیک رمز جدید...")
            } else {
                Text("ذخیره رمز جدید و ورود به گاوصندوق", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

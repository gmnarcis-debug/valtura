package com.example.feature.onboarding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.PersianFormatter
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.feature.common.PasswordStrengthIndicator
import com.example.feature.common.SecurePasswordTextField
import com.example.feature.common.VaultFeedbackBanner
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun SetupVaultScreen(
    viewModel: SetupVaultViewModel,
    onBackToWelcome: () -> Unit,
    onSetupCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.setupComplete) {
        if (uiState.setupComplete) {
            onSetupCompleted()
        }
    }

    BackHandler {
        when (uiState.step) {
            SetupStep.CREATE_PASSWORD -> {
                viewModel.cancelSetup()
                onBackToWelcome()
            }
            SetupStep.SHOW_RECOVERY_KEY -> {
                viewModel.cancelSetup()
                onBackToWelcome()
            }
            SetupStep.CONFIRM_RECOVERY_KEY -> {
                viewModel.backToShowRecoveryKey()
            }
        }
    }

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
                    .widthIn(max = 580.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SetupTopHeader(
                    step = uiState.step,
                    onBack = {
                        when (uiState.step) {
                            SetupStep.CREATE_PASSWORD, SetupStep.SHOW_RECOVERY_KEY -> {
                                viewModel.cancelSetup()
                                onBackToWelcome()
                            }
                            SetupStep.CONFIRM_RECOVERY_KEY -> viewModel.backToShowRecoveryKey()
                        }
                    }
                )

                uiState.errorMessage?.let { err ->
                    VaultFeedbackBanner(message = err, isError = true)
                }

                AnimatedContent(targetState = uiState.step, label = "setupStep") { step ->
                    when (step) {
                        SetupStep.CREATE_PASSWORD -> CreatePasswordStepContent(
                            isProcessing = uiState.isProcessing,
                            evaluateStrength = viewModel::evaluatePasswordStrength,
                            onSubmit = viewModel::submitMasterPassword
                        )
                        SetupStep.SHOW_RECOVERY_KEY -> ShowRecoveryKeyStepContent(
                            recoveryKey = uiState.stagedSetup?.displayRecoveryKey.orEmpty(),
                            onNext = viewModel::proceedToConfirmationStep
                        )
                        SetupStep.CONFIRM_RECOVERY_KEY -> ConfirmRecoveryKeyStepContent(
                            challengeIndices = uiState.stagedSetup?.challengeSegmentIndicesZeroBased.orEmpty(),
                            isProcessing = uiState.isProcessing,
                            onConfirm = viewModel::confirmRecoveryKey,
                            onBackToKey = viewModel::backToShowRecoveryKey
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupTopHeader(
    step: SetupStep,
    onBack: () -> Unit
) {
    val stepIndex = when (step) {
        SetupStep.CREATE_PASSWORD -> 1
        SetupStep.SHOW_RECOVERY_KEY -> 2
        SetupStep.CONFIRM_RECOVERY_KEY -> 3
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("setup_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "بازگشت",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "راه‌اندازی گاوصندوق جدید",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = PersianFormatter.toPersianDigits("مرحله $stepIndex از ۳"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        LinearProgressIndicator(
            progress = { stepIndex / 3f },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

@Composable
private fun CreatePasswordStepContent(
    isProcessing: Boolean,
    evaluateStrength: (String) -> com.example.core.keymanagement.PasswordStrengthEvaluator.EvaluationResult,
    onSubmit: (CharArray, CharArray) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    val strength = remember(password) { evaluateStrength(password) }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "تعیین رمز اصلی گاوصندوق",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Text(
                text = "این رمز برای تولید کلید محافظ با Argon2id استفاده می‌شود و پشتیبانی از کاراکترهای فارسی و یونیکد دارد. به دلیل آفلاین بودن کامل برنامه، در صورت فراموشی، هیچ سروری قادر به بازیابی رمز شما نیست.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SecurePasswordTextField(
                value = password,
                onValueChange = { password = it },
                label = "رمز اصلی (حداقل ۸ کاراکتر)",
                testTag = "setup_password_input",
                enabled = !isProcessing
            )

            if (password.isNotEmpty()) {
                PasswordStrengthIndicator(evaluation = strength)
            }

            SecurePasswordTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = "تکرار رمز اصلی",
                testTag = "setup_confirm_password_input",
                enabled = !isProcessing
            )

            Button(
                onClick = {
                    val p = password.toCharArray()
                    val c = confirmPassword.toCharArray()
                    password = ""
                    confirmPassword = ""
                    onSubmit(p, c)
                },
                enabled = !isProcessing && strength.isAcceptable && confirmPassword.isNotEmpty(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("setup_create_password_button")
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("در حال ساخت کلید مادر ۲۵۶ بیتی...")
                } else {
                    Text("تولید کلید مادر و ادامه")
                }
            }
        }
    }
}

@Composable
private fun ShowRecoveryKeyStepContent(
    recoveryKey: String,
    onNext: () -> Unit
) {
    val context = LocalContext.current
    var copiedFeedback by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Filled.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "کلید بازیابی اضطراری شما",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            VaultFeedbackBanner(
                message = "هشدار مهم: این کلید فقط همین یک‌بار نمایش داده می‌شود و در پایگاه‌داده ذخیره نمی‌گردد. آن را روی کاغذ یادداشت یا در مکان امن نگهداری کنید.",
                isError = true
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = recoveryKey,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .testTag("setup_recovery_key_text")
                    )
                }
            }

            val segments = remember(recoveryKey) {
                VaultRecoveryKeyManager.extractSegments(recoveryKey)
            }
            if (segments.isNotEmpty()) {
                Text(
                    text = PersianFormatter.toPersianDigits(
                        "شماره بخش‌ها (۱ تا ${segments.size}) — پیشوند VLT1 جزو بخش‌ها نیست:"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    segments.chunked(2).forEachIndexed { rowIndex, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEachIndexed { colIndex, segmentText ->
                                val zeroBasedIdx = rowIndex * 2 + colIndex
                                val humanIndex = PersianFormatter.toPersianDigits(zeroBasedIdx + 1)
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("setup_recovery_segment_${zeroBasedIdx + 1}"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.background,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "بخش $humanIndex",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        CompositionLocalProvider(
                                            LocalLayoutDirection provides LayoutDirection.Ltr
                                        ) {
                                            Text(
                                                text = segmentText,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("Vaultora Recovery Key", recoveryKey)
                    )
                    copiedFeedback = true
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("setup_copy_recovery_key_button")
            ) {
                Icon(
                    imageVector = if (copiedFeedback) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (copiedFeedback) "در حافظه موقت کپی شد" else "کپی کلید بازیابی")
            }

            Button(
                onClick = onNext,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("setup_proceed_confirm_button")
            ) {
                Text("یادداشت کردم — مرحله تایید")
            }
        }
    }
}

@Composable
private fun ConfirmRecoveryKeyStepContent(
    challengeIndices: List<Int>,
    isProcessing: Boolean,
    onConfirm: (Map<Int, String>) -> Unit,
    onBackToKey: () -> Unit
) {
    val answers = remember(challengeIndices) { mutableStateMapOf<Int, String>() }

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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "تایید نگهداری کلید بازیابی",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Text(
                text = "برای اطمینان از اینکه کلید بازیابی را درست یادداشت کرده‌اید، دو بخش مشخص‌شده زیر را (از بخش‌های شماره‌گذاری‌شده ۱ تا ۱۴، بدون VLT1) وارد کنید:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            challengeIndices.forEach { idx ->
                val humanNumber = PersianFormatter.toPersianDigits(idx + 1)
                OutlinedTextField(
                    value = answers[idx].orEmpty(),
                    onValueChange = { input ->
                        answers[idx] = VaultRecoveryKeyManager.normalizeSegmentInput(input)
                            .take(VaultRecoveryKeyManager.EXPECTED_SEGMENT_LENGTH)
                    },
                    label = { Text("بخش شماره $humanNumber از ۱۴ (۴ کاراکتر)") },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        textDirection = TextDirection.Ltr
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_segment_input_$idx")
                )
            }

            val allFilled = challengeIndices.isNotEmpty() &&
                challengeIndices.all {
                    VaultRecoveryKeyManager.normalizeSegmentInput(answers[it].orEmpty()).length ==
                        VaultRecoveryKeyManager.EXPECTED_SEGMENT_LENGTH
                }

            Button(
                onClick = {
                    val normalizedAnswers = answers.mapValues { (_, v) ->
                        VaultRecoveryKeyManager.normalizeSegmentInput(v)
                    }
                    onConfirm(normalizedAnswers)
                },
                enabled = !isProcessing && allFilled,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("setup_confirm_complete_button")
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("در حال تایید رمزنگاری و نهایی‌سازی...")
                } else {
                    Text("تایید نهایی و ورود به گاوصندوق")
                }
            }

            OutlinedButton(
                onClick = onBackToKey,
                enabled = !isProcessing,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("setup_back_to_recovery_button")
            ) {
                Text("بازگشت و مشاهده مجدد کلید بازیابی")
            }
        }
    }
}

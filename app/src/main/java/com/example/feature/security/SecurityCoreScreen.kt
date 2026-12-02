package com.example.feature.security

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.PersianFormatter
import com.example.domain.model.BiometricAvailability
import com.example.domain.model.VaultStatus
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun SecurityCoreScreen(
    viewModel: SecurityCoreViewModel,
    activity: FragmentActivity?,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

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
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                VaultoraHeaderCard(uiState.vaultStatus, uiState.biometricAvailability)

                AnimatedVisibility(visible = uiState.errorMessage != null) {
                    uiState.errorMessage?.let { msg ->
                        FeedbackBanner(
                            text = PersianFormatter.toPersianDigits(msg),
                            isError = true
                        )
                    }
                }

                AnimatedVisibility(visible = uiState.statusMessage != null) {
                    uiState.statusMessage?.let { msg ->
                        FeedbackBanner(
                            text = PersianFormatter.toPersianDigits(msg),
                            isError = false
                        )
                    }
                }

                AnimatedVisibility(visible = uiState.generatedRecoveryKeyOnce != null) {
                    uiState.generatedRecoveryKeyOnce?.let { recoveryKey ->
                        RecoveryKeyRevealCard(
                            recoveryKey = recoveryKey,
                            onCopy = {
                                val clipboard =
                                    context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(
                                    ClipData.newPlainText("Vaultora Recovery Key", recoveryKey)
                                )
                            },
                            onDismiss = { viewModel.dismissRecoveryKeyBanner() }
                        )
                    }
                }

                when {
                    !uiState.vaultStatus.isInitialized -> {
                        InitializeVaultCard(
                            isProcessing = uiState.isProcessing,
                            onCreateVault = { pwd, confirm ->
                                viewModel.createVault(pwd, confirm)
                            }
                        )
                    }
                    !uiState.vaultStatus.isUnlocked -> {
                        UnlockVaultCard(
                            isProcessing = uiState.isProcessing,
                            biometricEnabled = uiState.vaultStatus.biometricEnabled,
                            biometricInvalidated = uiState.vaultStatus.biometricKeyInvalidated,
                            biometricAvailability = uiState.biometricAvailability,
                            onUnlockPassword = { pwd -> viewModel.unlockWithPassword(pwd) },
                            onUnlockRecovery = { key -> viewModel.unlockWithRecoveryKey(key) },
                            onUnlockBiometric = {
                                if (activity != null) {
                                    viewModel.unlockWithBiometric(activity)
                                }
                            }
                        )
                    }
                    else -> {
                        UnlockedCoreOperationsCard(
                            uiState = uiState,
                            onLock = { viewModel.lockVault() },
                            onChangePassword = { currentPwd, newPwd ->
                                viewModel.changeMasterPassword(currentPwd, newPwd)
                            },
                            onEnableBiometric = {
                                if (activity != null) {
                                    viewModel.enableBiometric(activity)
                                }
                            },
                            onDisableBiometric = { viewModel.disableBiometric() },
                            onRunDiagnostics = { viewModel.runLiveSecurityVerification() }
                        )
                    }
                }

                CryptoArchitectureSpecsCard(uiState.vaultStatus)

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun VaultoraHeaderCard(
    status: VaultStatus,
    biometricAvailability: BiometricAvailability
) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.surface
        )
    )
    Card(
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when {
                                !status.isInitialized -> Icons.Outlined.Shield
                                status.isUnlocked -> Icons.Filled.LockOpen
                                else -> Icons.Filled.Lock
                            },
                            contentDescription = "وضعیت گاوصندوق",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "والتورا — هسته امنیتی فاز اول",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "گاوصندوق کاملاً آفلاین بدون دسترسی شبکه",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusChip(
                    label = when {
                        !status.isInitialized -> "ایجاد نشده"
                        status.isUnlocked -> "باز (نشست امن فعال)"
                        else -> "قفل (حافظه پاک)"
                    },
                    isActive = status.isUnlocked,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(
                    label = when {
                        status.biometricEnabled -> "بیومتریک فعال"
                        biometricAvailability == BiometricAvailability.AVAILABLE -> "سخت‌افزار بیومتریک آماده"
                        else -> "بیومتریک در دسترس نیست"
                    },
                    isActive = status.biometricEnabled,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun StatusChip(
    label: String,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (isActive) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = if (isActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = bg
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun FeedbackBanner(
    text: String,
    isError: Boolean
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Outlined.WarningAmber else Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = contentColor
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun RecoveryKeyRevealCard(
    recoveryKey: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Key,
                        contentDescription = "کلید بازیابی",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "کلید بازیابی مستقل (نسخه ۱)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("copy_recovery_key_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "کپی کلید بازیابی",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            Text(
                text = "این کلید با آنتروپی ۲۵۶ بیتی و مستقل از رمز اصلی ساخته شده و در پایگاه‌داده ذخیره نمی‌شود. آن را در جای امن یادداشت کنید:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Ltr
                ) {
                    Text(
                        text = recoveryKey,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                            .testTag("generated_recovery_key_text")
                    )
                }
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .minimumInteractiveComponentSize()
                    .testTag("dismiss_recovery_key_button")
            ) {
                Text("یادداشت کردم و بسته شود")
            }
        }
    }
}

@Composable
private fun InitializeVaultCard(
    isProcessing: Boolean,
    onCreateVault: (CharArray, CharArray) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "راه‌اندازی اولیه گاوصندوق",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "با تعیین رمز اصلی (حداقل ۸ کاراکتر)، یک کلید مادر ۲۵۶ بیتی تصادفی ساخته شده و با Argon2id و AES-256-GCM محافظت می‌شود.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("رمز اصلی جدید") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("init_password_input")
            )

            OutlinedTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = { Text("تکرار رمز اصلی") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("init_confirm_password_input")
            )

            Button(
                onClick = {
                    val pwdChars = password.toCharArray()
                    val confirmChars = confirmPassword.toCharArray()
                    password = ""
                    confirmPassword = ""
                    onCreateVault(pwdChars, confirmChars)
                },
                enabled = !isProcessing,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("initialize_vault_button")
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("در حال مشتق‌سازی کلید با Argon2id...")
                } else {
                    Icon(Icons.Filled.Security, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("ایجاد گاوصندوق و تولید کلید مادر")
                }
            }
        }
    }
}

@Composable
private fun UnlockVaultCard(
    isProcessing: Boolean,
    biometricEnabled: Boolean,
    biometricInvalidated: Boolean,
    biometricAvailability: BiometricAvailability,
    onUnlockPassword: (CharArray) -> Unit,
    onUnlockRecovery: (String) -> Unit,
    onUnlockBiometric: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var password by remember { mutableStateOf("") }
    var recoveryKeyInput by remember { mutableStateOf("") }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "بازگشایی گاوصندوق",
                style = MaterialTheme.typography.titleMedium
            )

            if (biometricInvalidated) {
                FeedbackBanner(
                    text = "تغییر بیومتریک دستگاه شناسایی شد؛ کلید Keystore باطل گردید. با رمز اصلی وارد شوید.",
                    isError = true
                )
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("رمز اصلی") },
                    modifier = Modifier.testTag("tab_password_unlock")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("کلید بازیابی") },
                    modifier = Modifier.testTag("tab_recovery_unlock")
                )
            }

            if (selectedTab == 0) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("رمز اصلی") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unlock_password_input")
                )
                Button(
                    onClick = {
                        val chars = password.toCharArray()
                        password = ""
                        onUnlockPassword(chars)
                    },
                    enabled = !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("unlock_password_button")
                ) {
                    if (isProcessing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("در حال بررسی رمز...")
                    } else {
                        Icon(Icons.Outlined.Password, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("بازگشایی با رمز اصلی")
                    }
                }

                if (biometricEnabled && biometricAvailability == BiometricAvailability.AVAILABLE) {
                    OutlinedButton(
                        onClick = onUnlockBiometric,
                        enabled = !isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("unlock_biometric_button")
                    ) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("ورود با بیومتریک (Android Keystore)")
                    }
                }
            } else {
                OutlinedTextField(
                    value = recoveryKeyInput,
                    onValueChange = { recoveryKeyInput = it },
                    label = { Text("کلید بازیابی (VLT1-...)") },
                    singleLine = false,
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unlock_recovery_input")
                )
                Button(
                    onClick = {
                        val key = recoveryKeyInput
                        recoveryKeyInput = ""
                        onUnlockRecovery(key)
                    },
                    enabled = !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("unlock_recovery_button")
                ) {
                    Icon(Icons.Filled.Key, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("بازیابی و بازگشایی کلید مادر")
                }
            }
        }
    }
}

@Composable
private fun UnlockedCoreOperationsCard(
    uiState: SecurityCoreUiState,
    onLock: () -> Unit,
    onChangePassword: (CharArray, CharArray) -> Unit,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onRunDiagnostics: () -> Unit
) {
    var showChangePassword by rememberSaveable { mutableStateOf(false) }
    var currentPwd by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "عملیات نشست امن فعال",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "رکوردهای اسکلت: ${PersianFormatter.toPersianDigits(uiState.vaultStatus.encryptedSkeletonItemsCount)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Button(
                onClick = onRunDiagnostics,
                enabled = !uiState.isProcessing,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("run_crypto_diagnostics_button")
            ) {
                Icon(Icons.Filled.VerifiedUser, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("اجرای تایید زنده رمزنگاری (Room + HKDF + Stream)")
            }

            uiState.lastDiagnosticSummary?.let { summary ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = PersianFormatter.toPersianDigits(summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                            .testTag("diagnostics_summary_text")
                    )
                }
            }

            if (uiState.biometricAvailability == BiometricAvailability.AVAILABLE) {
                if (uiState.vaultStatus.biometricEnabled) {
                    OutlinedButton(
                        onClick = onDisableBiometric,
                        enabled = !uiState.isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("disable_biometric_button")
                    ) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("غیرفعال‌سازی ورود بیومتریک")
                    }
                } else {
                    OutlinedButton(
                        onClick = onEnableBiometric,
                        enabled = !uiState.isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("enable_biometric_button")
                    ) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("اتصال بیومتریک به Android Keystore")
                    }
                }
            }

            OutlinedButton(
                onClick = { showChangePassword = !showChangePassword },
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("toggle_change_password_button")
            ) {
                Icon(Icons.Outlined.Password, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("تغییر رمز اصلی (با حفظ کلید مادر)")
            }

            AnimatedVisibility(visible = showChangePassword) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = currentPwd,
                        onValueChange = { currentPwd = it },
                        label = { Text("رمز اصلی فعلی") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("current_password_input")
                    )
                    OutlinedTextField(
                        value = newPwd,
                        onValueChange = { newPwd = it },
                        label = { Text("رمز اصلی جدید (حداقل ۸ کاراکتر)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_password_input")
                    )
                    Button(
                        onClick = {
                            val cur = currentPwd.toCharArray()
                            val nxt = newPwd.toCharArray()
                            currentPwd = ""
                            newPwd = ""
                            onChangePassword(cur, nxt)
                        },
                        enabled = !uiState.isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("change_password_button")
                    ) {
                        Text("ثبت رمز جدید و رمزنگاری مجدد کلید مادر")
                    }
                }
            }

            Button(
                onClick = onLock,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("lock_vault_button")
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("قفل کردن گاوصندوق و پاک‌سازی حافظه")
            }
        }
    }
}

@Composable
private fun CryptoArchitectureSpecsCard(status: VaultStatus) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "مشخصات فنی هسته امنیتی",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
            val argonInfo = status.argon2Params?.let {
                "Argon2id (v${it.paramVersion}): حافظه ${it.memoryKiB / 1024} MiB، تکرار ${it.iterations}، موازی‌سازی ${it.parallelism}"
            } ?: "Argon2id (پروفایل پیش‌فرض ۶۴ MiB، ۳ تکرار، خروجی ۲۵۶ بیت)"

            Text(
                text = PersianFormatter.toPersianDigits(
                    "• رمزنگاری متقارن: AES-256-GCM با Nonce تصادفی ۹۶ بیتی و Tag احراز اصالت ۱۲۸ بیتی\n" +
                        "• مشتق‌سازی کلید: $argonInfo\n" +
                        "• جداسازی دامنه: HKDF-SHA256 (RFC 5869) برای کلیدهای مستقل رکوردها و فایل‌ها\n" +
                        "• امنیت آفلاین: بدون مجوز INTERNET و با غیرفعال‌سازی AutoBackup سیستمی"
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

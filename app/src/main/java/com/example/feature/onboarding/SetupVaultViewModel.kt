package com.example.feature.onboarding

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.keymanagement.PasswordStrengthEvaluator
import com.example.domain.repository.StagedVaultSetup
import com.example.feature.common.SecurityErrorMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SetupStep {
    CREATE_PASSWORD,
    SHOW_RECOVERY_KEY,
    CONFIRM_RECOVERY_KEY
}

data class SetupVaultUiState(
    val step: SetupStep = SetupStep.CREATE_PASSWORD,
    val isProcessing: Boolean = false,
    val stagedSetup: StagedVaultSetup? = null,
    val errorMessage: String? = null,
    val setupComplete: Boolean = false
)

class SetupVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VaultServiceLocator.provideSecurityRepository(application)
    private val panicLock = VaultServiceLocator.panicLock

    private val _uiState = MutableStateFlow(SetupVaultUiState())
    val uiState: StateFlow<SetupVaultUiState> = _uiState.asStateFlow()

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val unregisterCleaner = panicLock.registerSensitiveStateCleaner {
        cleanupScope.launch {
            repository.cancelStagedVaultSetup()
        }
        _uiState.value = SetupVaultUiState()
    }

    fun evaluatePasswordStrength(password: String): PasswordStrengthEvaluator.EvaluationResult {
        val chars = password.toCharArray()
        return try {
            PasswordStrengthEvaluator.evaluate(chars)
        } finally {
            ByteArrayUtils.wipe(chars)
        }
    }

    fun submitMasterPassword(password: CharArray, confirmPassword: CharArray) {
        if (_uiState.value.isProcessing) {
            ByteArrayUtils.wipe(password, confirmPassword)
            return
        }
        if (!password.contentEquals(confirmPassword)) {
            ByteArrayUtils.wipe(password, confirmPassword)
            _uiState.value = _uiState.value.copy(
                errorMessage = "رمز اصلی و تکرار آن یکسان نیستند."
            )
            return
        }
        ByteArrayUtils.wipe(confirmPassword)

        val evaluation = PasswordStrengthEvaluator.evaluate(password)
        if (!evaluation.isAcceptable) {
            ByteArrayUtils.wipe(password)
            _uiState.value = _uiState.value.copy(errorMessage = evaluation.feedbackFa)
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isProcessing = true, errorMessage = null)
            val result = try {
                repository.stageVaultSetup(password)
            } finally {
                ByteArrayUtils.wipe(password)
            }

            when (result) {
                is SecurityResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        step = SetupStep.SHOW_RECOVERY_KEY,
                        isProcessing = false,
                        stagedSetup = result.value,
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isProcessing = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(result.error)
                    )
                }
            }
        }
    }

    fun proceedToConfirmationStep() {
        if (_uiState.value.stagedSetup != null) {
            _uiState.value = _uiState.value.copy(
                step = SetupStep.CONFIRM_RECOVERY_KEY,
                errorMessage = null
            )
        }
    }

    fun backToShowRecoveryKey() {
        if (_uiState.value.stagedSetup != null) {
            _uiState.value = _uiState.value.copy(
                step = SetupStep.SHOW_RECOVERY_KEY,
                errorMessage = null
            )
        }
    }

    fun confirmRecoveryKey(segmentAnswers: Map<Int, String>) {
        val staged = _uiState.value.stagedSetup ?: return
        if (_uiState.value.isProcessing) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isProcessing = true, errorMessage = null)
            when (val result = repository.confirmAndCommitVaultSetup(staged.stagedVaultId, segmentAnswers)) {
                is SecurityResult.Success -> {
                    // Wipe display recovery key from UI state immediately after confirmation
                    _uiState.value = SetupVaultUiState(
                        step = SetupStep.CONFIRM_RECOVERY_KEY,
                        isProcessing = false,
                        stagedSetup = null,
                        errorMessage = null,
                        setupComplete = true
                    )
                }
                is SecurityResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isProcessing = false,
                        errorMessage = "بخش‌های واردشده با کلید بازیابی مطابقت ندارند. لطفاً با دقت بررسی کنید."
                    )
                }
            }
        }
    }

    fun cancelSetup() {
        viewModelScope.launch {
            repository.cancelStagedVaultSetup()
            _uiState.value = SetupVaultUiState()
        }
    }

    override fun onCleared() {
        unregisterCleaner()
        cleanupScope.launch {
            repository.cancelStagedVaultSetup()
        }
        super.onCleared()
    }
}

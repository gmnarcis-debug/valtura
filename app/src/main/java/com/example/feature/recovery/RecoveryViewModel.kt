package com.example.feature.recovery

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.keymanagement.PasswordStrengthEvaluator
import com.example.feature.common.SecurityErrorMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class RecoveryStep {
    ENTER_RECOVERY_KEY,
    SET_NEW_PASSWORD
}

data class RecoveryUiState(
    val step: RecoveryStep = RecoveryStep.ENTER_RECOVERY_KEY,
    val isProcessing: Boolean = false,
    val errorMessage: String? = null,
    val recoveryComplete: Boolean = false
)

class RecoveryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VaultServiceLocator.provideSecurityRepository(application)
    private val panicLock = VaultServiceLocator.panicLock

    private val _uiState = MutableStateFlow(RecoveryUiState())
    val uiState: StateFlow<RecoveryUiState> = _uiState.asStateFlow()

    private val unregisterCleaner = panicLock.registerSensitiveStateCleaner {
        _uiState.value = RecoveryUiState()
    }

    fun evaluatePasswordStrength(password: String): PasswordStrengthEvaluator.EvaluationResult {
        val chars = password.toCharArray()
        return try {
            PasswordStrengthEvaluator.evaluate(chars)
        } finally {
            ByteArrayUtils.wipe(chars)
        }
    }

    fun verifyRecoveryKey(recoveryKeyInput: String) {
        if (_uiState.value.isProcessing) return
        if (recoveryKeyInput.isBlank()) {
            _uiState.value = _uiState.value.copy(errorMessage = "لطفاً کلید بازیابی خود را وارد کنید.")
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isProcessing = true, errorMessage = null)
            when (val result = repository.unlockWithRecoveryKey(recoveryKeyInput)) {
                is SecurityResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        step = RecoveryStep.SET_NEW_PASSWORD,
                        isProcessing = false,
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

    fun setNewMasterPassword(newPassword: CharArray, confirmPassword: CharArray) {
        if (_uiState.value.isProcessing) {
            ByteArrayUtils.wipe(newPassword, confirmPassword)
            return
        }
        if (!newPassword.contentEquals(confirmPassword)) {
            ByteArrayUtils.wipe(newPassword, confirmPassword)
            _uiState.value = _uiState.value.copy(errorMessage = "رمز جدید و تکرار آن یکسان نیستند.")
            return
        }
        ByteArrayUtils.wipe(confirmPassword)

        val evaluation = PasswordStrengthEvaluator.evaluate(newPassword)
        if (!evaluation.isAcceptable) {
            ByteArrayUtils.wipe(newPassword)
            _uiState.value = _uiState.value.copy(errorMessage = evaluation.feedbackFa)
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isProcessing = true, errorMessage = null)
            val result = try {
                repository.resetMasterPasswordAfterRecovery(newPassword)
            } finally {
                ByteArrayUtils.wipe(newPassword)
            }
            when (result) {
                is SecurityResult.Success -> {
                    _uiState.value = RecoveryUiState(
                        step = RecoveryStep.SET_NEW_PASSWORD,
                        isProcessing = false,
                        errorMessage = null,
                        recoveryComplete = true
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

    fun abortRecovery(onCancelled: () -> Unit = {}) {
        viewModelScope.launch {
            if (!_uiState.value.recoveryComplete) {
                repository.lockVault()
            }
            _uiState.value = RecoveryUiState()
            onCancelled()
        }
    }

    override fun onCleared() {
        unregisterCleaner()
        super.onCleared()
    }
}

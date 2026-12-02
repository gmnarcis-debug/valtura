package com.example.feature.auth

import android.app.Application
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.domain.model.BiometricAvailability
import com.example.feature.common.SecurityErrorMapper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AuthUiState(
    val isAuthenticating: Boolean = false,
    val biometricEnabled: Boolean = false,
    val biometricKeyInvalidated: Boolean = false,
    val biometricAvailability: BiometricAvailability = BiometricAvailability.UNSUPPORTED,
    val rateLimitSecondsRemaining: Long = 0L,
    val errorMessage: String? = null
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VaultServiceLocator.provideSecurityRepository(application)
    private val biometricHelper = VaultServiceLocator.biometricHelper
    private val rateLimiter = VaultServiceLocator.rateLimiter
    private val panicLock = VaultServiceLocator.panicLock

    private val _localState = MutableStateFlow(LocalAuthState())

    val uiState: StateFlow<AuthUiState> = combine(
        repository.observeVaultStatus(),
        _localState
    ) { vaultStatus, local ->
        AuthUiState(
            isAuthenticating = local.isAuthenticating,
            biometricEnabled = vaultStatus.biometricEnabled,
            biometricKeyInvalidated = vaultStatus.biometricKeyInvalidated,
            biometricAvailability = biometricHelper.checkAvailability(getApplication()),
            rateLimitSecondsRemaining = local.rateLimitSecondsRemaining,
            errorMessage = local.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AuthUiState(
            biometricAvailability = biometricHelper.checkAvailability(application)
        )
    )

    private val unregisterCleaner = panicLock.registerSensitiveStateCleaner {
        _localState.value = LocalAuthState()
    }

    private data class LocalAuthState(
        val isAuthenticating: Boolean = false,
        val rateLimitSecondsRemaining: Long = 0L,
        val errorMessage: String? = null
    )

    init {
        refreshRateLimitCountdown()
    }

    fun unlockWithPassword(password: CharArray) {
        if (_localState.value.isAuthenticating) {
            ByteArrayUtils.wipe(password)
            return
        }
        if (password.isEmpty()) {
            ByteArrayUtils.wipe(password)
            _localState.value = _localState.value.copy(errorMessage = "لطفاً رمز اصلی را وارد کنید.")
            return
        }

        viewModelScope.launch {
            _localState.value = _localState.value.copy(isAuthenticating = true, errorMessage = null)
            val result = try {
                repository.unlockWithPassword(password)
            } finally {
                ByteArrayUtils.wipe(password)
            }

            when (result) {
                is SecurityResult.Success -> {
                    _localState.value = LocalAuthState()
                }
                is SecurityResult.Error -> {
                    val cooldown = rateLimiter.getRemainingLockoutSeconds()
                    _localState.value = _localState.value.copy(
                        isAuthenticating = false,
                        rateLimitSecondsRemaining = cooldown,
                        errorMessage = if (result.error is SecurityError.RateLimited) {
                            SecurityErrorMapper.toPersianMessage(result.error)
                        } else if (cooldown > 0L) {
                            SecurityErrorMapper.toPersianMessage(SecurityError.RateLimited(cooldown))
                        } else {
                            SecurityErrorMapper.toPersianMessage(result.error)
                        }
                    )
                    if (cooldown > 0L) {
                        startCooldownTicker()
                    }
                }
            }
        }
    }

    fun unlockWithBiometric(activity: FragmentActivity) {
        if (_localState.value.isAuthenticating) return

        val availability = biometricHelper.checkAvailability(activity)
        if (availability != BiometricAvailability.AVAILABLE) {
            val msg = when (availability) {
                BiometricAvailability.NONE_ENROLLED ->
                    "هیچ اثر انگشتی در تنظیمات گوشی ثبت نشده است. با رمز اصلی وارد شوید."
                BiometricAvailability.HARDWARE_UNAVAILABLE ->
                    "حسگر بیومتریک موقتاً در دسترس نیست. از رمز اصلی استفاده کنید."
                else ->
                    "احراز هویت بیومتریک روی این دستگاه پشتیبانی نمی‌شود."
            }
            _localState.value = _localState.value.copy(errorMessage = msg)
            return
        }

        viewModelScope.launch {
            _localState.value = _localState.value.copy(isAuthenticating = true, errorMessage = null)
            when (val prep = repository.prepareBiometricUnlockCipher()) {
                is SecurityResult.Error -> {
                    _localState.value = _localState.value.copy(
                        isAuthenticating = false,
                        errorMessage = SecurityErrorMapper.toPersianMessage(prep.error)
                    )
                }
                is SecurityResult.Success -> {
                    biometricHelper.authenticateWithCipher(
                        activity = activity,
                        cipher = prep.value,
                        title = "بازگشایی والتورا",
                        subtitle = "برای باز کردن گاوصندوق با Android Keystore احراز هویت کنید",
                        negativeButtonText = "استفاده از رمز اصلی"
                    ) { authResult ->
                        when (authResult) {
                            is SecurityResult.Success -> {
                                viewModelScope.launch {
                                    when (val done = repository.completeBiometricUnlock(authResult.value)) {
                                        is SecurityResult.Success -> {
                                            _localState.value = LocalAuthState()
                                        }
                                        is SecurityResult.Error -> {
                                            _localState.value = _localState.value.copy(
                                                isAuthenticating = false,
                                                errorMessage = SecurityErrorMapper.toPersianMessage(done.error)
                                            )
                                        }
                                    }
                                }
                            }
                            is SecurityResult.Error -> {
                                _localState.value = _localState.value.copy(
                                    isAuthenticating = false,
                                    errorMessage = SecurityErrorMapper.toPersianMessage(authResult.error)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshRateLimitCountdown() {
        viewModelScope.launch {
            val remaining = rateLimiter.getRemainingLockoutSeconds()
            if (remaining > 0L) {
                _localState.value = _localState.value.copy(rateLimitSecondsRemaining = remaining)
                startCooldownTicker()
            }
        }
    }

    private fun startCooldownTicker() {
        viewModelScope.launch {
            while (true) {
                val remaining = rateLimiter.getRemainingLockoutSeconds()
                _localState.value = _localState.value.copy(rateLimitSecondsRemaining = remaining)
                if (remaining <= 0L) {
                    if (_localState.value.errorMessage?.contains("ثانیه صبر کنید") == true) {
                        _localState.value = _localState.value.copy(errorMessage = null)
                    }
                    break
                }
                delay(500L)
            }
        }
    }

    override fun onCleared() {
        unregisterCleaner()
        super.onCleared()
    }
}

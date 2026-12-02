package com.example.feature.security

import android.app.Application
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.VaultServiceLocator
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultHkdf
import com.example.domain.model.BiometricAvailability
import com.example.domain.model.VaultStatus
import com.example.feature.common.SecurityErrorMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

data class SecurityCoreUiState(
    val vaultStatus: VaultStatus = VaultStatus(isInitialized = false, isUnlocked = false),
    val biometricAvailability: BiometricAvailability = BiometricAvailability.UNSUPPORTED,
    val isProcessing: Boolean = false,
    val generatedRecoveryKeyOnce: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val lastDiagnosticSummary: String? = null
)

class SecurityCoreViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VaultServiceLocator.provideSecurityRepository(application)
    private val biometricHelper = VaultServiceLocator.biometricHelper
    private val sessionManager = VaultServiceLocator.sessionManager
    private val chunkedStreamCipher = VaultServiceLocator.chunkedStreamCipher
    private val hkdf = VaultServiceLocator.hkdf

    private val _ephemeralState = MutableStateFlow(EphemeralState())

    val uiState: StateFlow<SecurityCoreUiState> = combine(
        repository.observeVaultStatus(),
        _ephemeralState
    ) { vaultStatus, ephemeral ->
        SecurityCoreUiState(
            vaultStatus = vaultStatus,
            biometricAvailability = biometricHelper.checkAvailability(getApplication()),
            isProcessing = ephemeral.isProcessing,
            generatedRecoveryKeyOnce = ephemeral.generatedRecoveryKeyOnce,
            statusMessage = ephemeral.statusMessage,
            errorMessage = ephemeral.errorMessage,
            lastDiagnosticSummary = ephemeral.lastDiagnosticSummary
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SecurityCoreUiState(
            biometricAvailability = biometricHelper.checkAvailability(application)
        )
    )

    private data class EphemeralState(
        val isProcessing: Boolean = false,
        val generatedRecoveryKeyOnce: String? = null,
        val statusMessage: String? = null,
        val errorMessage: String? = null,
        val lastDiagnosticSummary: String? = null
    )

    fun createVault(password: CharArray, confirmPassword: CharArray) {
        if (!password.contentEquals(confirmPassword)) {
            ByteArrayUtils.wipe(password, confirmPassword)
            setError("رمز عبور و تکرار آن یکسان نیستند.")
            return
        }
        ByteArrayUtils.wipe(confirmPassword)
        if (password.size < 8) {
            ByteArrayUtils.wipe(password)
            setError("رمز اصلی باید حداقل ۸ کاراکتر باشد.")
            return
        }

        viewModelScope.launch {
            setProcessing(true)
            val result = try {
                repository.initializeVault(password)
            } finally {
                ByteArrayUtils.wipe(password)
            }
            when (result) {
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        generatedRecoveryKeyOnce = result.value,
                        statusMessage = "گاوصندوق با کلید اصلی ۲۵۶ بیتی و Argon2id ایجاد و باز شد.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(result.error)
                    )
                }
            }
        }
    }

    fun dismissRecoveryKeyBanner() {
        _ephemeralState.value = _ephemeralState.value.copy(generatedRecoveryKeyOnce = null)
    }

    fun unlockWithPassword(password: CharArray) {
        if (password.isEmpty()) {
            setError("لطفاً رمز اصلی را وارد کنید.")
            return
        }
        viewModelScope.launch {
            setProcessing(true)
            val result = try {
                repository.unlockWithPassword(password)
            } finally {
                ByteArrayUtils.wipe(password)
            }
            when (result) {
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        statusMessage = "گاوصندوق با موفقیت بازگشایی شد و کلید در نشست امن حافظه بارگذاری گردید.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(result.error)
                    )
                }
            }
        }
    }

    fun unlockWithRecoveryKey(recoveryKeyText: String) {
        if (recoveryKeyText.isBlank()) {
            setError("لطفاً کلید بازیابی را وارد کنید.")
            return
        }
        viewModelScope.launch {
            setProcessing(true)
            val result = repository.unlockWithRecoveryKey(recoveryKeyText)
            when (result) {
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        statusMessage = "بازگشایی با کلید بازیابی انجام شد. اکنون می‌توانید رمز اصلی جدید تنظیم کنید.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(result.error)
                    )
                }
            }
        }
    }

    fun changeMasterPassword(currentPassword: CharArray, newPassword: CharArray) {
        if (newPassword.size < 8) {
            ByteArrayUtils.wipe(currentPassword, newPassword)
            setError("رمز جدید باید حداقل ۸ کاراکتر باشد.")
            return
        }
        viewModelScope.launch {
            setProcessing(true)
            val result = try {
                repository.changeMasterPassword(currentPassword, newPassword)
            } finally {
                ByteArrayUtils.wipe(currentPassword, newPassword)
            }
            when (result) {
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        statusMessage = "رمز اصلی با حفظ کلید مادر و داده‌های رمزنگاری‌شده تغییر یافت.",
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(result.error)
                    )
                }
            }
        }
    }

    fun enableBiometric(activity: FragmentActivity) {
        viewModelScope.launch {
            setProcessing(true)
            when (val prep = repository.prepareBiometricEnrollmentCipher()) {
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(prep.error)
                    )
                }
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(isProcessing = false)
                    biometricHelper.authenticateWithCipher(
                        activity = activity,
                        cipher = prep.value,
                        title = "فعال‌سازی ورود بیومتریک والتورا",
                        subtitle = "برای محافظت از کلید مادر در Android Keystore احراز هویت کنید",
                        negativeButtonText = "انصراف"
                    ) { authResult ->
                        when (authResult) {
                            is SecurityResult.Success -> {
                                viewModelScope.launch {
                                    when (val done = repository.completeBiometricEnrollment(authResult.value)) {
                                        is SecurityResult.Success -> {
                                            _ephemeralState.value = _ephemeralState.value.copy(
                                                statusMessage = "ورود بیومتریک با Android Keystore فعال شد.",
                                                errorMessage = null
                                            )
                                        }
                                        is SecurityResult.Error -> setError(mapErrorToPersian(done.error))
                                    }
                                }
                            }
                            is SecurityResult.Error -> setError(mapErrorToPersian(authResult.error))
                        }
                    }
                }
            }
        }
    }

    fun unlockWithBiometric(activity: FragmentActivity) {
        viewModelScope.launch {
            setProcessing(true)
            when (val prep = repository.prepareBiometricUnlockCipher()) {
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(prep.error)
                    )
                }
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(isProcessing = false)
                    biometricHelper.authenticateWithCipher(
                        activity = activity,
                        cipher = prep.value,
                        title = "بازگشایی گاوصندوق والتورا",
                        subtitle = "اثر انگشت یا بیومتریک تاییدشده را اسکن کنید",
                        negativeButtonText = "استفاده از رمز اصلی"
                    ) { authResult ->
                        when (authResult) {
                            is SecurityResult.Success -> {
                                viewModelScope.launch {
                                    when (val done = repository.completeBiometricUnlock(authResult.value)) {
                                        is SecurityResult.Success -> {
                                            _ephemeralState.value = _ephemeralState.value.copy(
                                                statusMessage = "بازگشایی بیومتریک موفق بود.",
                                                errorMessage = null
                                            )
                                        }
                                        is SecurityResult.Error -> setError(mapErrorToPersian(done.error))
                                    }
                                }
                            }
                            is SecurityResult.Error -> setError(mapErrorToPersian(authResult.error))
                        }
                    }
                }
            }
        }
    }

    fun disableBiometric() {
        viewModelScope.launch {
            repository.disableBiometricUnlock()
            _ephemeralState.value = _ephemeralState.value.copy(
                statusMessage = "کلید بیومتریک از Keystore حذف و غیرفعال شد.",
                errorMessage = null
            )
        }
    }

    fun lockVault() {
        viewModelScope.launch {
            repository.lockVault()
            _ephemeralState.value = _ephemeralState.value.copy(
                generatedRecoveryKeyOnce = null,
                statusMessage = "گاوصندوق قفل شد و کلید مادر از حافظه RAM پاک‌سازی گردید.",
                errorMessage = null,
                lastDiagnosticSummary = null
            )
        }
    }

    /**
     * Executes a real end-to-end cryptographic verification using the unlocked session:
     * 1. HKDF-SHA256 domain-separated key derivation
     * 2. Encrypted Room skeleton record write + authenticated readback
     * 3. ChunkedStreamCipher multi-chunk AES-256-GCM encrypt & decrypt roundtrip
     */
    fun runLiveSecurityVerification() {
        viewModelScope.launch {
            setProcessing(true)
            val startMs = System.currentTimeMillis()
            val summary = withContext(Dispatchers.Default) {
                val sampleMeta = """{"title":"آزمایش هسته امنیتی","phase":1}"""
                    .toByteArray(StandardCharsets.UTF_8)
                val storeRes = repository.encryptAndStoreSkeletonRecord(1, sampleMeta)
                val itemId = when (storeRes) {
                    is SecurityResult.Success -> storeRes.value
                    is SecurityResult.Error -> return@withContext SecurityResult.Error(storeRes.error)
                }

                val readRes = repository.readAndDecryptSkeletonRecord(itemId)
                val decryptedMeta = when (readRes) {
                    is SecurityResult.Success -> readRes.value
                    is SecurityResult.Error -> return@withContext SecurityResult.Error(readRes.error)
                }
                if (!decryptedMeta.contentEquals(sampleMeta)) {
                    return@withContext SecurityResult.Error(SecurityError.AuthenticationFailed)
                }

                // Verify HKDF domain isolation + ChunkedStreamCipher multi-chunk roundtrip
                val subKeyA = sessionManager.deriveSubkey(VaultHkdf.KeyDomain.ITEM_CONTENT, "test-a")
                val subKeyB = sessionManager.deriveSubkey(VaultHkdf.KeyDomain.ITEM_CONTENT, "test-b")
                if (subKeyA !is SecurityResult.Success || subKeyB !is SecurityResult.Success) {
                    return@withContext SecurityResult.Error(SecurityError.VaultLocked)
                }
                val keysIsolated = !ByteArrayUtils.constantTimeEquals(subKeyA.value, subKeyB.value)
                ByteArrayUtils.wipe(subKeyA.value, subKeyB.value)
                if (!keysIsolated) {
                    return@withContext SecurityResult.Error(SecurityError.InternalCryptoError("HKDF_COLLISION"))
                }

                val streamPayload = ByteArray(10 * 1024) { (it % 251).toByte() }
                val encryptedStreamOut = ByteArrayOutputStream()
                val decryptedStreamOut = ByteArrayOutputStream()

                val streamResult = sessionManager.withMasterKey { _, masterKey ->
                    val encRes = chunkedStreamCipher.encryptStream(
                        input = ByteArrayInputStream(streamPayload),
                        output = encryptedStreamOut,
                        masterKey = masterKey,
                        chunkSize = 2048
                    )
                    if (encRes is SecurityResult.Error) return@withMasterKey encRes
                    val decRes = chunkedStreamCipher.decryptStream(
                        input = ByteArrayInputStream(encryptedStreamOut.toByteArray()),
                        output = decryptedStreamOut,
                        masterKey = masterKey
                    )
                    decRes
                }

                when (streamResult) {
                    is SecurityResult.Error -> return@withContext streamResult
                    is SecurityResult.Success -> {
                        if (!decryptedStreamOut.toByteArray().contentEquals(streamPayload)) {
                            return@withContext SecurityResult.Error(SecurityError.AuthenticationFailed)
                        }
                        val elapsed = System.currentTimeMillis() - startMs
                        SecurityResult.Success(
                            "تایید زنده موفق (${elapsed}ms): رمزنگاری BLOB در Room، جداسازی کلید HKDF-SHA256 و رمزنگاری قطعه‌ای (${streamResult.value.totalChunks} قطعه) تایید شد."
                        )
                    }
                }
            }

            when (summary) {
                is SecurityResult.Success -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        lastDiagnosticSummary = summary.value,
                        errorMessage = null
                    )
                }
                is SecurityResult.Error -> {
                    _ephemeralState.value = _ephemeralState.value.copy(
                        isProcessing = false,
                        errorMessage = mapErrorToPersian(summary.error)
                    )
                }
            }
        }
    }

    private fun setProcessing(loading: Boolean) {
        _ephemeralState.value = _ephemeralState.value.copy(
            isProcessing = loading,
            errorMessage = null
        )
    }

    private fun setError(message: String) {
        _ephemeralState.value = _ephemeralState.value.copy(
            isProcessing = false,
            errorMessage = message
        )
    }

    private fun mapErrorToPersian(error: SecurityError): String =
        SecurityErrorMapper.toPersianMessage(error)
}

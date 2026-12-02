package com.example.core.common

/**
 * Result wrapper for all cryptographic, key management, and storage operations.
 * Avoids throwing raw exceptions containing sensitive details into upper layers.
 */
sealed class SecurityResult<out T> {
    data class Success<T>(val value: T) : SecurityResult<T>()
    data class Error(val error: SecurityError) : SecurityResult<Nothing>()

    inline fun <R> map(transform: (T) -> R): SecurityResult<R> = when (this) {
        is Success -> Success(transform(value))
        is Error -> this
    }

    inline fun <R> flatMap(transform: (T) -> SecurityResult<R>): SecurityResult<R> = when (this) {
        is Success -> transform(value)
        is Error -> this
    }

    fun getOrNull(): T? = (this as? Success)?.value
}

sealed class SecurityError(val code: String) {
    data object InvalidKeyLength : SecurityError("INVALID_KEY_LENGTH")
    data object InvalidNonceLength : SecurityError("INVALID_NONCE_LENGTH")
    data object AuthenticationFailed : SecurityError("AUTHENTICATION_FAILED")
    data object CorruptedPayload : SecurityError("CORRUPTED_PAYLOAD")
    data object UnsupportedFormatVersion : SecurityError("UNSUPPORTED_FORMAT_VERSION")
    data object InvalidPassword : SecurityError("INVALID_PASSWORD")
    data object InvalidRecoveryKey : SecurityError("INVALID_RECOVERY_KEY")
    data object VaultNotInitialized : SecurityError("VAULT_NOT_INITIALIZED")
    data object VaultAlreadyInitialized : SecurityError("VAULT_ALREADY_INITIALIZED")
    data object VaultLocked : SecurityError("VAULT_LOCKED")
    data object KeystoreInvalidated : SecurityError("KEYSTORE_INVALIDATED")
    data object KeystoreNotConfigured : SecurityError("KEYSTORE_NOT_CONFIGURED")
    data object KeystoreUnavailable : SecurityError("KEYSTORE_UNAVAILABLE")
    data object BiometricCancelled : SecurityError("BIOMETRIC_CANCELLED")
    data object BiometricUnavailable : SecurityError("BIOMETRIC_UNAVAILABLE")
    data object ConcurrentAuthInProgress : SecurityError("CONCURRENT_AUTH_IN_PROGRESS")
    data object SetupNotConfirmed : SecurityError("SETUP_NOT_CONFIRMED")
    data object SessionExpired : SecurityError("SESSION_EXPIRED")
    data class RateLimited(val remainingSeconds: Long) : SecurityError("RATE_LIMITED")
    data class WeakPassword(val reason: String) : SecurityError("WEAK_PASSWORD")
    data class ValidationFailed(val reason: String) : SecurityError("VALIDATION_FAILED")
    data object ItemNotFound : SecurityError("ITEM_NOT_FOUND")
    data object FolderNotFound : SecurityError("FOLDER_NOT_FOUND")
    data object FolderNotEmpty : SecurityError("FOLDER_NOT_EMPTY")
    data object FolderCycleDetected : SecurityError("FOLDER_CYCLE_DETECTED")
    data object OperationCancelled : SecurityError("OPERATION_CANCELLED")
    data object IntegrityCheckFailed : SecurityError("INTEGRITY_CHECK_FAILED")
    data object UnsupportedFileFormat : SecurityError("UNSUPPORTED_FILE_FORMAT")
    data class InternalCryptoError(val reason: String) : SecurityError("INTERNAL_CRYPTO_ERROR")
    data class StorageError(val reason: String) : SecurityError("STORAGE_ERROR")
}

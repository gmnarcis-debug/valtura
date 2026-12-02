# Vaultora — Key Management Specification (Phase 01 & Phase 02)

## 1. Key Hierarchy

```
[Master Password] ──(PasswordNormalizer v1 NFC + Argon2id + passwordSalt)──▶ [KEK_password] ──(AES-256-GCM)──▶ wraps [Master Key (256-bit)]
[Recovery Key]    ──(HKDF-SHA256 + recoverySalt)───────────────────────────▶ [KEK_recovery] ──(AES-256-GCM)──▶ wraps [Master Key (256-bit)]
[Biometric Auth]  ──(Android Keystore BIOMETRIC_STRONG Key)─────────────────▶ [KEK_keystore] ──(AES-256-GCM)──▶ wraps [Master Key (256-bit)]
                                                                                                                       │
                                                                                                       (HKDF-SHA256 + Domain Separation)
                                                                                                                       ▼
                                                                                         [Item Metadata Key] [Item Content Key] [File Stream Key]
```

## 2. Staged Vault Initialization Lifecycle (Phase 02)

1. User enters Master Password and passes `PasswordStrengthEvaluator` (minimum 8 characters, diversity and weak-sequence checks, Persian/Unicode compatible).
2. `PasswordNormalizer.normalize(..., VERSION_NFC_V1)` converts decomposed/composed Unicode sequences deterministically using Unicode NFC without lossy character replacement.
3. `VaultSecurityRepositoryImpl.stageVaultSetup` provisions the 256-bit `Master Key`, `KEK_password` wrapping, `KEK_recovery` wrapping, and `VLT1-...` Recovery Key **strictly in RAM** (nothing is written to Room yet).
4. `VaultKeyManager.createRecoveryKeyChallenge` selects 2 random 4-character segments from the `VLT1` body.
5. `VaultSecurityRepositoryImpl.confirmAndCommitVaultSetup` validates the user's 2 challenge segments AND cryptographically unwraps the `Master Key` via `KEK_recovery` before persisting `VaultConfigEntity(setupCompleted = true)` to Room.
6. Upon commit, the display Recovery Key and staged secrets are wiped from both repository staging memory and UI state. Cancelling or restarting prior to confirmation leaves zero vault records in SQLite.

## 3. Master Password Rotation & Recovery Reset

When changing or recovering the Master Password:
1. Current Master Password (or Recovery Key) unwraps the existing 256-bit `Master Key`.
2. A fresh 256-bit `passwordSalt` is generated.
3. The new password (NFC v1 normalized) derives `KEK_new` via Argon2id.
4. The **existing** `Master Key` is re-wrapped under `KEK_new` and persisted atomically inside `VaultDatabase.withTransaction`.
5. All previously encrypted vault records remain readable without re-encrypting bulk files. If recovery is interrupted before saving a new password, closing/locking preserves the previous password and Recovery Key safely.

## 4. Recovery Key Architecture (`VLT1`)

- **Entropy:** 256 bits independent of Master Password.
- **Format:** `VLT1-` + 56 Base32 characters (`[version:1B | key:32B | sha256_checksum:2B]`) grouped by 4.
- **Validation:** Normalizes input, verifies version `0x01`, and verifies 2-byte SHA-256 checksum in constant time before deriving `KEK_recovery`.

## 5. Android Keystore & Biometric Integration

- **Key Alias:** `vaultora_biometric_master_wrap_v1`
- **Properties:** AES-256-GCM, `setUserAuthenticationRequired(true)`, `AUTH_BIOMETRIC_STRONG` (API 30+), `setInvalidatedByBiometricEnrollment(true)`.
- **Invalidation Policy:** If device biometrics are modified, `KeyPermanentlyInvalidatedException` triggers automatic revocation of the stale biometric bundle (`biometricEnabled = false`, `biometricInvalidated = true`) and clean fallback to Master Password.
- **Biometric Data:** Vaultora never reads, accesses, or stores fingerprint/biometric templates.

## 6. Authentication Rate Limiting & Session Lifecycle (Phase 02)

- **Rate Limiter (`AuthRateLimiter`):** Uses `MonotonicClock` (`SystemClock.elapsedRealtime()`) so manual clock adjustments cannot bypass cooldowns. Allows 3 free attempts, then applies bounded cooldowns (15s, 30s, 60s, max 180s), resetting cleanly on success. Never permanently locks out user data.
- **Concurrency Guard:** `authMutex.tryLock()` prevents overlapping unlock attempts (`ConcurrentAuthInProgress`).
- **Session Lifecycle (`VaultSessionManager`):** Assigns monotonic `sessionGeneration` + `sessionId`, enforces a 30-minute monotonic idle/active expiration ceiling, provides scoped defensive `Master Key` copies wiped in `finally`, and cancels the active session's `SupervisorJob` before acquiring the lock mutex during `lock()` or `VaultPanicLock.triggerPanicLock()`.
- **JVM Caveat:** While `ByteArrayUtils.wipe` actively zeroes mutable `ByteArray` and `CharArray` buffers, Compose `String`-backed `TextField` buffers and JVM Garbage Collector / JIT heap copies cannot be guaranteed zeroed at the hardware RAM level against live root memory dumps.

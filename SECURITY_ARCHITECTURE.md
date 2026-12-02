# Vaultora — Security Architecture (Phase 01 & Phase 02)

**Product:** Vaultora (والتورا)  
**Application ID:** `red.line.vaultora`  
**Organization:** تیم نرم‌افزاری ردلاین سافت البرز  
**Target Platform:** Android 8.0+ (API 26–36)  
**Operating Mode:** 100% Offline (Zero Network / Zero Cloud / Zero Telemetry)

---

## 1. Architectural Principles

1. **Zero-Trust Local Storage:** All sensitive user records, metadata, titles, filenames, folder names, notes, links, usernames, and passwords are encrypted prior to persistence in Room (`vault_items.encrypted_metadata_blob`).
2. **Separation of Concerns:** Cryptographic primitives (`core/crypto`), key derivation and wrapping (`core/keymanagement`), hardware key protection (`core/keystore`), biometric bridging (`core/biometric`), volatile session/lock/rate-limit state (`core/security`), and persistence (`data/database`, `data/repository`) are decoupled from Compose UI and ViewModels.
3. **Key Hierarchy Isolation:** A randomly generated 256-bit **Master Key (MK)** protects the vault. The MK is never persisted in plaintext; it is independently wrapped by:
   - **Master Password KEK** (derived via Argon2id + random salt, with deterministic NFC v1 normalization via `PasswordNormalizer`)
   - **Recovery Key KEK** (derived via HKDF-SHA256 from a 256-bit CSPRNG Recovery Key + random salt)
   - **Optional Android Keystore Biometric Key** (AES-256-GCM hardware-backed key requiring `BIOMETRIC_STRONG` authentication)
4. **Offline Enforcement:**
   - `android.permission.INTERNET` is explicitly stripped via `tools:node="remove"` in `AndroidManifest.xml` and verified by automated Robolectric tests.
   - All Firebase, analytics, and HTTP client dependencies remain disabled in `app/build.gradle.kts`.
   - `android:allowBackup="false"` along with restrictive `backup_rules.xml` and `data_extraction_rules.xml` prevent unencrypted OS/cloud backups of app data.
5. **Memory, Lifecycle & Screen Privacy:**
   - All Argon2id KDF and AES-GCM operations execute off the main thread via `Dispatchers.Default` / `Dispatchers.IO`.
   - Passwords are accepted as `CharArray` and wiped via `Arrays.fill` (`ByteArrayUtils.wipe`) immediately after use.
   - `MainActivity` enforces `WindowManager.LayoutParams.FLAG_SECURE` unconditionally across all screens and Recent Apps previews.
   - `VaultSessionManager` tracks monotonic-clock session expiration and attaches in-flight crypto jobs to a per-session `SupervisorJob` that is cancelled before acquiring the mutex on `lock()` or `VaultPanicLock`.
   - `VaultAutoLockManager` observes `ProcessLifecycleOwner` + `Intent.ACTION_SCREEN_OFF` via `VaultoraApplication` using `SystemClock.elapsedRealtime()` so OS Doze or wall-clock shifts cannot bypass auto-lock.
   - `VaultPanicLock` immediately locks the session, cancels running crypto tasks, clears registered UI/staging buffers, and advances `panicEpoch` so `VaultAppRoot` wipes the Compose backstack (`popUpTo(0)`).

---

## 2. Module Map (Phase 01 + Phase 02)

- `core/common/`: `SecurityResult`, `SecurityError`, `ByteArrayUtils`, `DispatchersProvider`, `MonotonicClock`, `VaultServiceLocator`, `PersianFormatter`
- `core/crypto/`: `VaultCryptoEngine` (AES-256-GCM), `VaultHkdf` (HKDF-SHA256), `ChunkedStreamCipher` (authenticated streaming)
- `core/keymanagement/`: `VaultKeyDerivation` (Argon2id), `PasswordNormalizer`, `PasswordStrengthEvaluator`, `VaultKeyManager` (MK lifecycle + recovery challenge), `VaultRecoveryKeyManager` (`VLT1` recovery key)
- `core/keystore/`: `VaultKeystoreManager` + `KeystoreBackend` / `AndroidKeystoreBackend`
- `core/biometric/`: `BiometricPromptHelper`
- `core/security/`: `VaultSessionManager`, `AuthRateLimiter`, `VaultAutoLockManager`, `VaultPanicLock`
- `data/database/`: `VaultDatabase` (v2 with real `MIGRATION_1_2`), `VaultConfigEntity`, `VaultItemSkeletonEntity`, DAOs, exported Room schemas `1.json` & `2.json`
- `data/repository/` & `domain/`: `VaultSecurityRepository`, `VaultSecurityRepositoryImpl` (staged onboarding, `authMutex` concurrency guard, transactional config updates), domain models & use cases
- `feature/`:
  - `onboarding/`: `WelcomeScreen`, `SetupVaultViewModel`, `SetupVaultScreen`
  - `auth/`: `AuthViewModel`, `AuthScreen`
  - `recovery/`: `RecoveryViewModel`, `RecoveryScreen`
  - `home/`: `VaultHomeViewModel`, `VaultHomeScreen`
  - `navigation/`: `VaultAppRoot`
  - `common/`: `SecurityErrorMapper`, `VaultComponents`
  - `security/`: `SecurityCoreViewModel`, `SecurityCoreScreen` (preserved Phase 01 diagnostic screen)

---

## 3. Forward Compatibility for Phase 03+

- `VaultDatabase` uses `exportSchema = true` and `VaultDatabaseMigrations.ALL_MIGRATIONS` (no destructive migration).
- `VaultHkdf.KeyDomain` separates `ITEM_METADATA`, `ITEM_CONTENT`, `FILE_STREAM`, and `FUTURE_BACKUP`.
- `VaultHomeScreen` acts as the authenticated control surface ready to host Phase 03 modules (Gallery, Video Player, Documents, Notes, Links, Passwords) inside the locked/auto-locked session lifecycle.

# Vaultora — Threat Model (Phase 01 & Phase 02)

## Security Boundaries Summary

Vaultora protects user confidentiality and data integrity **at rest** on an uncompromised Android OS in a strictly offline environment, and hardens active sessions against shoulder-surfing, app-switcher capture, brute-force guesses, and background access. Below is an honest assessment of protections and residual limits.

---

## Threat Analysis Matrix

### 1. Attacker with Standard File Access (Unrooted Device / Physical Extraction of App Data)
- **Risk:** Attacker reads SQLite database (`vaultora_core.db`) or encrypted media files via backup extraction or forensic image while locked.
- **Mitigation:**
  - Master Key is never stored in plaintext; wrapped via Argon2id + AES-256-GCM.
  - Sensitive item metadata is stored only inside `encrypted_metadata_blob` (AES-256-GCM + HKDF subkeys).
  - Incomplete onboarding never writes partial vault configs to SQLite (`SetupVaultScreen` stages keys in RAM until Recovery Key confirmation succeeds).
  - `allowBackup="false"` and strict `backup_rules.xml` / `data_extraction_rules.xml` disable OS/cloud AutoBackup.
- **Protection Status:** **Protected** (assuming a strong Master Password and safe keeping of Recovery Key).

### 2. Attacker with Root Access
- **Risk:** Attacker has `root` privileges on the device.
- **Mitigation & Limits:**
  - **While Vault is Locked:** Encrypted database and wrapped key bundles remain protected by Argon2id brute-force resistance and hardware Keystore TEE/StrongBox (for biometric bundle).
  - **While Vault is Unlocked (or via Runtime Instrumentation/Frida):** Root can dump process RAM (`/proc/<pid>/mem`), attach `ptrace`/Frida to hook `VaultSessionManager`, `Cipher`, or UI input.
- **Protection Status:** **Protected at rest while locked; Out of scope during active unlocked session on a rooted device.**

### 3. Malware & Screen Capture on Device
- **Risk:** Malicious app reads storage, abuses network, screenshots UI, or captures Recent Apps thumbnails.
- **Mitigation & Limits:**
  - Android app sandbox isolates private storage and `AndroidKeyStore` namespace.
  - Zero `INTERNET` permission prevents network exfiltration.
  - `WindowManager.LayoutParams.FLAG_SECURE` is enforced unconditionally in `MainActivity` across all screens, hiding Recent Apps snapshots and blocking screenshots/screen recording.
  - **Limits:** Accessibility-service malware or malicious third-party keyboards (IME) can still observe typed keystrokes; OS-level exploits bypass sandboxing.
- **Protection Status:** **Protected against sandboxed storage access, network exfiltration, and screen/thumbnail capture; Out of scope against privileged Accessibility/IME keyloggers.**

### 4. Theft of a Locked or Briefly Unattended Phone
- **Risk:** Device is stolen while screen-locked, backgrounded, or briefly left unlocked.
- **Mitigation:**
  - Vaultora enforces `VaultAutoLockManager` via `ProcessLifecycleOwner` + `Intent.ACTION_SCREEN_OFF` (configurable: Immediate, 15s, 30s, 1m, 5m) backed by `SystemClock.elapsedRealtime()`.
  - `VaultPanicLock` allows one-tap emergency lock, Master Key wipe, immediate cancellation of running crypto jobs, clearing transient state, and full navigation backstack reset (`popUpTo(0)`).
  - `AuthRateLimiter` enforces bounded monotonic-clock cooldowns (up to 180s) against online UI guessing without ever permanently locking out the user's data.
- **Protection Status:** **Protected when locked or auto-locked; rapid response available via Panic Lock.**

### 5. Forgotten Master Password
- **Risk:** User forgets their Master Password.
- **Mitigation:**
  - User can unlock using the 256-bit `Recovery Key` (`VLT1-...`) and set a new Master Password atomically (`db.withTransaction`) without losing encrypted records.
  - Interrupted recovery before setting a new password does not leave the vault permanently unlocked or corrupted.
  - **Limits:** If BOTH Master Password and Recovery Key are lost, data is **cryptographically unrecoverable**.
- **Protection Status:** **Recoverable with Recovery Key; Unrecoverable if both secrets are lost (by design).**

### 6. File / Database Corruption & Schema Upgrades
- **Risk:** Disk corruption, truncated writes, tampering, or app update database migration failures.
- **Mitigation:**
  - Every `VaultCryptoEngine` envelope and `ChunkedStreamCipher` chunk carries a 128-bit AES-GCM authentication tag.
  - `VaultDatabase` uses explicit, non-destructive `MIGRATION_1_2` verified with real v1 SQLite fixtures.
- **Protection Status:** **Detected via AEAD failure; legacy data preserved across v1->v2 upgrade.**

### 7. Clipboard & JVM Memory Residual Risks
- **Risk:** User copies the `VLT1-...` Recovery Key during setup, or inspects process heap before GC.
- **Mitigation & Limits:**
  - `SetupVaultScreen` warns users explicitly when copying to clipboard; clipboard auto-expiry/hardening on older Android < 13 devices remains a platform limitation.
  - Jetpack Compose `OutlinedTextField` takes immutable Kotlin `String` values before `.toCharArray()` conversion and local state clearing; `String` internals remain in JVM heap until garbage collected.
- **Protection Status:** **Best-effort JVM memory zeroization; disclosed transparently as a runtime trade-off.**

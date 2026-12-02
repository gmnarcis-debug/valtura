# Vaultora — Cryptography Specification (Phase 01)

## 1. Symmetric Authenticated Encryption (`VaultCryptoEngine`)

- **Algorithm:** `AES/GCM/NoPadding` (JCA Standard Provider)
- **Key Length:** 256 bits (32 bytes)
- **Nonce / IV Length:** 96 bits (12 bytes), generated fresh per encryption via `java.security.SecureRandom`
- **Authentication Tag Length:** 128 bits (16 bytes)
- **Envelope Binary Format (v1):**
  - Byte `0`: Format version (`0x01`)
  - Bytes `1..12`: 96-bit random Nonce
  - Bytes `13..N`: Ciphertext concatenated with 128-bit GCM Tag (minimum 16 bytes)
- **Additional Authenticated Data (AAD):**
  - Master Key password-wrap: `"vaultora:v1:mk-wrap:password:<vaultId>"`
  - Master Key recovery-wrap: `"vaultora:v1:mk-wrap:recovery:<vaultId>"`
  - Master Key biometric-wrap: `"vaultora:v1:mk-wrap:biometric:<vaultId>"`
  - Item metadata BLOB: `"vaultora:v1:item-meta:<itemId>:<itemType>"`
- **Failure Behavior:** Invalid tag (`AEADBadTagException`), corrupted length, unsupported version, or mismatched AAD immediately returns `SecurityResult.Error(SecurityError.AuthenticationFailed)` without exposing plaintext.

---

## 2. Password-Based Key Derivation (`VaultKeyDerivation`)

- **Algorithm:** Argon2id (`ARGON2_id`, version `0x13` / RFC 9106) via Bouncy Castle `bcprov-jdk18on:1.79`
- **Output Length:** 32 bytes (256 bits)
- **Salt:** 32 bytes (256 bits) random CSPRNG per vault / per password rotation
- **Hardware-Calibrated Profiles:**
  - `STANDARD_PROFILE` (Devices >= 3 GiB RAM): `65,536 KiB` (64 MiB), `iterations = 3`, `parallelism = 1`
  - `MEDIUM_RAM_PROFILE` (Devices 2–3 GiB RAM): `32,768 KiB` (32 MiB), `iterations = 4`, `parallelism = 1`
  - `LOW_RAM_PROFILE` (Devices < 2 GiB or `isLowRamDevice`): `16,384 KiB` (16 MiB), `iterations = 5`, `parallelism = 1`
- **Parameter Versioning:** Exact `paramVersion`, `memoryKiB`, `iterations`, `parallelism`, and `passwordSalt` are persisted in `vault_config` so future unlocks remain deterministic even if device profiles change.

---

## 3. Subkey Derivation & Domain Separation (`VaultHkdf`)

- **Algorithm:** RFC 5869 HKDF-SHA256 via Bouncy Castle `HKDFBytesGenerator(SHA256Digest())`
- **Domain Labels (`KeyDomain`):**
  - `vaultora:v1:domain:item-metadata:<itemId>`
  - `vaultora:v1:domain:item-content:<itemId>`
  - `vaultora:v1:domain:file-stream:<fileIdHex>`
  - `vaultora:v1:domain:recovery-kek:<vaultId>`
  - `vaultora:v1:domain:key-check`
  - `vaultora:v1:domain:future-backup`

---

## 4. Large File Chunked Streaming (`ChunkedStreamCipher`)

- **Header (32 bytes):**
  - Magic: `"VLTR"` (4 bytes)
  - Format Version: `0x01` (1 byte)
  - Chunk Size: Big-Endian 32-bit int (default `65,536` bytes = 64 KiB)
  - File ID: 16 bytes random UUID bytes
  - Reserved: 7 zero bytes
- **Per-Chunk Frame:**
  - `frameLength` (4 bytes)
  - `nonce` (12 bytes random CSPRNG)
  - `ciphertext || tag` (up to `chunkSize + 16` bytes)
- **Per-Chunk AAD (26 bytes):**
  - `version (1B) || fileId (16B) || chunkIndex (8B Big-Endian) || isFinal (1B)`
- **Properties:**
  - Constant O(chunkSize) RAM usage (~64 KiB buffer)
  - Detects chunk reordering, deletion, truncation (missing `isFinal=1`), trailing chunk injection, and cross-file chunk substitution.

---

## 5. Standard Vector Verification

- **AES-256-GCM:** Verified against NIST SP 800-38D Test Cases 13 & 14.
- **HKDF-SHA256:** Verified against RFC 5869 Appendix A.1 Test Case 1.
- **Argon2id:** Verified against RFC 9106 Section 5.3 official test vector.

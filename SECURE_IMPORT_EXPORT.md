# Vaultora — Secure Import, Controlled Export & Ephemeral Share (Phase 03-B)

**Product:** Vaultora (والتورا)  
**Application ID:** `red.line.vaultora`  
**Scope:** Android SAF Integration, Atomic Streaming Rollback, Controlled Export, and Restricted `FileProvider` Sharing

---

## 1. SAF Import (`ACTION_OPEN_DOCUMENT`)

- Launches `ActivityResultContracts.OpenMultipleDocuments` filtered per media category (`image/*`, `video/*`, supported document MIME types).
- **Zero Storage Permissions:** Does not request `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, or `READ_MEDIA_VIDEO`.
- **Progress & Cancellation:** `VaultHomeViewModel.importMediaUris` tracks `VaultImportProgress` (`currentIndex/totalCount`, filename, stage) with an explicit Cancel button (`cancelImport()`).
- **Atomic Rollback:** `VaultSessionManager.withMasterKey` links the active caller `Job` with the session's `SupervisorJob`. Canceling by user OR triggering session lock / `VaultPanicLock` cancels the stream immediately, deletes `.tmp` / partial `.vltr`, and commits zero rows to Room.

---

## 2. Controlled Export (`ACTION_CREATE_DOCUMENT`)

- Uses a custom `CreateDocumentWithMimeContract` pre-filling original filename & MIME type.
- `VaultMediaImportExportManager.exportItemToSafUri` decrypts `.vltr` chunks directly into `ContentResolver.openOutputStream(destinationUri, "wt")` in streaming 64 KiB chunks.
- **Zero Intermediate Plaintext Cache:** Neither `cacheDir` nor `MediaStore` is touched during export.
- On cancellation, lock, or error, `DocumentsContract.deleteDocument(resolver, destinationUri)` cleans up the incomplete SAF document.

---

## 3. Restricted Ephemeral Share (`FileProvider`)

- **Security Boundary Warning (`SecureShareWarningDialog`):** Before decrypting anything for share, Vaultora requires explicit user confirmation explaining that a temporary decrypted file will be shared via `FileProvider` and external apps cannot be controlled once they copy/receive the file.
- **Path Restriction (`res/xml/vault_share_paths.xml`):** Exposes **only** `cacheDir/vault_share_ephemeral/`. `FileProvider` is declared `android:exported="false"` and `android:grantUriPermissions="true"`.
- **Automatic Lifecycle Cleanup:**
  - Monotonic **60-second TTL** (`SHARE_TTL_MS = 60_000L`) tracked by `MonotonicClock` + active countdown banner (`ActiveShareCountdownBanner`) with an instant **"پاک‌سازی نسخه موقت"** button.
  - Revokes `FLAG_GRANT_READ_URI_PERMISSION` and recursively deletes `vault_share_ephemeral/` on TTL expiry, explicit user wipe, `VaultPanicLock`, foreground return while locked (`VaultoraApplication.onStart()`), and cold startup crash recovery (`VaultoraApplication.onCreate()`).

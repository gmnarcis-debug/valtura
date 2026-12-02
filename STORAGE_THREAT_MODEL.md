# Vaultora — Storage Threat Model & Metadata Leakage Analysis (Phase 03-A)

## 1. Assets Protected

- User item titles, descriptions, original filenames, MIME types, true byte sizes, inline text/secrets, and large encrypted file payloads.
- Folder names, folder descriptions, and file manifests.
- Cryptographic keys (`Master Key` in volatile session RAM, ephemeral per-item/folder HKDF subkeys).

---

## 2. Explicit Non-Secret Columns & Metadata Leakage Assessment

To support efficient indexing, sorting, and category queries offline without loading the entire vault into RAM, `vault_items` and `vault_folders` retain minimal structural columns. **These columns are NOT encrypted and represent known metadata leakage vectors against an attacker with offline SQLite file access:**

1. **`vault_items.item_type` & row counts:** Reveals how many items exist and their coarse category code (e.g., Text vs Document).
2. **`vault_items.folder_id` & `vault_folders.parent_folder_id`:** Reveals folder tree topology (number of folders, nesting depth, and how many items sit in each opaque folder UUID), though folder names and item titles remain fully encrypted.
3. **`created_at_ms` / `updated_at_ms`:** Reveals coarse database row creation/modification timestamps.
4. **Encrypted blob file size (`filesDir/vaultora_blobs/*.vltr`):** Reveals approximate ciphertext length (chunked AES-GCM + framing overhead) unless padded; exact original plaintext byte length is stored encrypted inside `ItemMetadataPayload` and `EncryptedFileManifestPayload`.

**Planned Mitigation / Future Hardening:** Sensitive exact timestamps (`sensitiveCreatedAtMs`, `sensitiveUpdatedAtMs`) and exact `contentSizeBytes` are already duplicated inside `encrypted_metadata_blob`; future phases can optionally quantize row timestamps or pad file chunks if stronger traffic/size resistance is required.

---

## 3. Deletion Semantics & Flash/SSD Limitations (Honest Disclosure)

- **Logical & Filesystem Removal:** Deleting an item or confirmed folder removes the Room row inside `database.withTransaction`, deletes the associated `blob_<uuid>.vltr` file under `filesDir/vaultora_blobs/`, and cleans `cacheDir/vault_tmp` and `.tmp` files.
- **No Unverifiable Physical Wipe Claims:** On Android flash storage (eMMC/UFS with wear-leveling, F2FS/ext4 journaling, and TRIM controlled by the OS/storage controller), an unprivileged app **cannot** guarantee immediate physical erasure of flash blocks. Vaultora relies primarily on **cryptographic confidentiality** (AES-256-GCM with per-item/per-file HKDF subkeys + authenticated Master Key protection) rather than claiming physical NAND erasure.

---

## 4. Threats Addressed in Phase 03-A

- **Locked Vault Read/Write:** Gated by `VaultSessionManager.withMasterKey`; returns `VaultLocked` immediately.
- **Cross-Item / Cross-Vault Blob Swapping or Version Downgrade:** Prevented by binding `vaultId`, `itemId`/`folderId`, `itemType`/`storageMode`, `formatVersion`, and `cryptoVersion` in AES-GCM AAD and HKDF `contextId`.
- **Large-File Truncation, Chunk Reordering, or Replacement:** Prevented by `ChunkedStreamCipher` per-chunk AAD (`fileId|chunkIndex|isFinal`) paired with the encrypted `EncryptedFileManifestPayload` (`totalChunks`, `totalPlaintextBytes`, `plaintextSha256`).
- **Mid-Operation Lock / Crash Consistency:** Session cancellation aborts Room transactions before commit and removes `.tmp` / uncommitted `.vltr` files; `allowBackup="false"` and zero `INTERNET` permission remain enforced.

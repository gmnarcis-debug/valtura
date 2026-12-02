# Vaultora — Vault Item Format Specification (Phase 03-A)

## 1. Database Schema (`vault_items` — Room v3)

| Column | Type | Plaintext Sensitive Data? | Purpose |
| :--- | :--- | :--- | :--- |
| `item_id` | `TEXT` PK | No | Random UUIDv4 identifier |
| `vault_id` | `TEXT` | No | Owning vault UUID |
| `item_type` | `INTEGER` | Coarse category code only | Category index (see Threat Model) |
| `format_version` | `INTEGER` | No | Record format version (`1` legacy, `2` Phase 03-A) |
| `encrypted_metadata_blob` | `BLOB` | No | AES-256-GCM encrypted `ItemMetadataPayload` |
| `created_at_ms` | `INTEGER` | Coarse row timestamp | Row creation time |
| `updated_at_ms` | `INTEGER` | Coarse row timestamp | Row update time |
| `folder_id` | `TEXT` nullable | No (opaque UUID) | Parent folder UUID or `NULL` (Root) |
| `storage_mode` | `INTEGER` | No | `0`=Legacy Skeleton, `1`=Inline Encrypted, `2`=File-Backed Stream |
| `crypto_version` | `INTEGER` | No | Cryptographic suite version (`1`) |
| `encrypted_content_blob` | `BLOB` nullable | No | AES-256-GCM encrypted `InlineContentPayload` (Mode `1`) |
| `encrypted_manifest_blob` | `BLOB` nullable | No | AES-256-GCM encrypted `EncryptedFileManifestPayload` (Mode `2`) |
| `is_deleted` | `INTEGER` | No | Deletion state flag (`0` active) |
| `deleted_at_ms` | `INTEGER` nullable | No | Deletion timestamp |

---

## 2. Per-Item Subkey Derivation (HKDF-SHA256)

Derived on demand from volatile `Master Key` (`VaultHkdf`) and zeroed in `finally`:

- **Metadata Key (`formatVersion >= 2`):**
  - Domain: `VaultHkdf.KeyDomain.ITEM_METADATA` (`"vaultora:v1:domain:item-metadata"`)
  - Context: `"$vaultId:$itemId"`
  - AAD: `"vaultora:v$formatVersion:item-meta:$vaultId:$itemId:$itemType:$cryptoVersion"`
  - Legacy `formatVersion == 1` preserves Phase 01 context `itemId` and AAD `"vaultora:v1:item-meta:$itemId:$itemType"`.
- **Inline Content Key (`STORAGE_MODE_INLINE_ENCRYPTED`):**
  - Domain: `VaultHkdf.KeyDomain.ITEM_CONTENT` (`"vaultora:v1:domain:item-content"`)
  - Context: `"$vaultId:$itemId"`
  - AAD: `"vaultora:v$formatVersion:item-content:$vaultId:$itemId:$storageMode:$cryptoVersion"`
- **File Manifest Key (`STORAGE_MODE_FILE_BACKED_STREAM`):**
  - Domain: `VaultHkdf.KeyDomain.ITEM_CONTENT`
  - Context: `"manifest:$vaultId:$itemId"`
  - AAD: `"vaultora:v$formatVersion:file-manifest:$vaultId:$itemId:$cryptoVersion"`
- **Large-File Stream Key (`ChunkedStreamCipher`):**
  - Domain: `VaultHkdf.KeyDomain.FILE_STREAM` (`"vaultora:v1:domain:file-stream"`)
  - Context: `hex(fileId)` (random 16-byte `fileId`)
  - Per-chunk AAD: `[version(1B) | fileId(16B) | chunkIndex(8B) | isFinal(1B)]`

---

## 3. Large-File Streaming + Manifest Contract

1. Plaintext input stream is read in bounded chunks (`ChunkedStreamCipher`, default 64 KiB) while incrementally updating a streaming `SHA-256` digest—never loading large files completely into RAM.
2. Ciphertext is written to `filesDir/vaultora_blobs/tmp_<uuid>.tmp`, flushed and `fd.sync()`ed, and atomically promoted to `blob_<uuid>.vltr` only after encryption completes without cancellation.
3. The encrypted `EncryptedFileManifestPayload` (`VMNF`, version `1`) stores:
   - `fileId` (16B)
   - `relativeEncryptedPath` (opaque `blob_<uuid>.vltr`, zero original filename)
   - `chunkSize`, `totalChunks`, `totalPlaintextBytes`
   - `plaintextSha256` (32B)
4. On decryption or `verifyItemIntegrity`, `VaultEncryptedFileStore` verifies metadata authentication, manifest authentication, `expectedFileId`, chunk authentication + final-chunk EOF rules in `ChunkedStreamCipher`, `totalChunks`, `totalPlaintextBytes`, and `plaintextSha256`.

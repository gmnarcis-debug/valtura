# Vaultora — Secure Gallery Architecture (Phase 03-B)

**Product:** Vaultora (والتورا)  
**Application ID:** `red.line.vaultora`  
**Scope:** Secure Image Gallery, Encrypted Thumbnails, Volatile RAM Caching, and Fullscreen Pinch-Zoom Viewer

---

## 1. Supported Formats & Validation

- Supported formats: **JPG / JPEG**, **PNG**, and **WebP**.
- Selected exclusively via Android Storage Access Framework (`ActivityResultContracts.OpenMultipleDocuments`), requiring **zero** broad media permissions (`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` omitted).
- Prior to import, `VaultMediaImportExportManager` validates:
  - Extension/MIME eligibility (`isSupportedForTargetType`)
  - Non-empty payload (`reportedSizeBytes != 0`)
  - Magic header bytes (`FF D8 FF` for JPEG, `89 50 4E 47 0D 0A 1A 0A` for PNG, `RIFF....WEBP` for WebP)
  - Valid image dimensions via `BitmapFactory` `inJustDecodeBounds`

---

## 2. Zero-Leak Encrypted Storage & Thumbnails

1. **Full Image Blob:**
   - Streamed via `ChunkedStreamCipher` (`AES-256-GCM`, 64 KiB chunks, per-item HKDF `FILE_STREAM` subkey + `fileId` + AAD) to `filesDir/vaultora_blobs/blob_<uuid>.vltr` inside a `.nomedia`-protected directory.
   - Atomic `.tmp` -> `.vltr` promotion inside `VaultEncryptedFileStore` guarantees no partial files remain if canceled or locked mid-import.
2. **Encrypted Thumbnails (`vault_items.encrypted_content_blob`):**
   - Generated at import time at bounded resolution (`max 320px`, WebP compressed), immediately encrypted in `VaultStorageRepositoryImpl.createMediaFileItem` using per-item HKDF `ITEM_CONTENT` subkey + `AAD` (`vaultora:v1:item-content:<itemId>:<cryptoVersion>`).
   - Plaintext thumbnail bytes in RAM are immediately wiped in `finally` (`ByteArrayUtils.wipe`).
   - Reuses existing Room v3 schema column `encrypted_content_blob` with zero destructive DB migrations.
3. **Volatile In-Memory Thumbnail Cache (`VaultThumbnailMemoryCache`):**
   - Bounded `8 MiB` `LruCache<String, ByteArray>` keyed by `$sessionGeneration:$itemId`.
   - Never serialized to disk, `cacheDir`, `Bundle`, or `SavedStateHandle`.
   - Evicted entries, deleted items, and lock / `VaultPanicLock` events wipe underlying byte arrays immediately.

---

## 3. Fullscreen Gallery Viewer & Gallery Actions

- `SecureImageGalleryGrid`: responsive 2-column (compact) / 3-column (wide) grid with multi-select support and encrypted thumbnail rendering.
- `SecureImageViewerDialog`:
  - Bounded decoding (`MAX_IMAGE_DECODE_RAM_BYTES = 24 MiB`, `inSampleSize` downsampling up to `2048px`) wipes raw decrypted image byte buffers immediately after `BitmapFactory.decodeByteArray`.
  - Smooth pinch-zoom (`1x–5x`), drag pan, and double-tap zoom reset (`detectTransformGestures`, `detectTapGestures`).
  - `Bitmap` is recycled in `DisposableEffect` on viewer close or session lock.
  - Supports title/description/folder edit (`updateItemMetadata`), AEAD + SHA-256 integrity verification (`verifyOpenedItemIntegrity`), controlled SAF export, explicit-warning Share, and permanent deletion.

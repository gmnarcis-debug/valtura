# Vaultora — Encrypted Metadata & Payload Codec Specification (Phase 03-A)

## 1. Binary Envelope Architecture

All sensitive metadata, folder attributes, inline contents, and file manifests are serialized by `VaultPayloadCodec` into versioned, length-bounded binary frames **before** encryption by `VaultCryptoEngine` (`AES-256-GCM`, 1B envelope version `0x01` + 12B random CSPRNG nonce + ciphertext + 16B tag).

---

## 2. Codec Formats (Schema Version 1)

### 2.1 `ItemMetadataPayload` (Magic: `"VMET"`)
- `magic`: 4 ASCII bytes `"VMET"`
- `schemaVersion`: `Int32` (`1`)
- `trueItemType`: `Int32` (`VaultItemType.code`)
- `title`: bounded UTF-8 string (max 4 KiB)
- `description`: bounded UTF-8 string (max 32 KiB)
- `originalFileName`: nullable boolean + bounded UTF-8 string (max 1 KiB)
- `mimeType`: nullable boolean + bounded UTF-8 string (max 256 B)
- `contentSizeBytes`: `Int64` (`>= 0`)
- `sensitiveCreatedAtMs`: `Int64`
- `sensitiveUpdatedAtMs`: `Int64`
- `extraAttributes`: `Int32` count (max 64) + sorted `(key, value)` bounded UTF-8 strings (max 4 KiB each)

### 2.2 `FolderMetadataPayload` (Magic: `"VFLD"`)
- `magic`: 4 ASCII bytes `"VFLD"`
- `schemaVersion`: `Int32` (`1`)
- `name`: bounded UTF-8 string (max 1 KiB)
- `description`: bounded UTF-8 string (max 8 KiB)

### 2.3 `InlineContentPayload` (Magic: `"VCNT"`)
- `magic`: 4 ASCII bytes `"VCNT"`
- `schemaVersion`: `Int32` (`1`)
- `contentKind`: `Int32` (`1` = UTF-8 Text, `2` = Inline Binary)
- `payloadBytes`: `Int32` length (0 .. 4 MiB) + raw bytes (wiped immediately after encryption/decoding)

### 2.4 `EncryptedFileManifestPayload` (Magic: `"VMNF"`)
- `magic`: 4 ASCII bytes `"VMNF"`
- `schemaVersion`: `Int32` (`1`)
- `fileId`: 16-byte CSPRNG stream identifier
- `relativeEncryptedPath`: bounded opaque filename (`blob_<uuid>.vltr`, max 512 B)
- `chunkSize`: `Int32` (`1 KiB .. 4 MiB`)
- `totalChunks`: `Int64` (`> 0`)
- `totalPlaintextBytes`: `Int64` (`>= 0`)
- `plaintextSha256`: 32-byte digest

---

## 3. Security Properties

- **Bounds Enforcement:** Decoders reject negative lengths, oversized fields, unsupported versions (`SecurityError.UnsupportedFormatVersion`), or trailing unparsed bytes (`SecurityError.CorruptedPayload`).
- **Zero SQLite Plaintext:** Titles, descriptions, filenames, MIME types, exact byte sizes, folder names, and contents never appear in SQLite columns, filesystem filenames, or Logcat.

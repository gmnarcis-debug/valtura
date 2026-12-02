# Vaultora — Secure Chunked Video Playback (Phase 03-B)

**Product:** Vaultora (والتورا)  
**Application ID:** `red.line.vaultora`  
**Scope:** Encrypted Streaming Video Storage & Media3 ExoPlayer Custom `DataSource`

---

## 1. Zero-Leak Streaming Architecture

- **No Full-Video RAM Buffering:** Videos are encrypted and decrypted strictly per 64 KiB chunk via `ChunkedStreamCipher`.
- **No Plaintext Disk / MediaStore Copies:** `SecureVideoPlayerDialog` plays directly from `filesDir/vaultora_blobs/blob_<uuid>.vltr` without ever writing a decrypted temporary MP4/video file to `cacheDir`, `filesDir`, or `MediaStore`.

---

## 2. O(1) Random-Access Seeking (`VaultChunkedMediaReader`)

`ChunkedStreamCipher` writes a deterministic frame structure:
- Fixed 32-byte header (`VLTR` magic + version + 4-byte `chunkSize` + 16-byte `fileId` + 4-byte reserved)
- Sequential encrypted chunks `0 .. totalChunks - 1`, each formatted as:
  - `[4B plaintextLength] + [12B GCM IV] + [ciphertext (plaintextLength)] + [16B GCM Tag]`
  - Non-final chunks occupy exactly `chunkSize + 32` bytes on disk.

`VaultChunkedMediaReader` leverages this exact geometry:
1. Validates `.vltr` header fields (`magic`, `version`, `chunkSize`, `fileId`) AND exact expected file length (`32 + totalPlaintextBytes + totalChunks * 32`) before opening playback.
2. On `readAt(position, buffer, offset, length)`:
   - Maps `position -> chunkIndex = position / chunkSize` and `offsetInChunk = position % chunkSize`.
   - `RandomAccessFile.seek` jumps directly to byte `32 + chunkIndex * (chunkSize + 32)`.
   - Decrypts and authenticates only that single chunk (`AES-256-GCM` with chunk-index/final-chunk `AAD`), caches that 1 chunk (`~64 KiB`) cleanly, and serves bytes.
   - Any GCM tag mismatch, truncation, or inactive lease throws `IOException` immediately.

---

## 3. Media3 ExoPlayer Integration & Lease Lifecycle

- `VaultEncryptedVideoDataSource` (`scheme = "vaultora-media"`) implements Media3 `BaseDataSource(false)` backed by `VaultMediaReadLease` and `ProgressiveMediaSource.Factory`.
- `VaultStorageRepositoryImpl.openMediaReadLease(itemId)` derives the item's `FILE_STREAM` key inside `VaultSessionManager.withMasterKey`, registers a revocable `ManagedMediaReadLease` in `activeMediaLeases`, and monitors `sessionManager.isUnlocked()`.
- **Immediate Cleanup on Close, Lock, or PanicLock:**
  - Closing `SecureVideoPlayerDialog` stops ExoPlayer, calls `release()`, calls `lease.invalidate()`, and zeroes `fileKey` + single-chunk buffer in memory.
  - Calling `VaultSessionManager.lock()` or `VaultPanicLock.triggerPanicLock()` immediately invalidates all active leases, causing the next `DataSource.read()` or polling check to halt playback and close the player.
- **Keep Screen Awake:** `LocalView.current.keepScreenOn` is enabled only while `ExoPlayer.isPlaying == true` and restored cleanly on pause or disposal.

---

## 4. Technical Note on Container Compatibility

Device Media3 hardware/software codecs and `ProgressiveMediaSource` support standard seekable MP4 (`faststart` `moov` atom) and WebM/MKV tracks supported by the target Android device. Non-standard containers whose `moov` metadata requires decoding corrupted bytes fail gracefully with an in-app Persian playback error card without leaving temporary files.

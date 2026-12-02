# Vaultora — Folder Security & Hierarchy Invariants (Phase 03-A)

## 1. Encrypted Folder Model (`vault_folders` — Room v3)

- `folder_id`: random UUIDv4 primary key
- `vault_id`: owning vault UUID
- `parent_folder_id`: nullable parent UUID (`NULL` represents Vault Root)
- `format_version`, `crypto_version`: versioning metadata (`1`)
- `encrypted_metadata_blob`: AES-256-GCM ciphertext of `FolderMetadataPayload` (`name`, `description`)
  - Key: HKDF-SHA256 (`VaultHkdf.KeyDomain.ITEM_METADATA`, context `"folder:$vaultId:$folderId"`)
  - AAD: `"vaultora:v$formatVersion:folder-meta:$vaultId:$folderId:$cryptoVersion"`

---

## 2. Structural & Integrity Protections

1. **Non-Existent Parent Rejection:** `createFolder`, `moveFolder`, `createTextItem`, `createStreamFileItem`, `updateTextItem`, and `moveItem` verify that any non-null `folderId` / `parentFolderId` exists, is active (`is_deleted == 0`), and belongs to the same `vaultId`; otherwise they fail with `SecurityError.FolderNotFound`.
2. **Cycle Prevention:** `moveFolder(folderId, newParentFolderId)` runs inside `storageWriteMutex` + `database.withTransaction`:
   - Rejects direct self-parenting (`folderId == newParentFolderId`).
   - Walks ancestors from `newParentFolderId` upward with a `visited` guard; if `folderId` is encountered anywhere in the ancestor chain (`A -> B -> A`), the move aborts with `SecurityError.FolderCycleDetected`.
3. **Protected Folder Deletion:**
   - `deleteFolder(folderId, deleteContents = false)` counts active child folders and active items inside `folderId` (and subtree); if non-empty, it refuses deletion and returns `SecurityError.FolderNotEmpty`.
   - `deleteFolder(folderId, deleteContents = true)` collects the entire subtree cleanly, gathers all `FILE_BACKED_STREAM` manifest blob paths while holding the session key, executes an atomic Room transaction deleting all subtree items and folders, and deletes every associated `.vltr` blob file + stale temp/cache artifacts.
4. **UI Safeguards:** `VaultHomeScreen` requires an explicit secondary confirmation dialog (`confirm_delete_folder_with_contents_button`) before invoking `deleteContents = true`.

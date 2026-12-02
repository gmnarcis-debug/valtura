# Vaultora — Storage Architecture (Phase 03-A)

**Product:** Vaultora (والتورا)  
**Application ID:** `red.line.vaultora`  
**Scope:** Secure Vault Storage Core (Generic Encrypted Items, Folders, Streaming Large-File Contract, Session-Gated Repositories & UseCases)

---

## 1. Layered Clean Architecture & MVVM Flow

- **UI Layer (`feature/home/`):**
  - `VaultHomeScreen` + `VaultStorageDashboardSection` + `VaultHomeViewModel`
  - ViewModels interact **only** with `VaultStorageUseCases` and `VaultSecurityRepository`.
  - ViewModels register sensitive state cleaners with `VaultPanicLock` and automatically clear all decrypted items, folders, and opened item details whenever `VaultStatus.isUnlocked` becomes `false` or panic lock triggers.
  - Zero decrypted payloads or keys are placed in `SavedStateHandle` or `Bundle`.
- **Domain Layer (`domain/model/`, `domain/repository/`, `domain/usecase/`):**
  - Generic models: `VaultItemType`, `StorageMode`, `VaultItemMetadata`, `VaultItemSummary`, `VaultItemDetail`, `FileManifestSummary`, `VaultFolder`, `ItemIntegrityReport`.
  - Repository interface: `VaultStorageRepository`.
  - UseCases: `CreateVaultItemUseCase`, `GetVaultItemUseCase`, `GetVaultItemsUseCase`, `UpdateVaultItemUseCase`, `DeleteVaultItemUseCase`, `MoveVaultItemUseCase`, `CreateVaultFolderUseCase`, `RenameVaultFolderUseCase`, `MoveVaultFolderUseCase`, `GetVaultFoldersUseCase`, `DeleteVaultFolderUseCase`, `VerifyVaultItemIntegrityUseCase`, `ObserveStorageChangeUseCase`.
- **Data & Crypto Core (`core/crypto/`, `data/storage/`, `data/database/`, `data/repository/`):**
  - `VaultPayloadCodec`: versioned deterministic binary serialization (`VMET`, `VFLD`, `VCNT`, `VMNF`) with strict length bounds.
  - `VaultHkdf` & `VaultCryptoEngine`: derives isolated per-item / per-folder AES-256 keys from the volatile session Master Key and encrypts via AES-256-GCM with fresh 96-bit CSPRNG nonces and explicit AAD binding.
  - `VaultEncryptedFileStore` + `ChunkedStreamCipher`: streams large files through `filesDir/vaultora_blobs/` with opaque UUID `.vltr` filenames, incremental SHA-256 verification, atomic `.tmp` -> `.vltr` promotion, and authenticated encrypted manifests.
  - `VaultDatabase` (Room v3): `vault_config`, `vault_items`, `vault_folders` with `VaultDatabase.withTransaction` atomicity and `storageWriteMutex` write serialization.
- **Single DI Container (`core/common/VaultServiceLocator`):**
  - Provides `provideStorageRepository(context)` and `provideStorageUseCases(context)` reusing the existing `VaultDatabase`, `VaultCryptoEngine`, `VaultHkdf`, `ChunkedStreamCipher`, and `VaultSessionManager`.

---

## 2. Session & Concurrency Guarantees

1. **Master Key Gate:** Every storage read, write, move, delete, and integrity check executes exclusively inside `VaultSessionManager.withMasterKey { vaultId, masterKey -> ... }`. No storage decryption occurs when locked or uninitialized.
2. **Cancellation on Lock / Panic Lock:** `VaultSessionManager.withMasterKey` binds execution to the active session's `SupervisorJob`. Triggering `lock()` or `VaultPanicLock.triggerPanicLock()` cancels in-flight coroutines immediately:
   - `ensureActive()` aborts pending crypto and Room transactions before commit (preventing half-written DB state).
   - `VaultEncryptedFileStore` and `VaultStorageRepositoryImpl` delete `.tmp` files and unreferenced `.vltr` files in `finally` / rollback blocks.
3. **Write Serialization:** `storageWriteMutex` serializes item updates, folder creation/moves/renames, and deletions so concurrent callers cannot race or create folder cycles.

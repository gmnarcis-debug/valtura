# Vaultora — Room Storage Migration Guide (v2 -> v3, Phase 03-A)

## 1. Migration Overview

- **Database:** `VaultDatabase` (`vaultora_core.db`)
- **Version Bump:** `2` -> `3`
- **Schema Export:** `app/schemas/com.example.data.database.VaultDatabase/3.json`
- **Policy:** Strictly non-destructive (`VaultDatabaseMigrations.ALL_MIGRATIONS` includes `MIGRATION_1_2` and `MIGRATION_2_3`; `fallbackToDestructiveMigration` is **never** used).

---

## 2. `MIGRATION_2_3` Changes

1. **Extend `vault_items` cleanly with backward-compatible defaults:**
   - `folder_id TEXT` (nullable; existing v1/v2 records map to Vault Root `NULL`)
   - `storage_mode INTEGER NOT NULL DEFAULT 0` (existing v1/v2 records keep `0 = LEGACY_SKELETON`)
   - `crypto_version INTEGER NOT NULL DEFAULT 1`
   - `encrypted_content_blob BLOB` (nullable)
   - `encrypted_manifest_blob BLOB` (nullable)
   - `is_deleted INTEGER NOT NULL DEFAULT 0`
   - `deleted_at_ms INTEGER` (nullable)
   - Added indices: `index_vault_items_folder_id`, `index_vault_items_is_deleted`
2. **Create `vault_folders` table:**
   - Columns: `folder_id TEXT NOT NULL PRIMARY KEY`, `vault_id TEXT NOT NULL`, `parent_folder_id TEXT`, `format_version INTEGER NOT NULL DEFAULT 1`, `crypto_version INTEGER NOT NULL DEFAULT 1`, `encrypted_metadata_blob BLOB NOT NULL`, `created_at_ms INTEGER NOT NULL`, `updated_at_ms INTEGER NOT NULL`, `is_deleted INTEGER NOT NULL DEFAULT 0`
   - Added indices: `index_vault_folders_vault_id`, `index_vault_folders_parent_folder_id`, `index_vault_folders_is_deleted`

---

## 3. Backward Compatibility Guarantee

- `vault_config` (Master Key wrappers, Argon2id parameters, Recovery Key wrapper, Biometric IV/ciphertext, AutoLock timeout) is untouched.
- Existing v1 and v2 `vault_items` records retain `format_version = 1` and `storage_mode = 0` and remain readable both via `VaultSecurityRepository.readAndDecryptSkeletonRecord(...)` and via `VaultStorageRepository.getItems()` / `getItem(...)`.
- Verified via automated Robolectric migration tests (`Phase02SecurityAndAuthTest` v1->v3 chain and `Phase03MigrationAndUiAuditTest` v2->v3 direct fixture).

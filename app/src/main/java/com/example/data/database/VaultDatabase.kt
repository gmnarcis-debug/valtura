package com.example.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.database.dao.VaultConfigDao
import com.example.data.database.dao.VaultFolderDao
import com.example.data.database.dao.VaultItemSkeletonDao
import com.example.data.database.entity.VaultConfigEntity
import com.example.data.database.entity.VaultFolderEntity
import com.example.data.database.entity.VaultItemSkeletonEntity

object VaultDatabaseMigrations {
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE vault_config ADD COLUMN setup_completed INTEGER NOT NULL DEFAULT 1"
            )
            db.execSQL(
                "ALTER TABLE vault_config ADD COLUMN password_norm_version INTEGER NOT NULL DEFAULT 1"
            )
            db.execSQL(
                "ALTER TABLE vault_config ADD COLUMN auto_lock_timeout_ms INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE vault_config ADD COLUMN recovery_pending_rotation INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE vault_items ADD COLUMN folder_id TEXT")
            db.execSQL(
                "ALTER TABLE vault_items ADD COLUMN storage_mode INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE vault_items ADD COLUMN crypto_version INTEGER NOT NULL DEFAULT 1"
            )
            db.execSQL("ALTER TABLE vault_items ADD COLUMN encrypted_content_blob BLOB")
            db.execSQL("ALTER TABLE vault_items ADD COLUMN encrypted_manifest_blob BLOB")
            db.execSQL(
                "ALTER TABLE vault_items ADD COLUMN is_deleted INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL("ALTER TABLE vault_items ADD COLUMN deleted_at_ms INTEGER")

            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_items_folder_id` ON `vault_items` (`folder_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_items_is_deleted` ON `vault_items` (`is_deleted`)"
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `vault_folders` (
                    `folder_id` TEXT NOT NULL,
                    `vault_id` TEXT NOT NULL,
                    `parent_folder_id` TEXT,
                    `format_version` INTEGER NOT NULL DEFAULT 1,
                    `crypto_version` INTEGER NOT NULL DEFAULT 1,
                    `encrypted_metadata_blob` BLOB NOT NULL,
                    `created_at_ms` INTEGER NOT NULL,
                    `updated_at_ms` INTEGER NOT NULL,
                    `is_deleted` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`folder_id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_folders_vault_id` ON `vault_folders` (`vault_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_folders_parent_folder_id` ON `vault_folders` (`parent_folder_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vault_folders_is_deleted` ON `vault_folders` (`is_deleted`)"
            )
        }
    }

    val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
}

@Database(
    entities = [
        VaultConfigEntity::class,
        VaultItemSkeletonEntity::class,
        VaultFolderEntity::class
    ],
    version = VaultDatabase.DATABASE_VERSION,
    exportSchema = true
)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun vaultConfigDao(): VaultConfigDao
    abstract fun vaultItemSkeletonDao(): VaultItemSkeletonDao
    abstract fun vaultFolderDao(): VaultFolderDao

    companion object {
        const val DATABASE_VERSION = 3
        const val DATABASE_NAME = "vaultora_core.db"

        @Volatile
        private var INSTANCE: VaultDatabase? = null

        fun getInstance(context: Context): VaultDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VaultDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

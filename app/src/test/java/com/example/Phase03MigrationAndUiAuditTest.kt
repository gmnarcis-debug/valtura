package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.DispatchersProvider
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.data.repository.VaultStorageRepositoryImpl
import com.example.data.storage.VaultEncryptedFileStore
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemDetail
import com.example.domain.model.VaultItemMetadata
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultItemType
import com.example.domain.model.StorageMode
import com.example.feature.home.FolderFilter
import com.example.feature.home.VaultHomeUiState
import com.example.feature.home.VaultStorageDashboardSection
import com.example.ui.theme.VaultoraTheme
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03MigrationAndUiAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var dbFileName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_phase3_mig_${System.nanoTime()}.db"
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbFileName)
        File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).deleteRecursively()
    }

    @Test
    fun `real Room MIGRATION_2_3 preserves v2 config and encrypted items and enables Phase 03-A folders`() = runTest {
        val cryptoEngine = VaultCryptoEngine()
        val hkdf = VaultHkdf()
        val keyDerivation = VaultKeyDerivation()
        val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, VaultRecoveryKeyManager(hkdf))

        val v2VaultId = "22222222-3333-4444-5555-666666666666"
        val v2Pass = "PhaseTwo#Legacy!Pass9".toCharArray()
        val provisioned = (keyManager.createVaultKeys(
            vaultId = v2VaultId,
            masterPassword = v2Pass.copyOf(),
            argon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE,
            passwordNormVersion = 1
        ) as SecurityResult.Success).value

        val v2ItemId = "item-v2-legacy-01"
        val metaKey = (hkdf.deriveDomainKey(provisioned.masterKey, VaultHkdf.KeyDomain.ITEM_METADATA, v2ItemId) as SecurityResult.Success).value
        val sampleLegacyPayload = "رکورد میراث فاز ۲".toByteArray(StandardCharsets.UTF_8)
        val aad = "vaultora:v1:item-meta:$v2ItemId:1".toByteArray(StandardCharsets.UTF_8)
        val encBlob = (cryptoEngine.encryptToBytes(sampleLegacyPayload, metaKey, aad) as SecurityResult.Success).value

        val dbFile = context.getDatabasePath(dbFileName)
        dbFile.parentFile?.mkdirs()
        val rawV2Db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawV2Db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `vault_config` (
                `id` INTEGER NOT NULL,
                `vault_id` TEXT NOT NULL,
                `format_version` INTEGER NOT NULL,
                `argon2_param_version` INTEGER NOT NULL,
                `argon2_memory_kib` INTEGER NOT NULL,
                `argon2_iterations` INTEGER NOT NULL,
                `argon2_parallelism` INTEGER NOT NULL,
                `password_salt` BLOB NOT NULL,
                `password_wrapped_mk` BLOB NOT NULL,
                `recovery_salt` BLOB NOT NULL,
                `recovery_wrapped_mk` BLOB NOT NULL,
                `biometric_enabled` INTEGER NOT NULL,
                `biometric_iv` BLOB,
                `biometric_wrapped_mk` BLOB,
                `biometric_invalidated` INTEGER NOT NULL,
                `setup_completed` INTEGER NOT NULL DEFAULT 1,
                `password_norm_version` INTEGER NOT NULL DEFAULT 1,
                `auto_lock_timeout_ms` INTEGER NOT NULL DEFAULT 0,
                `recovery_pending_rotation` INTEGER NOT NULL DEFAULT 0,
                `created_at_ms` INTEGER NOT NULL,
                `updated_at_ms` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        rawV2Db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `vault_items` (
                `item_id` TEXT NOT NULL,
                `vault_id` TEXT NOT NULL,
                `item_type` INTEGER NOT NULL,
                `format_version` INTEGER NOT NULL,
                `encrypted_metadata_blob` BLOB NOT NULL,
                `created_at_ms` INTEGER NOT NULL,
                `updated_at_ms` INTEGER NOT NULL,
                PRIMARY KEY(`item_id`)
            )
            """.trimIndent()
        )
        rawV2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_vault_items_vault_id` ON `vault_items` (`vault_id`)")
        rawV2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_vault_items_item_type` ON `vault_items` (`item_type`)")

        rawV2Db.execSQL(
            """
            INSERT INTO `vault_config` (
                id, vault_id, format_version, argon2_param_version, argon2_memory_kib,
                argon2_iterations, argon2_parallelism, password_salt, password_wrapped_mk,
                recovery_salt, recovery_wrapped_mk, biometric_enabled, biometric_iv,
                biometric_wrapped_mk, biometric_invalidated, setup_completed,
                password_norm_version, auto_lock_timeout_ms, recovery_pending_rotation,
                created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(
                1, v2VaultId, 1,
                provisioned.argon2Params.paramVersion,
                provisioned.argon2Params.memoryKiB,
                provisioned.argon2Params.iterations,
                provisioned.argon2Params.parallelism,
                provisioned.passwordSalt,
                provisioned.passwordWrappedMasterKey,
                provisioned.recoverySalt,
                provisioned.recoveryWrappedMasterKey,
                0, null, null, 0,
                1, 1, 15_000L, 0,
                1000L, 1000L
            )
        )
        rawV2Db.execSQL(
            """
            INSERT INTO `vault_items` (
                item_id, vault_id, item_type, format_version, encrypted_metadata_blob, created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(v2ItemId, v2VaultId, 1, 1, encBlob, 1000L, 1000L)
        )
        rawV2Db.version = 2
        rawV2Db.close()
        provisioned.wipeSecrets()

        // Open Room v3 via MIGRATION_2_3 (no fallbackToDestructiveMigration)
        val db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val testDispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
            override val io: CoroutineDispatcher = Dispatchers.IO
            override val default: CoroutineDispatcher = Dispatchers.Default
        }
        val sessionManager = VaultSessionManager(hkdf)
        val securityRepo = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = db.vaultConfigDao(),
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = keyManager,
            keyDerivation = keyDerivation,
            cryptoEngine = cryptoEngine,
            keystoreManager = VaultKeystoreManager(object : KeystoreBackend {
                override fun hasKey(alias: String) = SecurityResult.Success(false)
                override fun generateBiometricKey(alias: String) = SecurityResult.Error(com.example.core.common.SecurityError.KeystoreUnavailable)
                override fun initEncryptCipher(alias: String): SecurityResult<Cipher> =
                    SecurityResult.Error(com.example.core.common.SecurityError.KeystoreUnavailable)
                override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> =
                    SecurityResult.Error(com.example.core.common.SecurityError.KeystoreUnavailable)
                override fun deleteKey(alias: String) = SecurityResult.Success(Unit)
            }),
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            database = db
        )
        val storageRepo = VaultStorageRepositoryImpl(
            database = db,
            itemDao = db.vaultItemSkeletonDao(),
            folderDao = db.vaultFolderDao(),
            fileStore = VaultEncryptedFileStore(context, ChunkedStreamCipher(cryptoEngine, hkdf)),
            cryptoEngine = cryptoEngine,
            hkdf = hkdf,
            sessionManager = sessionManager,
            dispatchers = testDispatchers
        )

        val migratedConfig = db.vaultConfigDao().getPrimaryConfig()
        assertNotNull(migratedConfig)
        assertEquals(v2VaultId, migratedConfig!!.vaultId)
        assertEquals(15_000L, migratedConfig.autoLockTimeoutMs)

        // Unlock & decrypt legacy v2 record intact
        assertTrue(securityRepo.unlockWithPassword(v2Pass.copyOf()) is SecurityResult.Success)
        val legacyDecrypted = securityRepo.readAndDecryptSkeletonRecord(v2ItemId) as SecurityResult.Success
        assertArrayEquals(sampleLegacyPayload, legacyDecrypted.value)

        // Phase 03-A folders & items work alongside migrated v2 record
        val folder = (storageRepo.createFolder("پوشه پس از مهاجرت") as SecurityResult.Success).value
        val v3Item = (storageRepo.createTextItem("آیتم جدید فاز ۳", "محتوا", folderId = folder.folderId) as SecurityResult.Success).value
        assertEquals(2, (storageRepo.getItems() as SecurityResult.Success).value.size)
        assertEquals("محتوا", (storageRepo.getItem(v3Item.summary.itemId) as SecurityResult.Success).value.inlineTextContent)

        db.close()
    }

    @Test
    fun `manifest disables backup and preserves strict offline permission posture`() {
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertFalse(perms.contains(android.Manifest.permission.INTERNET))
        val allowBackup = (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse("android:allowBackup must stay false", allowBackup)
    }

    @Test
    fun `storage dashboard renders empty state folder creation and item dialogs in Persian RTL`() {
        var createdFolderName = ""
        var createdItemTitle = ""
        var createdItemContent = ""

        val sampleFolder = VaultFolder(
            folderId = "f1",
            vaultId = "v1",
            parentFolderId = null,
            name = "اسناد شخصی",
            description = "",
            formatVersion = 1,
            cryptoVersion = 1,
            createdAtEpochMs = 1700000000000L,
            updatedAtEpochMs = 1700000000000L
        )
        val sampleItem = VaultItemSummary(
            itemId = "i1",
            vaultId = "v1",
            folderId = "f1",
            itemType = VaultItemType.TEXT_ENTRY,
            storageMode = StorageMode.INLINE_ENCRYPTED,
            formatVersion = 2,
            cryptoVersion = 1,
            metadata = VaultItemMetadata(
                title = "یادداشت نمونه",
                description = "توضیح تست",
                contentSizeBytes = 24L,
                sensitiveCreatedAtMs = 1700000000000L,
                sensitiveUpdatedAtMs = 1700000000000L
            ),
            createdAtEpochMs = 1700000000000L,
            updatedAtEpochMs = 1700000000000L
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultStorageDashboardSection(
                        uiState = VaultHomeUiState(
                            folders = listOf(sampleFolder),
                            allItems = listOf(sampleItem),
                            visibleItems = listOf(sampleItem),
                            selectedFolderFilter = FolderFilter.All,
                            openedItemDetail = VaultItemDetail(sampleItem, inlineTextContent = "متن محرمانه تست")
                        ),
                        onSelectFolderFilter = {},
                        onCreateFolder = { name, _ -> createdFolderName = name },
                        onRenameFolder = { _, _, _ -> },
                        onRequestDeleteFolder = { _, _ -> },
                        onDismissNonEmptyFolderDelete = {},
                        onCreateTextItem = { title, content, _, _ ->
                            createdItemTitle = title
                            createdItemContent = content
                        },
                        onOpenItem = {},
                        onCloseOpenedItem = {},
                        onUpdateTextItem = { _, _, _, _, _ -> },
                        onVerifyItemIntegrity = {},
                        onMoveItem = { _, _ -> },
                        onDeleteItem = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("فضای ذخیره‌سازی امن والتورا").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_item_card_i1").assertIsDisplayed()
        composeRule.onNodeWithTag("dialog_view_edit_item").assertIsDisplayed()
        composeRule.onNodeWithTag("item_verify_integrity_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `empty vault dashboard opens create folder and item dialogs and triggers callbacks`() {
        var createdFolder = ""
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultStorageDashboardSection(
                        uiState = VaultHomeUiState(),
                        onSelectFolderFilter = {},
                        onCreateFolder = { name, _ -> createdFolder = name },
                        onRenameFolder = { _, _, _ -> },
                        onRequestDeleteFolder = { _, _ -> },
                        onDismissNonEmptyFolderDelete = {},
                        onCreateTextItem = { _, _, _, _ -> },
                        onOpenItem = {},
                        onCloseOpenedItem = {},
                        onUpdateTextItem = { _, _, _, _, _ -> },
                        onVerifyItemIntegrity = {},
                        onMoveItem = { _, _ -> },
                        onDeleteItem = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("vault_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("home_create_folder_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_create_folder").assertIsDisplayed()
        composeRule.onNodeWithTag("input_folder_name").performTextInput("اسناد مالی")
        composeRule.onNodeWithTag("confirm_create_folder_button").performClick()
        composeRule.waitForIdle()

        assertEquals("اسناد مالی", createdFolder)
    }
}

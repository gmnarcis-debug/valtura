package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.DispatchersProvider
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.ChunkedStreamCipher
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.VaultPanicLock
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.database.VaultDatabaseMigrations
import com.example.data.repository.VaultSecurityRepositoryImpl
import com.example.data.repository.VaultStorageRepositoryImpl
import com.example.data.storage.VaultEncryptedFileStore
import com.example.domain.model.VaultItemType
import com.example.domain.usecase.CreateVaultFolderUseCase
import com.example.domain.usecase.CreateVaultItemUseCase
import com.example.domain.usecase.DeleteVaultFolderUseCase
import com.example.domain.usecase.DeleteVaultItemUseCase
import com.example.domain.usecase.GetVaultFoldersUseCase
import com.example.domain.usecase.GetVaultItemUseCase
import com.example.domain.usecase.GetVaultItemsUseCase
import com.example.domain.usecase.MoveVaultFolderUseCase
import com.example.domain.usecase.MoveVaultItemUseCase
import com.example.domain.usecase.RenameVaultFolderUseCase
import com.example.domain.usecase.UpdateVaultItemUseCase
import com.example.domain.usecase.VerifyVaultItemIntegrityUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase03StorageRepositoryAndFolderTest {

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var db: VaultDatabase
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var panicLock: VaultPanicLock
    private lateinit var securityRepo: VaultSecurityRepositoryImpl
    private lateinit var storageRepo: VaultStorageRepositoryImpl
    private lateinit var fileStore: VaultEncryptedFileStore

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_phase3_storage_${System.nanoTime()}.db"
        openStack()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        context.deleteDatabase(dbFileName)
        File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME).deleteRecursively()
        File(context.cacheDir, VaultEncryptedFileStore.CACHE_TEMP_SUBDIR).deleteRecursively()
    }

    private fun openStack() {
        db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .addMigrations(*VaultDatabaseMigrations.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        val cryptoEngine = VaultCryptoEngine()
        val hkdf = VaultHkdf()
        val streamCipher = ChunkedStreamCipher(cryptoEngine, hkdf)
        fileStore = VaultEncryptedFileStore(context, streamCipher)
        val keyDerivation = VaultKeyDerivation()
        val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, VaultRecoveryKeyManager(hkdf))
        sessionManager = VaultSessionManager(hkdf)
        panicLock = VaultPanicLock(sessionManager)
        securityRepo = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = db.vaultConfigDao(),
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = keyManager,
            keyDerivation = keyDerivation,
            cryptoEngine = cryptoEngine,
            keystoreManager = VaultKeystoreManager(NoOpKeystoreBackend),
            sessionManager = sessionManager,
            dispatchers = testDispatchers,
            database = db
        )
        storageRepo = VaultStorageRepositoryImpl(
            database = db,
            itemDao = db.vaultItemSkeletonDao(),
            folderDao = db.vaultFolderDao(),
            fileStore = fileStore,
            cryptoEngine = cryptoEngine,
            hkdf = hkdf,
            sessionManager = sessionManager,
            dispatchers = testDispatchers
        )
    }

    private suspend fun initAndUnlock(password: String = "Phase03#Strong!Pass") {
        val res = securityRepo.initializeVault(
            masterPassword = password.toCharArray(),
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        )
        assertTrue(res is SecurityResult.Success)
    }

    @Test
    fun `all storage operations fail cleanly when vault was never unlocked or after lock`() = runTest {
        // Never initialized / never unlocked
        assertEquals(
            SecurityResult.Error(SecurityError.VaultLocked),
            storageRepo.createTextItem("عنوان", "محتوا")
        )
        assertEquals(
            SecurityResult.Error(SecurityError.VaultLocked),
            storageRepo.getItems()
        )
        assertEquals(
            SecurityResult.Error(SecurityError.VaultLocked),
            storageRepo.createFolder("پوشه")
        )
        assertEquals(
            SecurityResult.Error(SecurityError.VaultLocked),
            storageRepo.getFolders()
        )

        initAndUnlock()
        val created = (storageRepo.createTextItem("تست قفل", "داده محرمانه") as SecurityResult.Success).value
        securityRepo.lockVault()

        assertEquals(SecurityResult.Error(SecurityError.VaultLocked), storageRepo.getItems())
        assertEquals(SecurityResult.Error(SecurityError.VaultLocked), storageRepo.getItem(created.summary.itemId))
        assertEquals(SecurityResult.Error(SecurityError.VaultLocked), storageRepo.deleteItem(created.summary.itemId))
    }

    @Test
    fun `item CRUD persistence across lock and DB reopen and zero plaintext in SQLite`() = runTest {
        val pass = "Persistence!Phase3#2026"
        initAndUnlock(pass)

        val createItem = CreateVaultItemUseCase(storageRepo)
        val getItem = GetVaultItemUseCase(storageRepo)
        val getItems = GetVaultItemsUseCase(storageRepo)
        val updateItem = UpdateVaultItemUseCase(storageRepo)
        val verifyIntegrity = VerifyVaultItemIntegrityUseCase(storageRepo)
        val deleteItem = DeleteVaultItemUseCase(storageRepo)

        val secretTitle = "کدهای دسترسی بانکی محرمانه"
        val secretDesc = "توضیح سری حساب"
        val secretContent = "PIN-9944-SECRET-TOKEN"

        val created = (createItem.createText(
            title = secretTitle,
            content = secretContent,
            description = secretDesc,
            itemType = VaultItemType.SECRET
        ) as SecurityResult.Success).value
        val itemId = created.summary.itemId

        // Verify DB row leaks zero plaintext
        val rawRow = db.vaultItemSkeletonDao().getById(itemId)!!
        val metaRaw = String(rawRow.encryptedMetadataBlob, StandardCharsets.ISO_8859_1)
        val contentRaw = String(rawRow.encryptedContentBlob!!, StandardCharsets.ISO_8859_1)
        assertFalse(metaRaw.contains(secretTitle))
        assertFalse(metaRaw.contains(secretDesc))
        assertFalse(contentRaw.contains(secretContent))

        // Integrity check passes
        val report = (verifyIntegrity(itemId) as SecurityResult.Success).value
        assertTrue(report.isFullyValid)
        assertTrue(report.metadataAuthenticated)
        assertTrue(report.contentOrManifestAuthenticated)

        // Update item
        val updated = (updateItem(
            itemId = itemId,
            title = "عنوان ویرایش‌شده",
            content = "UPDATED-SECRET-CONTENT",
            description = "شرح جدید"
        ) as SecurityResult.Success).value
        assertEquals("عنوان ویرایش‌شده", updated.summary.metadata.title)
        assertEquals("UPDATED-SECRET-CONTENT", updated.inlineTextContent)

        // Lock, close DB, reopen DB, unlock, and read back (simulating full process restart)
        securityRepo.lockVault()
        db.close()
        openStack()
        val getItemAfterReopen = GetVaultItemUseCase(storageRepo)
        val getItemsAfterReopen = GetVaultItemsUseCase(storageRepo)
        val verifyAfterReopen = VerifyVaultItemIntegrityUseCase(storageRepo)
        val deleteAfterReopen = DeleteVaultItemUseCase(storageRepo)

        assertTrue(securityRepo.unlockWithPassword(pass.toCharArray()) is SecurityResult.Success)

        val listAfterReopen = (getItemsAfterReopen() as SecurityResult.Success).value
        assertEquals(1, listAfterReopen.size)
        assertEquals("عنوان ویرایش‌شده", listAfterReopen[0].metadata.title)

        val detailAfterReopen = (getItemAfterReopen(itemId) as SecurityResult.Success).value
        assertEquals("UPDATED-SECRET-CONTENT", detailAfterReopen.inlineTextContent)

        // Corrupt DB content blob -> fails safely without crash
        val rowToCorrupt = db.vaultItemSkeletonDao().getById(itemId)!!
        val badContent = rowToCorrupt.encryptedContentBlob!!.copyOf().also {
            it[it.size - 1] = (it[it.size - 1].toInt() xor 0x42).toByte()
        }
        db.vaultItemSkeletonDao().upsertItem(rowToCorrupt.copy(encryptedContentBlob = badContent))
        val corruptRead = getItemAfterReopen(itemId)
        assertTrue(corruptRead is SecurityResult.Error)
        assertFalse((verifyAfterReopen(itemId) as SecurityResult.Success).value.isFullyValid)

        // Delete item
        assertTrue(deleteAfterReopen(itemId) is SecurityResult.Success)
        assertEquals(0, (getItemsAfterReopen() as SecurityResult.Success).value.size)
    }

    @Test
    fun `folder management prevents cycles invalid parents and unintended non-empty deletion`() = runTest {
        initAndUnlock()
        val createFolder = CreateVaultFolderUseCase(storageRepo)
        val renameFolder = RenameVaultFolderUseCase(storageRepo)
        val moveFolder = MoveVaultFolderUseCase(storageRepo)
        val getFolders = GetVaultFoldersUseCase(storageRepo)
        val deleteFolder = DeleteVaultFolderUseCase(storageRepo)
        val moveItem = MoveVaultItemUseCase(storageRepo)

        // Invalid parent must fail
        assertEquals(
            SecurityResult.Error(SecurityError.FolderNotFound),
            createFolder("پوشه غیرمعتبر", parentFolderId = "non-existent-id")
        )

        val folderA = (createFolder("پوشه الف", "اسناد مهم") as SecurityResult.Success).value
        val folderB = (createFolder("پوشه ب", "زیرمجموعه", parentFolderId = folderA.folderId) as SecurityResult.Success).value
        val emptyFolder = (createFolder("پوشه خالی") as SecurityResult.Success).value

        // Raw folder DB row has zero plaintext
        val rawFolder = db.vaultFolderDao().getActiveById(folderA.folderId)!!
        val rawFolderStr = String(rawFolder.encryptedMetadataBlob, StandardCharsets.ISO_8859_1)
        assertFalse(rawFolderStr.contains("پوشه الف"))
        assertFalse(rawFolderStr.contains("اسناد مهم"))

        // Cycle prevention: A -> A and A -> B -> A must be rejected
        assertEquals(
            SecurityResult.Error(SecurityError.FolderCycleDetected),
            moveFolder(folderA.folderId, folderA.folderId)
        )
        assertEquals(
            SecurityResult.Error(SecurityError.FolderCycleDetected),
            moveFolder(folderA.folderId, folderB.folderId)
        )

        // Rename folder
        val renamedB = (renameFolder(folderB.folderId, "زیرپوشه ویرایش‌شده") as SecurityResult.Success).value
        assertEquals("زیرپوشه ویرایش‌شده", renamedB.name)

        // Create file-backed stream item inside folderB and text item in folderA
        val streamBytes = ByteArray(16 * 1024) { (it % 251).toByte() }
        val streamSummary = (storageRepo.createStreamFileItem(
            title = "فایل بزرگ رمزنگاری‌شده",
            originalFileName = "private_doc.pdf",
            mimeType = "application/pdf",
            folderId = folderB.folderId,
            itemType = VaultItemType.DOCUMENT
        ) { ByteArrayInputStream(streamBytes) } as SecurityResult.Success).value

        val textItem = (storageRepo.createTextItem(
            title = "یادداشت داخل الف",
            content = "متن آزمایشی",
            folderId = folderA.folderId
        ) as SecurityResult.Success).value

        // Move item to invalid folder must fail
        assertEquals(
            SecurityResult.Error(SecurityError.FolderNotFound),
            moveItem(textItem.summary.itemId, "missing-folder")
        )

        // Empty folder delete succeeds without confirm
        assertEquals(SecurityResult.Success(Unit), deleteFolder(emptyFolder.folderId, deleteContents = false))

        // Non-empty folderA delete WITHOUT confirm fails cleanly with FolderNotEmpty
        assertEquals(
            SecurityResult.Error(SecurityError.FolderNotEmpty),
            deleteFolder(folderA.folderId, deleteContents = false)
        )
        assertNotNull(db.vaultFolderDao().getActiveById(folderA.folderId))
        assertNotNull(db.vaultItemSkeletonDao().getById(streamSummary.itemId))

        // Check stream decryption works before confirmed recursive delete
        val decryptedOut = ByteArrayOutputStream()
        assertEquals(
            SecurityResult.Success(streamBytes.size.toLong()),
            storageRepo.decryptFileItemToStream(streamSummary.itemId, decryptedOut)
        )
        assertArrayEquals(streamBytes, decryptedOut.toByteArray())

        // Confirmed delete removes folderA, folderB, textItem, streamSummary, AND encrypted .vltr blob file!
        val blobDir = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
        val blobCountBefore = blobDir.listFiles()?.count { it.name.endsWith(".vltr") } ?: 0
        assertEquals(1, blobCountBefore)

        assertEquals(SecurityResult.Success(Unit), deleteFolder(folderA.folderId, deleteContents = true))
        assertEquals(0, (getFolders() as SecurityResult.Success).value.size)
        assertEquals(0, (storageRepo.getItems() as SecurityResult.Success).value.size)
        val blobCountAfter = blobDir.listFiles()?.count { it.name.endsWith(".vltr") } ?: 0
        assertEquals(0, blobCountAfter)
    }

    @Test
    fun `concurrent edits on the same item serialize safely without corruption`() = runTest {
        initAndUnlock()
        val created = (storageRepo.createTextItem("شروع", "متن اولیه") as SecurityResult.Success).value

        val results = (1..8).map { idx ->
            async(Dispatchers.Default) {
                storageRepo.updateTextItem(
                    itemId = created.summary.itemId,
                    title = "عنوان-$idx",
                    content = "محتوای-نسخه-$idx"
                )
            }
        }.awaitAll()

        assertTrue(results.all { it is SecurityResult.Success })

        val finalDetail = (storageRepo.getItem(created.summary.itemId) as SecurityResult.Success).value
        assertTrue(finalDetail.summary.metadata.title.startsWith("عنوان-"))
        assertTrue(finalDetail.inlineTextContent!!.startsWith("محتوای-نسخه-"))
        val integrity = (storageRepo.verifyItemIntegrity(created.summary.itemId) as SecurityResult.Success).value
        assertTrue(integrity.isFullyValid)
    }

    @Test
    fun `locking mid-operation aborts cleanly with zero partial DB rows or leftover temp files`() = runTest {
        val pass = "Cancel!Safety#Test2026"
        initAndUnlock(pass)

        val streamStarted = CompletableDeferred<Unit>()
        val releaseStream = CompletableDeferred<Unit>()

        val blockingInput = object : InputStream() {
            private var emitted = 0
            override fun read(): Int {
                if (emitted == 0) {
                    emitted++
                    streamStarted.complete(Unit)
                    while (!releaseStream.isCompleted) {
                        Thread.sleep(5)
                    }
                }
                return -1
            }
        }

        val writeJob = async(Dispatchers.IO) {
            storageRepo.createStreamFileItem(
                title = "فایل ناتمام",
                itemType = VaultItemType.GENERAL_FILE
            ) { blockingInput }
        }

        streamStarted.await()
        // Trigger PanicLock mid-stream write
        panicLock.triggerPanicLock()
        releaseStream.complete(Unit)

        val writeResult = writeJob.await()
        assertTrue(
            "Expected cancellation or locked error, got $writeResult",
            writeResult == SecurityResult.Error(SecurityError.OperationCancelled) ||
                writeResult == SecurityResult.Error(SecurityError.VaultLocked)
        )

        // Verify zero items committed & zero .tmp/.vltr blobs left behind
        val config = db.vaultConfigDao().getPrimaryConfig()!!
        assertEquals(0, db.vaultItemSkeletonDao().getAllActiveItems(config.vaultId).size)

        val blobDir = File(context.filesDir, VaultEncryptedFileStore.BLOB_DIR_NAME)
        val leftoverBlobs = blobDir.listFiles()?.filter { it.name.endsWith(".vltr") || it.name.endsWith(".tmp") }.orEmpty()
        assertEquals(0, leftoverBlobs.size)

        // Vault recovers cleanly after re-unlock
        assertTrue(securityRepo.unlockWithPassword(pass.toCharArray()) is SecurityResult.Success)
        assertTrue(storageRepo.createTextItem("پس از بازیابی", "سالم") is SecurityResult.Success)
    }

    private object NoOpKeystoreBackend : KeystoreBackend {
        override fun hasKey(alias: String) = SecurityResult.Success(false)
        override fun generateBiometricKey(alias: String) = SecurityResult.Error(SecurityError.KeystoreUnavailable)
        override fun initEncryptCipher(alias: String): SecurityResult<Cipher> =
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> =
            SecurityResult.Error(SecurityError.KeystoreUnavailable)
        override fun deleteKey(alias: String) = SecurityResult.Success(Unit)
    }
}

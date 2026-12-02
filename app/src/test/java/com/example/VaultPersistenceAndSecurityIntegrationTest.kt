package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.DispatchersProvider
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import com.example.core.keymanagement.VaultKeyDerivation
import com.example.core.keymanagement.VaultKeyManager
import com.example.core.keymanagement.VaultRecoveryKeyManager
import com.example.core.keystore.KeystoreBackend
import com.example.core.keystore.VaultKeystoreManager
import com.example.core.security.VaultSessionManager
import com.example.data.database.VaultDatabase
import com.example.data.repository.VaultSecurityRepositoryImpl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VaultPersistenceAndSecurityIntegrationTest {

    private lateinit var context: Context
    private lateinit var dbFileName: String
    private lateinit var db: VaultDatabase
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var keystoreBackend: TestKeystoreBackend
    private lateinit var repository: VaultSecurityRepositoryImpl

    private val testDispatchers = object : DispatchersProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFileName = "vaultora_test_${System.nanoTime()}.db"
        keystoreBackend = TestKeystoreBackend()
        openRepository()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        context.deleteDatabase(dbFileName)
    }

    private fun openRepository() {
        db = Room.databaseBuilder(context, VaultDatabase::class.java, dbFileName)
            .allowMainThreadQueries()
            .build()
        val cryptoEngine = VaultCryptoEngine()
        val hkdf = VaultHkdf()
        val keyDerivation = VaultKeyDerivation()
        val keyManager = VaultKeyManager(cryptoEngine, keyDerivation, VaultRecoveryKeyManager(hkdf))
        sessionManager = VaultSessionManager(hkdf)
        repository = VaultSecurityRepositoryImpl(
            appContext = context,
            configDao = db.vaultConfigDao(),
            itemSkeletonDao = db.vaultItemSkeletonDao(),
            keyManager = keyManager,
            keyDerivation = keyDerivation,
            cryptoEngine = cryptoEngine,
            keystoreManager = VaultKeystoreManager(keystoreBackend),
            sessionManager = sessionManager,
            dispatchers = testDispatchers
        )
    }

    @Test
    fun `vault data persists across database restart and password rotation`() = runTest {
        val password1 = "VaultoraPhase1Pass!".toCharArray()
        val password2 = "NewRotatedPass@2026!".toCharArray()
        val initRes = repository.initializeVault(
            masterPassword = password1,
            customArgon2Params = VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
        )
        assertTrue(initRes is SecurityResult.Success)
        val recoveryKey = (initRes as SecurityResult.Success).value

        val secretMetadata = """{"title":"سند محرمانه","folder":"شخصی"}"""
            .toByteArray(StandardCharsets.UTF_8)
        val storeRes = repository.encryptAndStoreSkeletonRecord(1, secretMetadata)
        assertTrue(storeRes is SecurityResult.Success)
        val itemId = (storeRes as SecurityResult.Success).value

        // Verify stored DB row does NOT contain plaintext
        val storedRow = db.vaultItemSkeletonDao().getById(itemId)
        assertNotNull(storedRow)
        val rawBlobStr = String(storedRow!!.encryptedMetadataBlob, StandardCharsets.ISO_8859_1)
        assertFalse(rawBlobStr.contains("سند محرمانه"))

        // Simulate app lock + process restart by locking session and closing/reopening Room DB
        repository.lockVault()
        assertFalse(sessionManager.isUnlocked())
        db.close()

        openRepository()
        val statusAfterRestart = repository.observeVaultStatus().first()
        assertTrue(statusAfterRestart.isInitialized)
        assertFalse(statusAfterRestart.isUnlocked)
        assertEquals(1, statusAfterRestart.encryptedSkeletonItemsCount)

        // Reading encrypted record while locked must fail
        assertEquals(
            SecurityResult.Error(SecurityError.VaultLocked),
            repository.readAndDecryptSkeletonRecord(itemId)
        )

        // Wrong password must fail
        assertEquals(
            SecurityResult.Error(SecurityError.InvalidPassword),
            repository.unlockWithPassword("WrongPassword123".toCharArray())
        )
        assertFalse(sessionManager.isUnlocked())

        // Correct password unlocks and decrypts record
        assertTrue(repository.unlockWithPassword(password1.copyOf()) is SecurityResult.Success)
        val decrypted = repository.readAndDecryptSkeletonRecord(itemId)
        assertTrue(decrypted is SecurityResult.Success)
        assertArrayEquals(secretMetadata, (decrypted as SecurityResult.Success).value)

        // Change master password and verify item remains decryptable after another restart
        assertTrue(
            repository.changeMasterPassword(password1.copyOf(), password2.copyOf())
                is SecurityResult.Success
        )
        repository.lockVault()
        db.close()
        openRepository()

        assertEquals(
            SecurityResult.Error(SecurityError.InvalidPassword),
            repository.unlockWithPassword(password1.copyOf())
        )
        assertTrue(repository.unlockWithPassword(password2.copyOf()) is SecurityResult.Success)
        val decryptedAfterChange = repository.readAndDecryptSkeletonRecord(itemId)
        assertTrue(decryptedAfterChange is SecurityResult.Success)
        assertArrayEquals(secretMetadata, (decryptedAfterChange as SecurityResult.Success).value)

        // Verify recovery key also unlocks after restart
        repository.lockVault()
        assertTrue(repository.unlockWithRecoveryKey(recoveryKey) is SecurityResult.Success)
        assertTrue(sessionManager.isUnlocked())
    }

    @Test
    fun `biometric keystore invalidation clears biometric bundle and preserves master password fallback`() = runTest {
        val password = "BiometricFallbackTest#1".toCharArray()
        assertTrue(
            repository.initializeVault(
                password.copyOf(),
                VaultKeyDerivation.Argon2Params.LOW_RAM_PROFILE
            ) is SecurityResult.Success
        )

        val enrollCipher = (repository.prepareBiometricEnrollmentCipher() as SecurityResult.Success).value
        assertTrue(repository.completeBiometricEnrollment(enrollCipher) is SecurityResult.Success)
        assertTrue(repository.observeVaultStatus().first().biometricEnabled)

        repository.lockVault()

        // Simulate new fingerprint added -> Keystore permanently invalidated
        keystoreBackend.simulateInvalidated = true
        val unlockPrep = repository.prepareBiometricUnlockCipher()
        assertEquals(SecurityResult.Error(SecurityError.KeystoreInvalidated), unlockPrep)

        val statusAfterInvalidation = repository.observeVaultStatus().first()
        assertFalse(statusAfterInvalidation.biometricEnabled)
        assertTrue(statusAfterInvalidation.biometricKeyInvalidated)

        // Master password path remains intact
        assertTrue(repository.unlockWithPassword(password.copyOf()) is SecurityResult.Success)
    }

    private class TestKeystoreBackend : KeystoreBackend {
        private var key: SecretKey? = null
        var simulateInvalidated = false

        override fun hasKey(alias: String): SecurityResult<Boolean> =
            SecurityResult.Success(key != null)

        override fun generateBiometricKey(alias: String): SecurityResult<Unit> {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            key = gen.generateKey()
            return SecurityResult.Success(Unit)
        }

        override fun initEncryptCipher(alias: String): SecurityResult<Cipher> {
            val k = key ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k)
            return SecurityResult.Success(cipher)
        }

        override fun initDecryptCipher(alias: String, iv: ByteArray): SecurityResult<Cipher> {
            if (simulateInvalidated) return SecurityResult.Error(SecurityError.KeystoreInvalidated)
            val k = key ?: return SecurityResult.Error(SecurityError.KeystoreNotConfigured)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            return SecurityResult.Success(cipher)
        }

        override fun deleteKey(alias: String): SecurityResult<Unit> {
            key = null
            return SecurityResult.Success(Unit)
        }
    }
}

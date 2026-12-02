package com.example.core.crypto

import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.keymanagement.VaultKeyDerivation
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class VaultCryptoAndVectorsTest {

    private val cryptoEngine = VaultCryptoEngine()
    private val hkdf = VaultHkdf()
    private val keyDerivation = VaultKeyDerivation()

    @Test
    fun `NIST SP 800-38D AES-256-GCM Test Case 13 empty plaintext vector`() {
        val key = ByteArray(32)
        val nonce = ByteArray(12)
        val expectedTag = ByteArrayUtils.fromHex("530f8afbc74536b9a963b4f1c4cb738b")

        val encResult = cryptoEngine.encryptWithNonceForTestVector(
            plaintext = ByteArray(0),
            key = key,
            nonce = nonce,
            aad = ByteArray(0)
        )
        assertTrue(encResult is SecurityResult.Success)
        val envelope = (encResult as SecurityResult.Success).value
        assertArrayEquals(expectedTag, envelope.ciphertextWithTag)

        val decResult = cryptoEngine.decrypt(envelope, key, ByteArray(0))
        assertTrue(decResult is SecurityResult.Success)
        assertEquals(0, (decResult as SecurityResult.Success).value.size)
    }

    @Test
    fun `NIST SP 800-38D AES-256-GCM Test Case 14 128-bit zero plaintext vector`() {
        val key = ByteArray(32)
        val nonce = ByteArray(12)
        val plaintext = ByteArray(16)
        val expectedCiphertext = ByteArrayUtils.fromHex("cea7403d4d606b6e074ec5d3baf39d18")
        val expectedTag = ByteArrayUtils.fromHex("d0d1c8a799996bf0265b98b5d48ab919")

        val encResult = cryptoEngine.encryptWithNonceForTestVector(
            plaintext = plaintext,
            key = key,
            nonce = nonce,
            aad = ByteArray(0)
        )
        assertTrue(encResult is SecurityResult.Success)
        val envelope = (encResult as SecurityResult.Success).value
        assertArrayEquals(expectedCiphertext + expectedTag, envelope.ciphertextWithTag)

        val decResult = cryptoEngine.decrypt(envelope, key, ByteArray(0))
        assertTrue(decResult is SecurityResult.Success)
        assertArrayEquals(plaintext, (decResult as SecurityResult.Success).value)
    }

    @Test
    fun `RFC 5869 HKDF-SHA256 Test Case 1 official vector`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArrayUtils.fromHex("000102030405060708090a0b0c")
        val info = ByteArrayUtils.fromHex("f0f1f2f3f4f5f6f7f8f9")
        val expectedOkm = ByteArrayUtils.fromHex(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"
        )

        val result = hkdf.deriveKey(ikm = ikm, salt = salt, info = info, outputLengthBytes = 42)
        assertTrue(result is SecurityResult.Success)
        assertArrayEquals(expectedOkm, (result as SecurityResult.Success).value)
    }

    @Test
    fun `RFC 9106 Section 5_3 Argon2id official test vector`() {
        val password = ByteArray(32) { 0x01 }
        val salt = ByteArray(16) { 0x02 }
        val secret = ByteArray(8) { 0x03 }
        val associatedData = ByteArray(12) { 0x04 }
        val expectedTag = ByteArrayUtils.fromHex(
            "0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"
        )

        val params = VaultKeyDerivation.Argon2Params(
            paramVersion = 1,
            memoryKiB = 32,
            iterations = 3,
            parallelism = 4,
            outputLengthBytes = 32
        )
        val result = keyDerivation.deriveRawForVectorTest(
            passwordBytes = password,
            salt = salt,
            params = params,
            secret = secret,
            associatedData = associatedData
        )
        assertTrue(result is SecurityResult.Success)
        assertArrayEquals(expectedTag, (result as SecurityResult.Success).value)
    }

    @Test
    fun `random keys and salts are distinct across generations`() {
        val k1 = ByteArrayUtils.generateRandomBytes(32)
        val k2 = ByteArrayUtils.generateRandomBytes(32)
        assertFalse(k1.contentEquals(k2))

        val s1 = keyDerivation.generateSalt()
        val s2 = keyDerivation.generateSalt()
        assertEquals(32, s1.size)
        assertFalse(s1.contentEquals(s2))
    }

    @Test
    fun `encryption generates unique 96-bit nonces and decrypts with AAD`() {
        val key = ByteArrayUtils.generateRandomBytes(32)
        val aad = "vaultora:record:123".toByteArray(StandardCharsets.UTF_8)
        val plaintext = "اطلاعات محرمانه والتورا".toByteArray(StandardCharsets.UTF_8)

        val enc1 = (cryptoEngine.encrypt(plaintext, key, aad) as SecurityResult.Success).value
        val enc2 = (cryptoEngine.encrypt(plaintext, key, aad) as SecurityResult.Success).value

        assertEquals(12, enc1.nonce.size)
        assertFalse("Each encryption must produce a fresh random nonce", enc1.nonce.contentEquals(enc2.nonce))
        assertFalse(enc1.ciphertextWithTag.contentEquals(enc2.ciphertextWithTag))

        val dec1 = cryptoEngine.decryptFromBytes(enc1.toByteArray(), key, aad)
        assertTrue(dec1 is SecurityResult.Success)
        assertArrayEquals(plaintext, (dec1 as SecurityResult.Success).value)
    }

    @Test
    fun `decryption rejects ciphertext tampering, tag tampering, nonce tampering, wrong AAD, and wrong key`() {
        val key = ByteArrayUtils.generateRandomBytes(32)
        val wrongKey = ByteArrayUtils.generateRandomBytes(32)
        val aad = "vaultora:aad:v1".toByteArray(StandardCharsets.UTF_8)
        val plaintext = "Sensitive secret payload 123456".toByteArray(StandardCharsets.UTF_8)

        val envelope = (cryptoEngine.encrypt(plaintext, key, aad) as SecurityResult.Success).value

        // 1. Wrong key
        val wrongKeyRes = cryptoEngine.decrypt(envelope, wrongKey, aad)
        assertEquals(SecurityResult.Error(SecurityError.AuthenticationFailed), wrongKeyRes)

        // 2. Wrong AAD
        val wrongAadRes = cryptoEngine.decrypt(envelope, key, "tampered".toByteArray())
        assertEquals(SecurityResult.Error(SecurityError.AuthenticationFailed), wrongAadRes)

        // 3. Ciphertext bit flip
        val tamperedCt = envelope.ciphertextWithTag.copyOf()
        tamperedCt[0] = (tamperedCt[0].toInt() xor 0x01).toByte()
        val tamperedCtRes = cryptoEngine.decrypt(
            envelope.copy(ciphertextWithTag = tamperedCt),
            key,
            aad
        )
        assertEquals(SecurityResult.Error(SecurityError.AuthenticationFailed), tamperedCtRes)

        // 4. Auth tag bit flip (last byte)
        val tamperedTag = envelope.ciphertextWithTag.copyOf()
        tamperedTag[tamperedTag.lastIndex] = (tamperedTag[tamperedTag.lastIndex].toInt() xor 0x80).toByte()
        val tamperedTagRes = cryptoEngine.decrypt(
            envelope.copy(ciphertextWithTag = tamperedTag),
            key,
            aad
        )
        assertEquals(SecurityResult.Error(SecurityError.AuthenticationFailed), tamperedTagRes)

        // 5. Nonce bit flip
        val tamperedNonce = envelope.nonce.copyOf()
        tamperedNonce[0] = (tamperedNonce[0].toInt() xor 0xFF).toByte()
        val tamperedNonceRes = cryptoEngine.decrypt(
            envelope.copy(nonce = tamperedNonce),
            key,
            aad
        )
        assertEquals(SecurityResult.Error(SecurityError.AuthenticationFailed), tamperedNonceRes)

        // 6. Invalid nonce length
        val badNonceLenRes = cryptoEngine.decrypt(
            envelope.copy(nonce = ByteArray(8)),
            key,
            aad
        )
        assertEquals(SecurityResult.Error(SecurityError.InvalidNonceLength), badNonceLenRes)
    }

    @Test
    fun `corrupted serialized envelope and unsupported version fail cleanly`() {
        val key = ByteArrayUtils.generateRandomBytes(32)
        val tooShort = ByteArray(10)
        assertEquals(
            SecurityResult.Error(SecurityError.CorruptedPayload),
            cryptoEngine.decryptFromBytes(tooShort, key)
        )

        val valid = (cryptoEngine.encryptToBytes("hello".toByteArray(), key) as SecurityResult.Success).value
        valid[0] = 0x7F // invalid version
        assertEquals(
            SecurityResult.Error(SecurityError.UnsupportedFormatVersion),
            cryptoEngine.decryptFromBytes(valid, key)
        )
    }

    @Test
    fun `HKDF domain separation produces distinct subkeys for different domains and contexts`() {
        val masterKey = ByteArrayUtils.generateRandomBytes(32)
        val metaKey1 = (hkdf.deriveDomainKey(masterKey, VaultHkdf.KeyDomain.ITEM_METADATA, "id-1") as SecurityResult.Success).value
        val metaKey2 = (hkdf.deriveDomainKey(masterKey, VaultHkdf.KeyDomain.ITEM_METADATA, "id-2") as SecurityResult.Success).value
        val contentKey1 = (hkdf.deriveDomainKey(masterKey, VaultHkdf.KeyDomain.ITEM_CONTENT, "id-1") as SecurityResult.Success).value

        assertEquals(32, metaKey1.size)
        assertFalse(metaKey1.contentEquals(metaKey2))
        assertFalse(metaKey1.contentEquals(contentKey1))
    }
}

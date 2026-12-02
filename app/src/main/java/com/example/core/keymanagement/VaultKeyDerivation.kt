package com.example.core.keymanagement

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.VisibleForTesting
import com.example.core.common.ByteArrayUtils
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/**
 * Argon2id key derivation module powered by Bouncy Castle (RFC 9106 v1.3).
 *
 * Baseline profile: 64 MiB (65,536 KiB), 3 iterations, 1 lane, 32-byte (256-bit) output.
 * Supports hardware-calibrated profiles for lower-RAM Android devices while preserving
 * stored parameters alongside salt for deterministic re-derivation.
 */
class VaultKeyDerivation {

    data class Argon2Params(
        val paramVersion: Int = CURRENT_PARAM_VERSION,
        val memoryKiB: Int = DEFAULT_MEMORY_KIB,
        val iterations: Int = DEFAULT_ITERATIONS,
        val parallelism: Int = DEFAULT_PARALLELISM,
        val outputLengthBytes: Int = DEFAULT_OUTPUT_BYTES
    ) {
        companion object {
            const val CURRENT_PARAM_VERSION = 1
            const val DEFAULT_MEMORY_KIB = 65_536 // 64 MiB
            const val DEFAULT_ITERATIONS = 3
            const val DEFAULT_PARALLELISM = 1
            const val DEFAULT_OUTPUT_BYTES = 32 // 256 bits
            const val SALT_SIZE_BYTES = 32 // 256 bits

            val STANDARD_PROFILE = Argon2Params(
                paramVersion = CURRENT_PARAM_VERSION,
                memoryKiB = 65_536,
                iterations = 3,
                parallelism = 1,
                outputLengthBytes = 32
            )

            val MEDIUM_RAM_PROFILE = Argon2Params(
                paramVersion = CURRENT_PARAM_VERSION,
                memoryKiB = 32_768, // 32 MiB
                iterations = 4,
                parallelism = 1,
                outputLengthBytes = 32
            )

            val LOW_RAM_PROFILE = Argon2Params(
                paramVersion = CURRENT_PARAM_VERSION,
                memoryKiB = 16_384, // 16 MiB
                iterations = 5,
                parallelism = 1,
                outputLengthBytes = 32
            )
        }
    }

    fun generateSalt(lengthBytes: Int = Argon2Params.SALT_SIZE_BYTES): ByteArray {
        require(lengthBytes >= 16) { "Argon2id salt must be at least 128 bits (16 bytes)" }
        return ByteArrayUtils.generateRandomBytes(lengthBytes)
    }

    /**
     * Selects safe Argon2id parameters based on actual device RAM capacity.
     * Ensures weaker devices do not suffer OOM while keeping strong memory-hardness.
     */
    fun recommendParams(context: Context): Argon2Params {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return Argon2Params.STANDARD_PROFILE
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val totalMemBytes = memoryInfo.totalMem
        val threeGiB = 3L * 1024L * 1024L * 1024L
        val twoGiB = 2L * 1024L * 1024L * 1024L

        return when {
            activityManager.isLowRamDevice || totalMemBytes < twoGiB -> Argon2Params.LOW_RAM_PROFILE
            totalMemBytes < threeGiB -> Argon2Params.MEDIUM_RAM_PROFILE
            else -> Argon2Params.STANDARD_PROFILE
        }
    }

    /**
     * Derives a 256-bit KEK from the user's master password and independent salt.
     * Note: Caller remains responsible for wiping [password] CharArray when done.
     */
    fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        params: Argon2Params = Argon2Params.STANDARD_PROFILE
    ): SecurityResult<ByteArray> {
        if (password.isEmpty()) {
            return SecurityResult.Error(SecurityError.ValidationFailed("EMPTY_PASSWORD"))
        }
        if (salt.size < 16) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INVALID_SALT_LENGTH"))
        }
        if (params.memoryKiB < MIN_PRODUCTION_MEMORY_KIB ||
            params.iterations < MIN_PRODUCTION_ITERATIONS ||
            params.parallelism < 1 ||
            params.outputLengthBytes != Argon2Params.DEFAULT_OUTPUT_BYTES
        ) {
            return SecurityResult.Error(SecurityError.ValidationFailed("UNSAFE_ARGON2_PARAMS"))
        }

        val passwordBytes = ByteArrayUtils.charsToUtf8Bytes(password)
        return try {
            deriveWithBytePassword(
                passwordBytes = passwordBytes,
                salt = salt,
                params = params
            )
        } finally {
            ByteArrayUtils.wipe(passwordBytes)
        }
    }

    @VisibleForTesting
    internal fun deriveRawForVectorTest(
        passwordBytes: ByteArray,
        salt: ByteArray,
        params: Argon2Params,
        secret: ByteArray? = null,
        associatedData: ByteArray? = null
    ): SecurityResult<ByteArray> {
        if (params.memoryKiB < 8 || params.iterations < 1 || params.parallelism < 1 || params.outputLengthBytes < 4) {
            return SecurityResult.Error(SecurityError.ValidationFailed("INVALID_ARGON2_VECTOR_PARAMS"))
        }
        return deriveWithBytePassword(passwordBytes, salt, params, secret, associatedData)
    }

    private fun deriveWithBytePassword(
        passwordBytes: ByteArray,
        salt: ByteArray,
        params: Argon2Params,
        secret: ByteArray? = null,
        associatedData: ByteArray? = null
    ): SecurityResult<ByteArray> {
        return try {
            val builder = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)

            if (secret != null && secret.isNotEmpty()) {
                builder.withSecret(secret)
            }
            if (associatedData != null && associatedData.isNotEmpty()) {
                builder.withAdditional(associatedData)
            }

            val generator = Argon2BytesGenerator()
            generator.init(builder.build())
            val output = ByteArray(params.outputLengthBytes)
            generator.generateBytes(passwordBytes, output)
            SecurityResult.Success(output)
        } catch (e: OutOfMemoryError) {
            SecurityResult.Error(SecurityError.InternalCryptoError("ARGON2_OOM"))
        } catch (e: Exception) {
            SecurityResult.Error(SecurityError.InternalCryptoError(e::class.java.simpleName))
        }
    }

    companion object {
        const val MIN_PRODUCTION_MEMORY_KIB = 8_192 // 8 MiB minimum floor
        const val MIN_PRODUCTION_ITERATIONS = 2
    }
}

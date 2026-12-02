package com.example.core.keymanagement

import com.example.core.common.ByteArrayUtils
import java.nio.CharBuffer
import java.text.Normalizer

/**
 * Deterministic, versioned Unicode normalization for Master Passwords.
 *
 * Policy v1:
 * - Applies Unicode NFC (Canonical Decomposition followed by Canonical Composition).
 * - Preserves Persian, Arabic, Latin, symbols, and spaces without lossy character mapping
 *   so users' exact characters are respected while combining sequences remain consistent
 *   across keyboards and Android versions.
 * - Version 0 represents raw unnormalized CharArray (for backward compatibility if needed).
 */
object PasswordNormalizer {

    const val VERSION_RAW = 0
    const val VERSION_NFC_V1 = 1
    const val CURRENT_VERSION = VERSION_NFC_V1

    fun normalize(input: CharArray, version: Int = CURRENT_VERSION): CharArray {
        if (input.isEmpty()) return CharArray(0)
        return when (version) {
            VERSION_RAW -> input.copyOf()
            VERSION_NFC_V1 -> {
                val buffer = CharBuffer.wrap(input)
                val normalized = Normalizer.normalize(buffer, Normalizer.Form.NFC)
                val out = CharArray(normalized.length)
                for (i in out.indices) {
                    out[i] = normalized[i]
                }
                out
            }
            else -> throw IllegalArgumentException("Unsupported password normalization version: $version")
        }
    }
}

object PasswordStrengthEvaluator {

    enum class StrengthLevel(val labelFa: String, val scoreOutOf4: Int) {
        TOO_SHORT("بسیار کوتاه", 0),
        VERY_WEAK("بسیار ضعیف", 1),
        FAIR("متوسط", 2),
        STRONG("قوی", 3),
        VERY_STRONG("بسیار قوی", 4)
    }

    data class EvaluationResult(
        val level: StrengthLevel,
        val isAcceptable: Boolean,
        val feedbackFa: String
    )

    private val commonWeakTokens = setOf(
        "password", "12345678", "123456789", "1234567890",
        "qwertyui", "abcdefgh", "00000000", "11111111", "admin123"
    )

    fun evaluate(password: CharArray): EvaluationResult {
        val normalized = PasswordNormalizer.normalize(password)
        return try {
            if (normalized.size < VaultKeyManager.MIN_PASSWORD_LENGTH) {
                return EvaluationResult(
                    level = StrengthLevel.TOO_SHORT,
                    isAcceptable = false,
                    feedbackFa = "رمز اصلی باید حداقل ۸ کاراکتر باشد."
                )
            }

            val lowerCheck = String(normalized).lowercase()
            if (lowerCheck in commonWeakTokens || hasAllIdenticalChars(normalized) || isSimpleSequence(normalized)) {
                return EvaluationResult(
                    level = StrengthLevel.VERY_WEAK,
                    isAcceptable = false,
                    feedbackFa = "این رمز بسیار ساده یا قابل حدس است. از ترکیب متنوع‌تری استفاده کنید."
                )
            }

            var hasLower = false
            var hasUpper = false
            var hasDigit = false
            var hasSymbol = false
            var hasNonAsciiLetter = false
            val uniqueChars = HashSet<Char>(normalized.size)

            for (ch in normalized) {
                uniqueChars.add(ch)
                when {
                    ch in 'a'..'z' -> hasLower = true
                    ch in 'A'..'Z' -> hasUpper = true
                    ch in '0'..'9' || ch in '۰'..'۹' -> hasDigit = true
                    Character.isLetter(ch) -> hasNonAsciiLetter = true
                    else -> hasSymbol = true
                }
            }

            if (uniqueChars.size < 4) {
                return EvaluationResult(
                    level = StrengthLevel.VERY_WEAK,
                    isAcceptable = false,
                    feedbackFa = "تنوع کاراکترهای رمز بسیار کم است."
                )
            }

            var points = 0
            if (normalized.size >= 10) points++
            if (normalized.size >= 14) points++
            val varietyCount = listOf(
                hasLower || hasNonAsciiLetter,
                hasUpper,
                hasDigit,
                hasSymbol
            ).count { it }
            if (varietyCount >= 2) points++
            if (varietyCount >= 3) points++

            val level = when {
                points <= 1 -> StrengthLevel.FAIR
                points == 2 -> StrengthLevel.STRONG
                else -> StrengthLevel.VERY_STRONG
            }

            val feedback = when (level) {
                StrengthLevel.FAIR -> "رمز قابل قبول است، اما افزودن اعداد یا نشانه‌ها امنیت آن را افزایش می‌دهد."
                StrengthLevel.STRONG -> "رمز قوی و مناسب برای محافظت از کلید مادر است."
                StrengthLevel.VERY_STRONG -> "رمز بسیار قوی با آنتروپی بالا."
                else -> ""
            }

            EvaluationResult(
                level = level,
                isAcceptable = true,
                feedbackFa = feedback
            )
        } finally {
            ByteArrayUtils.wipe(normalized)
        }
    }

    private fun hasAllIdenticalChars(chars: CharArray): Boolean {
        if (chars.isEmpty()) return true
        val first = chars[0]
        return chars.all { it == first }
    }

    private fun isSimpleSequence(chars: CharArray): Boolean {
        if (chars.size < 4) return false
        var ascending = true
        var descending = true
        for (i in 1 until chars.size) {
            val diff = chars[i].code - chars[i - 1].code
            if (diff != 1) ascending = false
            if (diff != -1) descending = false
        }
        return ascending || descending
    }
}

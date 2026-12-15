package com.example.core.crypto

import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

enum class PasswordStrength {
    WEAK,
    FAIR,
    STRONG,
}

/**
 * Generates strong random passwords using [SecureRandom] and evaluates password strength.
 *
 * Confirmed Phase 1 character set:
 * Uppercase letters, lowercase letters, digits, and safe symbols — deliberately excluding
 * visually ambiguous characters (0, O, o, 1, l, I) and awkward quotes/backslashes.
 */
@Singleton
class PasswordSecurityHelper @Inject constructor() {

    private val secureRandom = SecureRandom()

    fun generatePassword(length: Int = DEFAULT_GENERATED_LENGTH): String {
        require(length >= 8) { "Generated password length must be at least 8" }
        val chars = CharArray(length)
        // Guarantee at least one character from each safe character class.
        chars[0] = UPPERCASE[secureRandom.nextInt(UPPERCASE.length)]
        chars[1] = LOWERCASE[secureRandom.nextInt(LOWERCASE.length)]
        chars[2] = DIGITS[secureRandom.nextInt(DIGITS.length)]
        chars[3] = SAFE_SYMBOLS[secureRandom.nextInt(SAFE_SYMBOLS.length)]

        for (i in 4 until length) {
            chars[i] = ALL_SAFE_CHARS[secureRandom.nextInt(ALL_SAFE_CHARS.length)]
        }

        // Cryptographic Fisher-Yates shuffle so guaranteed positions are unbiased.
        for (i in length - 1 downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }

        val generated = String(chars)
        chars.zeroize()
        return generated
    }

    fun evaluateStrength(password: String): PasswordStrength {
        if (password.length < 10) return PasswordStrength.WEAK

        var classes = 0
        if (password.any { it.isLowerCase() }) classes++
        if (password.any { it.isUpperCase() }) classes++
        if (password.any { it.isDigit() }) classes++
        if (password.any { !it.isLetterOrDigit() }) classes++

        val uniqueChars = password.toSet().size
        return when {
            password.length >= 14 && classes >= 3 && uniqueChars >= 9 -> PasswordStrength.STRONG
            password.length >= 12 && classes >= 4 && uniqueChars >= 8 -> PasswordStrength.STRONG
            password.length >= 12 && classes >= 2 && uniqueChars >= 6 -> PasswordStrength.FAIR
            password.length >= 10 && classes >= 3 && uniqueChars >= 6 -> PasswordStrength.FAIR
            else -> PasswordStrength.WEAK
        }
    }

    fun isWeakEntryPassword(password: String): Boolean {
        return evaluateStrength(password) == PasswordStrength.WEAK
    }

    companion object {
        const val MIN_MASTER_PASSWORD_LENGTH = 12
        const val RECOVERY_PIN_LENGTH = 6
        const val DEFAULT_GENERATED_LENGTH = 20

        // Unambiguous character classes (excludes 0, O, o, 1, l, I and quotes/backslashes).
        private const val UPPERCASE = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        private const val LOWERCASE = "abcdefghijkmnpqrstuvwxyz"
        private const val DIGITS = "23456789"
        private const val SAFE_SYMBOLS = "!@#\$%^&*-_=+?"
        private const val ALL_SAFE_CHARS = UPPERCASE + LOWERCASE + DIGITS + SAFE_SYMBOLS
    }
}

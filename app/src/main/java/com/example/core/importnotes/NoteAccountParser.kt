package com.example.core.importnotes

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure in-memory parsed account candidate extracted from a free-form note (e.g. Google Keep).
 */
data class ParsedNoteAccount(
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val secondaryEmail: String = "",
)

/**
 * Lenient, pure-Kotlin parser for human-written password notes.
 *
 * Rules:
 * - Note title: [subject] (e.g. Intent.EXTRA_SUBJECT) if non-blank, otherwise the first non-empty
 *   non-credential line of the note.
 * - Combined email + username: an email line and a `Username:` / `User:` / `ID:` line appearing
 *   before the same password (in either order) belong to ONE account. When both exist, the username
 *   goes into `username`, `"Email: <email>"` is added to `notes`, and `secondaryEmail` is exposed
 *   for swapping in the preview card.
 * - New account boundary: a new account starts only when an email or `Username:`/`User:`/`ID:`
 *   appears when no account exists yet OR AFTER a password has already been found for the current
 *   account.
 * - Password: value after `Password:` / `Pass:` / `Pwd:` / `pw:` (case-insensitive, any spacing),
 *   or otherwise the next non-empty line after the username/email. If an explicit password label
 *   appears later for the same account, any previously guessed implicit line moves into Notes.
 * - URLs: lines starting with `http(s)://`, `www.`, or `URL:`/`Website:`/`Link:` populate `url`.
 * - Unrecognised lines go into that entry's `notes`.
 * - Multiple accounts in a single note are supported.
 *
 * Never logs or persists input text.
 */
@Singleton
class NoteAccountParser @Inject constructor() {

    fun parse(rawText: String, subject: String? = null): List<ParsedNoteAccount> {
        val rawLines = rawText.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val trimmedSubject = subject?.trim()?.takeIf { it.isNotEmpty() }

        if (trimmedSubject == null && rawLines.all { it.isBlank() }) {
            return emptyList()
        }

        var defaultTitle = trimmedSubject ?: ""
        var startIndex = 0

        // Skip leading blank lines
        while (startIndex < rawLines.size && rawLines[startIndex].isBlank()) {
            startIndex++
        }

        if (startIndex < rawLines.size) {
            val firstLine = rawLines[startIndex].trim()
            val cleanedFirst = stripLeadingBullet(firstLine)
            if (defaultTitle.isNotEmpty()) {
                // Google Keep sometimes duplicates EXTRA_SUBJECT as line 1 of EXTRA_TEXT.
                if (cleanedFirst.equals(defaultTitle, ignoreCase = true)) {
                    startIndex++
                }
            } else {
                val explicitTitle = extractTitleLabel(cleanedFirst)
                when {
                    explicitTitle != null -> {
                        defaultTitle = explicitTitle
                        startIndex++
                    }
                    !isCredentialOrUrlLine(cleanedFirst) -> {
                        defaultTitle = cleanedFirst
                        startIndex++
                    }
                }
            }
        }

        val builders = mutableListOf<AccountBuilder>()
        var current: AccountBuilder? = null
        var activeSectionTitle = defaultTitle
        var preambleUrl = ""
        val preambleNotes = mutableListOf<String>()
        var preamblePassword = ""

        var awaitingLabelledUsername = false
        var awaitingLabelledPassword = false

        for (index in startIndex until rawLines.size) {
            val rawLine = rawLines[index]
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val cleaned = stripLeadingBullet(trimmed)

            // 1. Continuation of a standalone "Username:" / "User:" / "ID:" label on previous line
            if (awaitingLabelledUsername) {
                awaitingLabelledUsername = false
                current = applyExplicitUsername(
                    current = current,
                    builders = builders,
                    title = activeSectionTitle.ifBlank { defaultTitle },
                    username = cleaned,
                    rawLine = trimmed,
                    inlinePassword = null,
                    trailingNote = null,
                    preambleUrl = preambleUrl,
                    preambleNotes = preambleNotes,
                )
                continue
            }

            // 2. Continuation of a standalone "Password:" / "Pass:" / "Pwd:" / "pw:" label on previous line
            if (awaitingLabelledPassword) {
                awaitingLabelledPassword = false
                if (current != null) {
                    current.applyExplicitPassword(cleaned)
                } else {
                    preamblePassword = cleaned
                }
                continue
            }

            // 3. Explicit section title label (Title: / Site: / Service: / App:)
            val sectionTitle = extractTitleLabel(cleaned)
            if (sectionTitle != null) {
                activeSectionTitle = sectionTitle
                if (defaultTitle.isBlank()) defaultTitle = sectionTitle
                if (current != null && current.title.isBlank()) {
                    current.title = sectionTitle
                }
                continue
            }

            // 4. Explicit username label (Username: / User: / ID:)
            val usernameMatch = extractUsernameLabel(cleaned)
            if (usernameMatch != null) {
                if (usernameMatch.username.isEmpty()) {
                    awaitingLabelledUsername = true
                } else {
                    current = applyExplicitUsername(
                        current = current,
                        builders = builders,
                        title = activeSectionTitle.ifBlank { defaultTitle },
                        username = usernameMatch.username,
                        rawLine = trimmed,
                        inlinePassword = usernameMatch.inlinePassword,
                        trailingNote = usernameMatch.trailingNote,
                        preambleUrl = preambleUrl,
                        preambleNotes = preambleNotes,
                    )
                }
                continue
            }

            // 5. Explicit password label (Password: / Pass: / Pwd: / pw:)
            val passwordMatch = extractPasswordLabel(cleaned)
            if (passwordMatch != null) {
                if (passwordMatch.isEmpty()) {
                    awaitingLabelledPassword = true
                } else if (current != null) {
                    current.applyExplicitPassword(passwordMatch)
                } else {
                    preamblePassword = passwordMatch
                }
                continue
            }

            // 6. URL line (URL:/Website:/Link: or bare http(s):// / www.)
            val urlMatch = extractUrl(cleaned)
            if (urlMatch != null) {
                if (current != null) {
                    if (current.url.isBlank()) {
                        current.url = urlMatch
                    } else {
                        current.notes.add(trimmed)
                    }
                } else if (preambleUrl.isBlank()) {
                    preambleUrl = urlMatch
                } else {
                    preambleNotes.add(trimmed)
                }
                continue
            }

            // 7. Email address anywhere on the line
            val emailMatch = extractEmailAccount(cleaned)
            if (emailMatch != null) {
                current = applyEmail(
                    current = current,
                    builders = builders,
                    title = activeSectionTitle.ifBlank { defaultTitle },
                    email = emailMatch.username,
                    rawLine = trimmed,
                    inlinePassword = emailMatch.inlinePassword,
                    trailingNote = emailMatch.trailingNote,
                    preambleUrl = preambleUrl,
                    preambleNotes = preambleNotes,
                )
                continue
            }

            // 8. Implicit password: first non-empty unrecognised line after username/email
            if (current != null && !current.hasPassword) {
                current.applyImplicitPassword(trimmed)
                continue
            }

            // 9. Any other unrecognised line goes into Notes
            if (current != null) {
                current.notes.add(trimmed)
            } else {
                preambleNotes.add(trimmed)
            }
        }

        // If an explicit password appeared before the first username/email, attach to first account if needed
        if (preamblePassword.isNotEmpty() && builders.isNotEmpty() && !builders.first().hasPassword) {
            builders.first().applyExplicitPassword(preamblePassword)
            preamblePassword = ""
        }

        // Fallback: no email or Username/User/ID found, but there is meaningful content
        if (builders.isEmpty()) {
            val fallbackTitle = defaultTitle.ifBlank { deriveTitleFromUrl(preambleUrl) }
            if (fallbackTitle.isBlank() && preamblePassword.isBlank() && preambleUrl.isBlank() && preambleNotes.isEmpty()) {
                return emptyList()
            }
            return listOf(
                ParsedNoteAccount(
                    title = fallbackTitle,
                    username = "",
                    password = preamblePassword,
                    url = preambleUrl,
                    notes = preambleNotes.joinToString("\n"),
                ),
            )
        }

        return builders.map { builder ->
            val resolvedTitle = builder.title.ifBlank {
                deriveTitleFromUrl(builder.url).ifBlank { defaultTitle }
            }
            val hasExplicitUsername = builder.explicitUsername.isNotBlank()
            val hasDistinctEmail = builder.email.isNotBlank() &&
                (!hasExplicitUsername || !builder.email.equals(builder.explicitUsername, ignoreCase = true))

            val primaryUsername: String
            val secondaryEmail: String
            val resolvedNotes = mutableListOf<String>()

            if (hasExplicitUsername && hasDistinctEmail) {
                primaryUsername = builder.explicitUsername
                secondaryEmail = builder.email
                resolvedNotes.add("Email: ${builder.email}")
            } else if (hasExplicitUsername) {
                primaryUsername = builder.explicitUsername
                secondaryEmail = ""
            } else {
                primaryUsername = builder.email
                secondaryEmail = ""
            }
            resolvedNotes.addAll(builder.notes)

            ParsedNoteAccount(
                title = resolvedTitle,
                username = primaryUsername,
                password = builder.password,
                url = builder.url,
                notes = resolvedNotes.joinToString("\n"),
                secondaryEmail = secondaryEmail,
            )
        }
    }

    private fun applyExplicitUsername(
        current: AccountBuilder?,
        builders: MutableList<AccountBuilder>,
        title: String,
        username: String,
        rawLine: String,
        inlinePassword: String?,
        trailingNote: String?,
        preambleUrl: String,
        preambleNotes: MutableList<String>,
    ): AccountBuilder {
        val target = if (current == null || current.hasPassword) {
            startAccount(
                builders = builders,
                title = title,
                explicitUsername = username,
                email = "",
                preambleUrl = preambleUrl,
                preambleNotes = preambleNotes,
            )
        } else {
            // Current account has no password yet: combine with existing email into ONE account.
            if (current.explicitUsername.isBlank()) {
                current.explicitUsername = username
            } else if (!current.explicitUsername.equals(username, ignoreCase = true)) {
                current.notes.add(rawLine)
            }
            current
        }

        if (inlinePassword != null) {
            target.applyExplicitPassword(inlinePassword)
        }
        if (trailingNote != null) {
            target.notes.add(trailingNote)
        }
        return target
    }

    private fun applyEmail(
        current: AccountBuilder?,
        builders: MutableList<AccountBuilder>,
        title: String,
        email: String,
        rawLine: String,
        inlinePassword: String?,
        trailingNote: String?,
        preambleUrl: String,
        preambleNotes: MutableList<String>,
    ): AccountBuilder {
        val target = if (current == null || current.hasPassword) {
            startAccount(
                builders = builders,
                title = title,
                explicitUsername = "",
                email = email,
                preambleUrl = preambleUrl,
                preambleNotes = preambleNotes,
            )
        } else {
            // Current account has no password yet: combine with existing username into ONE account.
            if (current.email.isBlank()) {
                current.email = email
            } else if (!current.email.equals(email, ignoreCase = true)) {
                current.notes.add(rawLine)
            }
            current
        }

        if (inlinePassword != null) {
            target.applyExplicitPassword(inlinePassword)
        }
        if (trailingNote != null) {
            target.notes.add(trailingNote)
        }
        return target
    }

    private fun startAccount(
        builders: MutableList<AccountBuilder>,
        title: String,
        explicitUsername: String,
        email: String,
        preambleUrl: String,
        preambleNotes: MutableList<String>,
    ): AccountBuilder {
        val builder = AccountBuilder(
            title = title,
            explicitUsername = explicitUsername,
            email = email,
            url = if (builders.isEmpty()) preambleUrl else "",
        )
        if (builders.isEmpty() && preambleNotes.isNotEmpty()) {
            builder.notes.addAll(preambleNotes)
            preambleNotes.clear()
        }
        builders.add(builder)
        return builder
    }

    private fun isCredentialOrUrlLine(cleaned: String): Boolean {
        return extractUsernameLabel(cleaned) != null ||
            extractPasswordLabel(cleaned) != null ||
            extractUrl(cleaned) != null ||
            extractEmailAccount(cleaned) != null
    }

    private fun extractTitleLabel(cleaned: String): String? {
        val match = TITLE_LABEL_REGEX.matchEntire(cleaned) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() }
    }

    private fun extractUsernameLabel(cleaned: String): UsernameExtraction? {
        val match = USERNAME_LABEL_REGEX.matchEntire(cleaned) ?: return null
        val value = match.groupValues[1].trim()
        if (value.isEmpty()) {
            return UsernameExtraction(username = "", inlinePassword = null, trailingNote = null)
        }
        return splitInlinePassword(value)
    }

    private fun extractPasswordLabel(cleaned: String): String? {
        val match = PASSWORD_LABEL_REGEX.matchEntire(cleaned) ?: return null
        return match.groupValues[1].trim()
    }

    private fun extractUrl(cleaned: String): String? {
        val labelled = URL_LABEL_REGEX.matchEntire(cleaned)
        if (labelled != null) {
            return labelled.groupValues[1].trim().takeIf { it.isNotEmpty() }
        }
        if (BARE_URL_REGEX.matches(cleaned)) {
            return cleaned
        }
        return null
    }

    private fun extractEmailAccount(cleaned: String): UsernameExtraction? {
        val withoutEmailLabel = EMAIL_PREFIX_REGEX.replaceFirst(cleaned, "").trim()
        val emailMatch = EMAIL_REGEX.find(withoutEmailLabel) ?: return null
        val email = emailMatch.value

        val before = withoutEmailLabel.substring(0, emailMatch.range.first).trim()
        val after = withoutEmailLabel.substring(emailMatch.range.last + 1).trim()

        // Check if an explicit inline password label follows the email on the same line
        val inlinePasswordMatch = INLINE_PASSWORD_REGEX.find(after)
        if (inlinePasswordMatch != null) {
            val inlinePass = inlinePasswordMatch.groupValues[1].trim()
            val extraBeforePass = after.substring(0, inlinePasswordMatch.range.first)
                .trim(' ', ',', ';', '|', '-', '/')
            val noteParts = listOf(before, extraBeforePass).filter { it.isNotBlank() }
            return UsernameExtraction(
                username = email,
                inlinePassword = inlinePass.takeIf { it.isNotEmpty() },
                trailingNote = noteParts.joinToString(" ").takeIf { it.isNotEmpty() },
            )
        }

        val cleanedAfter = after.trim(' ', ',', ';', '|', '-')
        val noteParts = listOf(before, cleanedAfter).filter { it.isNotBlank() }
        return UsernameExtraction(
            username = email,
            inlinePassword = null,
            trailingNote = noteParts.joinToString(" ").takeIf { it.isNotEmpty() },
        )
    }

    private fun splitInlinePassword(rawValue: String): UsernameExtraction {
        val inlinePassMatch = INLINE_PASSWORD_REGEX.find(rawValue)
        if (inlinePassMatch != null) {
            val usernamePart = rawValue.substring(0, inlinePassMatch.range.first)
                .trim(' ', ',', ';', '|', '-', '/')
            val passPart = inlinePassMatch.groupValues[1].trim()
            return UsernameExtraction(
                username = usernamePart,
                inlinePassword = passPart.takeIf { it.isNotEmpty() },
                trailingNote = null,
            )
        }
        return UsernameExtraction(
            username = rawValue,
            inlinePassword = null,
            trailingNote = null,
        )
    }

    private fun stripLeadingBullet(line: String): String {
        return LEADING_BULLET_REGEX.replaceFirst(line, "").trim()
    }

    private fun deriveTitleFromUrl(url: String): String {
        if (url.isBlank()) return ""
        val withoutScheme = url
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
        return withoutScheme.substringBefore('/').substringBefore('?').trim()
    }

    private class AccountBuilder(
        var title: String,
        var explicitUsername: String,
        var email: String,
        var url: String = "",
    ) {
        var password: String = ""
            private set
        var hasPassword: Boolean = false
            private set
        private var passwordWasExplicit: Boolean = false
        val notes: MutableList<String> = mutableListOf()

        fun applyImplicitPassword(value: String) {
            password = value
            hasPassword = true
            passwordWasExplicit = false
        }

        fun applyExplicitPassword(value: String) {
            if (hasPassword && !passwordWasExplicit && password.isNotBlank()) {
                // Previous unlabelled line turned out to be a note rather than the password.
                notes.add(0, password)
            }
            password = value
            hasPassword = true
            passwordWasExplicit = true
        }
    }

    private data class UsernameExtraction(
        val username: String,
        val inlinePassword: String?,
        val trailingNote: String?,
    )

    companion object {
        private val LEADING_BULLET_REGEX = Regex("""^(?:[•*\-–—]\s+|\d+[.)]\s+)""")
        private val TITLE_LABEL_REGEX = Regex(
            """^(?:title|site|service|app)\s*[:=]\s*(.+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val USERNAME_LABEL_REGEX = Regex(
            """^(?:username|user\s*name|user\s*id|user|id|login|account)\s*[:=]\s*(.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val PASSWORD_LABEL_REGEX = Regex(
            """^(?:password|pass\s*word|pass|pwd|pw)\s*[:=]\s*(.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val INLINE_PASSWORD_REGEX = Regex(
            """(?:^|[\s,;|/]+)(?:password|pass\s*word|pass|pwd|pw)\s*[:=]\s*(.+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val URL_LABEL_REGEX = Regex(
            """^(?:url|website|web|link)\s*[:=]\s*(.+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val BARE_URL_REGEX = Regex(
            """^(?:https?://\S+|www\.\S+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val EMAIL_PREFIX_REGEX = Regex(
            """^(?:e-?mail|mail)\s*[:=]\s*""",
            RegexOption.IGNORE_CASE,
        )
        private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

        /**
         * Normalized duplicate-matching key using Title + Username (case-insensitive, trimmed).
         */
        fun duplicateKey(title: String, username: String): Pair<String, String> =
            title.trim().lowercase() to username.trim().lowercase()
    }
}

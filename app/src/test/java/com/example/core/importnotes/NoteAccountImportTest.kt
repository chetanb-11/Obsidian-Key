package com.example.core.importnotes

import com.example.core.crypto.AesGcmCipher
import com.example.core.crypto.Argon2Kdf
import com.example.core.crypto.EncryptedBlob
import com.example.core.crypto.KdfParams
import com.example.core.crypto.KeystoreKeyProvider
import com.example.core.crypto.LockoutPolicyEngine
import com.example.core.crypto.VaultCryptoException
import com.example.core.crypto.VaultKeyManager
import com.example.core.crypto.VaultSessionManager
import com.example.data.local.VaultEntryDao
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VaultMetaDao
import com.example.data.local.VaultMetaEntity
import com.example.data.preferences.SecurityPreferences
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.VaultRepository
import com.example.ui.importnotes.ImportNotesViewModel
import com.example.ui.importnotes.ImportStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher

@OptIn(ExperimentalCoroutinesApi::class)
class NoteAccountImportTest {

    private val parser = NoteAccountParser()

    private val fastKdf = KdfParams(
        memoryKb = 1024,
        iterations = 1,
        parallelism = 1,
    )

    @Test
    fun parser_usesSubjectOverFirstLine_andSkipsDuplicateTitleLine() {
        val text = """
            GitHub
            alice@example.com
            Pwd :   MySecret#99
            https://github.com
            2FA recovery in safe
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = "GitHub")
        assertEquals(1, result.size)
        val entry = result.single()
        assertEquals("GitHub", entry.title)
        assertEquals("alice@example.com", entry.username)
        assertEquals("MySecret#99", entry.password)
        assertEquals("https://github.com", entry.url)
        assertEquals("2FA recovery in safe", entry.notes)
    }

    @Test
    fun parser_usesFirstLineAsTitle_andParsesMultipleAccountsAndLabelVariants() {
        val text = """
            Email Accounts

            work@company.org
            NextLinePass!1
            VPN required on office wifi

            User :  personal_user
            PASS:  Personal#Pass2
            Security question: first pet

            id:  backup-id-77
            pw :BackupPw3
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = null)
        assertEquals(3, result.size)

        assertEquals("Email Accounts", result[0].title)
        assertEquals("work@company.org", result[0].username)
        assertEquals("NextLinePass!1", result[0].password)
        assertEquals("VPN required on office wifi", result[0].notes)

        assertEquals("Email Accounts", result[1].title)
        assertEquals("personal_user", result[1].username)
        assertEquals("Personal#Pass2", result[1].password)
        assertEquals("Security question: first pet", result[1].notes)

        assertEquals("Email Accounts", result[2].title)
        assertEquals("backup-id-77", result[2].username)
        assertEquals("BackupPw3", result[2].password)
        assertEquals("", result[2].notes)
    }

    @Test
    fun parser_promotesExplicitPasswordOverImplicitNoteLine() {
        val text = """
            Banking
            Username: jane.doe
            Joint checking account
            Password:   SuperBankPass!42
            Branch 104
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = null)
        assertEquals(1, result.size)
        val entry = result.single()
        assertEquals("Banking", entry.title)
        assertEquals("jane.doe", entry.username)
        assertEquals("SuperBankPass!42", entry.password)
        assertEquals("Joint checking account\nBranch 104", entry.notes)
    }

    @Test
    fun parser_emailAndPassword_singleAccount() {
        val text = """
            ProtonMail
            alice@proton.me
            MyStrongPass#123
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = null)
        assertEquals(1, result.size)
        val entry = result.single()
        assertEquals("ProtonMail", entry.title)
        assertEquals("alice@proton.me", entry.username)
        assertEquals("MyStrongPass#123", entry.password)
        assertEquals("", entry.secondaryEmail)
        assertEquals("", entry.notes)
    }

    @Test
    fun parser_usernameAndPassword_singleAccount() {
        val text = """
            Forum
            Username: alice_dev
            Password: ForumPassword!99
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = null)
        assertEquals(1, result.size)
        val entry = result.single()
        assertEquals("Forum", entry.title)
        assertEquals("alice_dev", entry.username)
        assertEquals("ForumPassword!99", entry.password)
        assertEquals("", entry.secondaryEmail)
        assertEquals("", entry.notes)
    }

    @Test
    fun parser_emailAndUsernameAndPassword_mergedIntoOneAccountInEitherOrder() {
        // Order 1: Email first, then Username, then Password
        val emailFirst = """
            GitHub
            alice@example.com
            Username: alice_dev
            Pwd: SecretGitHub!42
            Backup recovery token
        """.trimIndent()

        val res1 = parser.parse(rawText = emailFirst, subject = null)
        assertEquals(1, res1.size)
        assertEquals("GitHub", res1.single().title)
        assertEquals("alice_dev", res1.single().username)
        assertEquals("alice@example.com", res1.single().secondaryEmail)
        assertEquals("SecretGitHub!42", res1.single().password)
        assertEquals("Email: alice@example.com\nBackup recovery token", res1.single().notes)

        // Order 2: Username first, then Email, then next-line implicit Password
        val usernameFirst = """
            GitLab
            User: alice_gl
            alice@gitlab.example
            ImplicitPass!77
        """.trimIndent()

        val res2 = parser.parse(rawText = usernameFirst, subject = null)
        assertEquals(1, res2.size)
        assertEquals("GitLab", res2.single().title)
        assertEquals("alice_gl", res2.single().username)
        assertEquals("alice@gitlab.example", res2.single().secondaryEmail)
        assertEquals("ImplicitPass!77", res2.single().password)
        assertEquals("Email: alice@gitlab.example", res2.single().notes)
    }

    @Test
    fun parser_twoAccountsInOneNote_startsSecondAccountOnlyAfterPasswordFound() {
        val text = """
            Cloud Hosting
            admin@host.example
            ID: host_admin
            Pass: AdminSecret!1
            Production cluster

            staging@host.example
            User: host_staging
            StagingSecret!2
            Staging cluster
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = null)
        assertEquals(2, result.size)

        assertEquals("Cloud Hosting", result[0].title)
        assertEquals("host_admin", result[0].username)
        assertEquals("admin@host.example", result[0].secondaryEmail)
        assertEquals("AdminSecret!1", result[0].password)
        assertEquals("Email: admin@host.example\nProduction cluster", result[0].notes)

        assertEquals("Cloud Hosting", result[1].title)
        assertEquals("host_staging", result[1].username)
        assertEquals("staging@host.example", result[1].secondaryEmail)
        assertEquals("StagingSecret!2", result[1].password)
        assertEquals("Email: staging@host.example\nStaging cluster", result[1].notes)
    }

    @Test
    fun viewModel_swapIdentifiers_swapsUsernameAndEmailAndUpdatesNotesAndDuplicateFlag() = runTest {
        val mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        try {
            val env = createUnlockedEnv()
            env.repository.saveEntry(
                existingId = null,
                title = "GitHub",
                username = "alice@example.com",
                password = "OldPassword!1",
                url = "",
                notes = "",
                favourite = false,
            )

            val shareBuffer = VolatileShareBuffer()
            val viewModel = ImportNotesViewModel(
                repository = env.repository,
                parser = parser,
                volatileShareBuffer = shareBuffer,
            )

            shareBuffer.stage(
                subject = "GitHub",
                body = """
                    alice@example.com
                    Username: alice_dev
                    Pass: NewPass!99
                    SSH key on laptop
                """.trimIndent(),
            )

            val initial = viewModel.uiState.value.drafts.single()
            assertEquals("alice_dev", initial.username)
            assertEquals("alice@example.com", initial.alternateIdentifier)
            assertTrue(initial.alternateIsEmail)
            assertEquals("Email: alice@example.com\nSSH key on laptop", initial.notes)
            assertFalse("Username alice_dev is not duplicate of alice@example.com", initial.isDuplicate)

            // Swap -> email moves to Username field, username moves to Notes, duplicate flag triggers live!
            viewModel.swapDraftIdentifiers(initial.id)
            val swapped = viewModel.uiState.value.drafts.single()
            assertEquals("alice@example.com", swapped.username)
            assertEquals("alice_dev", swapped.alternateIdentifier)
            assertFalse(swapped.alternateIsEmail)
            assertEquals("Username: alice_dev\nSSH key on laptop", swapped.notes)
            assertTrue("Swapping to alice@example.com flags duplicate live", swapped.isDuplicate)

            // Swap back -> restores original username and Email note line
            viewModel.swapDraftIdentifiers(initial.id)
            val swappedBack = viewModel.uiState.value.drafts.single()
            assertEquals("alice_dev", swappedBack.username)
            assertEquals("alice@example.com", swappedBack.alternateIdentifier)
            assertTrue(swappedBack.alternateIsEmail)
            assertEquals("Email: alice@example.com\nSSH key on laptop", swappedBack.notes)
            assertFalse(swappedBack.isDuplicate)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun parser_handlesInlinePasswordAndNextLineLabelValues() {
        val text = """
            Cloud
            alice@cloud.io  pw: InlineSecret1
            Username:
            bob_admin
            Pwd:
            SplitLineSecret2
        """.trimIndent()

        val result = parser.parse(rawText = text, subject = null)
        assertEquals(2, result.size)
        assertEquals("alice@cloud.io", result[0].username)
        assertEquals("InlineSecret1", result[0].password)
        assertEquals("bob_admin", result[1].username)
        assertEquals("SplitLineSecret2", result[1].password)
    }

    @Test
    fun viewModel_flagsDuplicatesUnchecked_savesEncrypted_andWipesMemoryAfterSaveAndLock() = runTest {
        val mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        try {
            val env = createUnlockedEnv()
            env.repository.saveEntry(
                existingId = null,
                title = "GitHub",
                username = "alice@example.com",
                password = "ExistingPassword!1",
                url = "",
                notes = "",
                favourite = false,
            )

            val shareBuffer = VolatileShareBuffer()
            val viewModel = ImportNotesViewModel(
                repository = env.repository,
                parser = parser,
                volatileShareBuffer = shareBuffer,
            )

            // Share a note containing 1 duplicate (different casing) and 1 brand-new account.
            shareBuffer.stage(
                subject = "github",
                body = """
                    ALICE@EXAMPLE.COM
                    DuplicatePass!9

                    bob@example.com
                    FreshPass!8
                    Extra note line
                """.trimIndent(),
            )

            // VolatileShareBuffer must be consumed immediately once unlocked.
            assertNull(shareBuffer.pendingNote.value)

            val preview = viewModel.uiState.value
            assertEquals(ImportStage.PREVIEW, preview.stage)
            assertEquals(2, preview.drafts.size)

            val dupDraft = preview.drafts[0]
            val freshDraft = preview.drafts[1]
            assertTrue("Duplicate matching title+username must be flagged", dupDraft.isDuplicate)
            assertFalse("Duplicate must be unchecked by default", dupDraft.selected)
            assertFalse("Password must be masked by default", dupDraft.passwordVisible)

            assertFalse("Unique account must not be flagged as duplicate", freshDraft.isDuplicate)
            assertTrue("Non-duplicate must be checked by default", freshDraft.selected)

            // Editing duplicate's username clears the duplicate badge live.
            viewModel.updateDraftUsername(dupDraft.id, "alice.alt@example.com")
            assertFalse(viewModel.uiState.value.drafts[0].isDuplicate)

            // Revert username back -> duplicate badge reappears live.
            viewModel.updateDraftUsername(dupDraft.id, "alice@example.com")
            assertTrue(viewModel.uiState.value.drafts[0].isDuplicate)

            // Save all -> only the 1 checked entry (bob@example.com) is encrypted and saved.
            viewModel.saveSelectedEntries()

            // Verify raw text & drafts are completely wiped from memory after saving.
            val afterSave = viewModel.uiState.value
            assertEquals("", afterSave.rawTextInput)
            assertEquals("", afterSave.noteTitleInput)
            assertTrue(afterSave.drafts.isEmpty())
            assertNull(shareBuffer.pendingNote.value)

            // Verify repository persisted encrypted entry and decrypts accurately.
            val storedEntries = env.repository.observeDecryptedEntries().first()
            assertEquals(2, storedEntries.size)
            val imported = storedEntries.first { it.username == "bob@example.com" }
            assertEquals("github", imported.title)
            assertEquals("FreshPass!8", imported.password)
            assertEquals("Extra note line", imported.notes)

            // Verify raw ciphertext in DAO does not contain plaintext password.
            val rawEntity = env.entryDao.getEntryById(imported.id)!!
            assertFalse(
                rawEntity.encryptedPassword.decodeToString().contains("FreshPass!8"),
            )

            // Verify locking the vault also wipes any in-progress paste/preview state immediately.
            viewModel.updateRawTextInput("SecretNote\nuser@test.com\nMyTempPass")
            viewModel.parseCurrentInput()
            assertEquals(1, viewModel.uiState.value.drafts.size)

            env.repository.lockVault()
            assertEquals("", viewModel.uiState.value.rawTextInput)
            assertTrue(viewModel.uiState.value.drafts.isEmpty())
            assertEquals(ImportStage.PASTE, viewModel.uiState.value.stage)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private data class UnlockedTestEnv(
        val repository: VaultRepository,
        val entryDao: InMemoryEntryDao,
    )

    private suspend fun createUnlockedEnv(): UnlockedTestEnv {
        val aes = AesGcmCipher()
        val kdf = Argon2Kdf()
        val keystore = SimpleFakeKeystore(aes)
        val keyManager = VaultKeyManager(aes, kdf, keystore)
        val entryDao = InMemoryEntryDao()
        val metaDao = InMemoryMetaDao()
        val prefs = InMemoryPrefs()
        val sessionManager = VaultSessionManager()
        val repository = VaultRepository(
            entryDao = entryDao,
            metaDao = metaDao,
            securityPreferences = prefs,
            vaultKeyManager = keyManager,
            aesGcmCipher = aes,
            lockoutPolicyEngine = LockoutPolicyEngine(),
            sessionManager = sessionManager,
            cryptoDispatcher = Dispatchers.Unconfined,
            ioDispatcher = Dispatchers.Unconfined,
        )
        repository.initializeVault(
            masterPassword = "master-import-test-12".toCharArray(),
            recoveryPin = "123456".toCharArray(),
            kdfParams = fastKdf,
        )
        return UnlockedTestEnv(repository, entryDao)
    }

    private class SimpleFakeKeystore(private val aes: AesGcmCipher) : KeystoreKeyProvider {
        private val keys = mutableMapOf<String, ByteArray>()
        override fun createRecoveryKey(alias: String) {
            keys[alias] = aes.generateVaultKey()
        }
        override fun encryptWithRecoveryKey(alias: String, plaintext: ByteArray): EncryptedBlob {
            val key = keys[alias] ?: throw VaultCryptoException.KeystoreUnavailableException("missing")
            return aes.encrypt(key, plaintext)
        }
        override fun decryptWithRecoveryKey(alias: String, blob: EncryptedBlob): ByteArray {
            val key = keys[alias] ?: throw VaultCryptoException.KeystoreUnavailableException("missing")
            return aes.decrypt(key, blob)
        }
        override fun containsKey(alias: String): Boolean = keys.containsKey(alias)
        override fun deleteKey(alias: String) {
            keys.remove(alias)
        }
        override fun createBiometricKey(alias: String) = Unit
        override fun initBiometricEncryptCipher(alias: String): Cipher = throw UnsupportedOperationException()
        override fun initBiometricDecryptCipher(alias: String, iv: ByteArray): Cipher = throw UnsupportedOperationException()
    }

    private class InMemoryEntryDao : VaultEntryDao {
        private val map = linkedMapOf<String, VaultEntryEntity>()
        private val flow = MutableStateFlow<List<VaultEntryEntity>>(emptyList())
        override fun observeAllEntries(): Flow<List<VaultEntryEntity>> = flow
        override suspend fun getEntryById(id: String): VaultEntryEntity? = map[id]
        override suspend fun upsertEntry(entry: VaultEntryEntity) {
            map[entry.id] = entry
            flow.value = map.values.sortedByDescending { it.updatedAt }
        }
        override suspend fun updateFavourite(id: String, favourite: Boolean, updatedAt: Long) {
            map[id]?.let { upsertEntry(it.copy(favourite = favourite, updatedAt = updatedAt)) }
        }
        override suspend fun updateLocked(id: String, isLocked: Boolean, updatedAt: Long) {
            map[id]?.let { upsertEntry(it.copy(isLocked = isLocked, updatedAt = updatedAt)) }
        }
        override suspend fun deleteEntryById(id: String) {
            map.remove(id)
            flow.value = map.values.sortedByDescending { it.updatedAt }
        }
    }

    private class InMemoryMetaDao : VaultMetaDao {
        private val flow = MutableStateFlow<VaultMetaEntity?>(null)
        override fun observeMeta(): Flow<VaultMetaEntity?> = flow
        override suspend fun getMeta(): VaultMetaEntity? = flow.value
        override suspend fun upsertMeta(meta: VaultMetaEntity) {
            flow.value = meta
        }
    }

    private class InMemoryPrefs : SecurityPreferences {
        private val flow = MutableStateFlow(SecurityPrefsState())
        override val state: Flow<SecurityPrefsState> = flow
        override suspend fun getSnapshot(): SecurityPrefsState = flow.value
        override suspend fun recordMasterFailure(newFailedAttempts: Int) {
            flow.value = flow.value.copy(masterFailedAttempts = newFailedAttempts)
        }
        override suspend fun recordPinFailure(newFailedAttempts: Int, lockoutUntilEpochMs: Long) {
            flow.value = flow.value.copy(pinFailedAttempts = newFailedAttempts, pinLockoutUntilEpochMs = lockoutUntilEpochMs)
        }
        override suspend fun markPinRecoveryErased() {
            flow.value = flow.value.copy(pinRecoveryErased = true)
        }
        override suspend fun markPinRecoveryRestored() {
            flow.value = flow.value.copy(pinRecoveryErased = false)
        }
        override suspend fun onSuccessfulUnlock(unlockedAtEpochMs: Long) {
            flow.value = flow.value.copy(
                masterFailedAttempts = 0,
                pinFailedAttempts = 0,
                pinLockoutUntilEpochMs = 0L,
                lastUnlockedAtEpochMs = unlockedAtEpochMs,
            )
        }
        override suspend fun setAutoLockTimeoutSeconds(seconds: Int) {
            flow.value = flow.value.copy(autoLockTimeoutSeconds = seconds)
        }
        override suspend fun setAllowBiometricForLockedEntries(allowed: Boolean) {
            flow.value = flow.value.copy(allowBiometricForLockedEntries = allowed)
        }
    }
}

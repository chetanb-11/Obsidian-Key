package com.example

import android.content.Context
import android.content.Intent
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Looper
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.example.core.crypto.AesGcmCipher
import com.example.core.crypto.AndroidKeyStoreProvider
import com.example.core.crypto.Argon2Kdf
import com.example.core.crypto.EncryptedBlob
import com.example.core.crypto.KdfParams
import com.example.core.crypto.KeystoreKeyProvider
import com.example.core.crypto.LockoutPolicyEngine
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.crypto.VaultCryptoException
import com.example.core.crypto.VaultKeyManager
import com.example.core.crypto.VaultSessionManager
import com.example.core.importnotes.VolatileShareBuffer
import com.example.core.security.AutoLockController
import com.example.core.security.SecureClipboardManager
import com.example.data.local.VaultDatabase
import com.example.data.preferences.DataStoreSecurityPreferences
import com.example.data.preferences.SecurityPreferences
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.MasterUnlockResult
import com.example.data.repository.VaultRepository
import com.example.domain.model.VaultEntry
import com.example.ui.locked.LockedEntriesEvent
import com.example.ui.locked.LockedEntriesScreen
import com.example.ui.locked.LockedEntriesUiState
import com.example.ui.locked.LockedEntriesViewModel
import com.example.ui.theme.VaultTheme
import com.example.ui.vault.VaultListItem
import com.example.ui.vault.VaultListScreen
import com.example.ui.vault.VaultListUiState
import com.example.ui.vault.VaultViewModel
import com.example.ui.vault.groupEntriesByNormalizedTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import javax.crypto.Cipher

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class ObsidianKeyRenameMigrationAndScreenOffTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val fastKdf = KdfParams(
        memoryKb = 1024,
        iterations = 1,
        parallelism = 1,
    )

    @Test
    fun renameAndLogo_userVisibleStringsAndAdaptiveIconResourcesArePresent() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertEquals("Obsidian Key", context.getString(R.string.app_name))
        assertEquals("Obsidian Key is locked", context.getString(R.string.unlock_title))
        assertEquals("Lock Obsidian Key", context.getString(R.string.action_lock))
        assertEquals(
            "Obsidian Key 1.0.0 (build 10)",
            context.getString(R.string.settings_version_format, "1.0.0", 10),
        )
        assertEquals(
            "3 attempts left. 5 wrong PINs will erase your PIN.",
            context.getString(R.string.locked_gate_attempts_left_plural, 3),
        )
        assertEquals(
            "1 attempt left. 5 wrong PINs will erase your PIN.",
            context.getString(R.string.locked_gate_attempts_left_one),
        )

        // New Obsidian Key logo vector drawables and adaptive launcher icon layers load cleanly
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_background))
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_foreground))
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_monochrome))
        assertNotNull(context.getDrawable(R.drawable.ic_obsidian_key_mark))

        val launcherDrawable = context.getDrawable(R.mipmap.ic_launcher)
        assertNotNull(launcherDrawable)
        assertTrue(
            "Launcher icon should be an AdaptiveIconDrawable",
            launcherDrawable is AdaptiveIconDrawable,
        )
        val adaptive = launcherDrawable as AdaptiveIconDrawable
        assertNotNull(adaptive.background)
        assertNotNull(adaptive.foreground)
        assertNotNull(adaptive.monochrome)
    }

    @Test
    fun identifiers_packageDatabaseDataStoreAndKeystoreAliasesAreUnchanged() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Package name / namespace and applicationId preserved
        assertEquals("com.aistudio.vault.kpxmrv", BuildConfig.APPLICATION_ID)
        assertEquals("com.example", MainActivity::class.java.`package`?.name)

        // Room database name preserved
        assertEquals("vault_encrypted.db", VaultDatabase.DATABASE_NAME)

        // Keystore aliases preserved
        assertEquals("vault_recovery_pin_key_", AndroidKeyStoreProvider.RECOVERY_KEY_ALIAS_PREFIX)
        assertEquals("vault_biometric_unlock_key_v1", AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS)

        // DataStore name preserved ("vault_security_preferences")
        val storeKtClass = Class.forName("com.example.data.preferences.SecurityPreferencesStoreKt")
        val delegateField = storeKtClass.getDeclaredField("securityDataStore\$delegate").apply {
            isAccessible = true
        }
        val delegate = delegateField.get(null)
        val nameField = delegate.javaClass.getDeclaredField("name").apply { isAccessible = true }
        assertEquals("vault_security_preferences", nameField.get(delegate))

        // Verify DataStoreSecurityPreferences still works cleanly
        val prefsStore = DataStoreSecurityPreferences(context)
        prefsStore.setAutoLockTimeoutSeconds(SecurityPrefsState.AUTO_LOCK_5M)
        assertEquals(SecurityPrefsState.AUTO_LOCK_5M, prefsStore.getSnapshot().autoLockTimeoutSeconds)
    }

    @Test
    fun roomMigration1To2_addsIsLockedDefaultFalse_andKeepsExistingEntriesReadableAndDecryptable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_v1_to_v2.db"
        context.deleteDatabase(dbName)

        val aes = AesGcmCipher()
        val kdf = Argon2Kdf()
        val keystore = SimpleJvmKeystore(aes)
        val keyManager = VaultKeyManager(aes, kdf, keystore)

        val vaultKey = keyManager.generateVaultKey()
        val masterPassword = "migration-master-password!"
        val wrappedMaster = keyManager.wrapWithMasterPassword(
            vaultKey = vaultKey,
            masterPassword = masterPassword.toCharArray(),
            kdfParams = fastKdf,
        )
        val wrappedPin = keyManager.wrapWithRecoveryPin(
            vaultKey = vaultKey,
            pin = "246810".toCharArray(),
            kdfParams = fastKdf,
        )

        val entryId = "legacy-entry-1"
        val encTitle = aes.encryptField(vaultKey, "Fastmail", VaultRepository.fieldAad(entryId, VaultRepository.FIELD_TITLE))
        val encUsername = aes.encryptField(vaultKey, "user@fastmail.com", VaultRepository.fieldAad(entryId, VaultRepository.FIELD_USERNAME))
        val encPassword = aes.encryptField(vaultKey, "LegacyStrongPass!99", VaultRepository.fieldAad(entryId, VaultRepository.FIELD_PASSWORD))
        val encUrl = aes.encryptField(vaultKey, "https://fastmail.com", VaultRepository.fieldAad(entryId, VaultRepository.FIELD_URL))
        val encNotes = aes.encryptField(vaultKey, "Created on schema v1", VaultRepository.fieldAad(entryId, VaultRepository.FIELD_NOTES))

        // 1. Create a real SQLite v1 database WITHOUT the isLocked column.
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `vault_entries` (
                                    `id` TEXT NOT NULL,
                                    `encryptedTitle` BLOB NOT NULL,
                                    `encryptedUsername` BLOB NOT NULL,
                                    `encryptedPassword` BLOB NOT NULL,
                                    `encryptedUrl` BLOB NOT NULL,
                                    `encryptedNotes` BLOB NOT NULL,
                                    `favourite` INTEGER NOT NULL,
                                    `createdAt` INTEGER NOT NULL,
                                    `updatedAt` INTEGER NOT NULL,
                                    PRIMARY KEY(`id`)
                                )
                                """.trimIndent(),
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `vault_meta` (
                                    `id` INTEGER NOT NULL,
                                    `schemaVersion` INTEGER NOT NULL,
                                    `masterSalt` BLOB NOT NULL,
                                    `masterKdfMemoryKb` INTEGER NOT NULL,
                                    `masterKdfIterations` INTEGER NOT NULL,
                                    `masterKdfParallelism` INTEGER NOT NULL,
                                    `masterKdfVersion` INTEGER NOT NULL,
                                    `masterWrappedKeyIv` BLOB NOT NULL,
                                    `masterWrappedKeyCiphertext` BLOB NOT NULL,
                                    `pinSalt` BLOB,
                                    `pinKdfMemoryKb` INTEGER,
                                    `pinKdfIterations` INTEGER,
                                    `pinKdfParallelism` INTEGER,
                                    `pinKdfVersion` INTEGER,
                                    `pinOuterIv` BLOB,
                                    `pinOuterCiphertext` BLOB,
                                    `pinKeystoreAlias` TEXT,
                                    `biometricKeystoreAlias` TEXT,
                                    `biometricWrappedKeyIv` BLOB,
                                    `biometricWrappedKeyCiphertext` BLOB,
                                    `createdAt` INTEGER NOT NULL,
                                    `updatedAt` INTEGER NOT NULL,
                                    PRIMARY KEY(`id`)
                                )
                                """.trimIndent(),
                            )
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    },
                )
                .build(),
        )

        val v1Db = openHelper.writableDatabase
        v1Db.execSQL(
            """
            INSERT INTO vault_entries (
                id, encryptedTitle, encryptedUsername, encryptedPassword, encryptedUrl, encryptedNotes,
                favourite, createdAt, updatedAt
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(entryId, encTitle, encUsername, encPassword, encUrl, encNotes, 1, 1000L, 2000L),
        )
        v1Db.execSQL(
            """
            INSERT INTO vault_meta (
                id, schemaVersion, masterSalt, masterKdfMemoryKb, masterKdfIterations,
                masterKdfParallelism, masterKdfVersion, masterWrappedKeyIv, masterWrappedKeyCiphertext,
                pinSalt, pinKdfMemoryKb, pinKdfIterations, pinKdfParallelism, pinKdfVersion,
                pinOuterIv, pinOuterCiphertext, pinKeystoreAlias,
                biometricKeystoreAlias, biometricWrappedKeyIv, biometricWrappedKeyCiphertext,
                createdAt, updatedAt
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                1,
                1,
                wrappedMaster.salt,
                wrappedMaster.kdfParams.memoryKb,
                wrappedMaster.kdfParams.iterations,
                wrappedMaster.kdfParams.parallelism,
                wrappedMaster.kdfParams.version,
                wrappedMaster.wrappedKey.iv,
                wrappedMaster.wrappedKey.ciphertext,
                wrappedPin.salt,
                wrappedPin.kdfParams.memoryKb,
                wrappedPin.kdfParams.iterations,
                wrappedPin.kdfParams.parallelism,
                wrappedPin.kdfParams.version,
                wrappedPin.outerWrappedKey.iv,
                wrappedPin.outerWrappedKey.ciphertext,
                wrappedPin.keystoreAlias,
                null,
                null,
                null,
                1000L,
                2000L,
            ),
        )
        openHelper.close()

        // 2. Open via Room v2 with MIGRATION_1_2 and verify column default + decryption.
        val migratedDb = Room.databaseBuilder(context, VaultDatabase::class.java, dbName)
            .addMigrations(VaultDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            val migratedEntity = migratedDb.vaultEntryDao().getEntryById(entryId)
            assertNotNull("Migrated v1 entry must remain readable", migratedEntity)
            assertFalse("MIGRATION_1_2 must default isLocked to false", migratedEntity!!.isLocked)
            assertTrue(migratedEntity.favourite)

            val sessionManager = VaultSessionManager()
            val repo = VaultRepository(
                entryDao = migratedDb.vaultEntryDao(),
                metaDao = migratedDb.vaultMetaDao(),
                securityPreferences = InMemoryPrefsForTest(),
                vaultKeyManager = keyManager,
                aesGcmCipher = aes,
                lockoutPolicyEngine = LockoutPolicyEngine(),
                sessionManager = sessionManager,
                cryptoDispatcher = Dispatchers.Unconfined,
                ioDispatcher = Dispatchers.Unconfined,
            )

            assertEquals(
                MasterUnlockResult.Success,
                repo.unlockWithMasterPassword(masterPassword.toCharArray()),
            )
            val decrypted = repo.observeDecryptedEntries().first().single()
            assertEquals(entryId, decrypted.id)
            assertEquals("Fastmail", decrypted.title)
            assertEquals("user@fastmail.com", decrypted.username)
            assertEquals("LegacyStrongPass!99", decrypted.password)
            assertEquals("https://fastmail.com", decrypted.url)
            assertEquals("Created on schema v1", decrypted.notes)
            assertTrue(decrypted.favourite)
            assertFalse(decrypted.isLocked)

            // Locking works cleanly on the migrated v2 table.
            repo.setEntryLocked(entryId, isLocked = true)
            assertTrue(migratedDb.vaultEntryDao().getEntryById(entryId)!!.isLocked)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun actionScreenOff_wipesVaultKey_locksSession_andClearsDecryptedEntriesFromViewModels() = runBlocking {
        val mainDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_screen_off_lock.db"
        context.deleteDatabase(dbName)
        val db = Room.databaseBuilder(context, VaultDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vmStore = ViewModelStore()
        try {
            val aes = AesGcmCipher()
            val keyManager = VaultKeyManager(aes, Argon2Kdf(), SimpleJvmKeystore(aes))
            val prefs = InMemoryPrefsForTest()
            val sessionManager = VaultSessionManager()
            val lockoutEngine = LockoutPolicyEngine()
            val repo = VaultRepository(
                entryDao = db.vaultEntryDao(),
                metaDao = db.vaultMetaDao(),
                securityPreferences = prefs,
                vaultKeyManager = keyManager,
                aesGcmCipher = aes,
                lockoutPolicyEngine = lockoutEngine,
                sessionManager = sessionManager,
                cryptoDispatcher = Dispatchers.Unconfined,
                ioDispatcher = Dispatchers.Unconfined,
            )
            val clipboard = SecureClipboardManager(context, appScope)
            val shareBuffer = VolatileShareBuffer()

            repo.initializeVault(
                masterPassword = "screen-off-master-123".toCharArray(),
                recoveryPin = "135790".toCharArray(),
                kdfParams = fastKdf,
            )
            val normalEntry = repo.saveEntry(
                existingId = null,
                title = "GitHub",
                username = "alice@github.com",
                password = "GitHubPassword!1",
                url = "",
                notes = "",
                favourite = false,
            )
            val lockedEntry = repo.saveEntry(
                existingId = null,
                title = "Bank",
                username = "alice@bank.com",
                password = "BankPassword!2",
                url = "",
                notes = "",
                favourite = false,
            )
            repo.setEntryLocked(lockedEntry.id, true)
            shareBuffer.stage(subject = "Shared Note", body = "temp@example.com\nTempPass!1")

            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return when (modelClass) {
                        VaultViewModel::class.java -> VaultViewModel(repo, PasswordSecurityHelper(), clipboard) as T
                        LockedEntriesViewModel::class.java ->
                            LockedEntriesViewModel(repo, lockoutEngine, PasswordSecurityHelper(), clipboard) as T
                        else -> error("Unexpected ViewModel $modelClass")
                    }
                }
            }
            val vaultVm = ViewModelProvider(vmStore, factory)[VaultViewModel::class.java]
            val lockedVm = ViewModelProvider(vmStore, factory)[LockedEntriesViewModel::class.java]

            // Open the Locked entries list via recovery PIN so BOTH ViewModels hold decrypted data.
            lockedVm.submitRecoveryPin("135790")
            vaultVm.updateSearchQuery("GitHub")
            lockedVm.updateSearchQuery("Bank")

            withTimeout(3_000L) {
                vaultVm.uiState.first { it.allEntriesCount == 1 && it.entriesById.containsKey(normalEntry.id) }
                lockedVm.uiState.first {
                    it.isHiddenAreaUnlocked && it.allLockedCount == 1 && it.entriesById.containsKey(lockedEntry.id)
                }
            }

            assertTrue(sessionManager.isUnlocked.value)
            assertEquals(1, vaultVm.uiState.value.allEntriesCount)
            assertTrue(vaultVm.uiState.value.entriesById.containsKey(normalEntry.id))
            assertTrue(lockedVm.uiState.value.isHiddenAreaUnlocked)
            assertEquals(1, lockedVm.uiState.value.allLockedCount)
            assertTrue(lockedVm.uiState.value.entriesById.containsKey(lockedEntry.id))
            assertNotNull(shareBuffer.pendingNote.value)

            val autoLockController = AutoLockController(
                context = context,
                sessionManager = sessionManager,
                securityPreferences = prefs,
                volatileShareBuffer = shareBuffer,
                appScope = appScope,
            )
            autoLockController.startMonitoring()

            // Fire ACTION_SCREEN_OFF broadcast
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            // Session must be locked and vault key wiped
            assertFalse("Vault session must lock on ACTION_SCREEN_OFF", sessionManager.isUnlocked.value)
            try {
                sessionManager.withVaultKey { it.size }
                fail("Vault key must be wiped after ACTION_SCREEN_OFF")
            } catch (_: VaultCryptoException.VaultLockedException) {
                // Expected
            }

            // Both ViewModels and staged share buffer must clear all decrypted entries immediately
            assertEquals(0, vaultVm.uiState.value.allEntriesCount)
            assertTrue(vaultVm.uiState.value.entriesById.isEmpty())
            assertTrue(vaultVm.uiState.value.groupedAllItems.isEmpty())
            assertEquals("", vaultVm.uiState.value.searchQuery)

            assertFalse("Locked list must re-lock on screen off", lockedVm.uiState.value.isHiddenAreaUnlocked)
            assertEquals(0, lockedVm.uiState.value.allLockedCount)
            assertTrue(lockedVm.uiState.value.entriesById.isEmpty())
            assertTrue(lockedVm.uiState.value.groupedAllItems.isEmpty())
            assertEquals("", lockedVm.uiState.value.searchQuery)
            assertNull(shareBuffer.pendingNote.value)
        } finally {
            vmStore.clear()
            appScope.cancel()
            db.close()
            context.deleteDatabase(dbName)
            Dispatchers.resetMain()
        }
    }

    @Test
    fun titleGroupingUi_displaysNAccountsAndExpandsInline() {
        val entries = listOf(
            VaultEntry("1", "Google", "alice@gmail.com", "pw1", "", "", favourite = false, isLocked = false, 1L, 1L),
            VaultEntry("2", "google ", "bob@gmail.com", "pw2", "", "", favourite = false, isLocked = false, 2L, 2L),
            VaultEntry("3", "GOOGLE", "carol@gmail.com", "pw3", "", "", favourite = false, isLocked = false, 3L, 3L),
            VaultEntry("4", "GitHub", "dev@github.com", "pw4", "", "", favourite = false, isLocked = false, 4L, 4L),
        )
        val grouped = groupEntriesByNormalizedTitle(entries)

        composeRule.setContent {
            VaultTheme {
                var expanded by remember { mutableStateOf(emptySet<String>()) }
                VaultListScreen(
                    uiState = VaultListUiState(
                        allEntriesCount = entries.size,
                        allItemsAlphabetical = entries,
                        groupedAllItems = grouped,
                        expandedGroupKeys = expanded,
                        entriesById = entries.associateBy { it.id },
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                    onSearchChange = {},
                    onClearSearch = {},
                    onToggleGroupExpanded = { key ->
                        expanded = if (key in expanded) expanded - key else expanded + key
                    },
                    onEntryClick = {},
                    onCopyPassword = {},
                    onLockEntry = {},
                    onAddClick = {},
                    onOpenSettings = {},
                    onLockClick = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("3 accounts").assertIsDisplayed()
        composeRule.onNodeWithText("dev@github.com").assertIsDisplayed()
        composeRule.onNodeWithText("alice@gmail.com").assertDoesNotExist()

        composeRule.onNodeWithTag("vault_group_header_google").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("alice@gmail.com").assertIsDisplayed()
        composeRule.onNodeWithText("bob@gmail.com").assertIsDisplayed()
        composeRule.onNodeWithText("carol@gmail.com").assertIsDisplayed()
    }

    @Test
    fun lockedGateUi_showsRemainingAttemptsText_andSwitchesToMasterPasswordWhenErased() {
        val uiStateHolder = mutableStateOf(
            LockedEntriesUiState(
                isHiddenAreaUnlocked = false,
                hasRecoveryPin = true,
                pinRecoveryErased = false,
                pinAttemptsRemaining = 3,
            ),
        )

        composeRule.setContent {
            VaultTheme {
                LockedEntriesScreen(
                    uiState = uiStateHolder.value,
                    events = remember { MutableSharedFlow<LockedEntriesEvent>() },
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onSubmitRecoveryPin = {},
                    onSubmitMasterPassword = {},
                    onRequestBiometricUnlock = {},
                    onBiometricAuthenticated = {},
                    onBiometricPromptFailed = {},
                    onClearErrors = {},
                    onSetAllowBiometricForLocked = {},
                    onSearchChange = {},
                    onClearSearch = {},
                    onToggleGroupExpanded = {},
                    onEntryClick = {},
                    onCopyPassword = {},
                    onUnlockEntry = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("3 attempts left. 5 wrong PINs will erase your PIN.").assertIsDisplayed()

        uiStateHolder.value = uiStateHolder.value.copy(pinAttemptsRemaining = 1)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1 attempt left. 5 wrong PINs will erase your PIN.").assertIsDisplayed()

        uiStateHolder.value = uiStateHolder.value.copy(
            pinRecoveryErased = true,
            hasRecoveryPin = false,
            pinAttemptsRemaining = 0,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("locked_gate_master_input").assertIsDisplayed()
        composeRule.onNodeWithTag("locked_gate_master_submit").assertIsDisplayed()
    }

    private class SimpleJvmKeystore(private val aes: AesGcmCipher) : KeystoreKeyProvider {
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
        override fun deleteKey(alias: String) {
            keys.remove(alias)
        }
        override fun containsKey(alias: String): Boolean = keys.containsKey(alias)
        override fun createBiometricKey(alias: String) = Unit
        override fun initBiometricEncryptCipher(alias: String): Cipher = throw UnsupportedOperationException()
        override fun initBiometricDecryptCipher(alias: String, iv: ByteArray): Cipher = throw UnsupportedOperationException()
    }

    private class InMemoryPrefsForTest : SecurityPreferences {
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
            flow.value = flow.value.copy(pinFailedAttempts = 5, pinLockoutUntilEpochMs = 0L, pinRecoveryErased = true)
        }
        override suspend fun markPinRecoveryRestored() {
            flow.value = flow.value.copy(pinFailedAttempts = 0, pinLockoutUntilEpochMs = 0L, pinRecoveryErased = false)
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

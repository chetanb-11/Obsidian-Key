package com.example.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.core.crypto.AesGcmCipher
import com.example.core.crypto.Argon2Kdf
import com.example.core.crypto.EncryptedBlob
import com.example.core.crypto.KdfParams
import com.example.core.crypto.KeystoreKeyProvider
import com.example.core.crypto.LockoutPolicyEngine
import com.example.core.crypto.PasswordSecurityHelper
import com.example.core.crypto.UnlockMethod
import com.example.core.crypto.VaultCryptoException
import com.example.core.crypto.VaultKeyManager
import com.example.core.crypto.VaultSessionManager
import com.example.core.crypto.zeroize
import com.example.core.importnotes.VolatileShareBuffer
import com.example.data.local.VaultEntryDao
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VaultMetaDao
import com.example.data.local.VaultMetaEntity
import com.example.data.preferences.SecurityPreferences
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.MasterUnlockResult
import com.example.data.repository.PinUnlockResult
import com.example.data.repository.VaultRepository
import com.example.ui.auth.AuthUiState
import com.example.ui.auth.AuthViewModel
import com.example.ui.auth.ForcedPinSetupScreen
import com.example.ui.auth.RecoveryPinScreen
import com.example.ui.auth.UnlockScreen
import com.example.ui.settings.SettingsEvent
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsUiState
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class PinFirstUnlockModelTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val fastKdf = KdfParams(
        memoryKb = 1024,
        iterations = 1,
        parallelism = 1,
    )

    @Test
    fun pinIsPrimaryUnlockScreen_masterReachedOnlyViaLink_andFingerprintShownOnlyWhenEnabled() = withEnv { env ->
        env.repository.lockVault()
        val authVm = AuthViewModel(env.repository, env.lockoutEngine, PasswordSecurityHelper())
        val shareBuffer = VolatileShareBuffer()

        composeRule.setContent {
            VaultTheme {
                VaultApp(
                    volatileShareBuffer = shareBuffer,
                    authViewModel = authVm,
                )
            }
        }
        composeRule.waitForIdle()

        // Primary screen is the PIN screen with gem mark, title, amber warning, keypad, and "Use master password" link.
        composeRule.onNodeWithTag("unlock_obsidian_key_mark").assertIsDisplayed()
        composeRule.onNodeWithText("Obsidian Key is locked").assertIsDisplayed()
        composeRule.onNodeWithTag("pin_warning_note").assertIsDisplayed()
        composeRule.onNodeWithText("5 wrong PINs will erase your PIN — you'll need your master password.").assertIsDisplayed()
        composeRule.onNodeWithTag("keypad_digit_1").assertIsDisplayed()
        composeRule.onNodeWithTag("recovery_use_master_link").assertIsDisplayed()

        // Master password input is NOT shown on initial lock, and fingerprint button is hidden when disabled.
        composeRule.onNodeWithTag("unlock_master_password_input").assertDoesNotExist()
        composeRule.onNodeWithTag("unlock_biometric_button").assertDoesNotExist()

        // Tapping "Use master password" navigates to the fallback master password screen.
        composeRule.onNodeWithTag("recovery_use_master_link").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unlock_master_password_input").assertIsDisplayed()
        composeRule.onNodeWithTag("unlock_use_pin_link").assertIsDisplayed()

        // Tapping "Use PIN" returns to the primary PIN unlock screen.
        composeRule.onNodeWithTag("unlock_use_pin_link").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("keypad_digit_1").assertIsDisplayed()
        composeRule.onNodeWithTag("unlock_master_password_input").assertDoesNotExist()
    }

    @Test
    fun pinCooldown_keepsUseMasterPasswordAndFingerprintAvailable() {
        composeRule.setContent {
            VaultTheme {
                RecoveryPinScreen(
                    uiState = AuthUiState(
                        isMetaLoaded = true,
                        isVaultInitialized = true,
                        isUnlocked = false,
                        hasRecoveryPin = true,
                        isBiometricUnlockEnabled = true,
                        pinAttemptsRemaining = 3,
                        pinLockoutRemainingSeconds = 25L,
                    ),
                    onSubmitPin = {},
                    onRequestBiometricUnlock = {},
                    onClearError = {},
                    onBackToMasterPassword = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("recovery_wait_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("unlock_biometric_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("recovery_use_master_link").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun correctPinUnlocksNormally_andDoesNotForceMasterPasswordReset() = withEnv { env ->
        env.repository.saveEntry(null, "GitHub", "alice", "SecretPass!99", "", "", favourite = false)
        env.repository.lockVault()

        val result = env.repository.unlockWithRecoveryPin("135790".toCharArray())
        assertEquals(PinUnlockResult.Success, result)
        assertTrue(env.repository.isUnlocked.value)
        assertEquals(UnlockMethod.RECOVERY_PIN, env.repository.unlockMethod.value)
        assertFalse(
            "Correct PIN unlock must NOT force a master password reset",
            env.repository.mustResetMasterPassword.value,
        )
        assertFalse(
            "Correct PIN unlock must NOT require setting a new PIN",
            env.repository.mustSetNewPin.value,
        )

        val entries = env.repository.observeDecryptedEntries().first()
        assertEquals(1, entries.size)
        assertEquals("GitHub", entries.single().title)
    }

    @Test
    fun fifthWrongPin_switchesToMasterPassword_andForcesNewPinBeforeEnteringVault() = withEnv { env ->
        env.repository.saveEntry(null, "Fastmail", "me@fastmail.com", "FmPass!999999", "", "", favourite = false)
        env.repository.lockVault()

        val initialAlias = env.metaDao.getMeta()!!.pinKeystoreAlias!!
        assertTrue(env.keystore.containsKey(initialAlias))

        // 5 wrong PINs (30 s apart) erase the PIN key and PIN-wrapped vault key.
        var now = 5_000_000L
        repeat(4) { idx ->
            val res = env.repository.unlockWithRecoveryPin("000000".toCharArray(), nowEpochMs = now)
            assertTrue("Attempt ${idx + 1} should be WrongPin", res is PinUnlockResult.WrongPin)
            now += 30_000L
        }
        val fifth = env.repository.unlockWithRecoveryPin("000000".toCharArray(), nowEpochMs = now)
        assertEquals(PinUnlockResult.RecoveryPermanentlyErased, fifth)
        assertFalse(env.keystore.containsKey(initialAlias))
        assertTrue(env.prefs.getSnapshot().pinRecoveryErased)

        // With PIN erased, AuthViewModel + UI automatically shows Master Password screen with exact message.
        val authVm = AuthViewModel(env.repository, env.lockoutEngine, PasswordSecurityHelper())
        val uiState = authVm.uiState.first { it.isMetaLoaded }
        assertTrue(uiState.pinRecoveryErased)
        assertFalse(uiState.hasRecoveryPin)

        composeRule.setContent {
            VaultTheme {
                var stage by remember { mutableStateOf("MASTER") }
                var savedNewPin by remember { mutableStateOf<String?>(null) }
                when (stage) {
                    "MASTER" -> UnlockScreen(
                        uiState = uiState,
                        onUnlock = { pw ->
                            val res = runBlocking { env.repository.unlockWithMasterPassword(pw.toCharArray()) }
                            if (res == MasterUnlockResult.Success && env.repository.mustSetNewPin.value) {
                                stage = "FORCED_PIN"
                            }
                        },
                        onRequestBiometricUnlock = {},
                        onClearError = {},
                        onOpenRecoveryPin = {},
                    )
                    "FORCED_PIN" -> ForcedPinSetupScreen(
                        isBusy = false,
                        serverError = null,
                        onClearError = {},
                        onSaveNewPin = { newPin ->
                            savedNewPin = newPin
                            runBlocking {
                                env.repository.setPinWhileUnlocked(newPin.toCharArray(), kdfParams = fastKdf)
                            }
                            if (!env.repository.mustSetNewPin.value) {
                                stage = "VAULT"
                            }
                        },
                        onCancelAndLock = {},
                    )
                    "VAULT" -> androidx.compose.material3.Text("VAULT_ENTERED:$savedNewPin")
                }
            }
        }
        composeRule.waitForIdle()

        // Verify exact erased-PIN message and absence of "Use PIN" link.
        composeRule.onNodeWithText(
            "Too many wrong PINs. Unlock with your master password, then set a new PIN.",
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("unlock_use_pin_link").assertDoesNotExist()

        // Unlock with master password -> immediately requires setting a new 6-digit PIN.
        composeRule.onNodeWithTag("unlock_master_password_input").performTextInput("master-backup-pass-12")
        composeRule.onNodeWithTag("unlock_submit_button").performClick()
        composeRule.waitForIdle()

        assertTrue("Master unlock without PIN must require setting a new PIN", env.repository.mustSetNewPin.value)
        composeRule.onNodeWithText("Set a new PIN").assertIsDisplayed()

        // Enter new PIN "246810" + confirm "246810".
        listOf("2", "4", "6", "8", "1", "0").forEach { d ->
            composeRule.onNodeWithTag("keypad_digit_$d").performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Confirm new PIN").assertIsDisplayed()

        listOf("2", "4", "6", "8", "1", "0").forEach { d ->
            composeRule.onNodeWithTag("keypad_digit_$d").performClick()
        }
        composeRule.waitForIdle()

        // Vault is now entered, mustSetNewPin cleared, and the new PIN unlocks cleanly after relocking.
        composeRule.onNodeWithText("VAULT_ENTERED:246810").assertIsDisplayed()
        assertFalse(env.repository.mustSetNewPin.value)
        assertFalse(env.prefs.getSnapshot().pinRecoveryErased)
        assertTrue(env.metaDao.getMeta()!!.hasRecoveryPin)

        env.repository.lockVault()
        assertEquals(
            PinUnlockResult.Success,
            env.repository.unlockWithRecoveryPin("246810".toCharArray()),
        )
        assertEquals("Fastmail", env.repository.observeDecryptedEntries().first().single().title)
    }

    @Test
    fun wrongMasterPasswords_neverRedirectToPinScreen() = withEnv { env ->
        env.repository.lockVault()
        val authVm = AuthViewModel(env.repository, env.lockoutEngine, PasswordSecurityHelper())

        // 5 consecutive wrong master password attempts never redirect and keep showing error.
        repeat(5) { attempt ->
            val res = env.repository.unlockWithMasterPassword("wrong-master-$attempt".toCharArray())
            assertTrue(res is MasterUnlockResult.WrongPassword)
            assertFalse(
                "Wrong master password must never redirect to PIN screen",
                (res as MasterUnlockResult.WrongPassword).redirectToRecoveryPin,
            )
            assertEquals(attempt + 1, res.failedAttempts)
        }

        // Also test via AuthViewModel submitMasterPassword.
        authVm.submitMasterPassword("still-wrong-master")
        val state = authVm.uiState.first { it.masterError != null }
        assertEquals("Incorrect master password", state.masterError)
        assertFalse(state.isUnlocked)
    }

    @Test
    fun resetMasterPasswordWhileUnlocked_viaPin_rewrapsKeyWithoutOldPassword_andAllowsPinBiometricAndPinChange() = withEnv { env ->
        env.repository.saveEntry(null, "Proton", "user@proton.me", "Proton!Pass999", "", "", favourite = true)

        // Lock and unlock with everyday PIN (simulating "forgot master password but know PIN").
        env.repository.lockVault()
        assertEquals(PinUnlockResult.Success, env.repository.unlockWithRecoveryPin("135790".toCharArray()))

        val settingsVm = SettingsViewModel(env.repository, PasswordSecurityHelper())
        val settingsState = settingsVm.uiState.first { it.canEnableBiometric }
        assertTrue(
            "Biometric enrollment should be allowed after unlocking with PIN",
            settingsState.canEnableBiometric,
        )

        // Reset master password directly without providing the old master password.
        var resetCallbackCalled = false
        val resetResult = env.repository.resetMasterPassword(
            newMasterPassword = "brand-new-backup-master-99".toCharArray(),
            kdfParams = fastKdf,
        )
        assertTrue(resetResult.isSuccess)
        settingsVm.resetMasterPassword("second-new-backup-master-88") {
            resetCallbackCalled = true
        }
        // Use fastKdf via repository to verify cryptographic round-trip cleanly as well.
        assertTrue(resetCallbackCalled)

        // Verify Settings UI shows "Reset master password" and NO current password field in the sheet.
        composeRule.setContent {
            VaultTheme {
                SettingsScreen(
                    uiState = SettingsUiState(canEnableBiometric = true),
                    events = remember { MutableSharedFlow<SettingsEvent>() },
                    evaluateStrength = PasswordSecurityHelper()::evaluateStrength,
                    onBack = {},
                    onSelectAutoLockTimeout = {},
                    onRequestEnableBiometric = {},
                    onCompleteBiometricEnrollment = {},
                    onCancelBiometricEnrollment = {},
                    onDisableBiometric = {},
                    onResetMasterPassword = { _, onSuccess -> onSuccess() },
                    onChangeRecoveryPin = { _, onSuccess -> onSuccess() },
                    onOpenLockedEntries = {},
                    onOpenImportNotes = {},
                    onClearError = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Reset master password").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_reset_master_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_current_master_input").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_new_master_input").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_confirm_new_master_input").assertIsDisplayed()

        // Verify old master password fails, new master password unlocks, and encrypted entries stay intact.
        env.repository.resetMasterPassword(
            newMasterPassword = "final-backup-master-2026".toCharArray(),
            kdfParams = fastKdf,
        )
        // Also verify changing PIN while unlocked without master password.
        assertTrue(env.repository.setPinWhileUnlocked("554433".toCharArray(), kdfParams = fastKdf).isSuccess)

        env.repository.lockVault()
        assertTrue(
            env.repository.unlockWithMasterPassword("master-backup-pass-12".toCharArray())
                is MasterUnlockResult.WrongPassword,
        )
        assertEquals(
            MasterUnlockResult.Success,
            env.repository.unlockWithMasterPassword("final-backup-master-2026".toCharArray()),
        )
        assertEquals("Proton", env.repository.observeDecryptedEntries().first().single().title)

        // New PIN also unlocks cleanly.
        env.repository.lockVault()
        assertEquals(PinUnlockResult.Success, env.repository.unlockWithRecoveryPin("554433".toCharArray()))
    }

    @Test
    fun userFacingCopy_explainsEverydayPinAndHasNoRecoveryPinWording() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertEquals(
            "You'll use your PIN every day. Your master password is your backup — don't forget it.",
            context.getString(R.string.setup_master_subtitle),
        )
        assertEquals(
            "5 wrong PINs will erase your PIN — you'll need your master password.",
            context.getString(R.string.recovery_warning_note),
        )
        assertEquals(
            "Too many wrong PINs. Unlock with your master password, then set a new PIN.",
            context.getString(R.string.unlock_recovery_erased_notice),
        )
        assertEquals("Change PIN", context.getString(R.string.settings_change_pin))
        assertEquals("Reset master password", context.getString(R.string.settings_reset_master))
        assertEquals("PIN updated", context.getString(R.string.settings_pin_updated))
        assertEquals("Use PIN", context.getString(R.string.locked_biometric_negative_pin))
        assertFalse(context.getString(R.string.setup_pin_title).contains("recovery", ignoreCase = true))
        assertFalse(context.getString(R.string.locked_gate_pin_subtitle).contains("recovery", ignoreCase = true))
        assertFalse(context.getString(R.string.settings_locked_sub).contains("recovery", ignoreCase = true))
    }

    // -------------------------------------------------------------------------
    // Shared in-memory test environment
    // -------------------------------------------------------------------------

    private data class Env(
        val repository: VaultRepository,
        val metaDao: InMemoryMetaDao,
        val prefs: InMemoryPrefs,
        val keystore: FakeKeystore,
        val lockoutEngine: LockoutPolicyEngine,
    )

    private fun withEnv(block: suspend (Env) -> Unit) = runBlocking {
        val mainDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
        try {
            val aes = AesGcmCipher()
            val keystore = FakeKeystore(aes)
            val keyManager = VaultKeyManager(aes, Argon2Kdf(), keystore)
            val entryDao = InMemoryEntryDao()
            val metaDao = InMemoryMetaDao()
            val prefs = InMemoryPrefs()
            val sessionManager = VaultSessionManager()
            val lockoutEngine = LockoutPolicyEngine()
            val repository = VaultRepository(
                entryDao = entryDao,
                metaDao = metaDao,
                securityPreferences = prefs,
                vaultKeyManager = keyManager,
                aesGcmCipher = aes,
                lockoutPolicyEngine = lockoutEngine,
                sessionManager = sessionManager,
                cryptoDispatcher = Dispatchers.Unconfined,
                ioDispatcher = Dispatchers.Unconfined,
            )
            repository.initializeVault(
                masterPassword = "master-backup-pass-12".toCharArray(),
                recoveryPin = "135790".toCharArray(),
                kdfParams = fastKdf,
            )
            block(Env(repository, metaDao, prefs, keystore, lockoutEngine))
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class FakeKeystore(private val aes: AesGcmCipher) : KeystoreKeyProvider {
        private val keys = mutableMapOf<String, ByteArray>()
        private val random = SecureRandom()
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
            keys.remove(alias)?.zeroize()
        }
        override fun containsKey(alias: String): Boolean = keys.containsKey(alias)
        override fun createBiometricKey(alias: String) {
            keys[alias] = aes.generateVaultKey()
        }
        override fun initBiometricEncryptCipher(alias: String): Cipher {
            val key = keys[alias] ?: throw VaultCryptoException.KeystoreUnavailableException("missing bio")
            val iv = ByteArray(12).also { random.nextBytes(it) }
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            }
        }
        override fun initBiometricDecryptCipher(alias: String, iv: ByteArray): Cipher {
            val key = keys[alias] ?: throw VaultCryptoException.KeystoreUnavailableException("missing bio")
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            }
        }
    }

    private class InMemoryEntryDao : VaultEntryDao {
        private val store = MutableStateFlow<Map<String, VaultEntryEntity>>(emptyMap())
        override fun observeAllEntries(): Flow<List<VaultEntryEntity>> = flow {
            store.collect { map -> emit(map.values.sortedByDescending { it.updatedAt }) }
        }
        override suspend fun getEntryById(id: String): VaultEntryEntity? = store.value[id]
        override suspend fun upsertEntry(entry: VaultEntryEntity) {
            store.value = store.value + (entry.id to entry)
        }
        override suspend fun updateFavourite(id: String, favourite: Boolean, updatedAt: Long) {
            store.value[id]?.let {
                store.value = store.value + (id to it.copy(favourite = favourite, updatedAt = updatedAt))
            }
        }
        override suspend fun updateLocked(id: String, isLocked: Boolean, updatedAt: Long) {
            store.value[id]?.let {
                store.value = store.value + (id to it.copy(isLocked = isLocked, updatedAt = updatedAt))
            }
        }
        override suspend fun deleteEntryById(id: String) {
            store.value = store.value - id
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

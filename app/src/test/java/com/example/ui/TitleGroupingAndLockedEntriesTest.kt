package com.example.ui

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
import com.example.core.crypto.zeroize
import com.example.core.importnotes.NoteAccountParser
import com.example.core.importnotes.VolatileShareBuffer
import com.example.core.security.SecureClipboardManager
import com.example.data.local.VaultEntryDao
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VaultMetaDao
import com.example.data.local.VaultMetaEntity
import com.example.data.preferences.SecurityPreferences
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.BiometricUnlockPrepareResult
import com.example.data.repository.BiometricUnlockResult
import com.example.data.repository.LockedGatePinResult
import com.example.data.repository.PinUnlockResult
import com.example.data.repository.VaultRepository
import com.example.ui.importnotes.ImportNotesViewModel
import com.example.ui.locked.LockedEntriesViewModel
import com.example.ui.vault.VaultListItem
import com.example.ui.vault.VaultViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
class TitleGroupingAndLockedEntriesTest {

    private val fastKdf = KdfParams(
        memoryKb = 1024,
        iterations = 1,
        parallelism = 1,
    )

    // -------------------------------------------------------------------------
    // Title grouping tests
    // -------------------------------------------------------------------------

    @Test
    fun titleGrouping_mergesCaseInsensitiveTrimmedTitles_keepsSingleRowsFavouritesAndAlphabeticalOrder() = withTestEnv { env ->
        env.repository.saveEntry(null, "Zebra", "z@zebra.com", "PassZ!111111", "", "", favourite = true)
        env.repository.saveEntry(null, "Google", "charlie@gmail.com", "PassG1!11111", "", "", favourite = false)
        env.repository.saveEntry(null, "google ", "alice@gmail.com", "PassG2!11111", "", "", favourite = true)
        env.repository.saveEntry(null, "GOOGLE", "bob@gmail.com", "PassG3!11111", "", "", favourite = false)
        env.repository.saveEntry(null, "Amazon", "shop@amazon.com", "PassA!111111", "", "", favourite = false)

        val state = env.vaultVm.uiState.value

        // Favourites remain individual rows in alphabetical order
        assertEquals(listOf("google", "Zebra"), state.favourites.map { it.title })
        assertEquals(listOf("alice@gmail.com", "z@zebra.com"), state.favourites.map { it.username })

        // All items are in alphabetical order: Amazon (single), Google (group of 3), Zebra (single)
        assertEquals(3, state.groupedAllItems.size)
        val amazon = state.groupedAllItems[0] as VaultListItem.Single
        assertEquals("Amazon", amazon.entry.title)

        val googleGroup = state.groupedAllItems[1] as VaultListItem.Group
        assertEquals("google", googleGroup.normalizedKey)
        assertEquals(3, googleGroup.entries.size)
        assertEquals(
            listOf("alice@gmail.com", "bob@gmail.com", "charlie@gmail.com"),
            googleGroup.entries.map { it.username },
        )

        val zebra = state.groupedAllItems[2] as VaultListItem.Single
        assertEquals("Zebra", zebra.entry.title)
    }

    @Test
    fun titleGrouping_searchAutoExpandsOnlyMatchingGroups_andFindsAccountsInsideGroups() = withTestEnv { env ->
        env.repository.saveEntry(null, "Google", "alice@gmail.com", "Pass1!111111", "", "", favourite = false)
        env.repository.saveEntry(null, "google", "bob@gmail.com", "Pass2!111111", "", "", favourite = false)
        env.repository.saveEntry(null, "GitHub", "dev1@github.com", "Pass3!111111", "", "", favourite = false)
        env.repository.saveEntry(null, "GITHUB", "dev2@github.com", "Pass4!111111", "", "", favourite = false)

        // Initially collapsed
        assertTrue(env.vaultVm.uiState.value.expandedGroupKeys.isEmpty())

        // Manually expand GitHub, then search "google" -> only matching "google" group is auto-expanded
        env.vaultVm.toggleGroupExpanded("github")
        assertEquals(setOf("github"), env.vaultVm.uiState.value.expandedGroupKeys)

        env.vaultVm.updateSearchQuery("google")
        val googleSearchState = env.vaultVm.uiState.value
        assertEquals(1, googleSearchState.groupedAllItems.size)
        assertTrue(googleSearchState.groupedAllItems.single() is VaultListItem.Group)
        assertEquals(setOf("google"), googleSearchState.expandedGroupKeys)
        assertFalse("Non-matching github group must not be expanded in search", "github" in googleSearchState.expandedGroupKeys)

        // Searching by an account username inside a group finds that account
        env.vaultVm.updateSearchQuery("alice@gmail.com")
        val accountSearch = env.vaultVm.uiState.value
        assertEquals(1, accountSearch.groupedAllItems.size)
        val matched = accountSearch.groupedAllItems.single() as VaultListItem.Single
        assertEquals("alice@gmail.com", matched.entry.username)

        // Clearing search restores prior manual expansion state
        env.vaultVm.clearSearch()
        assertEquals(setOf("github"), env.vaultVm.uiState.value.expandedGroupKeys)
    }

    // -------------------------------------------------------------------------
    // Locked entries tests
    // -------------------------------------------------------------------------

    @Test
    fun lockingEntry_hidesFromHomeListSearchGroupsAndCounts_andShowsOnlyInLockedListWithGroupingAndSearch() = withTestEnv { env ->
        val bank1 = env.repository.saveEntry(null, "Bank", "checking@bank.com", "BankPass!111", "", "", favourite = true)
        val bank2 = env.repository.saveEntry(null, "bank ", "savings@bank.com", "BankPass!222", "", "", favourite = false)
        val mail = env.repository.saveEntry(null, "Mail", "me@mail.com", "MailPass!333", "", "", favourite = false)
        val secret = env.repository.saveEntry(null, "Crypto", "cold@wallet.io", "ColdPass!444", "", "", favourite = false)

        // Lock both Bank entries and Crypto via VaultViewModel
        env.vaultVm.lockEntry(bank1.id)
        env.vaultVm.lockEntry(bank2.id)
        env.vaultVm.lockEntry(secret.id)

        // Home list hides all locked entries from counts, favourites, groups, and search
        val homeState = env.vaultVm.uiState.value
        assertEquals(1, homeState.allEntriesCount)
        assertTrue(homeState.favourites.isEmpty())
        assertEquals(setOf(mail.id), homeState.entriesById.keys)
        assertEquals(1, homeState.groupedAllItems.size)

        env.vaultVm.updateSearchQuery("Bank")
        assertTrue(env.vaultVm.uiState.value.groupedAllItems.isEmpty())
        env.vaultVm.updateSearchQuery("cold@wallet.io")
        assertTrue(env.vaultVm.uiState.value.groupedAllItems.isEmpty())
        env.vaultVm.clearSearch()

        // Locked list stays empty while gate is locked
        assertFalse(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        assertEquals(0, env.lockedVm.uiState.value.allLockedCount)
        assertTrue(env.lockedVm.uiState.value.entriesById.isEmpty())
        assertTrue(env.lockedVm.uiState.value.groupedAllItems.isEmpty())

        // Unlock Locked list with recovery PIN -> shows only locked entries with identical grouping & search
        env.lockedVm.submitRecoveryPin("135790")
        val lockedState = env.lockedVm.uiState.value
        assertTrue(lockedState.isHiddenAreaUnlocked)
        assertEquals(3, lockedState.allLockedCount)
        assertEquals(listOf(bank1.id), lockedState.favourites.map { it.id })
        assertEquals(2, lockedState.groupedAllItems.size)

        val bankGroup = lockedState.groupedAllItems[0] as VaultListItem.Group
        assertEquals("bank", bankGroup.normalizedKey)
        assertEquals(2, bankGroup.entries.size)
        val cryptoSingle = lockedState.groupedAllItems[1] as VaultListItem.Single
        assertEquals(secret.id, cryptoSingle.entry.id)

        // Search inside Locked list auto-expands matching group and finds account inside group
        env.lockedVm.updateSearchQuery("bank")
        assertEquals(setOf("bank"), env.lockedVm.uiState.value.expandedGroupKeys)
        env.lockedVm.updateSearchQuery("savings@bank.com")
        val subMatch = env.lockedVm.uiState.value.groupedAllItems.single() as VaultListItem.Single
        assertEquals(bank2.id, subMatch.entry.id)
    }

    @Test
    fun correctRecoveryPin_opensLockedList_andDoesNotSetMustResetMasterPassword() = withTestEnv { env ->
        assertFalse(env.repository.mustResetMasterPassword.value)
        assertFalse(env.lockedVm.uiState.value.isHiddenAreaUnlocked)

        env.lockedVm.submitRecoveryPin("135790")

        assertTrue(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        assertFalse(
            "Valid recovery PIN for Locked entries must NOT force a master password reset",
            env.repository.mustResetMasterPassword.value,
        )
    }

    @Test
    fun wrongPinsOnLockedScreen_shareCounterWithRecoveryPin_wait30s_and5thErasesKey() = withTestEnv { env ->
        val initialAlias = env.metaDao.getMeta()!!.pinKeystoreAlias!!
        assertTrue(env.keystore.containsKey(initialAlias))
        var now = 2_000_000L

        // Attempt 1 wrong on Locked screen -> 4 attempts left, 30 s cooldown
        val r1 = env.repository.verifyRecoveryPinForLockedEntries("000000".toCharArray(), nowEpochMs = now)
        assertEquals(
            LockedGatePinResult.WrongPin(
                remainingAttempts = 4,
                lockoutUntilEpochMs = now + 30_000L,
                waitDurationSeconds = 30L,
            ),
            r1,
        )
        assertEquals(4, env.lockedVm.uiState.value.pinAttemptsRemaining)

        // Cooldown is shared with Recovery PIN screen and Locked screen alike
        assertEquals(
            LockedGatePinResult.LockedOut(remainingSeconds = 20L),
            env.repository.verifyRecoveryPinForLockedEntries("135790".toCharArray(), nowEpochMs = now + 10_000L),
        )
        assertEquals(
            PinUnlockResult.LockedOut(remainingSeconds = 20L),
            env.repository.unlockWithRecoveryPin("135790".toCharArray(), nowEpochMs = now + 10_000L),
        )

        // Attempt 2 wrong on Recovery PIN screen (after 30s) -> shared counter advances to 3 left
        now += 30_000L
        val r2 = env.repository.unlockWithRecoveryPin("000000".toCharArray(), nowEpochMs = now)
        assertEquals(
            PinUnlockResult.WrongPin(
                remainingAttempts = 3,
                lockoutUntilEpochMs = now + 30_000L,
                waitDurationSeconds = 30L,
            ),
            r2,
        )
        assertEquals(3, env.lockedVm.uiState.value.pinAttemptsRemaining)

        // Attempt 3 wrong on Locked screen -> 2 left
        now += 30_000L
        val r3 = env.repository.verifyRecoveryPinForLockedEntries("000000".toCharArray(), nowEpochMs = now)
        assertEquals(
            LockedGatePinResult.WrongPin(
                remainingAttempts = 2,
                lockoutUntilEpochMs = now + 30_000L,
                waitDurationSeconds = 30L,
            ),
            r3,
        )
        assertEquals(2, env.lockedVm.uiState.value.pinAttemptsRemaining)

        // Attempt 4 wrong on Locked screen -> 1 left
        now += 30_000L
        val r4 = env.repository.verifyRecoveryPinForLockedEntries("000000".toCharArray(), nowEpochMs = now)
        assertEquals(
            LockedGatePinResult.WrongPin(
                remainingAttempts = 1,
                lockoutUntilEpochMs = now + 30_000L,
                waitDurationSeconds = 30L,
            ),
            r4,
        )
        assertEquals(1, env.lockedVm.uiState.value.pinAttemptsRemaining)

        // Attempt 5 wrong on Locked screen -> permanently erases recovery key!
        now += 30_000L
        val r5 = env.repository.verifyRecoveryPinForLockedEntries("000000".toCharArray(), nowEpochMs = now)
        assertEquals(LockedGatePinResult.RecoveryPermanentlyErased, r5)
        assertFalse(env.keystore.containsKey(initialAlias))
        assertFalse(env.metaDao.getMeta()!!.hasRecoveryPin)
        assertNull(env.metaDao.getMeta()!!.pinKeystoreAlias)
        assertTrue(env.prefs.getSnapshot().pinRecoveryErased)
        assertTrue(env.lockedVm.uiState.value.useMasterPasswordFallback)
    }

    @Test
    fun afterRecoveryPinErasedOrNeverSet_lockedScreenUsesMasterPasswordFallback() = withTestEnv { env ->
        // Case 1: Recovery PIN erased after 5 wrong attempts
        var now = 3_000_000L
        repeat(5) {
            env.repository.verifyRecoveryPinForLockedEntries("999999".toCharArray(), nowEpochMs = now)
            now += 30_000L
        }
        assertTrue(env.lockedVm.uiState.value.useMasterPasswordFallback)

        // Wrong master password keeps Locked closed and sets error
        env.lockedVm.submitMasterPassword("wrong-master-password")
        assertFalse(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        assertEquals("Incorrect master password", env.lockedVm.uiState.value.masterError)

        // Correct master password opens Locked list
        env.lockedVm.submitMasterPassword("master-test-password-12")
        assertTrue(env.lockedVm.uiState.value.isHiddenAreaUnlocked)

        // Case 2: Recovery PIN never set (pinRecoveryErased == false, hasRecoveryPin == false)
        env.lockedVm.lockHiddenArea()
        val currentMeta = env.metaDao.getMeta()!!
        env.metaDao.upsertMeta(
            currentMeta.copy(
                pinSalt = null,
                pinKdfMemoryKb = null,
                pinKdfIterations = null,
                pinKdfParallelism = null,
                pinKdfVersion = null,
                pinOuterIv = null,
                pinOuterCiphertext = null,
                pinKeystoreAlias = null,
            ),
        )
        env.prefs.markPinRecoveryRestored()
        assertFalse(env.prefs.getSnapshot().pinRecoveryErased)
        assertFalse(env.lockedVm.uiState.value.hasRecoveryPin)
        assertTrue(env.lockedVm.uiState.value.useMasterPasswordFallback)

        env.lockedVm.submitMasterPassword("master-test-password-12")
        assertTrue(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
    }

    @Test
    fun fingerprintForLockedEntries_offByDefault_unavailableWhenBiometricDisabled_andWorksWhenEnabled() = withTestEnv { env ->
        // Default off, and main biometric unlock is disabled
        assertFalse(env.lockedVm.uiState.value.isBiometricEnabled)
        assertFalse(env.lockedVm.uiState.value.allowBiometricForLockedEntries)
        assertFalse(env.lockedVm.uiState.value.canUseBiometricForLocked)

        // Cannot turn on when main biometric unlock is disabled
        env.lockedVm.setAllowBiometricForLocked(true)
        assertFalse(env.lockedVm.uiState.value.allowBiometricForLockedEntries)
        assertFalse(env.lockedVm.uiState.value.canUseBiometricForLocked)

        // Enable main biometric unlock -> Locked fingerprint toggle STILL defaults to off
        val enrollCipher = env.repository.prepareBiometricEnrollment().getOrThrow()
        assertTrue(env.repository.completeBiometricEnrollment(enrollCipher).isSuccess)
        assertTrue(env.lockedVm.uiState.value.isBiometricEnabled)
        assertFalse(env.lockedVm.uiState.value.allowBiometricForLockedEntries)
        assertFalse(env.lockedVm.uiState.value.canUseBiometricForLocked)

        // Turn on Locked fingerprint toggle -> now available and unlocks Locked list cleanly
        env.lockedVm.setAllowBiometricForLocked(true)
        assertTrue(env.lockedVm.uiState.value.allowBiometricForLockedEntries)
        assertTrue(env.lockedVm.uiState.value.canUseBiometricForLocked)

        val prep = env.repository.prepareBiometricForLockedEntries()
        assertTrue(prep is BiometricUnlockPrepareResult.Ready)
        val result = env.repository.completeBiometricForLockedEntries((prep as BiometricUnlockPrepareResult.Ready).cipher)
        assertEquals(BiometricUnlockResult.Success, result)

        // Disabling main biometric unlock also resets allowBiometricForLockedEntries to false
        env.repository.disableBiometricUnlock()
        assertFalse(env.lockedVm.uiState.value.isBiometricEnabled)
        assertFalse(env.lockedVm.uiState.value.allowBiometricForLockedEntries)
        assertFalse(env.lockedVm.uiState.value.canUseBiometricForLocked)
    }

    @Test
    fun moveBackToHomeList_makesEntryVisibleOnHomeListAgain() = withTestEnv { env ->
        val entry = env.repository.saveEntry(null, "Brokerage", "trader@broker.com", "BrokerPass!99", "", "", favourite = false)
        env.vaultVm.lockEntry(entry.id)
        assertEquals(0, env.vaultVm.uiState.value.allEntriesCount)

        env.lockedVm.submitRecoveryPin("135790")
        assertEquals(1, env.lockedVm.uiState.value.allLockedCount)

        var callbackInvoked = false
        env.lockedVm.unlockEntry(entry.id) { callbackInvoked = true }

        assertTrue(callbackInvoked)
        assertEquals(0, env.lockedVm.uiState.value.allLockedCount)
        assertEquals(1, env.vaultVm.uiState.value.allEntriesCount)
        assertEquals("Brokerage", env.vaultVm.uiState.value.entriesById[entry.id]?.title)
        assertFalse(env.vaultVm.uiState.value.entriesById[entry.id]!!.isLocked)
    }

    @Test
    fun lockedList_relocksOnLeavingScreen_andOnAppLock() = withTestEnv { env ->
        val entry = env.repository.saveEntry(null, "Private", "me@private.org", "PrivatePass!1", "", "", favourite = false)
        env.vaultVm.lockEntry(entry.id)

        // Open Locked list -> visible
        env.lockedVm.submitRecoveryPin("135790")
        env.lockedVm.updateSearchQuery("Private")
        assertTrue(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        assertEquals(1, env.lockedVm.uiState.value.allLockedCount)

        // Leaving Locked screen immediately re-locks and clears search/entries
        env.lockedVm.lockHiddenArea()
        assertFalse(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        assertEquals(0, env.lockedVm.uiState.value.allLockedCount)
        assertTrue(env.lockedVm.uiState.value.entriesById.isEmpty())
        assertEquals("", env.lockedVm.uiState.value.searchQuery)

        // Re-open Locked list, then lock the app -> immediately re-locks Locked list
        env.lockedVm.submitRecoveryPin("135790")
        assertTrue(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        env.repository.lockVault()
        assertFalse(env.lockedVm.uiState.value.isHiddenAreaUnlocked)
        assertEquals(0, env.lockedVm.uiState.value.allLockedCount)
        assertTrue(env.lockedVm.uiState.value.entriesById.isEmpty())
    }

    @Test
    fun importDuplicateDetection_stillMatchesLockedEntries() = withTestEnv { env ->
        val hidden = env.repository.saveEntry(
            existingId = null,
            title = "GitHub",
            username = "alice@example.com",
            password = "ExistingSecret!1",
            url = "",
            notes = "",
            favourite = false,
        )
        env.vaultVm.lockEntry(hidden.id)

        // Confirm it is hidden from Home list
        assertEquals(0, env.vaultVm.uiState.value.allEntriesCount)

        // Import note containing the same title + username must still be flagged as a duplicate
        val shareBuffer = VolatileShareBuffer()
        val importVm = ImportNotesViewModel(
            repository = env.repository,
            parser = NoteAccountParser(),
            volatileShareBuffer = shareBuffer,
        )
        shareBuffer.stage(
            subject = "github",
            body = "ALICE@EXAMPLE.COM\nNewImportedPass!9",
        )

        val draft = importVm.uiState.value.drafts.single()
        assertTrue("Import duplicate check must still match locked entries", draft.isDuplicate)
        assertFalse("Matched duplicate of locked entry must be unchecked by default", draft.selected)
    }

    // -------------------------------------------------------------------------
    // Shared pure-JVM test environment
    // -------------------------------------------------------------------------

    private data class TestEnv(
        val repository: VaultRepository,
        val entryDao: InMemoryEntryDao,
        val metaDao: InMemoryMetaDao,
        val prefs: InMemoryPrefs,
        val keystore: FakeKeystore,
        val sessionManager: VaultSessionManager,
        val vaultVm: VaultViewModel,
        val lockedVm: LockedEntriesViewModel,
    )

    private fun withTestEnv(block: suspend (TestEnv) -> Unit) = runBlocking {
        val mainDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
        val appScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val vmStore = ViewModelStore()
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
                masterPassword = "master-test-password-12".toCharArray(),
                recoveryPin = "135790".toCharArray(),
                kdfParams = fastKdf,
            )

            val clipboard = SecureClipboardManager(
                context = android.content.ContextWrapper(null),
                appScope = appScope,
            )
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return when (modelClass) {
                        VaultViewModel::class.java ->
                            VaultViewModel(repository, PasswordSecurityHelper(), clipboard) as T
                        LockedEntriesViewModel::class.java ->
                            LockedEntriesViewModel(repository, lockoutEngine, PasswordSecurityHelper(), clipboard) as T
                        else -> error("Unexpected $modelClass")
                    }
                }
            }
            val vaultVm = ViewModelProvider(vmStore, factory)[VaultViewModel::class.java]
            val lockedVm = ViewModelProvider(vmStore, factory)[LockedEntriesViewModel::class.java]

            block(
                TestEnv(
                    repository = repository,
                    entryDao = entryDao,
                    metaDao = metaDao,
                    prefs = prefs,
                    keystore = keystore,
                    sessionManager = sessionManager,
                    vaultVm = vaultVm,
                    lockedVm = lockedVm,
                ),
            )
        } finally {
            vmStore.clear()
            appScope.cancel()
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

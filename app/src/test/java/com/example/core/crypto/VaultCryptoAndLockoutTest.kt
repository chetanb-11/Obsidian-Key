package com.example.core.crypto

import com.example.core.security.SecureClipboardManager
import com.example.data.local.VaultEntryDao
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VaultMetaDao
import com.example.data.local.VaultMetaEntity
import com.example.data.preferences.SecurityPreferences
import com.example.data.preferences.SecurityPrefsState
import com.example.data.repository.BiometricUnlockPrepareResult
import com.example.data.repository.BiometricUnlockResult
import com.example.data.repository.MasterUnlockResult
import com.example.data.repository.PinUnlockResult
import com.example.data.repository.VaultRepository
import com.example.ui.vault.VaultViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
class VaultCryptoAndLockoutTest {

    // Fast Argon2id params for multi-step lockout/repository tests; production 64 MB params are
    // also explicitly verified in a dedicated round-trip test below.
    private val fastTestKdfParams = KdfParams(
        memoryKb = 1024,
        iterations = 1,
        parallelism = 1,
    )

    @Test
    fun aesGcmFieldEncryptDecryptRoundTrip_bindsAadAndDetectsTampering() {
        val cipher = AesGcmCipher()
        val vaultKey = cipher.generateVaultKey()
        val secret = "s3cr3t-p@ssw0rd-日本語"
        val aad = "entry-uuid-1:password"

        val blob1 = cipher.encryptField(vaultKey, secret, aad)
        val blob2 = cipher.encryptField(vaultKey, secret, aad)

        // Random 12-byte IV per encryption guarantees distinct ciphertexts for identical input.
        assertFalse(blob1.contentEquals(blob2))
        assertEquals(secret, cipher.decryptField(vaultKey, blob1, aad))
        assertEquals(secret, cipher.decryptField(vaultKey, blob2, aad))

        // Swapping field name in AAD must fail GCM authentication.
        try {
            cipher.decryptField(vaultKey, blob1, "entry-uuid-1:username")
            fail("Expected AuthenticationFailedException for mismatched field AAD")
        } catch (_: VaultCryptoException.AuthenticationFailedException) {
            // Expected
        }

        // Swapping entry UUID in AAD must fail GCM authentication.
        try {
            cipher.decryptField(vaultKey, blob1, "entry-uuid-2:password")
            fail("Expected AuthenticationFailedException for mismatched entryId AAD")
        } catch (_: VaultCryptoException.AuthenticationFailedException) {
            // Expected
        }

        // Flipping a single ciphertext bit must fail GCM authentication.
        val tampered = blob1.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        try {
            cipher.decryptField(vaultKey, tampered, aad)
            fail("Expected AuthenticationFailedException for tampered ciphertext")
        } catch (_: VaultCryptoException.AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun repositoryFieldAad_preventsCrossFieldCiphertextSwapping() = runTest {
        val env = createTestRepositoryEnv()
        env.repository.initializeVault(
            masterPassword = "correct-master-123".toCharArray(),
            recoveryPin = "135790".toCharArray(),
            kdfParams = fastTestKdfParams,
        )

        val saved = env.repository.saveEntry(
            existingId = null,
            title = "Bank",
            username = "alice",
            password = "SuperSecretPassword!99",
            url = "https://bank.example",
            notes = "Checking",
            favourite = false,
        )

        // Swap encryptedUsername and encryptedPassword in storage: AAD ("id:username" vs "id:password")
        // must reject the swapped ciphertext.
        val raw = env.entryDao.getEntryById(saved.id)!!
        env.entryDao.upsertEntry(
            raw.copy(
                encryptedUsername = raw.encryptedPassword,
                encryptedPassword = raw.encryptedUsername,
            ),
        )

        try {
            env.repository.observeDecryptedEntries().first()
            fail("Expected AuthenticationFailedException when fields are swapped in Room")
        } catch (_: VaultCryptoException.AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun masterPasswordWrapUnwrap_withFull64MbArgon2id_roundTripAndWrongPasswordFails() {
        val aes = AesGcmCipher()
        val kdf = Argon2Kdf()
        val keystore = FakeKeystoreKeyProvider(aes)
        val keyManager = VaultKeyManager(aes, kdf, keystore)

        val vaultKey = keyManager.generateVaultKey()
        val wrapped = keyManager.wrapWithMasterPassword(
            vaultKey = vaultKey,
            masterPassword = "correct-horse-battery-staple".toCharArray(),
            kdfParams = KdfParams(), // Full 64 MB, 3 iterations, parallelism 1
        )

        val unwrapped = keyManager.unwrapWithMasterPassword(
            wrapped = wrapped,
            masterPassword = "correct-horse-battery-staple".toCharArray(),
        )
        assertArrayEquals(vaultKey, unwrapped)

        try {
            keyManager.unwrapWithMasterPassword(
                wrapped = wrapped,
                masterPassword = "wrong-horse-battery-staple".toCharArray(),
            )
            fail("Expected AuthenticationFailedException for wrong master password")
        } catch (_: VaultCryptoException.AuthenticationFailedException) {
            // Expected
        }
    }

    @Test
    fun recoveryPinDoubleWrap_innerIsPinKey_outerIsKeystoreKey_andUnwrapOrderVerified() {
        val aes = AesGcmCipher()
        val kdf = Argon2Kdf()
        val keystore = FakeKeystoreKeyProvider(aes)
        val keyManager = VaultKeyManager(aes, kdf, keystore)

        val vaultKey = keyManager.generateVaultKey()
        val wrappedPin = keyManager.wrapWithRecoveryPin(
            vaultKey = vaultKey,
            pin = "482916".toCharArray(),
            kdfParams = fastTestKdfParams,
        )

        assertTrue(keystore.containsKey(wrappedPin.keystoreAlias))

        // Verify OUTER layer is Android Keystore: decrypting outerWrappedKey directly with Keystore
        // succeeds and yields the inner AES-GCM blob encrypted by the Argon2id PIN key.
        val innerPacked = keystore.decryptWithRecoveryKey(
            alias = wrappedPin.keystoreAlias,
            blob = wrappedPin.outerWrappedKey,
        )
        val innerBlob = EncryptedBlob.unpack(innerPacked)
        val expectedPinKek = kdf.deriveKey("482916".toCharArray(), wrappedPin.salt, fastTestKdfParams)
        assertArrayEquals(vaultKey, aes.decrypt(expectedPinKek, innerBlob))

        // Full unwrap with correct PIN succeeds.
        val recovered = keyManager.unwrapWithRecoveryPin(wrappedPin, "482916".toCharArray())
        assertArrayEquals(vaultKey, recovered)

        // Wrong PIN passes outer Keystore decrypt, then fails inner AES-GCM tag check.
        keystore.events.clear()
        try {
            keyManager.unwrapWithRecoveryPin(wrappedPin, "000000".toCharArray())
            fail("Expected AuthenticationFailedException for wrong recovery PIN")
        } catch (_: VaultCryptoException.AuthenticationFailedException) {
            assertEquals(listOf("decrypt:${wrappedPin.keystoreAlias}"), keystore.events)
        }

        // Deleting the outer Keystore key fails immediately on Keystore decrypt.
        keyManager.permanentlyEraseRecoveryKey(wrappedPin.keystoreAlias)
        assertFalse(keystore.containsKey(wrappedPin.keystoreAlias))
        try {
            keyManager.unwrapWithRecoveryPin(wrappedPin, "482916".toCharArray())
            fail("Expected KeystoreUnavailableException after Keystore key deletion")
        } catch (_: VaultCryptoException.KeystoreUnavailableException) {
            // Expected
        }
    }

    @Test
    fun changeRecoveryPin_persistsNewMetaBeforeDeletingOldKeystoreKey_andPreservesOldOnDbFailure() = runTest {
        val sharedEvents = mutableListOf<String>()
        val env = createTestRepositoryEnv(sharedEventLog = sharedEvents)
        env.repository.initializeVault(
            masterPassword = "correct-master-123".toCharArray(),
            recoveryPin = "111222".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        val oldAlias = env.metaDao.getMeta()!!.pinKeystoreAlias!!
        sharedEvents.clear()

        // 1. Happy path: DB upsert MUST occur before old Keystore key deletion.
        val result = env.repository.changeRecoveryPin(
            currentMasterPassword = "correct-master-123".toCharArray(),
            newPin = "333444".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        assertTrue(result.isSuccess)
        val newAlias = env.metaDao.getMeta()!!.pinKeystoreAlias!!
        assertNotEquals(oldAlias, newAlias)
        assertFalse(env.keystore.containsKey(oldAlias))
        assertTrue(env.keystore.containsKey(newAlias))

        val upsertIndex = sharedEvents.indexOf("db:upsertMeta:$newAlias")
        val deleteOldIndex = sharedEvents.indexOf("keystore:delete:$oldAlias")
        assertTrue("Expected DB upsert event", upsertIndex >= 0)
        assertTrue("Expected old key delete event", deleteOldIndex >= 0)
        assertTrue("DB upsert must happen BEFORE deleting old Keystore key", upsertIndex < deleteOldIndex)

        // 2. DB failure path: if upsertMeta fails, old Keystore key MUST remain intact!
        env.metaDao.failNextUpsert = true
        try {
            env.repository.changeRecoveryPin(
                currentMasterPassword = "correct-master-123".toCharArray(),
                newPin = "555666".toCharArray(),
                kdfParams = fastTestKdfParams,
            )
            fail("Expected RuntimeException when DB write fails")
        } catch (_: RuntimeException) {
            // Expected
        }
        assertTrue("Old Keystore key must survive failed DB commit", env.keystore.containsKey(newAlias))
        assertEquals(newAlias, env.metaDao.getMeta()!!.pinKeystoreAlias)

        // Verify previous PIN ("333444") still unlocks cleanly after the aborted rotation.
        env.repository.lockVault()
        assertEquals(
            PinUnlockResult.Success,
            env.repository.unlockWithRecoveryPin("333444".toCharArray()),
        )
    }

    @Test
    fun wrongMasterPasswords_neverRedirectToPin_andResetCountOnUnlock() = runTest {
        val env = createTestRepositoryEnv()
        env.repository.initializeVault(
            masterPassword = "correct-master-123".toCharArray(),
            recoveryPin = "135790".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        env.repository.lockVault()

        for (attempt in 1..4) {
            val result = env.repository.unlockWithMasterPassword("wrong-password-$attempt".toCharArray())
            assertEquals(
                MasterUnlockResult.WrongPassword(failedAttempts = attempt, redirectToRecoveryPin = false),
                result,
            )
        }

        val success = env.repository.unlockWithMasterPassword("correct-master-123".toCharArray())
        assertEquals(MasterUnlockResult.Success, success)
        assertEquals(0, env.prefs.getSnapshot().masterFailedAttempts)
    }

    @Test
    fun fiveWrongPins_waits30SecondsOnAttempts1To4_andPermanentlyErasesOnAttempt5() = runTest {
        val env = createTestRepositoryEnv()
        env.repository.initializeVault(
            masterPassword = "correct-master-123".toCharArray(),
            recoveryPin = "246810".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        val initialAlias = env.metaDao.getMeta()!!.pinKeystoreAlias!!
        assertTrue(env.keystore.containsKey(initialAlias))
        env.repository.lockVault()

        var now = 1_000_000L

        for (attempt in 1..4) {
            val expectedRemaining = 5 - attempt
            val result = env.repository.unlockWithRecoveryPin("999999".toCharArray(), nowEpochMs = now)
            assertEquals(
                PinUnlockResult.WrongPin(
                    remainingAttempts = expectedRemaining,
                    lockoutUntilEpochMs = now + 30_000L,
                    waitDurationSeconds = 30L,
                ),
                result,
            )

            val blocked = env.repository.unlockWithRecoveryPin("246810".toCharArray(), nowEpochMs = now + 5_000L)
            assertEquals(PinUnlockResult.LockedOut(remainingSeconds = 25L), blocked)

            now += 30_000L
        }

        val attempt5 = env.repository.unlockWithRecoveryPin("999999".toCharArray(), nowEpochMs = now)
        assertEquals(PinUnlockResult.RecoveryPermanentlyErased, attempt5)
        assertFalse(env.keystore.containsKey(initialAlias))
        val updatedMeta = env.metaDao.getMeta()!!
        assertFalse(updatedMeta.hasRecoveryPin)
        assertNull(updatedMeta.pinSalt)
        assertNull(updatedMeta.pinOuterCiphertext)
        assertNull(updatedMeta.pinKeystoreAlias)
        assertTrue(env.prefs.getSnapshot().pinRecoveryErased)

        assertEquals(
            PinUnlockResult.RecoveryUnavailable,
            env.repository.unlockWithRecoveryPin("246810".toCharArray(), nowEpochMs = now + 60_000L),
        )
        assertEquals(
            MasterUnlockResult.Success,
            env.repository.unlockWithMasterPassword("correct-master-123".toCharArray()),
        )
        assertTrue(env.repository.mustSetNewPin.value)
    }

    @Test
    fun changingAndResettingMasterPassword_andPinUnlock_keepAllEntriesReadableWithoutReencrypting() = runTest {
        val env = createTestRepositoryEnv()
        env.repository.initializeVault(
            masterPassword = "initial-master-pass".toCharArray(),
            recoveryPin = "654321".toCharArray(),
            kdfParams = fastTestKdfParams,
        )

        val saved1 = env.repository.saveEntry(
            existingId = null,
            title = "GitHub",
            username = "dev@example.com",
            password = "GH-UltraStrong!Password99",
            url = "https://github.com",
            notes = "Hardware key backup codes",
            favourite = true,
        )
        val saved2 = env.repository.saveEntry(
            existingId = null,
            title = "Fastmail",
            username = "me@fastmail.com",
            password = "FM-AnotherStrong!Pass88",
            url = "https://fastmail.com",
            notes = "",
            favourite = false,
        )

        val rawBefore = env.entryDao.getEntryById(saved1.id)!!
        assertFalse(String(rawBefore.encryptedTitle).contains("GitHub"))
        assertFalse(String(rawBefore.encryptedPassword).contains("GH-UltraStrong"))

        val changeResult = env.repository.changeMasterPassword(
            currentMasterPassword = "initial-master-pass".toCharArray(),
            newMasterPassword = "rotated-master-pass-2".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        assertTrue(changeResult.isSuccess)

        val rawAfter = env.entryDao.getEntryById(saved1.id)!!
        assertEquals(rawBefore, rawAfter)

        env.repository.lockVault()
        assertTrue(
            env.repository.unlockWithMasterPassword("initial-master-pass".toCharArray())
                is MasterUnlockResult.WrongPassword,
        )
        assertEquals(
            MasterUnlockResult.Success,
            env.repository.unlockWithMasterPassword("rotated-master-pass-2".toCharArray()),
        )

        val entriesAfterMasterChange = env.repository.observeDecryptedEntries().first()
            .associateBy { it.id }
        assertEquals("GitHub", entriesAfterMasterChange[saved1.id]?.title)
        assertEquals("GH-UltraStrong!Password99", entriesAfterMasterChange[saved1.id]?.password)
        assertEquals("Fastmail", entriesAfterMasterChange[saved2.id]?.title)
        assertEquals("FM-AnotherStrong!Pass88", entriesAfterMasterChange[saved2.id]?.password)

        // Unlock with PIN -> unlocks normally without forcing master password reset.
        env.repository.lockVault()
        assertEquals(
            PinUnlockResult.Success,
            env.repository.unlockWithRecoveryPin("654321".toCharArray()),
        )
        assertFalse(env.repository.mustResetMasterPassword.value)
        assertFalse(env.repository.mustSetNewPin.value)

        // Reset master password while unlocked via PIN (no old master password required).
        val resetResult = env.repository.resetMasterPassword(
            newMasterPassword = "post-pin-reset-master-3".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        assertTrue(resetResult.isSuccess)
        assertEquals(rawBefore, env.entryDao.getEntryById(saved1.id)!!)

        env.repository.lockVault()
        assertTrue(
            env.repository.unlockWithMasterPassword("rotated-master-pass-2".toCharArray())
                is MasterUnlockResult.WrongPassword,
        )
        assertEquals(
            MasterUnlockResult.Success,
            env.repository.unlockWithMasterPassword("post-pin-reset-master-3".toCharArray()),
        )
        val entriesAfterReset = env.repository.observeDecryptedEntries().first()
            .associateBy { it.id }
        assertEquals("Hardware key backup codes", entriesAfterReset[saved1.id]?.notes)
        assertEquals("me@fastmail.com", entriesAfterReset[saved2.id]?.username)
    }

    @Test
    fun biometricUnlock_masterGate_roundTrip_andKeyInvalidationDeletesWrappedCopy() = runTest {
        val env = createTestRepositoryEnv()
        env.repository.initializeVault(
            masterPassword = "master-pass-biometric".toCharArray(),
            recoveryPin = "246813".toCharArray(),
            kdfParams = fastTestKdfParams,
        )
        env.repository.saveEntry(
            existingId = null,
            title = "Proton",
            username = "user@proton.me",
            password = "StrongProton!Password99",
            url = "https://proton.me",
            notes = "Secret note",
            favourite = true,
        )

        // Unlocked via MASTER_PASSWORD -> enabling biometric unlock is allowed.
        val enrollCipher = env.repository.prepareBiometricEnrollment().getOrThrow()
        assertTrue(env.repository.completeBiometricEnrollment(enrollCipher).isSuccess)
        assertTrue(env.metaDao.getMeta()!!.hasBiometricUnlock)
        assertTrue(env.keystore.containsKey(AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS))

        // Lock and unlock via biometric CryptoObject.
        env.repository.lockVault()
        val prepared = env.repository.prepareBiometricUnlock()
        assertTrue(prepared is BiometricUnlockPrepareResult.Ready)
        val unlockResult = env.repository.completeBiometricUnlock(
            (prepared as BiometricUnlockPrepareResult.Ready).cipher,
        )
        assertEquals(BiometricUnlockResult.Success, unlockResult)
        assertEquals(UnlockMethod.BIOMETRIC, env.repository.unlockMethod.value)
        assertEquals("Proton", env.repository.observeDecryptedEntries().first().single().title)

        // While unlocked via BIOMETRIC (not master password), enabling biometric unlock is rejected.
        env.repository.disableBiometricUnlock()
        assertFalse(env.metaDao.getMeta()!!.hasBiometricUnlock)
        assertTrue(env.repository.prepareBiometricEnrollment().isFailure)

        // Unlock with master password -> re-enable biometric unlock -> simulate new fingerprint invalidation.
        env.repository.lockVault()
        assertEquals(
            MasterUnlockResult.Success,
            env.repository.unlockWithMasterPassword("master-pass-biometric".toCharArray()),
        )
        val reEnrollCipher = env.repository.prepareBiometricEnrollment().getOrThrow()
        assertTrue(env.repository.completeBiometricEnrollment(reEnrollCipher).isSuccess)

        env.repository.lockVault()
        env.keystore.invalidateBiometricKey = true

        val invalidatedResult = env.repository.prepareBiometricUnlock()
        assertEquals(BiometricUnlockPrepareResult.KeyInvalidated, invalidatedResult)
        assertFalse(env.metaDao.getMeta()!!.hasBiometricUnlock)
        assertNull(env.metaDao.getMeta()!!.biometricKeystoreAlias)
        assertNull(env.metaDao.getMeta()!!.biometricWrappedKeyCiphertext)
        assertFalse(env.keystore.containsKey(AndroidKeyStoreProvider.BIOMETRIC_KEY_ALIAS))

        // Master password still unlocks cleanly after biometric invalidation.
        assertEquals(
            MasterUnlockResult.Success,
            env.repository.unlockWithMasterPassword("master-pass-biometric".toCharArray()),
        )
    }

    @Test
    fun lockingVault_clearsDecryptedEntriesFromVaultViewModelStateFlow() = runTest {
        val mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        try {
            val env = createTestRepositoryEnv()
            env.repository.initializeVault(
                masterPassword = "master-clear-state-12".toCharArray(),
                recoveryPin = "987654".toCharArray(),
                kdfParams = fastTestKdfParams,
            )
            env.repository.saveEntry(
                existingId = null,
                title = "Stripe",
                username = "admin@stripe.example",
                password = "Stripe!Password99999",
                url = "https://stripe.com",
                notes = "Production",
                favourite = true,
            )

            // Null context is never dereferenced because clipboard methods are not called in this test.
            val dummyClipboard = SecureClipboardManager(
                context = FakeEmptyContextProvider.uninitializedContext(),
                appScope = CoroutineScope(SupervisorJob() + mainDispatcher),
            )
            val viewModel = VaultViewModel(
                repository = env.repository,
                passwordSecurityHelper = PasswordSecurityHelper(),
                clipboardManager = dummyClipboard,
            )

            viewModel.updateSearchQuery("Stripe")
            assertEquals(1, viewModel.uiState.value.allEntriesCount)
            assertEquals(1, viewModel.uiState.value.entriesById.size)
            assertEquals(1, viewModel.uiState.value.favourites.size)
            assertEquals("Stripe", viewModel.uiState.value.searchQuery)

            // Simulate background / idle lock directly via VaultSessionManager.lock()
            env.sessionManager.lock()
            assertEquals(0, viewModel.uiState.value.allEntriesCount)
            assertTrue(viewModel.uiState.value.entriesById.isEmpty())
            assertTrue(viewModel.uiState.value.favourites.isEmpty())
            assertTrue(viewModel.uiState.value.allItemsAlphabetical.isEmpty())
            assertTrue(viewModel.uiState.value.healthByEntryId.isEmpty())
            assertEquals("", viewModel.uiState.value.searchQuery)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun generatedPassword_is20CharsSafeCharsetWithoutAmbiguousCharacters() {
        val helper = PasswordSecurityHelper()
        val forbidden = setOf('0', 'O', 'o', '1', 'l', 'I', '"', '\'', '\\', '`')
        val generatedSet = mutableSetOf<String>()
        repeat(25) {
            val pw = helper.generatePassword()
            assertEquals(20, pw.length)
            assertTrue(pw.any { it.isUpperCase() })
            assertTrue(pw.any { it.isLowerCase() })
            assertTrue(pw.any { it.isDigit() })
            assertTrue(pw.any { !it.isLetterOrDigit() })
            assertTrue(pw.none { it in forbidden })
            generatedSet.add(pw)
        }
        assertNotEquals(1, generatedSet.size)
    }

    // -------------------------------------------------------------------------
    // Pure-JVM test fakes for Android Keystore, Room DAOs, and DataStore
    // -------------------------------------------------------------------------

    private data class TestRepoEnv(
        val repository: VaultRepository,
        val entryDao: InMemoryVaultEntryDao,
        val metaDao: InMemoryVaultMetaDao,
        val prefs: InMemorySecurityPreferences,
        val keystore: FakeKeystoreKeyProvider,
        val sessionManager: VaultSessionManager,
    )

    private fun createTestRepositoryEnv(
        sharedEventLog: MutableList<String> = mutableListOf(),
    ): TestRepoEnv {
        val aes = AesGcmCipher()
        val kdf = Argon2Kdf()
        val keystore = FakeKeystoreKeyProvider(aes, sharedEventLog)
        val keyManager = VaultKeyManager(aes, kdf, keystore)
        val entryDao = InMemoryVaultEntryDao()
        val metaDao = InMemoryVaultMetaDao(sharedEventLog)
        val prefs = InMemorySecurityPreferences()
        val sessionManager = VaultSessionManager()
        val lockoutEngine = LockoutPolicyEngine()
        val repo = VaultRepository(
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
        return TestRepoEnv(repo, entryDao, metaDao, prefs, keystore, sessionManager)
    }

    private class FakeKeystoreKeyProvider(
        private val aes: AesGcmCipher,
        private val sharedEventLog: MutableList<String> = mutableListOf(),
    ) : KeystoreKeyProvider {
        private val keys = mutableMapOf<String, ByteArray>()
        private val random = SecureRandom()
        val events = mutableListOf<String>()
        var invalidateBiometricKey = false

        override fun createRecoveryKey(alias: String) {
            keys[alias] = aes.generateVaultKey()
            events.add("create:$alias")
            sharedEventLog.add("keystore:create:$alias")
        }

        override fun encryptWithRecoveryKey(alias: String, plaintext: ByteArray): EncryptedBlob {
            val key = keys[alias]
                ?: throw VaultCryptoException.KeystoreUnavailableException("Missing key $alias")
            events.add("encrypt:$alias")
            return aes.encrypt(key, plaintext)
        }

        override fun decryptWithRecoveryKey(alias: String, blob: EncryptedBlob): ByteArray {
            val key = keys[alias]
                ?: throw VaultCryptoException.KeystoreUnavailableException("Missing key $alias")
            events.add("decrypt:$alias")
            return aes.decrypt(key, blob)
        }

        override fun deleteKey(alias: String) {
            keys.remove(alias)?.zeroize()
            events.add("delete:$alias")
            sharedEventLog.add("keystore:delete:$alias")
        }

        override fun containsKey(alias: String): Boolean = keys.containsKey(alias)

        override fun createBiometricKey(alias: String) {
            invalidateBiometricKey = false
            keys[alias] = aes.generateVaultKey()
        }

        override fun initBiometricEncryptCipher(alias: String): Cipher {
            if (invalidateBiometricKey) {
                throw VaultCryptoException.BiometricKeyInvalidatedException()
            }
            val key = keys[alias]
                ?: throw VaultCryptoException.KeystoreUnavailableException("Missing bio key $alias")
            val iv = ByteArray(12).also { random.nextBytes(it) }
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            }
        }

        override fun initBiometricDecryptCipher(alias: String, iv: ByteArray): Cipher {
            if (invalidateBiometricKey) {
                throw VaultCryptoException.BiometricKeyInvalidatedException()
            }
            val key = keys[alias]
                ?: throw VaultCryptoException.KeystoreUnavailableException("Missing bio key $alias")
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            }
        }
    }

    private class InMemoryVaultEntryDao : VaultEntryDao {
        private val store = MutableStateFlow<Map<String, VaultEntryEntity>>(emptyMap())

        override fun observeAllEntries(): Flow<List<VaultEntryEntity>> = flow {
            store.collect { map ->
                emit(map.values.sortedByDescending { it.updatedAt })
            }
        }

        override suspend fun getEntryById(id: String): VaultEntryEntity? = store.value[id]

        override suspend fun upsertEntry(entry: VaultEntryEntity) {
            store.value = store.value + (entry.id to entry)
        }

        override suspend fun updateFavourite(id: String, favourite: Boolean, updatedAt: Long) {
            val current = store.value[id] ?: return
            store.value = store.value + (id to current.copy(favourite = favourite, updatedAt = updatedAt))
        }

        override suspend fun updateLocked(id: String, isLocked: Boolean, updatedAt: Long) {
            val current = store.value[id] ?: return
            store.value = store.value + (id to current.copy(isLocked = isLocked, updatedAt = updatedAt))
        }

        override suspend fun deleteEntryById(id: String) {
            store.value = store.value - id
        }
    }

    private class InMemoryVaultMetaDao(
        private val sharedEventLog: MutableList<String> = mutableListOf(),
    ) : VaultMetaDao {
        private val metaFlow = MutableStateFlow<VaultMetaEntity?>(null)
        var failNextUpsert = false

        override fun observeMeta(): Flow<VaultMetaEntity?> = metaFlow

        override suspend fun getMeta(): VaultMetaEntity? = metaFlow.value

        override suspend fun upsertMeta(meta: VaultMetaEntity) {
            if (failNextUpsert) {
                failNextUpsert = false
                throw RuntimeException("Simulated database write failure")
            }
            sharedEventLog.add("db:upsertMeta:${meta.pinKeystoreAlias}")
            metaFlow.value = meta
        }
    }

    private class InMemorySecurityPreferences : SecurityPreferences {
        private val _state = MutableStateFlow(SecurityPrefsState())
        override val state: Flow<SecurityPrefsState> = _state

        override suspend fun getSnapshot(): SecurityPrefsState = _state.value

        override suspend fun recordMasterFailure(newFailedAttempts: Int) {
            _state.value = _state.value.copy(masterFailedAttempts = newFailedAttempts)
        }

        override suspend fun recordPinFailure(newFailedAttempts: Int, lockoutUntilEpochMs: Long) {
            _state.value = _state.value.copy(
                pinFailedAttempts = newFailedAttempts,
                pinLockoutUntilEpochMs = lockoutUntilEpochMs,
            )
        }

        override suspend fun markPinRecoveryErased() {
            _state.value = _state.value.copy(
                pinFailedAttempts = 5,
                pinLockoutUntilEpochMs = 0L,
                pinRecoveryErased = true,
            )
        }

        override suspend fun markPinRecoveryRestored() {
            _state.value = _state.value.copy(
                pinFailedAttempts = 0,
                pinLockoutUntilEpochMs = 0L,
                pinRecoveryErased = false,
            )
        }

        override suspend fun onSuccessfulUnlock(unlockedAtEpochMs: Long) {
            _state.value = _state.value.copy(
                masterFailedAttempts = 0,
                pinFailedAttempts = 0,
                pinLockoutUntilEpochMs = 0L,
                lastUnlockedAtEpochMs = unlockedAtEpochMs,
            )
        }

        override suspend fun setAutoLockTimeoutSeconds(seconds: Int) {
            _state.value = _state.value.copy(autoLockTimeoutSeconds = seconds)
        }

        override suspend fun setAllowBiometricForLockedEntries(allowed: Boolean) {
            _state.value = _state.value.copy(allowBiometricForLockedEntries = allowed)
        }
    }

    private object FakeEmptyContextProvider {
        @Suppress("CAST_NEVER_SUCCEEDS")
        fun uninitializedContext(): android.content.Context {
            return android.content.ContextWrapper(null)
        }
    }
}

package com.reiux.lumen.data.repository

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.reiux.lumen.data.model.AccountBlock
import com.reiux.lumen.data.model.AuthFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSharedPreferences : SharedPreferences {
    private val data = mutableMapOf<String, Any?>()

    override fun getAll(): Map<String, *> = HashMap(data)

    override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = data[key] as? Set<String> ?: defValues

    override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    fun putDirect(key: String, value: Any?) {
        data[key] = value
    }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private val removes = mutableSetOf<String>()
        private var clear = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            if (value == null) {
                removes.add(key)
                changes.remove(key)
            } else {
                changes[key] = value
                removes.remove(key)
            }
            return this
        }

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor {
            if (values == null) {
                removes.add(key)
                changes.remove(key)
            } else {
                changes[key] = values
                removes.remove(key)
            }
            return this
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor {
            changes[key] = value
            removes.remove(key)
            return this
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
            changes[key] = value
            removes.remove(key)
            return this
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
            changes[key] = value
            removes.remove(key)
            return this
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
            changes[key] = value
            removes.remove(key)
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            removes.add(key)
            changes.remove(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clear = true
            changes.clear()
            removes.clear()
            return this
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clear) {
                data.clear()
            }
            for (key in removes) {
                data.remove(key)
            }
            for ((key, value) in changes) {
                data[key] = value
            }
        }
    }
}

class FailingCommitFakeSharedPreferences : SharedPreferences by FakeSharedPreferences() {
    private val underlying = FakeSharedPreferences()
    
    override fun edit(): SharedPreferences.Editor = FailingEditor(underlying.edit())
    override fun contains(key: String): Boolean = underlying.contains(key)
    override fun getString(key: String, defValue: String?): String? = underlying.getString(key, defValue)
    
    private inner class FailingEditor(private val realEditor: SharedPreferences.Editor) : SharedPreferences.Editor by realEditor {
        override fun commit(): Boolean {
            // Apply still happens (to simulate an editor that applies but fails commit, or just fails)
            realEditor.apply()
            return false // Force failure
        }
    }
}

class RepositoryAndSecurityTest {

    @Test
    fun testAccountRepositoryStorageAndOperations() {
        val dummyContext = DummyContext()
        val fakePrefs = dummyContext.getSharedPreferences("lumen_accounts_encrypted", Context.MODE_PRIVATE) as FakeSharedPreferences
        val repo = AccountRepository(
            context = dummyContext,
            sharedPreferencesOverride = fakePrefs
        )

        assertEquals(0, repo.accounts.value.size)
        assertNull(repo.selectedAccount.value)

        val credential = "Email=test.user%40gmail.com&Token=master_token_123&androidId=android_id_456"
        val result = repo.importCredentialString(credential)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertTrue(repo.accounts.value.isEmpty())
        assertNull(repo.selectedAccount.value)
        assertFalse(fakePrefs.contains("accounts"))

        // Fixture represents an account previously persisted in secure storage, not imported credentials.
        fakePrefs.putDirect("accounts", """[{"email":"test.user@gmail.com","credentialString":"fixture","masterToken":"master_token_123","androidId":"android_id_456"}]""")
        fakePrefs.putDirect("selected_account", "test.user@gmail.com")
        val existingRepo = AccountRepository(context = dummyContext, sharedPreferencesOverride = fakePrefs)
        assertEquals(1, existingRepo.accounts.value.size)
        assertEquals("test.user@gmail.com", existingRepo.selectedAccount.value?.email)

        existingRepo.updateDisplayName("test.user@gmail.com", "Test User Display Name")
        assertEquals("Test User Display Name", existingRepo.selectedAccount.value?.displayName)

        val reloadedRepo = AccountRepository(
            context = dummyContext,
            sharedPreferencesOverride = fakePrefs
        )
        assertEquals(1, reloadedRepo.accounts.value.size)
        assertEquals("test.user@gmail.com", reloadedRepo.accounts.value.first().email)
        assertEquals("master_token_123", reloadedRepo.accounts.value.first().masterToken)
        assertEquals("android_id_456", reloadedRepo.accounts.value.first().androidId)
        assertEquals("Test User Display Name", reloadedRepo.accounts.value.first().displayName)

        existingRepo.removeAccount("test.user@gmail.com")
        assertEquals(0, existingRepo.accounts.value.size)
        assertNull(existingRepo.selectedAccount.value)
        assertTrue(AccountRepository(context = dummyContext, sharedPreferencesOverride = fakePrefs).accounts.value.isEmpty())
    }

    @Test
    fun testLegacyAccountMigration() {
        val dummyContext = DummyContext()
        val legacyPrefs = dummyContext.getSharedPreferences("lumen_accounts", Context.MODE_PRIVATE) as FakeSharedPreferences
        val encryptedPrefs = dummyContext.getSharedPreferences("lumen_accounts_encrypted", Context.MODE_PRIVATE) as FakeSharedPreferences

        val legacyJsonRaw = "[{\"email\":\"migrated.user@gmail.com\",\"credentialString\":\"Email=migrated.user%40gmail.com&Token=migrated_token\",\"masterToken\":\"migrated_token\",\"androidId\":\"migrated_android_id\"}]"
        legacyPrefs.putDirect("accounts", legacyJsonRaw)
        legacyPrefs.putDirect("selected_account", "migrated.user@gmail.com")

        AccountRepository.migrateLegacyAccountsIfNeeded(legacyPrefs, encryptedPrefs)

        assertTrue(encryptedPrefs.contains("accounts"))
        assertEquals("migrated.user@gmail.com", encryptedPrefs.getString("selected_account", null))
        assertFalse(legacyPrefs.contains("accounts"))

        val migratedRepo = AccountRepository(
            context = dummyContext,
            sharedPreferencesOverride = encryptedPrefs
        )
        assertEquals(1, migratedRepo.accounts.value.size)
        assertEquals("migrated.user@gmail.com", migratedRepo.accounts.value.first().email)
        assertEquals("migrated_token", migratedRepo.accounts.value.first().masterToken)
        assertEquals("migrated.user@gmail.com", migratedRepo.selectedAccount.value?.email)
    }

    @Test
    fun testSettingsRepositoryFolderTogglesAndStaleBlocks() {
        val dummyContext = DummyContext()
        val fakePrefs = dummyContext.getSharedPreferences("lumen_settings", Context.MODE_PRIVATE) as FakeSharedPreferences
        val settingsRepo = SettingsRepository(
            context = dummyContext,
            sharedPreferencesOverride = fakePrefs
        )

        val defaultFolders = settingsRepo.settings.value.folders
        assertTrue(defaultFolders.isNotEmpty())

        val cameraPath = defaultFolders.first().path
        assertTrue(defaultFolders.first().enabled)

        settingsRepo.toggleFolder(cameraPath, false)
        assertFalse(settingsRepo.settings.value.folders.first { it.path == cameraPath }.enabled)

        settingsRepo.setIncludeSubfolders(cameraPath, true)
        assertTrue(settingsRepo.settings.value.folders.first { it.path == cameraPath }.includeSubfolders)

        assertFalse(settingsRepo.settings.value.autoCheckUpdates)
        settingsRepo.setAutoCheckUpdates(true)
        assertFalse(settingsRepo.settings.value.autoCheckUpdates)
        assertFalse(SettingsRepository(context = dummyContext, sharedPreferencesOverride = fakePrefs).settings.value.autoCheckUpdates)

        val activeBlock = AccountBlock(
            kind = AuthFailureKind.SIGN_IN_REQUIRED,
            accountEmail = "valid.user@gmail.com"
        )
        settingsRepo.setAccountBlock(activeBlock)

        val staleBlock = AccountBlock(
            kind = AuthFailureKind.ACCOUNT_RESTRICTED,
            accountEmail = "deleted.user@gmail.com"
        )
        settingsRepo.setAccountBlock(staleBlock)

        assertNotNull(settingsRepo.getAccountBlock("valid.user@gmail.com"))
        assertNotNull(settingsRepo.getAccountBlock("deleted.user@gmail.com"))

        settingsRepo.cleanStaleAccountBlocks(setOf("valid.user@gmail.com"))

        assertNotNull(settingsRepo.getAccountBlock("valid.user@gmail.com"))
        assertNull(settingsRepo.getAccountBlock("deleted.user@gmail.com"))
    }

    @Test
    fun testUpdateRepositoryVersionComparison() {
        val updateRepo = UpdateRepository()
        val isNewerMethod = updateRepo.javaClass.getDeclaredMethod("isNewerVersion", String::class.java, String::class.java).apply {
            isAccessible = true
        }

        fun checkNewer(current: String, latest: String): Boolean {
            return isNewerMethod.invoke(updateRepo, current, latest) as Boolean
        }

        assertTrue(checkNewer("1.0.0", "1.1.0"))
        assertTrue(checkNewer("1.1.0", "1.1.1"))
        assertTrue(checkNewer("1.9.9", "2.0.0"))

        assertFalse(checkNewer("1.1.1-dev", "1.1.1"))
        assertFalse(checkNewer("1.1.1", "1.1.1"))
        assertFalse(checkNewer("1.2.0", "1.1.1"))
    }

    @Test
    fun testMigrationLeavesLegacyDataIntactOnCommitFailure() {
        val dummyContext = DummyContext()
        val legacyPrefs = dummyContext.getSharedPreferences("lumen_accounts", Context.MODE_PRIVATE) as FakeSharedPreferences
        
        // Setup legacy data
        val legacyJsonRaw = "[{\"email\":\"fail.user@gmail.com\",\"credentialString\":\"Email=fail\",\"masterToken\":\"t\",\"androidId\":\"a\"}]"
        legacyPrefs.putDirect("accounts", legacyJsonRaw)
        legacyPrefs.putDirect("selected_account", "fail.user@gmail.com")

        // Setup failing encrypted prefs
        val encryptedPrefs = FailingCommitFakeSharedPreferences()

        AccountRepository.migrateLegacyAccountsIfNeeded(legacyPrefs, encryptedPrefs)

        // Legacy data should still be there because commit() returned false
        assertTrue(legacyPrefs.contains("accounts"))
        assertEquals(legacyJsonRaw, legacyPrefs.getString("accounts", null))
        assertEquals("fail.user@gmail.com", legacyPrefs.getString("selected_account", null))
    }

    @Test
    fun testMigrationClearsLegacyDataOnlyOnSuccess() {
        val dummyContext = DummyContext()
        val legacyPrefs = dummyContext.getSharedPreferences("lumen_accounts", Context.MODE_PRIVATE) as FakeSharedPreferences
        val encryptedPrefs = dummyContext.getSharedPreferences("lumen_accounts_encrypted", Context.MODE_PRIVATE) as FakeSharedPreferences

        val legacyJsonRaw = "[{\"email\":\"success.user@gmail.com\",\"credentialString\":\"Email=success\",\"masterToken\":\"t\",\"androidId\":\"a\"}]"
        legacyPrefs.putDirect("accounts", legacyJsonRaw)
        
        AccountRepository.migrateLegacyAccountsIfNeeded(legacyPrefs, encryptedPrefs)

        // Ensure legacy is cleared
        assertFalse(legacyPrefs.contains("accounts"))
        
        // Ensure encrypted has the EXACT same JSON
        assertTrue(encryptedPrefs.contains("accounts"))
        assertEquals(legacyJsonRaw, encryptedPrefs.getString("accounts", null))
    }

    @Test
    fun testInMemorySharedPreferencesDoesNotPersist() {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString("fixture", "value").commit()
        assertEquals("value", prefs.getString("fixture", null))
        assertNull(InMemorySharedPreferences().getString("fixture", null))

        val repo = AccountRepository(context = DummyContext(), sharedPreferencesOverride = prefs)
        assertTrue(repo.importCredentialString("Email=inmemory%40gmail.com&Token=mem_token&androidId=mem_id").exceptionOrNull() is SecurityException)
        assertTrue(repo.accounts.value.isEmpty())
        assertFalse(prefs.contains("accounts"))
    }

    @Test
    fun rejectsUnmarkedOAuthInputWithoutChangingAccountStorage() = kotlinx.coroutines.runBlocking {
        val prefs = InMemorySharedPreferences()
        val repo = AccountRepository(context = DummyContext(), sharedPreferencesOverride = prefs)
        for (invalid in listOf("password", "oauth_token=", "oauth_token=" + "a".repeat(40) + " b")) {
            assertTrue(repo.addAccountFromOAuthToken(invalid, "test@example.com").isFailure)
            assertFalse(prefs.contains("accounts"))
            assertTrue(repo.accounts.value.isEmpty())
        }
    }

    @Test
    fun testAccountMustBeExplicitlyDeclaredAndMatching() = kotlinx.coroutines.runBlocking {
        var requests = 0
        var responseEmail = "other@example.com"
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            okhttp3.Response.Builder().request(chain.request())
                .protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(okhttp3.ResponseBody.create(null, "Token=synthetic-fixture\nEmail=$responseEmail"))
                .build()
        }.build()
        val auth = com.reiux.lumen.data.network.GoogleAuthClient(client)
        val prefs = InMemorySharedPreferences()
        val repo = AccountRepository(context = DummyContext(), authClient = auth, sharedPreferencesOverride = prefs)
        val token = "oauth_token=" + "a".repeat(45)
        assertTrue(repo.addAccountFromOAuthToken(token).isFailure)
        assertTrue(repo.addAccountFromOAuthToken(token, "bad-address").isFailure)
        assertEquals(0, requests)
        assertFalse(prefs.contains("accounts"))

        assertTrue(repo.addAccountFromOAuthToken(token, "test@example.com").exceptionOrNull() is SecurityException)
        assertEquals(1, requests)
        assertFalse(prefs.contains("accounts"))
        assertTrue(repo.accounts.value.isEmpty())

        responseEmail = "test@example.com"
        val confirmed = repo.addAccountFromOAuthToken(token, "test@example.com").getOrThrow()
        assertTrue(confirmed.isExperimentalTestAccount)
        assertEquals("test@example.com", confirmed.email)
        assertEquals(2, requests)
        val reloaded = AccountRepository(context = DummyContext(), authClient = auth, sharedPreferencesOverride = prefs)
        assertTrue(reloaded.accounts.value.single().isExperimentalTestAccount)
        assertEquals("test@example.com", reloaded.selectedAccount.value?.email)
    }

    @Test
    fun oldAccountCannotRequestBearerTokenBeforeConfirmation() = kotlinx.coroutines.runBlocking {
        var requests = 0
        val client = okhttp3.OkHttpClient.Builder().addInterceptor {
            requests++
            error("Unconfirmed account must never contact auth endpoint")
        }.build()
        val auth = com.reiux.lumen.data.network.GoogleAuthClient(client)
        val oldAccount = com.reiux.lumen.data.model.GoogleAccount("test@example.com", "fixture")
        val failure = runCatching { auth.getBearerToken(oldAccount) }.exceptionOrNull()
        assertTrue(failure is com.reiux.lumen.util.AuthFailureException)
        assertEquals(0, requests)
    }

    @Test
    fun testSettingsRepositoryAccountBlockPipesRoundTrip() {
        val dummyContext = DummyContext()
        val fakePrefs = dummyContext.getSharedPreferences("lumen_settings", Context.MODE_PRIVATE) as FakeSharedPreferences
        val repo = SettingsRepository(context = dummyContext, sharedPreferencesOverride = fakePrefs)

        val block = AccountBlock(
            kind = AuthFailureKind.SIGN_IN_REQUIRED,
            timestamp = 1000L,
            accountEmail = "pipe@gmail.com",
            retryAfterTimestamp = null,
            rawDetail = "error|with|pipes"
        )
        
        repo.setAccountBlock(block)
        val readBlock = repo.getAccountBlock("pipe@gmail.com")
        
        assertNotNull(readBlock)
        assertEquals(AuthFailureKind.SIGN_IN_REQUIRED, readBlock?.kind)
        assertEquals("error|with|pipes", readBlock?.rawDetail)
    }

    @Test
    fun testSettingsRepositoryOldPipeFormatParsesCorrectly() {
        val dummyContext = DummyContext()
        val fakePrefs = dummyContext.getSharedPreferences("lumen_settings", Context.MODE_PRIVATE) as FakeSharedPreferences
        
        // Write old pipe format directly
        fakePrefs.putDirect("account_block_old@gmail.com", "RATE_LIMITED|1700000000000|1700000600000|some detail")
        
        val repo = SettingsRepository(context = dummyContext, sharedPreferencesOverride = fakePrefs)
        
        // Use a fixed nowMillis to avoid expiration logic messing with the test
        // 1700000500000 is before the retryAfterTimestamp 1700000600000
        val block = repo.getAccountBlock("old@gmail.com")
        // Note: the test requested testing parsing. If getAccountBlock() internally uses System.currentTimeMillis(), 
        // it might return null if expired. RATE_LIMITED expires if now >= retryAfterTimestamp.
        // Let's write a SIGN_IN_REQUIRED pipe format instead, since SIGN_IN_REQUIRED does not auto-expire based on time.
        
        fakePrefs.putDirect("account_block_old2@gmail.com", "SIGN_IN_REQUIRED|1700000000000|-1|some detail")
        
        val block2 = repo.getAccountBlock("old2@gmail.com")
        assertNotNull(block2)
        assertEquals(AuthFailureKind.SIGN_IN_REQUIRED, block2?.kind)
        assertEquals(1700000000000L, block2?.timestamp)
        assertNull(block2?.retryAfterTimestamp)
        assertEquals("some detail", block2?.rawDetail)
        
        // For the rate limited test, let's just make the retryAfter in the far future to ensure it parses.
        fakePrefs.putDirect("account_block_old3@gmail.com", "RATE_LIMITED|1700000000000|3000000600000|some detail")
        val block3 = repo.getAccountBlock("old3@gmail.com")
        assertNotNull(block3)
        assertEquals(AuthFailureKind.RATE_LIMITED, block3?.kind)
        assertEquals(3000000600000L, block3?.retryAfterTimestamp)
        assertEquals("some detail", block3?.rawDetail)
    }

    @Test
    fun testSettingsRepositoryRejectsInvalidAlbumMediaKeys() {
        val dummyContext = DummyContext()
        val fakePrefs = dummyContext.getSharedPreferences("lumen_settings", Context.MODE_PRIVATE) as FakeSharedPreferences
        val repo = SettingsRepository(context = dummyContext, sharedPreferencesOverride = fakePrefs)

        // Attempting to save album title as mediaKey should be rejected
        repo.saveAlbumMediaKey("test@gmail.com", "My Vacation Album", "My Vacation Album")
        assertNull(repo.getAlbumMediaKey("test@gmail.com", "My Vacation Album"))

        // Direct write of corrupt key into prefs should be cleaned up and return null
        fakePrefs.putDirect("album_key_test@gmail.com_corrupt_album", "Corrupt Album Title")
        assertNull(repo.getAlbumMediaKey("test@gmail.com", "Corrupt Album"))
        assertFalse(fakePrefs.contains("album_key_test@gmail.com_corrupt_album"))

        // Saving valid AF1Qip media key should succeed
        val validKey = "AF1QipRealAlbumMediaKey123"
        repo.saveAlbumMediaKey("test@gmail.com", "My Vacation Album", validKey)
        assertEquals(validKey, repo.getAlbumMediaKey("test@gmail.com", "My Vacation Album"))
    }

    private class DummyContext : ContextWrapper(null) {
        private val prefsMap = mutableMapOf<String, FakeSharedPreferences>()
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            return prefsMap.getOrPut(name) { FakeSharedPreferences() }
        }
        override fun getApplicationContext(): Context = this
    }
}

package com.meetingnotes.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiKeyStoreTest {
    private class FakeHandle : KeyValueHandle {
        val values = mutableMapOf<String, String>()
        var failWrites = false
        var failReads = false

        override fun getString(key: String): String {
            if (failReads) throw IllegalStateException("read failed")
            return values[key] ?: ""
        }

        override fun putString(key: String, value: String): Boolean {
            if (failWrites) return false
            values[key] = value
            return true
        }

        override fun clear(): Boolean {
            if (failWrites) return false
            values.clear()
            return true
        }

        override fun isEmpty(): Boolean = values.isEmpty()
    }

    private class FakeStorage : KeyStorage {
        val enc = FakeHandle()
        val plain = FakeHandle()
        var encAvailable = true
        var encDeleteCount = 0
        var plainDeleteCount = 0

        override fun encrypted(): KeyValueHandle? {
            if (!encAvailable) throw IllegalStateException("keystore unavailable")
            return enc
        }

        override fun plain(): KeyValueHandle = plain

        override fun deleteEncrypted() {
            encDeleteCount++
            enc.values.clear()
        }

        override fun deletePlain() {
            plainDeleteCount++
            plain.values.clear()
        }
    }

    @Test
    fun fallsBackToPlainWhenEncryptedInitFailsWithoutDeletingEncryptedStore() {
        val storage = FakeStorage()
        storage.enc.values[ApiKeyStore.KEY] = "sk-existing"
        storage.encAvailable = false

        val store = ApiKeyStore.forStorage(storage)
        store.set("sk-fallback")

        assertFalse(store.isEncrypted())
        assertEquals("sk-fallback", store.get())
        assertEquals("sk-existing", storage.enc.values[ApiKeyStore.KEY])
        assertEquals(0, storage.encDeleteCount)
    }

    @Test
    fun migratesLegacyPlaintextOnlyAfterEncryptedCommit() {
        val storage = FakeStorage()
        storage.plain.values[ApiKeyStore.KEY] = "sk-legacy"

        val store = ApiKeyStore.forStorage(storage)

        assertTrue(store.isEncrypted())
        assertEquals("sk-legacy", store.get())
        assertEquals("sk-legacy", storage.enc.values[ApiKeyStore.KEY])
        assertTrue(storage.plain.isEmpty())
    }

    @Test
    fun failedMigrationPreservesPlaintextForRetry() {
        val storage = FakeStorage()
        storage.plain.values[ApiKeyStore.KEY] = "sk-legacy"
        storage.enc.failWrites = true

        val first = ApiKeyStore.forStorage(storage)
        assertEquals("sk-legacy", storage.plain.values[ApiKeyStore.KEY])
        assertTrue(storage.enc.values[ApiKeyStore.KEY].isNullOrEmpty())

        storage.enc.failWrites = false
        val second = ApiKeyStore.forStorage(storage)
        assertEquals("sk-legacy", second.get())
        assertEquals("sk-legacy", storage.enc.values[ApiKeyStore.KEY])
        assertTrue(storage.plain.isEmpty())
    }

    @Test
    fun failedEncryptedWriteFallsBackToPlainAndIsMigratedBackWhenRecovered() {
        val storage = FakeStorage()
        val store = ApiKeyStore.forStorage(storage)
        store.set("sk-old")
        assertEquals("sk-old", storage.enc.values[ApiKeyStore.KEY])

        storage.enc.failWrites = true
        store.set("sk-new")
        assertFalse(store.isEncrypted())
        assertEquals("sk-new", store.get())
        assertEquals("sk-new", storage.plain.values[ApiKeyStore.KEY])
        assertEquals("1", storage.plain.values[ApiKeyStore.PLAIN_MARKER])
        assertEquals("sk-old", storage.enc.values[ApiKeyStore.KEY])

        storage.enc.failWrites = false
        val recovered = ApiKeyStore.forStorage(storage)
        assertTrue(recovered.isEncrypted())
        assertEquals("sk-new", recovered.get())
        assertEquals("sk-new", storage.enc.values[ApiKeyStore.KEY])
        assertTrue(storage.plain.isEmpty())
    }

    @Test
    fun unreadableEncryptedStoreFallsBackWithoutDeletingIt() {
        val storage = FakeStorage()
        storage.enc.values[ApiKeyStore.KEY] = "sk-encrypted"
        val store = ApiKeyStore.forStorage(storage)
        assertEquals("sk-encrypted", store.get())

        storage.enc.failReads = true
        assertEquals("", store.get())
        assertEquals("sk-encrypted", storage.enc.values[ApiKeyStore.KEY])
        assertEquals(0, storage.encDeleteCount)
    }
}

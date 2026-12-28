package com.palmlink.app

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** JVM coverage of persistence and grant boundaries. The AndroidKeyStore provider
 * itself requires a separate Android test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrustedDevicesTest {
    private class TestKeys : TrustedDevices.Keys {
        val entries = mutableMapOf<String, SecretKey>()
        var unavailable = false
        override fun create(alias: String): SecretKey {
            check(!unavailable)
            return KeyGenerator.getInstance("AES").generateKey().also { entries[alias] = it }
        }
        override fun find(alias: String): SecretKey? {
            check(!unavailable)
            return entries[alias]
        }
        override fun delete(alias: String) {
            check(!unavailable)
            entries.remove(alias)
        }
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("palmlink_trust_v1", Context.MODE_PRIVATE)
    private val keys = TestKeys()
    private val peer = "100.64.0.1"
    private val second = "100.64.0.2"

    @Test fun independentRolesPersistAndRevocationSurvivesRestoringPreferences() {
        val store = TrustedDevices(context, keys)
        val hostSecret = newCode()
        val viewerSecret = newCode()
        assertTrue(store.save(true, peer, hostSecret))
        val id = prefs.all.keys.single()
        val saved = requireNotNull(prefs.getString(id, null))
        assertFalse(saved.contains(hostSecret))
        assertTrue(store.save(false, peer, viewerSecret))
        assertTrue(store.save(true, second, newCode()))
        val reopened = TrustedDevices(context, keys)
        assertEquals(hostSecret, reopened.load(true, peer))
        assertEquals(viewerSecret, reopened.load(false, peer))
        assertEquals(setOf(peer, second), reopened.addresses(true))
        assertEquals(setOf(peer), reopened.addresses(false))
        assertTrue(store.remove(true, peer))
        prefs.edit().putString(id, saved).commit()
        assertNull(reopened.load(true, peer))
        assertEquals(setOf(second), reopened.addresses(true))
        assertEquals(viewerSecret, reopened.load(false, peer))
    }

    @Test fun malformedOrMisplacedRecordsNeverAuthorize() {
        val store = TrustedDevices(context, keys)
        assertFalse(store.save(true, "192.168.0.1", newCode()))
        assertFalse(store.save(true, peer, "invalid"))
        assertTrue(prefs.all.isEmpty())
        assertTrue(store.save(true, peer, newCode()))
        val id = prefs.all.keys.single()
        val saved = prefs.getString(id, null)
        assertTrue(store.save(false, second, newCode()))
        val other = prefs.all.keys.single { it != id }
        // Even a shared test key cannot make a different role/address valid.
        keys.entries[other] = keys.entries.getValue(id)
        prefs.edit().putString(other, saved).commit()
        assertNull(store.load(false, second))
        assertTrue(store.save(true, peer, newCode()))
        prefs.edit().putString(id, saved).commit()
        assertNull(store.load(true, peer))
        prefs.edit().putString(id, "!".repeat(80)).commit()
        assertNull(store.load(true, peer))
        assertTrue(store.addresses(true).isEmpty())
    }

    @Test fun unavailableKeystoreNeverFallsBackToCleartext() {
        val store = TrustedDevices(context, keys)
        assertTrue(store.save(false, peer, newCode()))
        keys.unavailable = true
        assertNull(store.load(false, peer))
        assertFalse(store.remove(false, peer))
        assertFalse(store.save(true, peer, newCode()))
        assertTrue(prefs.all.isEmpty())
        keys.unavailable = false
        assertNull(store.load(false, peer))
    }
}

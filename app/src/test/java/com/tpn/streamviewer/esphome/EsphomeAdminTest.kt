package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.security.SecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EsphomeAdminTest {
    private class MapStore : SecretStore {
        val map = HashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private class FakeLink(
        var alive: Boolean = true,
        override var clientCount: Int = 0,
        override var port: Int = EsphomeSettings.PORT
    ) : EsphomeLink {
        var disconnects = 0
        var onDisconnect: () -> Unit = {}
        override val isAlive: Boolean get() = alive
        override fun disconnectClients() {
            disconnects++
            onDisconnect()
        }
    }

    private class Rig(val link: FakeLink? = null) {
        val store = MapStore()
        val keys = EsphomeKeyStore(store)
        var changes = 0
        val admin = EsphomeAdmin(
            settings = EsphomeSettings(store),
            keys = keys,
            identity = { EsphomeIdentityStore(store).identity() },
            link = { link },
            settingsChanged = { changes++ }
        )
    }

    @Test
    fun aFreshAdminIsOffAndNotRunning() {
        val status = Rig().admin.status()
        assertFalse(status.enabled)
        assertFalse(status.running)
        assertTrue(Regex("stream-viewer-[0-9a-f]{4}").matches(status.name))
        assertEquals(6053, status.port)
        assertEquals(0, status.clients)
    }

    @Test
    fun theSwitchIsSavedAndTheServiceIsTold() {
        val rig = Rig()
        rig.admin.setEnabled(true)
        assertTrue(rig.admin.status().enabled)
        assertEquals(1, rig.changes)
        rig.admin.setEnabled(false)
        assertFalse(rig.admin.status().enabled)
        assertEquals(2, rig.changes)
    }

    @Test
    fun aRunningServerShowsItsClients() {
        val rig = Rig(FakeLink(clientCount = 3))
        val status = rig.admin.status()
        assertTrue(status.running)
        assertEquals(3, status.clients)
    }

    @Test
    fun aServerThatIsNotAliveIsNotRunningAndHasNoClients() {
        val rig = Rig(FakeLink(alive = false, clientCount = 3))
        val status = rig.admin.status()
        assertFalse(status.running)
        assertEquals(0, status.clients)
    }

    @Test
    fun aRunningServerShowsThePortItReallyBound() {
        val rig = Rig(FakeLink(port = 6055))
        assertEquals(6055, rig.admin.status().port)
    }

    @Test
    fun aServerThatIsNotAliveShowsThePreferredPort() {
        val rig = Rig(FakeLink(alive = false, port = 6055))
        assertEquals(EsphomeSettings.PORT, rig.admin.status().port)
    }

    @Test
    fun theKeyIs32BytesAsBase64AndStaysTheSame() {
        val rig = Rig()
        val key = rig.admin.key()
        assertEquals(44, key.length)
        assertEquals(key, rig.admin.key())
        assertEquals(key, rig.keys.keyBase64())
    }

    @Test
    fun aNewKeyIsSavedBeforeTheClientsAreClosed() {
        val link = FakeLink(clientCount = 2)
        val rig = Rig(link)
        var keyAtDisconnect: String? = null
        link.onDisconnect = { keyAtDisconnect = rig.keys.keyBase64() }
        val old = rig.admin.key()

        val result = rig.admin.regenerateKey()

        assertNotEquals(old, result.key)
        assertEquals(44, result.key.length)
        assertEquals(result.key, rig.admin.key())
        assertEquals(result.key, keyAtDisconnect)
        assertEquals(2, result.disconnected)
        assertEquals(1, link.disconnects)
    }

    @Test
    fun aNewKeyWithoutARunningServerDisconnectsNobody() {
        val rig = Rig(null)
        val old = rig.admin.key()
        val result = rig.admin.regenerateKey()
        assertNotEquals(old, result.key)
        assertEquals(0, result.disconnected)
        assertEquals(result.key, rig.admin.key())
    }
}

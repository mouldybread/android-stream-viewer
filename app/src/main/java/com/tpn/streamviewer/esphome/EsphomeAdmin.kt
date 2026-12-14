package com.tpn.streamviewer.esphome

import java.util.Base64

/** What the page can see of the running ESPHome server. The server implements it. */
interface EsphomeLink {
    val isAlive: Boolean

    /** Clients that have started a connection and chose how to talk. */
    val clientCount: Int

    /** The port the server really listens on, which is the preferred port or a later one. */
    val port: Int get() = EsphomeSettings.PORT

    fun disconnectClients()
}

/**
 * The link between the service, which runs the ESPHome server, and the web routes. The service
 * sets [link] while the server runs and [onSettingsChanged] while it lives; the routes only read
 * them, so neither side holds the other.
 */
object EsphomeRuntime {
    @Volatile
    var link: EsphomeLink? = null

    /** Called after the switch changed, so the service starts or stops the server at once. */
    @Volatile
    var onSettingsChanged: (() -> Unit)? = null
}

/**
 * What the Home Assistant (ESPHome) box of the page does (#42, CP8): the switch, the status, the
 * key and a new key. It has no Android types.
 */
class EsphomeAdmin(
    private val settings: EsphomeSettings,
    private val keys: EsphomeKeyStore,
    private val identity: () -> DeviceIdentity,
    private val link: () -> EsphomeLink?,
    private val settingsChanged: () -> Unit
) {
    /** [running] is whether the server is listening, which lags a moment behind [enabled]. */
    data class Status(
        val enabled: Boolean,
        val running: Boolean,
        val name: String,
        val port: Int,
        val clients: Int
    )

    data class Regenerated(val key: String, val disconnected: Int)

    fun status(): Status {
        val live = link()?.takeIf { it.isAlive }
        return Status(
            enabled = settings.enabled,
            running = live != null,
            name = identity().name,
            port = live?.port ?: EsphomeSettings.PORT,
            clients = live?.clientCount ?: 0
        )
    }

    /** Saves the switch and tells the service, which starts or stops the server. */
    fun setEnabled(on: Boolean) {
        settings.enabled = on
        settingsChanged()
    }

    /** The key as base64. It is made when there is none. */
    fun key(): String = keys.keyBase64()

    /**
     * Makes a new key, then closes every client, so a client that connects again meets the new
     * key. The server reads the key at each handshake, so it needs no restart.
     */
    fun regenerateKey(): Regenerated {
        val fresh = keys.regenerate()
        val text = try {
            Base64.getEncoder().encodeToString(fresh)
        } finally {
            fresh.fill(0)
        }
        val live = link()
        val count = live?.clientCount ?: 0
        live?.disconnectClients()
        return Regenerated(text, count)
    }
}

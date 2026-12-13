package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.entities.CameraFakeBackend
import com.tpn.streamviewer.esphome.entities.FakeHomeBackend
import com.tpn.streamviewer.esphome.entities.HomeState
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the real aioesphomeapi client (scripts/ci/esphome_client.py) against the server. It needs
 * Python with aioesphomeapi installed, so it runs only when ESPHOME_INTEROP=1; CI sets that after
 * installing the pinned client. ESPHOME_PYTHON names the interpreter (default python3).
 */
class EsphomeInteropTest {
    private val identity = DeviceIdentity(name = "sv-interop", macAddress = "02:00:00:00:00:01")
    private val key = ByteArray(32) { (it * 3 + 1).toByte() }
    private val keyText: String get() = Base64.getEncoder().encodeToString(key)

    private fun assumeInterop() = assumeTrue(
        "Set ESPHOME_INTEROP=1 with aioesphomeapi installed to run this",
        System.getenv("ESPHOME_INTEROP") == "1"
    )

    @Test
    fun `the aioesphomeapi client connects, reads the device and disconnects`() {
        assumeInterop()
        val server = EsphomeServer.start(identity, 0)
        try {
            runClient(server)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `the aioesphomeapi client lists the entities, reads their states and commands two of them`() {
        assumeInterop()
        val backend = FakeHomeBackend().apply {
            home = HomeState(playing = true, playingNow = "HALL", player = "media3")
        }
        val server = EsphomeServer.start(identity, 0, EsphomeServer.Limits(pushIntervalMs = 100L), backend)
        try {
            runClient(server, "home")
            assertEquals(listOf("lowPower:true", "stop"), backend.calls.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `the aioesphomeapi client also sees the camera entities and switches a camera`() {
        assumeInterop()
        val backend = CameraFakeBackend()
        backend.fake.home = HomeState(playing = true, playingNow = "HALL", player = "media3")
        val server = EsphomeServer.start(identity, 0, EsphomeServer.Limits(pushIntervalMs = 100L), backend)
        try {
            runClient(server, "cameras")
            assertEquals(listOf("lowPower:true", "stop"), backend.fake.calls.toList())
            assertEquals(listOf("camera:id2:true"), backend.cameraCalls.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `the aioesphomeapi client connects with the key to a server that accepts encryption only`() {
        assumeInterop()
        val server = EsphomeServer.start(
            identity, 0, EsphomeServer.Limits(allowPlaintext = false), null, { key.copyOf() }
        )
        try {
            runClient(server, "noise", keyText)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `the aioesphomeapi client with the encrypted entities sees the same list and commands`() {
        assumeInterop()
        val backend = CameraFakeBackend()
        backend.fake.home = HomeState(playing = true, playingNow = "HALL", player = "media3")
        val server = EsphomeServer.start(
            identity, 0, EsphomeServer.Limits(pushIntervalMs = 100L, allowPlaintext = false), backend, { key.copyOf() }
        )
        try {
            runClient(server, "noise-cameras", keyText)
            assertEquals(listOf("lowPower:true", "stop"), backend.fake.calls.toList())
            assertEquals(listOf("camera:id2:true"), backend.cameraCalls.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `the aioesphomeapi client with a wrong key is told that the key is wrong`() {
        assumeInterop()
        val server = EsphomeServer.start(
            identity, 0, EsphomeServer.Limits(allowPlaintext = false), null, { key.copyOf() }
        )
        try {
            val wrong = Base64.getEncoder().encodeToString(ByteArray(32) { 9 })
            runClient(server, "wrongkey", wrong)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `the aioesphomeapi client without a key is told that the device needs encryption`() {
        assumeInterop()
        val server = EsphomeServer.start(
            identity, 0, EsphomeServer.Limits(allowPlaintext = false), null, { key.copyOf() }
        )
        try {
            runClient(server, "plain-refused")
        } finally {
            server.stop()
        }
    }

    private fun runClient(server: EsphomeServer, vararg extra: String) {
        val python = System.getenv("ESPHOME_PYTHON") ?: "python3"
        val command = listOf(
            python,
            findScript().path,
            server.port.toString(),
            identity.name,
            identity.macAddress
        ) + extra
        val process = ProcessBuilder(command).redirectErrorStream(true).start()

        if (!process.waitFor(90, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            fail("The client did not finish in 90 seconds")
        }
        val output = process.inputStream.bufferedReader().readText()
        assertEquals("The client failed:\n$output", 0, process.exitValue())
    }

    private fun findScript(): File {
        val relative = "scripts/ci/esphome_client.py"
        val candidates = listOf(File(relative), File("../$relative"), File("../../$relative"))
        return candidates.firstOrNull { it.isFile } ?: throw AssertionError("$relative was not found")
    }
}

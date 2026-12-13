package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import java.io.File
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
    @Test
    fun `the aioesphomeapi client connects, reads the device and disconnects`() {
        assumeTrue(
            "Set ESPHOME_INTEROP=1 with aioesphomeapi installed to run this",
            System.getenv("ESPHOME_INTEROP") == "1"
        )
        val identity = DeviceIdentity(name = "sv-interop", macAddress = "02:00:00:00:00:01")
        val server = EsphomeServer.start(identity, 0)
        try {
            val python = System.getenv("ESPHOME_PYTHON") ?: "python3"
            val process = ProcessBuilder(
                python,
                findScript().path,
                server.port.toString(),
                identity.name,
                identity.macAddress
            ).redirectErrorStream(true).start()

            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                fail("The client did not finish in 90 seconds")
            }
            val output = process.inputStream.bufferedReader().readText()
            assertEquals("The client failed:\n$output", 0, process.exitValue())
        } finally {
            server.stop()
        }
    }

    private fun findScript(): File {
        val relative = "scripts/ci/esphome_client.py"
        val candidates = listOf(File(relative), File("../$relative"), File("../../$relative"))
        return candidates.firstOrNull { it.isFile } ?: throw AssertionError("$relative was not found")
    }
}

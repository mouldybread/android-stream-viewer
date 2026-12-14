package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.EsphomeIdentityStore
import com.tpn.streamviewer.security.SecretStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class PortFallbackTest {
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

    private val held = ArrayList<ServerSocket>()
    private val servers = ArrayList<EsphomeServer>()

    @After
    fun cleanUp() {
        for (server in servers) server.stop()
        servers.clear()
        for (socket in held) {
            try {
                socket.close()
            } catch (e: IOException) {
                // Nothing more can be done with it.
            }
        }
        held.clear()
    }

    private inline fun <reified E : Throwable> thrown(block: () -> Unit): E {
        try {
            block()
        } catch (e: Throwable) {
            if (e is E) return e
            throw e
        }
        throw AssertionError("Expected " + E::class.java.simpleName)
    }

    private fun busy(port: Int) = BindException("Address already in use: $port")

    private fun identity() = EsphomeIdentityStore(MapStore()).identity()

    /** Holds [count] ports in a row with listening sockets and returns the first. */
    private fun holdRun(count: Int): Int {
        repeat(100) {
            val probe = ServerSocket(0)
            val base = probe.localPort
            probe.close()
            val run = ArrayList<ServerSocket>()
            try {
                for (i in 0 until count) {
                    val socket = ServerSocket()
                    run.add(socket)
                    socket.bind(InetSocketAddress(base + i))
                }
                held.addAll(run)
                return base
            } catch (e: IOException) {
                for (socket in run) {
                    try {
                        socket.close()
                    } catch (e2: IOException) {
                        // Try another base.
                    }
                }
            }
        }
        throw AssertionError("No run of $count free ports was found")
    }

    @Test
    fun aFreeFirstPortIsUsedAndNothingElseIsTried() {
        val tried = ArrayList<Int>()
        val result = PortFallback.firstFree(6053, 20) { port ->
            tried.add(port)
            "bound $port"
        }
        assertEquals("bound 6053", result)
        assertEquals(listOf(6053), tried)
    }

    @Test
    fun aBusyPortMovesOnToTheNextOneInOrder() {
        val tried = ArrayList<Int>()
        val result = PortFallback.firstFree(5000, 20) { port ->
            tried.add(port)
            if (port < 5003) throw busy(port)
            port
        }
        assertEquals(5003, result)
        assertEquals(listOf(5000, 5001, 5002, 5003), tried)
    }

    @Test
    fun aBindExceptionInsideAnotherExceptionCountsAsBusy() {
        val tried = ArrayList<Int>()
        val result = PortFallback.firstFree(5000, 20) { port ->
            tried.add(port)
            if (port == 5000) throw IOException("could not start", busy(port))
            port
        }
        assertEquals(5001, result)
        assertEquals(listOf(5000, 5001), tried)
        assertTrue(PortFallback.isBusy(RuntimeException("outer", IOException("middle", busy(1)))))
        assertFalse(PortFallback.isBusy(IOException("other")))
    }

    @Test
    fun anyOtherFailureIsThrownAtOnce() {
        for (error in listOf<Exception>(IOException("disk"), IllegalStateException("bad"))) {
            val tried = ArrayList<Int>()
            val caught = thrown<Exception> {
                PortFallback.firstFree<Int>(5000, 20) { port ->
                    tried.add(port)
                    throw error
                }
            }
            assertTrue(caught === error)
            assertEquals(listOf(5000), tried)
        }
    }

    @Test
    fun whenEveryPortIsBusyItNamesTheRangeAndKeepsTheCause() {
        val tried = ArrayList<Int>()
        val caught = thrown<BindException> {
            PortFallback.firstFree<Int>(7000, 20) { port ->
                tried.add(port)
                throw busy(port)
            }
        }
        assertEquals((7000..7019).toList(), tried)
        assertTrue(caught.message!!.contains("7000"))
        assertTrue(caught.message!!.contains("7019"))
        assertTrue(caught.cause is BindException)
    }

    @Test
    fun theRangeStopsAtPort65535() {
        val tried = ArrayList<Int>()
        val caught = thrown<BindException> {
            PortFallback.firstFree<Int>(65534, 20) { port ->
                tried.add(port)
                throw busy(port)
            }
        }
        assertEquals(listOf(65534, 65535), tried)
        assertTrue(caught.message!!.contains("65535"))
    }

    @Test
    fun portsAndCountsOutOfRangeAreRefused() {
        thrown<IllegalArgumentException> { PortFallback.firstFree<Int>(0, 20) { it } }
        thrown<IllegalArgumentException> { PortFallback.firstFree<Int>(65536, 20) { it } }
        thrown<IllegalArgumentException> { PortFallback.firstFree<Int>(5000, 0) { it } }
    }

    @Test
    fun theDefaultIsTwentyPortsFromThePreferredPort() {
        assertEquals(20, PortFallback.DEFAULT_TRIES)
        val tried = ArrayList<Int>()
        thrown<BindException> {
            PortFallback.firstFree<Int>(6053, PortFallback.DEFAULT_TRIES) { port ->
                tried.add(port)
                throw busy(port)
            }
        }
        assertEquals(6053, tried.first())
        assertEquals(6072, tried.last())
        assertEquals(20, tried.size)
    }

    @Test
    fun realSocketsHeldInARowAreSkipped() {
        val base = holdRun(3)
        val tried = ArrayList<Int>()
        val socket = PortFallback.firstFree(base, 20) { port ->
            tried.add(port)
            ServerSocket().also { it.bind(InetSocketAddress(port)) }
        }
        held.add(socket)
        assertEquals(base + 3, socket.localPort)
        assertEquals(listOf(base, base + 1, base + 2, base + 3), tried)
    }

    @Test
    fun theRealServerMovesPastBusyPortsAndAcceptsAConnection() {
        val base = holdRun(3)
        val server = PortFallback.firstFree(base, 20) { port -> EsphomeServer.start(identity(), port) }
        servers.add(server)
        assertEquals(base + 3, server.port)
        assertTrue(server.isAlive)
        Socket("127.0.0.1", server.port).use { assertTrue(it.isConnected) }
    }

    @Test
    fun aSecondRealServerMovesUpWhileTheFirstKeepsRunning() {
        val first = EsphomeServer.start(identity(), 0)
        servers.add(first)
        val second = PortFallback.firstFree(first.port, 20) { port -> EsphomeServer.start(identity(), port) }
        servers.add(second)
        assertTrue(second.port > first.port)
        assertTrue(first.isAlive)
        assertTrue(second.isAlive)
    }
}
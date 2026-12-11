package com.tpn.streamviewer.supervisor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSupervisorTest {
    private class FakeScheduler : Scheduler {
        class Task(val delayMs: Long, val run: () -> Unit) {
            var cancelled = false
        }

        val tasks = mutableListOf<Task>()

        override fun postDelayed(delayMs: Long, task: () -> Unit): Cancellable {
            val entry = Task(delayMs, task)
            tasks.add(entry)
            return object : Cancellable {
                override fun cancel() {
                    entry.cancelled = true
                }
            }
        }

        fun pending(): List<Task> = tasks.filter { !it.cancelled }

        fun fireNext() {
            val next = pending().first()
            tasks.remove(next)
            next.run()
        }
    }

    private class FakeServer(var alive: Boolean = true) : ManagedServer {
        var stopped = false
        override val isAlive: Boolean get() = alive
        override fun stop() {
            stopped = true
            alive = false
        }
    }

    private class Harness {
        val scheduler = FakeScheduler()
        val servers = mutableListOf<FakeServer>()
        var failStart = false
        var failPrepare = false
        var enabled = true
        var gaveUp = false
        val states = mutableListOf<SupervisorState>()

        val supervisor = ServerSupervisor(
            scheduler = scheduler,
            isEnabled = { enabled },
            prepare = { if (failPrepare) throw IllegalStateException("not allowed") },
            startServer = {
                if (failStart) throw java.net.BindException("in use")
                FakeServer().also { servers.add(it) }
            },
            onState = { states.add(it) },
            onGiveUp = { gaveUp = true }
        )
    }

    @Test
    fun repeatedStartsKeepOneHealthyServer() {
        val h = Harness()
        h.supervisor.reconcile()
        h.supervisor.reconcile()
        h.supervisor.reconcile()
        assertEquals(1, h.servers.size)
        assertEquals(SupervisorState.Running, h.supervisor.state)
    }

    @Test
    fun aDeadServerIsReplaced() {
        val h = Harness()
        h.supervisor.reconcile()
        h.servers[0].alive = false
        h.supervisor.reconcile()
        assertEquals(2, h.servers.size)
        assertTrue(h.servers[0].stopped)
        assertTrue(h.servers[1].alive)
    }

    @Test
    fun bindFailureRetriesWithGrowingDelaysThenStopsQuickRetries() {
        val h = Harness()
        h.failStart = true
        h.supervisor.reconcile()
        val delays = mutableListOf<Long>()
        delays.add(h.scheduler.pending().single().delayMs)
        repeat(4) {
            h.scheduler.fireNext()
            delays.add(h.scheduler.pending().single().delayMs)
        }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 80_000L), delays)

        h.scheduler.fireNext()
        assertTrue(h.scheduler.pending().isEmpty())
        assertTrue(h.supervisor.state is SupervisorState.Failed)
        assertFalse(h.gaveUp)
    }

    @Test
    fun aLaterPeriodicCheckStillTriesAfterTheQuickRetriesStop() {
        val h = Harness()
        h.failStart = true
        h.supervisor.reconcile()
        repeat(5) { h.scheduler.fireNext() }
        assertTrue(h.supervisor.state is SupervisorState.Failed)

        h.failStart = false
        h.supervisor.reconcile()
        assertEquals(SupervisorState.Running, h.supervisor.state)
        assertEquals(1, h.servers.size)
    }

    @Test
    fun successResetsTheBackoff() {
        val h = Harness()
        h.failStart = true
        h.supervisor.reconcile()
        h.scheduler.fireNext()
        assertEquals(10_000L, h.scheduler.pending().single().delayMs)

        h.failStart = false
        h.scheduler.fireNext()
        assertEquals(SupervisorState.Running, h.supervisor.state)

        h.servers[0].alive = false
        h.failStart = true
        h.supervisor.reconcile()
        assertEquals(5_000L, h.scheduler.pending().single().delayMs)
    }

    @Test
    fun failedForegroundPromotionRetriesThenGivesUpAndShutsDown() {
        val h = Harness()
        h.failPrepare = true
        h.supervisor.reconcile()
        repeat(5) { h.scheduler.fireNext() }
        assertTrue(h.gaveUp)
        assertTrue(h.supervisor.isShutDown)
        assertTrue(h.scheduler.pending().isEmpty())
        assertEquals(0, h.servers.size)
    }

    @Test
    fun failedForegroundPromotionThatRecoversStartsTheServer() {
        val h = Harness()
        h.failPrepare = true
        h.supervisor.reconcile()
        h.failPrepare = false
        h.scheduler.fireNext()
        assertEquals(SupervisorState.Running, h.supervisor.state)
        assertEquals(1, h.servers.size)
    }

    @Test
    fun turningTheServerOffStopsItAndCancelsTheRetry() {
        val h = Harness()
        h.supervisor.reconcile()
        h.servers[0].alive = false
        h.failStart = true
        h.supervisor.reconcile()
        assertEquals(1, h.scheduler.pending().size)

        h.enabled = false
        h.supervisor.reconcile()
        assertTrue(h.scheduler.pending().isEmpty())
        assertEquals(SupervisorState.Stopped, h.supervisor.state)
    }

    @Test
    fun aReconcileCancelsThePendingRetry() {
        val h = Harness()
        h.failStart = true
        h.supervisor.reconcile()
        h.supervisor.reconcile()
        h.supervisor.reconcile()
        assertEquals(1, h.scheduler.pending().size)
    }

    @Test
    fun shutdownWithARetryPendingStartsNothingEvenIfTheCallbackFiresLate() {
        val h = Harness()
        h.failStart = true
        h.supervisor.reconcile()
        val late = h.scheduler.tasks.single()
        h.supervisor.shutdown()
        h.failStart = false
        late.run()
        assertEquals(0, h.servers.size)
        assertEquals(SupervisorState.Stopped, h.supervisor.state)
    }

    @Test
    fun shutdownStopsARunningServer() {
        val h = Harness()
        h.supervisor.reconcile()
        h.supervisor.shutdown()
        assertTrue(h.servers[0].stopped)
        h.supervisor.reconcile()
        assertEquals(1, h.servers.size)
    }
}

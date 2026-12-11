package com.tpn.streamviewer.supervisor

interface Cancellable {
    fun cancel()
}

/** Runs a task later on the thread that calls [ServerSupervisor.reconcile]. */
interface Scheduler {
    fun postDelayed(delayMs: Long, task: () -> Unit): Cancellable
}

interface ManagedServer {
    val isAlive: Boolean
    fun stop()
}

sealed class SupervisorState {
    object Stopped : SupervisorState()
    object Running : SupervisorState()
    data class Retrying(val attempt: Int, val delaySeconds: Int, val reason: String) : SupervisorState()
    data class Failed(val reason: String) : SupervisorState()
}

/**
 * Keeps the web server running. It has no Android types, so it is tested on the JVM; the service
 * supplies the notification, a Handler-backed [Scheduler] and the real server.
 *
 * [reconcile] is the only entry point: a service start, a settings change, the periodic check and
 * the retry all call it. It must always be called from one thread (the main thread).
 *
 * 1. Do nothing once shut down.
 * 2. Cancel the pending retry, so at most one retry is ever pending.
 * 3. Run [prepare] (promote to foreground). If it throws, that is a failed attempt.
 * 4. If the server is turned off, stop it and reset the attempt count.
 * 5. If the server is alive, leave it alone and reset the attempt count.
 * 6. Otherwise stop the stale server and start a new one. If that throws, it is a failed attempt.
 *
 * A failed attempt schedules one retry after 5, 10, 20, 40 and then 80 seconds, at most five
 * retries. When they run out: if foreground promotion failed, the supervisor shuts down and calls
 * [onGiveUp]; if binding failed, quick retries stop and the next periodic [reconcile] tries again.
 */
class ServerSupervisor(
    private val scheduler: Scheduler,
    private val isEnabled: () -> Boolean,
    private val prepare: () -> Unit,
    private val startServer: () -> ManagedServer,
    private val onState: (SupervisorState) -> Unit = {},
    private val onGiveUp: () -> Unit = {},
    private val backoff: Backoff = Backoff()
) {
    private var server: ManagedServer? = null
    private var retry: Cancellable? = null
    private var shutDown = false

    var state: SupervisorState = SupervisorState.Stopped
        private set

    val isShutDown: Boolean get() = shutDown

    fun reconcile() {
        if (shutDown) return
        retry?.cancel()
        retry = null

        try {
            prepare()
        } catch (e: Exception) {
            fail("Could not run in the foreground: ${e.message}", promotion = true)
            return
        }

        if (!isEnabled()) {
            stopServer()
            backoff.reset()
            setState(SupervisorState.Stopped)
            return
        }

        val current = server
        if (current != null && current.isAlive) {
            backoff.reset()
            setState(SupervisorState.Running)
            return
        }

        stopServer()
        try {
            server = startServer()
        } catch (e: Exception) {
            fail("Could not start the server: ${e.message}", promotion = false)
            return
        }
        backoff.reset()
        setState(SupervisorState.Running)
    }

    /** Cancels the retry and stops the server. A retry that fires late finds this closed. */
    fun shutdown() {
        shutDown = true
        retry?.cancel()
        retry = null
        stopServer()
        setState(SupervisorState.Stopped)
    }

    private fun fail(reason: String, promotion: Boolean) {
        if (backoff.attempts >= MAX_RETRIES) {
            if (promotion) {
                shutdown()
                onGiveUp()
            } else {
                setState(SupervisorState.Failed(reason))
            }
            return
        }
        val delay = backoff.nextDelayMs()
        setState(SupervisorState.Retrying(backoff.attempts, (delay / 1000L).toInt(), reason))
        retry = scheduler.postDelayed(delay) {
            retry = null
            reconcile()
        }
    }

    private fun stopServer() {
        val current = server ?: return
        server = null
        try {
            current.stop()
        } catch (e: Exception) {
            // A server that cannot be stopped is dropped; the next start binds a new one.
        }
    }

    private fun setState(next: SupervisorState) {
        state = next
        onState(next)
    }

    companion object {
        const val MAX_RETRIES = 5
    }
}

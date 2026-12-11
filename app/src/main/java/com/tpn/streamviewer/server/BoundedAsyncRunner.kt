package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD
import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs client connections on a fixed pool with a short queue instead of a new thread per
 * connection. When the pool and queue are full the connection is closed.
 */
internal class BoundedAsyncRunner(maxThreads: Int = 16, queueSize: Int = 32) : NanoHTTPD.AsyncRunner {
    private val counter = AtomicInteger()

    private val executor = ThreadPoolExecutor(
        maxThreads,
        maxThreads,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue<Runnable>(queueSize),
        ThreadFactory { task ->
            val thread = Thread(task, "web-" + counter.incrementAndGet())
            thread.isDaemon = true
            thread
        }
    )

    private val running = Collections.synchronizedList(ArrayList<NanoHTTPD.ClientHandler>())

    init {
        executor.allowCoreThreadTimeOut(true)
    }

    override fun closeAll() {
        for (handler in ArrayList(running)) {
            handler.close()
        }
    }

    override fun closed(clientHandler: NanoHTTPD.ClientHandler) {
        running.remove(clientHandler)
    }

    override fun exec(clientHandler: NanoHTTPD.ClientHandler) {
        running.add(clientHandler)
        try {
            executor.execute(clientHandler)
        } catch (e: RejectedExecutionException) {
            running.remove(clientHandler)
            clientHandler.close()
        }
    }
}

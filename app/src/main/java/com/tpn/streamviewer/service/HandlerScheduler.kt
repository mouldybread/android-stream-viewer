package com.tpn.streamviewer.service

import android.os.Handler
import com.tpn.streamviewer.supervisor.Cancellable
import com.tpn.streamviewer.supervisor.Scheduler

/** The supervisor's scheduler on the main thread. */
class HandlerScheduler(private val handler: Handler) : Scheduler {
    override fun postDelayed(delayMs: Long, task: () -> Unit): Cancellable {
        val runnable = Runnable { task() }
        handler.postDelayed(runnable, delayMs)
        return object : Cancellable {
            override fun cancel() {
                handler.removeCallbacks(runnable)
            }
        }
    }
}

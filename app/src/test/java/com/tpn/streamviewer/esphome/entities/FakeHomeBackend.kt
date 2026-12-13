package com.tpn.streamviewer.esphome.entities

import java.util.concurrent.CopyOnWriteArrayList

/** A backend that records what it is asked to do and changes its state the way the app would. */
class FakeHomeBackend : HomeBackend {
    @Volatile
    var home = HomeState()

    @Volatile
    var players = listOf("media3", "exoplayer")

    @Volatile
    var streams = listOf("HALL", "DOOR")

    val calls = CopyOnWriteArrayList<String>()

    override fun readState(): HomeState = home
    override fun playerIds(): List<String> = players
    override fun streamNames(): List<String> = streams

    override fun stop() {
        calls.add("stop")
    }

    override fun stopTour() {
        calls.add("stopTour")
    }

    override fun startTour(intervalSeconds: Int) {
        calls.add("startTour:$intervalSeconds")
    }

    override fun setBurnIn(enabled: Boolean) {
        calls.add("burnIn:$enabled")
        home = home.copy(burnIn = enabled)
    }

    override fun setLowPower(enabled: Boolean) {
        calls.add("lowPower:$enabled")
        home = home.copy(lowPower = enabled)
    }

    override fun setPlayer(id: String) {
        calls.add("player:$id")
        home = home.copy(player = id)
    }

    override fun setTourInterval(seconds: Int) {
        calls.add("tourInterval:$seconds")
        home = home.copy(tourInterval = seconds)
    }

    override fun setDefaultStream(name: String?) {
        calls.add("defaultStream:$name")
        home = home.copy(defaultStream = name)
    }
}

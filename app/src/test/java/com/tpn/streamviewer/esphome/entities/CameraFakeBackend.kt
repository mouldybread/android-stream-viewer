package com.tpn.streamviewer.esphome.entities

import java.util.concurrent.CopyOnWriteArrayList

/**
 * A [FakeHomeBackend] with saved cameras. The camera calls are recorded in [cameraCalls]; showing a
 * camera makes it the one that is playing, as the app does.
 */
class CameraFakeBackend(val fake: FakeHomeBackend = FakeHomeBackend()) : HomeBackend by fake {
    @Volatile
    var cameraList = listOf(
        CameraInfo("id1", "Hall camera", "HALL", true),
        CameraInfo("id2", "Door camera", "DOOR", false)
    )

    val cameraCalls = CopyOnWriteArrayList<String>()

    override fun cameras(): List<CameraInfo> = cameraList

    override fun readState(): HomeState =
        fake.readState().copy(cameraEnabled = cameraList.associate { it.id to it.enabled })

    override fun setCameraEnabled(id: String, enabled: Boolean) {
        cameraCalls.add("camera:$id:$enabled")
        cameraList = cameraList.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }

    override fun showCamera(streamName: String) {
        cameraCalls.add("show:$streamName")
        fake.home = fake.home.copy(playing = true, playingNow = streamName)
    }
}

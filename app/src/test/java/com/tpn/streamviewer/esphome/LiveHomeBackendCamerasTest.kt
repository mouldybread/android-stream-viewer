package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.esphome.entities.CameraFakeBackend
import com.tpn.streamviewer.esphome.entities.CameraInfo
import com.tpn.streamviewer.esphome.entities.HomeBackend
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveHomeBackendCamerasTest {
    @Test
    fun `the cameras and their commands go to the current web server and are ignored without one`() {
        val first = CameraFakeBackend()
        var current: HomeBackend? = first
        val live = LiveHomeBackend { current }
        assertEquals(first.cameraList, live.cameras())
        live.setCameraEnabled("id2", true)
        live.showCamera("HALL")
        assertEquals(listOf("camera:id2:true", "show:HALL"), first.cameraCalls.toList())

        current = null
        assertEquals(emptyList<CameraInfo>(), live.cameras())
        live.setCameraEnabled("id1", false)
        live.showCamera("DOOR")
        assertEquals(2, first.cameraCalls.size)
    }
}

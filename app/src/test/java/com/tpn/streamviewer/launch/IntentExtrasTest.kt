package com.tpn.streamviewer.launch

import com.tpn.streamviewer.CameraConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntentExtrasTest {
    private fun camera(name: String, stream: String) =
        CameraConfig(id = "id-$name", name = name, streamName = stream, enabled = true, protocol = "mse", order = 0)

    @Test
    fun textExtrasAreKept() {
        assertEquals("FRONTDOOR", IntentExtras.asText("FRONTDOOR"))
        assertEquals("front door", IntentExtras.asText("  front door "))
    }

    @Test
    fun typedExtrasFromLauncherToolsBecomeText() {
        assertEquals("1", IntentExtras.asText(1))
        assertEquals("12", IntentExtras.asText(12L))
        assertEquals("true", IntentExtras.asText(true))
        assertEquals("false", IntentExtras.asText(false))
        assertEquals("1.5", IntentExtras.asText(1.5))
        assertEquals("2.5", IntentExtras.asText(2.5f))
    }

    @Test
    fun emptyAndUnsupportedExtrasAreIgnored() {
        assertNull(IntentExtras.asText(null))
        assertNull(IntentExtras.asText("   "))
        assertNull(IntentExtras.asText(listOf("a")))
        assertNull(IntentExtras.asText(arrayOf("a")))
    }

    @Test
    fun aCameraIsFoundByNameOrStreamNameIgnoringCase() {
        val cameras = listOf(camera("FRONTDOOR", "front_door"), camera("1", "cam1"), camera("true", "cam_true"))
        assertEquals("FRONTDOOR", IntentExtras.findCamera(cameras, "frontdoor")?.name)
        assertEquals("FRONTDOOR", IntentExtras.findCamera(cameras, "FRONT_DOOR")?.name)
        assertEquals("1", IntentExtras.findCamera(cameras, IntentExtras.asText(1)!!)?.name)
        assertEquals("true", IntentExtras.findCamera(cameras, IntentExtras.asText(true)!!)?.name)
        assertNull(IntentExtras.findCamera(cameras, "missing"))
    }
}

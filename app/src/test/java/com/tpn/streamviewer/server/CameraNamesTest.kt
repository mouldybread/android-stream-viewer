package com.tpn.streamviewer.server

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraNamesTest {
    @Test
    fun namesAreJoinedWithCommas() {
        assertEquals("FRONTDOOR,DRIVEWAY", CameraNames.join(listOf("FRONTDOOR", "DRIVEWAY")))
        assertEquals("", CameraNames.join(emptyList()))
    }

    @Test
    fun aCommaInsideANameDoesNotSplitIt() {
        val joined = CameraNames.join(listOf("Front, door", "Back"))
        assertEquals(2, joined.split(",").size)
        assertEquals("Front  door,Back", joined)
    }
}

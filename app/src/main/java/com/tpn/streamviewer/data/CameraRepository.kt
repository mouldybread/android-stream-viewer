package com.tpn.streamviewer.data

import com.tpn.streamviewer.CameraConfig

/** The camera list. Every change goes through one lock, so concurrent requests cannot lose updates. */
interface CameraRepository {
    fun loadCameras(): List<CameraConfig>

    /** Replaces the whole list. Throws when the list could not be written. */
    fun saveCameras(cameras: List<CameraConfig>)

    /**
     * Reads the list, lets [block] change it and writes it back, all under the lock. Nothing is
     * written when [block] throws. Returns what [block] returns.
     */
    fun <T> update(block: (MutableList<CameraConfig>) -> T): T
}

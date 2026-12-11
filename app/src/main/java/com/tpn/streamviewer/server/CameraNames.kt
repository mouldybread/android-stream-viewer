package com.tpn.streamviewer.server

/** The comma-separated list that GET /api/camera-names returns. */
internal object CameraNames {
    /** A comma inside a name would split it in two, so it becomes a space. /api/cameras is lossless. */
    fun join(names: List<String>): String =
        names.joinToString(",") { it.replace(',', ' ').trim() }
}

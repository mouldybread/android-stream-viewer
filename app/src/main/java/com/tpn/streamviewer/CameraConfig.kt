package com.tpn.streamviewer

data class CameraConfig(
    val id: String,
    val name: String,
    val streamName: String,
    var enabled: Boolean,
    var protocol: String,
    var order: Int
)

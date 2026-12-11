package com.tpn.streamviewer.launch

import com.tpn.streamviewer.CameraConfig

/**
 * Reads the camera_name launch extra the way launcher tools send it. A tool that builds extras
 * from text may send a number or a boolean (a camera named 1 arrives as an Int), so every simple
 * type is turned back into text. Stream Viewer knows nothing about any particular launcher.
 */
object IntentExtras {
    fun asText(value: Any?): String? {
        val text = when (value) {
            null -> return null
            is CharSequence -> value.toString()
            is Boolean, is Int, is Long, is Short, is Byte, is Double, is Float -> value.toString()
            else -> return null
        }
        return text.trim().ifEmpty { null }
    }

    /** Matches the camera name or its stream name, ignoring case. */
    fun findCamera(cameras: List<CameraConfig>, requested: String): CameraConfig? =
        cameras.find { cam ->
            cam.name.equals(requested, ignoreCase = true) ||
                cam.streamName.equals(requested, ignoreCase = true)
        }
}

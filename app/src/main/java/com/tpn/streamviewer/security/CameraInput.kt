package com.tpn.streamviewer.security

/**
 * Rules for camera fields that arrive over the API. Ids are letters, digits, underscore and
 * hyphen (the app generates UUIDs), so an id can never carry markup or quotes.
 */
object CameraInput {
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val PROTOCOLS = setOf("mse", "webrtc", "auto")
    private const val MAX_TEXT = 128

    fun isValidId(id: String): Boolean = ID.matches(id)

    fun isValidStreamName(name: String): Boolean = isValidText(name)

    /** mse, webrtc or auto, in any letter case. */
    fun isValidProtocol(protocol: String): Boolean = protocol.lowercase() in PROTOCOLS

    /** Returns an error message, or null when the three fields are acceptable. */
    fun validate(id: String, name: String, streamName: String): String? {
        if (!isValidId(id)) return "Invalid camera id"
        if (!isValidText(name)) return "Invalid camera name"
        if (!isValidText(streamName)) return "Invalid stream name"
        return null
    }

    private fun isValidText(value: String): Boolean =
        value.isNotBlank() && value.length <= MAX_TEXT && value.none { it.isISOControl() }
}

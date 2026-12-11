package com.tpn.streamviewer.security

/**
 * Rules for camera fields that arrive over the API. Ids are letters, digits, underscore and
 * hyphen (the app generates UUIDs), so an id can never carry markup or quotes.
 */
object CameraInput {
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val PROTOCOL = Regex("^[A-Za-z0-9]{1,16}$")
    private const val MAX_TEXT = 128

    fun isValidId(id: String): Boolean = ID.matches(id)

    fun isValidStreamName(name: String): Boolean = isValidText(name)

    fun isValidProtocol(protocol: String): Boolean = PROTOCOL.matches(protocol)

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

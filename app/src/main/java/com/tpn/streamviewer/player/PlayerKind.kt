package com.tpn.streamviewer.player

/** The players the app can use. [id] is the value used in settings and in the API. */
enum class PlayerKind(val id: String) {
    WEBVIEW("webview"),
    MEDIA3("media3");

    companion object {
        val DEFAULT: PlayerKind = WEBVIEW

        /** The player named by [value] (any letter case, surrounding spaces ignored), or null. */
        fun parse(value: String?): PlayerKind? {
            val wanted = value?.trim()?.lowercase() ?: return null
            return values().firstOrNull { it.id == wanted }
        }

        fun isValid(value: String): Boolean = parse(value) != null
    }
}

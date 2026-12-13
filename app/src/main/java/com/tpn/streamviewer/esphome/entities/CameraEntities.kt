package com.tpn.streamviewer.esphome.entities

import com.tpn.streamviewer.esphome.protocol.EntityCategory

/** A saved camera as the entities see it. */
data class CameraInfo(
    val id: String,
    val name: String,
    val streamName: String,
    val enabled: Boolean
)

/**
 * The entities that depend on the saved cameras (CP5 of #42): a Show camera select and, for each
 * camera, a Tour switch (the camera's enabled flag, as POST /api/camera/{id}/toggle changes it).
 * With no camera there are none, because a select with no options is of no use.
 *
 * The object id of a switch is `camera_` and the camera id, so its key does not change when the
 * camera is renamed. A camera whose id would make the object id longer than the protocol allows is
 * left out. A name longer than the protocol allows is cut, at a character boundary.
 */
object CameraEntities {
    const val SHOW_CAMERA = "show_camera"
    const val ID_PREFIX = "camera_"

    /** Most cameras listed. The camera routes save at most 200, so this is the same limit. */
    const val MAX_CAMERAS = 200

    private const val MAX_OBJECT_ID_BYTES = 120
    private const val MAX_NAME_BYTES = 120
    private const val MAX_OPTION_BYTES = 255

    fun build(backend: HomeBackend): List<Entity> {
        val cameras = backend.cameras()
            .take(MAX_CAMERAS)
            .filter { it.id.isNotEmpty() && it.streamName.isNotEmpty() }
            .filter { utf8Size(ID_PREFIX + it.id) <= MAX_OBJECT_ID_BYTES }
            .distinctBy { it.id }
        if (cameras.isEmpty()) return emptyList()

        val entities = ArrayList<Entity>()
        val options = cameras.map { it.streamName }.filter { utf8Size(it) <= MAX_OPTION_BYTES }.distinct()
        if (options.isNotEmpty()) {
            entities.add(
                SelectEntity(
                    SHOW_CAMERA, "Show camera", EntityCategory.NONE, options,
                    read = { it.playingNow },
                    missing = { it.playingNow !in options }
                ) { name ->
                    if (backend.readState().playingNow != name) backend.showCamera(name)
                }
            )
        }
        for (camera in cameras) {
            val label = camera.name.ifBlank { camera.streamName }
            entities.add(
                SwitchEntity(
                    ID_PREFIX + camera.id,
                    limitBytes("Tour: $label", MAX_NAME_BYTES),
                    EntityCategory.NONE,
                    { it.cameraEnabled[camera.id] ?: false }
                ) { enabled -> backend.setCameraEnabled(camera.id, enabled) }
            )
        }
        return entities
    }

    private fun utf8Size(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    /** [text] cut to at most [maxBytes] bytes of UTF-8, never in the middle of a character. */
    internal fun limitBytes(text: String, maxBytes: Int): String {
        if (utf8Size(text) <= maxBytes) return text
        val out = StringBuilder()
        var used = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val piece = String(Character.toChars(codePoint))
            val size = utf8Size(piece)
            if (used + size > maxBytes) break
            out.append(piece)
            used += size
            index += Character.charCount(codePoint)
        }
        return out.toString()
    }
}

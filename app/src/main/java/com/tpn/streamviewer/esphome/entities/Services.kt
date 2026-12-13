package com.tpn.streamviewer.esphome.entities

import com.tpn.streamviewer.esphome.protocol.ExecuteServiceArgument
import com.tpn.streamviewer.esphome.protocol.ExecuteServiceRequest
import com.tpn.streamviewer.esphome.protocol.ListEntitiesServicesResponse
import com.tpn.streamviewer.esphome.protocol.ServiceArgType
import com.tpn.streamviewer.esphome.protocol.ServiceArgument
import com.tpn.streamviewer.esphome.protocol.SupportsResponseType

/**
 * A service Home Assistant can call (CP4 of #42). Its key is the same kind of hash as an entity
 * key, of its name. A call carries one value per argument, in the order of the listing; a call
 * with fewer values gets zero, false or empty text for the rest, and a call with more is refused.
 */
class UserService(
    val name: String,
    val description: String,
    val args: List<ServiceArgument>,
    private val run: (List<ExecuteServiceArgument>) -> Boolean
) {
    val key: Int = EntityKeys.forObjectId(name)

    fun info(): ListEntitiesServicesResponse =
        ListEntitiesServicesResponse(name, key, args, SupportsResponseType.NONE, description)

    /** Runs the service. Returns false when the call was refused: another key, too many values, or a value the service does not accept. */
    fun execute(request: ExecuteServiceRequest): Boolean {
        if (request.key != key || request.args.size > args.size) return false
        val padded = request.args + List(args.size - request.args.size) { ExecuteServiceArgument() }
        return run(padded)
    }
}

/** The two services of the design note (docs/design/esphome.md), built for one backend. */
object HomeServices {
    const val PLAY_STREAM = "play_stream"
    const val START_TOUR = "start_tour"

    /** The protocol play_stream uses when none is given, the same default as POST /api/config. */
    const val DEFAULT_PROTOCOL = "mse"

    fun build(backend: HomeBackend): List<UserService> = listOf(
        UserService(
            PLAY_STREAM,
            "Play a saved camera on the screen",
            listOf(
                ServiceArgument("stream_name", ServiceArgType.STRING, "Name of a saved camera", "front_door"),
                ServiceArgument(
                    "protocol", ServiceArgType.STRING, "Stream protocol", DEFAULT_PROTOCOL,
                    optional = true, defaultValue = DEFAULT_PROTOCOL
                )
            )
        ) { values ->
            val name = values[0].stringValue
            if (name.isEmpty()) {
                false
            } else {
                backend.playStream(name, values[1].stringValue.ifEmpty { DEFAULT_PROTOCOL })
                true
            }
        },
        UserService(
            START_TOUR,
            "Start the tour of the enabled cameras",
            listOf(
                ServiceArgument(
                    "duration", ServiceArgType.INT,
                    "Seconds per camera, 5 to 3600. 0 uses the Tour interval setting.", "30",
                    optional = true, defaultValue = "0"
                )
            )
        ) { values ->
            val asked = values[0].intValue
            val seconds = if (asked == 0) backend.readState().tourInterval else asked
            if (seconds < HomeEntities.MIN_TOUR_INTERVAL || seconds > HomeEntities.MAX_TOUR_INTERVAL) {
                false
            } else {
                backend.startTour(seconds)
                true
            }
        }
    )
}

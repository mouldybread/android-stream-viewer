package com.tpn.streamviewer.server

/**
 * The route table. One entry per route. The contract test (scripts/ci/ha-contract.py) reads this
 * list and checks it against API.md and the Home Assistant guide, so keep the entries as plain
 * quoted strings.
 */
internal object ApiRoutes {
    val ROUTES: List<String> = listOf(
        "GET /api/health",
        "POST /api/login",
        "POST /api/logout",
        "GET /api/cameras",
        "GET /api/camera-names",
        "POST /api/cameras",
        "POST /api/camera/{id}/toggle",
        "POST /api/config",
        "POST /api/discover",
        "POST /api/add-stream",
        "POST /api/save-server-url",
        "POST /api/scan-cameras",
        "GET /api/status",
        "POST /api/stop",
        "POST /api/tour/start",
        "POST /api/tour/stop",
        "GET /api/tour/status",
        "GET /api/default",
        "POST /api/default",
        "GET /api/settings",
        "POST /api/settings",
        "GET /api/logs",
        "GET /api/burn-in/status",
        "POST /api/burn-in/toggle",
        "GET /api/esphome/status",
        "POST /api/esphome/settings",
        "GET /api/esphome/key",
        "POST /api/esphome/regenerate-key"
    )

    private const val TOGGLE_KEY = "/api/camera/{id}/toggle"
    private val TOGGLE = Regex("^/api/camera/([^/]+)/toggle$")

    private val methodsByPath: Map<String, Set<String>> = ROUTES
        .map { it.split(" ", limit = 2) }
        .groupBy({ it[1] }, { it[0] })
        .mapValues { it.value.toSet() }

    /** The path as it appears in [ROUTES]: a camera id in a toggle path becomes {id}. */
    fun pattern(path: String): String = if (TOGGLE.matches(path)) TOGGLE_KEY else path

    fun toggleCameraId(path: String): String? = TOGGLE.matchEntire(path)?.groupValues?.get(1)

    /** The methods a known /api/ path accepts, or null when the path does not exist. */
    fun allowedMethods(path: String): Set<String>? {
        if (!path.startsWith("/api/")) return null
        return methodsByPath[pattern(path)]
    }

    /** Value of the Allow header: HEAD is listed wherever GET is. */
    fun allowHeader(methods: Set<String>): String {
        val list = mutableListOf<String>()
        for (method in methods.sorted()) {
            list.add(method)
            if (method == "GET") list.add("HEAD")
        }
        return list.joinToString(", ")
    }
}

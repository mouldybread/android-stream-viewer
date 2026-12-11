package com.tpn.streamviewer.server

import android.util.Log
import androidx.core.content.edit
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.newFixedLengthResponse
import org.json.JSONException
import org.json.JSONObject

/** Burn-in protection routes. Moved from AndroidWebServer. */
internal class BurnInHandlers(
    private val state: ServerState,
    private val log: LogBuffer
) {
    private val tag = "AndroidWebServer"

    private fun addLog(message: String) = log.add(message)

    fun handleGetBurnInStatus(): Response {
        val enabled = synchronized(state.appPrefs) {
            state.appPrefs.getBoolean("burn_in_protection", true)
        }

        val status = JSONObject().apply {
            put("enabled", enabled)
            put("interval", 120)
            put("duration", 60)
        }

        addLog("Burn-in protection status requested: ${if (enabled) "enabled" else "disabled"}")
        return newFixedLengthResponse(Response.Status.OK, "application/json", status.toString())
    }

    fun handleToggleBurnIn(session: IHTTPSession): Response {
        return try {
            val postData = extractPostData(session)
            if (postData.isNullOrBlank()) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing request body").toString()
                )
            }

            val json = try {
                JSONObject(postData)
            } catch (je: JSONException) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Invalid JSON: ${je.message}").toString()
                )
            }

            if (!json.has("enabled")) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "application/json",
                    JSONObject().put("error", "Missing required field 'enabled'").toString()
                )
            }

            val enabled = json.getBoolean("enabled")

            synchronized(state.appPrefs) {
                state.appPrefs.edit { putBoolean("burn_in_protection", enabled) }
            }

            state.burnInProtectionCallback?.invoke(enabled)

            addLog("Burn-in protection ${if (enabled) "enabled" else "disabled"}")

            val response = JSONObject().apply {
                put("success", true)
                put("enabled", enabled)
            }

            newFixedLengthResponse(Response.Status.OK, "application/json", response.toString())
        } catch (e: Exception) {
            Log.e(tag, "Error toggling burn-in protection", e)
            addLog("Burn-in toggle error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                JSONObject().put("error", e.message).toString()
            )
        }
    }
}

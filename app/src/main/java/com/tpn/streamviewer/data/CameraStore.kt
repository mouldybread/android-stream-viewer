package com.tpn.streamviewer.data

import android.content.Context
import android.util.Log
import com.tpn.streamviewer.CameraConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * Camera list persistence. The list is one JSON string in a preferences file; it is written with
 * commit() so a failed write is reported, and every read-modify-write holds one lock that all
 * instances share (the service and the Activity each create a store).
 */
class CameraStore(context: Context) : CameraRepository {
    private val tag = "StreamViewer"
    private val prefs = context.applicationContext.getSharedPreferences("cameras", Context.MODE_PRIVATE)

    override fun loadCameras(): List<CameraConfig> = synchronized(LOCK) { read() }

    override fun saveCameras(cameras: List<CameraConfig>) {
        synchronized(LOCK) { write(cameras) }
    }

    override fun <T> update(block: (MutableList<CameraConfig>) -> T): T = synchronized(LOCK) {
        val list = read().toMutableList()
        val result = block(list)
        write(list)
        result
    }

    /** One damaged entry is skipped and logged; it no longer hides every camera. */
    private fun read(): List<CameraConfig> {
        val json = prefs.getString(KEY, "[]") ?: "[]"
        val array = try {
            JSONArray(json)
        } catch (e: JSONException) {
            Log.e(tag, "The saved camera list is not valid JSON", e)
            return emptyList()
        }

        val cameras = mutableListOf<CameraConfig>()
        for (i in 0 until array.length()) {
            try {
                val obj = array.getJSONObject(i)
                cameras.add(
                    CameraConfig(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        streamName = obj.getString("streamName"),
                        enabled = obj.optBoolean("enabled", true),
                        protocol = obj.optString("protocol", "mse"),
                        order = obj.optInt("order", i)
                    )
                )
            } catch (e: JSONException) {
                Log.w(tag, "Skipping damaged camera entry $i", e)
            }
        }
        return cameras
    }

    private fun write(cameras: List<CameraConfig>) {
        val array = JSONArray()
        cameras.forEach { cam ->
            array.put(
                JSONObject().apply {
                    put("id", cam.id)
                    put("name", cam.name)
                    put("streamName", cam.streamName)
                    put("enabled", cam.enabled)
                    put("protocol", cam.protocol)
                    put("order", cam.order)
                }
            )
        }
        val saved = prefs.edit().putString(KEY, array.toString()).commit()
        if (!saved) throw IOException("Could not save the camera list")
    }

    companion object {
        private const val KEY = "camera_list"
        private val LOCK = Any()
    }
}

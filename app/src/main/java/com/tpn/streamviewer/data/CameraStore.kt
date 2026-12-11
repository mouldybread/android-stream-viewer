package com.tpn.streamviewer.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.tpn.streamviewer.CameraConfig
import org.json.JSONArray
import org.json.JSONObject

/** Camera list persistence. Moved from MainActivity.loadCameras and saveCameras. */
class CameraStore(private val context: Context) {
    private val tag = "StreamViewer"

    fun loadCameras(): List<CameraConfig> {
        try {
            val cameraPrefs = context.getSharedPreferences("cameras", Context.MODE_PRIVATE)
            val json = synchronized(cameraPrefs) {
                cameraPrefs.getString("camera_list", "[]") ?: "[]"
            }
            val jsonArray = JSONArray(json)
            val cameras = mutableListOf<CameraConfig>()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                cameras.add(
                    CameraConfig(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        streamName = obj.getString("streamName"),
                        enabled = obj.getBoolean("enabled"),
                        protocol = obj.optString("protocol", "mse"),
                        order = obj.optInt("order", i)
                    )
                )
            }

            Log.d(tag, "Loaded ${cameras.size} cameras from storage")
            return cameras
        } catch (e: Exception) {
            Log.e(tag, "Error loading cameras", e)
            return emptyList()
        }
    }

    fun saveCameras(cameras: List<CameraConfig>) {
        try {
            val cameraPrefs = context.getSharedPreferences("cameras", Context.MODE_PRIVATE)
            val jsonArray = JSONArray()

            cameras.forEach { cam ->
                jsonArray.put(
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

            synchronized(cameraPrefs) {
                cameraPrefs.edit { putString("camera_list", jsonArray.toString()) }
            }
            Log.d(tag, "Saved ${cameras.size} cameras to storage")
        } catch (e: Exception) {
            Log.e(tag, "Error saving cameras", e)
        }
    }
}

package com.tpn.streamviewer.server

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor

/**
 * Typed reading of request bodies. A wrong type or a missing field is a [BadRequest] with a
 * message that names the field, instead of a silent default or a 500.
 */
internal object JsonBody {
    fun parseObject(text: String?): JSONObject {
        if (text.isNullOrBlank()) throw BadRequest("Missing request body")
        return try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw BadRequest("Invalid JSON")
        }
    }

    fun parseArray(text: String?): JSONArray {
        if (text.isNullOrBlank()) throw BadRequest("Missing request body")
        return try {
            JSONArray(text)
        } catch (e: JSONException) {
            throw BadRequest("Invalid JSON array")
        }
    }

    fun requireString(obj: JSONObject, key: String): String {
        if (obj.isNull(key)) throw BadRequest("Missing required field '$key'")
        return asString(obj, key)
    }

    fun optString(obj: JSONObject, key: String, default: String): String {
        if (obj.isNull(key)) return default
        return asString(obj, key)
    }

    fun requireBoolean(obj: JSONObject, key: String): Boolean {
        if (obj.isNull(key)) throw BadRequest("Missing required field '$key'")
        return asBoolean(obj, key)
    }

    fun optBoolean(obj: JSONObject, key: String, default: Boolean): Boolean {
        if (obj.isNull(key)) return default
        return asBoolean(obj, key)
    }

    /** A whole number between [min] and [max]. A numeric string such as "10" is accepted. */
    fun optInt(obj: JSONObject, key: String, default: Int, min: Int, max: Int): Int {
        if (obj.isNull(key)) return default
        val notWhole = BadRequest("Field '$key' must be a whole number")
        val number: Long = when (val value = obj.get(key)) {
            is Int -> value.toLong()
            is Long -> value
            is Number -> {
                val d = value.toDouble()
                if (d.isNaN() || d.isInfinite() || d != floor(d) || abs(d) > 1e12) throw notWhole
                d.toLong()
            }
            is String -> value.trim().toLongOrNull() ?: throw notWhole
            else -> throw notWhole
        }
        if (number < min || number > max) {
            throw BadRequest("Field '$key' must be between $min and $max")
        }
        return number.toInt()
    }

    private fun asString(obj: JSONObject, key: String): String {
        val value = obj.get(key)
        if (value !is String) throw BadRequest("Field '$key' must be a string")
        return value
    }

    private fun asBoolean(obj: JSONObject, key: String): Boolean {
        return when (val value = obj.get(key)) {
            is Boolean -> value
            is String -> when (value.trim().lowercase()) {
                "true" -> true
                "false" -> false
                else -> throw BadRequest("Field '$key' must be true or false")
            }
            else -> throw BadRequest("Field '$key' must be true or false")
        }
    }
}

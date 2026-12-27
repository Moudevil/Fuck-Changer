package app.fuckchanger

import android.content.SharedPreferences
import androidx.core.content.edit
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.Voice
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

const val CUSTOM = "Punyaku"

/** Voices the user made. Settings are stored by name so later versions can add more. */
class CustomVoices(private val prefs: SharedPreferences) {
    fun load(): List<Voice> = try {
        val a = JSONArray(prefs.getString("custom", "[]"))
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val p = o.getJSONObject("params")
            val values = NEUTRAL.copyOf()
            Engine.names.forEachIndexed { k, n -> if (p.has(n)) values[k] = p.getDouble(n).toFloat() }
            Voice(o.getString("id"), CUSTOM, o.getString("name"), o.optString("hint"), values)
        }
    } catch (_: JSONException) {
        emptyList()
    }

    fun save(voices: List<Voice>) {
        val a = JSONArray()
        for (v in voices) {
            val p = JSONObject()
            Engine.names.forEachIndexed { k, n -> p.put(n, v.params[k].toDouble()) }
            a.put(JSONObject().put("id", v.id).put("name", v.name).put("hint", v.hint).put("params", p))
        }
        prefs.edit { putString("custom", a.toString()) }
    }

    companion object {
        val NEUTRAL: FloatArray get() = Engine.presets.first { it.id == "asli" }.params
    }
}

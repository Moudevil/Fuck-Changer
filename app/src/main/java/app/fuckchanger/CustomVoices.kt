package app.fuckchanger

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.fuckchanger.audio.Ai
import app.fuckchanger.audio.Engine
import app.fuckchanger.audio.P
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
            Voice(o.getString("id"), CUSTOM, o.getString("name"), o.optString("hint"), values, readAi(o))
        }
    } catch (_: JSONException) {
        emptyList()
    }

    fun save(voices: List<Voice>) {
        val a = JSONArray()
        for (v in voices) {
            val p = JSONObject()
            Engine.names.forEachIndexed { k, n -> p.put(n, v.params[k].toDouble()) }
            val o = JSONObject().put("id", v.id).put("name", v.name).put("hint", v.hint).put("params", p)
            v.ai?.let { o.put("mark", numbers(it.mark)).put("base", numbers(it.base)) }
            a.put(o)
        }
        prefs.edit { putString("custom", a.toString()) }
    }

    private fun numbers(x: FloatArray) = JSONArray().also { a -> x.forEach { a.put(it.toDouble()) } }

    private fun readAi(o: JSONObject): Ai? {
        val mark = o.optJSONArray("mark") ?: return null
        return Ai(floats(mark), current(floats(o.getJSONArray("base"))))
    }

    /** Settings from an older version: newer ones were added just before the equaliser, which comes last. */
    private fun current(old: FloatArray): FloatArray {
        val bands = Engine.names.size - P.EQ
        val head = (old.size - bands).coerceIn(0, P.EQ)
        return NEUTRAL.copyOf().also {
            old.copyInto(it, 0, 0, head)
            if (old.size >= bands) old.copyInto(it, P.EQ, old.size - bands, old.size)
        }
    }

    companion object {
        fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }

        val NEUTRAL: FloatArray get() = Engine.presets.first { it.id == "asli" }.params
    }
}

const val AI = "AI"

/** Voices that come with the app: the pitch and the AI mark of a speaker. The rest follows a normal voice. */
fun loadAiVoices(context: Context): List<Voice> {
    val a = JSONArray(context.assets.open("ai_voices.json").use { it.readBytes().decodeToString() })
    return List(a.length()) { i ->
        val o = a.getJSONObject(i)
        val like = Engine.presets.first { it.id == o.getString("like") }
        val p = like.params.copyOf().also { it[P.TARGET_HZ] = o.getDouble("hz").toFloat() }
        val mark = CustomVoices.floats(o.getJSONArray("mark"))
        Voice(o.getString("id"), AI, o.getString("name"), o.getString("hint"), p, Ai(mark, p))
    }
}

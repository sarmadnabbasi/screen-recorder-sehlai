package app.sehlai.screenrecorder

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Saves scenes in app-private storage. Local only. */
class SceneStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("scenes", Context.MODE_PRIVATE)

    fun load(): List<Scene> {
        val arr = JSONArray(prefs.getString("list", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Scene(o.getLong("id"), o.getString("name"), AudioSource.valueOf(o.getString("audio")))
        }.ifEmpty { listOf(Scene(1, "Default", AudioSource.MIC)) }
    }

    fun save(scenes: List<Scene>) {
        val arr = JSONArray()
        scenes.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("audio", it.audio.name))
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }
}

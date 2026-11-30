package dev.islandmanager

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Recent island activity: what was shown, what was filtered and why, and errors.
 * Kept in a small JSON file (newest last, capped at MAX entries).
 */
object HistoryLog {

    const val SHOWN = "shown"
    const val FILTERED = "filtered"
    const val ERROR = "error"

    data class Entry(
        val time: Long,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val outcome: String,
        val detail: String,
    )

    private const val MAX = 200
    private val lock = Any()
    private var cache: MutableList<Entry>? = null

    /** Debug state of the listener service, shown on the History page. */
    @Volatile var listenerConnectedAt: Long = 0
    @Volatile var lastError: String? = null

    fun add(ctx: Context, pkg: String, app: String, title: String?, text: String?, outcome: String, detail: String = "") {
        synchronized(lock) {
            val list = load(ctx)
            list.add(Entry(System.currentTimeMillis(), pkg, app, title.orEmpty().take(80), text.orEmpty().take(160), outcome, detail))
            while (list.size > MAX) list.removeAt(0)
            save(ctx, list)
        }
        if (outcome == ERROR) lastError = "$app: $detail"
    }

    fun entries(ctx: Context): List<Entry> = synchronized(lock) { load(ctx).toList().asReversed() }

    fun clear(ctx: Context) = synchronized(lock) {
        cache = mutableListOf()
        file(ctx).delete()
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "history.json")

    private fun load(ctx: Context): MutableList<Entry> {
        cache?.let { return it }
        val list = mutableListOf<Entry>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(Entry(o.getLong("t"), o.getString("p"), o.getString("a"), o.getString("ti"),
                        o.getString("tx"), o.getString("o"), o.optString("d")))
                }
            }
        } catch (e: Exception) {
            // Corrupt file: start fresh.
        }
        cache = list
        return list
    }

    private fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("t", it.time).put("p", it.pkg).put("a", it.app).put("ti", it.title)
                .put("tx", it.text).put("o", it.outcome).put("d", it.detail))
        }
        file(ctx).writeText(arr.toString())
    }
}

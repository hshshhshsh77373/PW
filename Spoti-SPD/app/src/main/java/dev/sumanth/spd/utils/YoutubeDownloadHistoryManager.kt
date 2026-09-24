package dev.sumanth.spd.utils

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class YtDownloadHistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val outputPath: String,
    val isAudioOnly: Boolean,
    val timestampMs: Long,
    val succeeded: Boolean,
    val errorMsg: String = ""
)

object YoutubeDownloadHistoryManager {
    private const val PREFS = "yt_download_history_prefs"
    private const val KEY = "history_json"
    private const val MAX_ENTRIES = 150

    fun add(ctx: Context, entry: YtDownloadHistoryEntry) {
        val list = getAll(ctx).toMutableList()
        list.add(0, entry)
        if (list.size > MAX_ENTRIES) list.subList(MAX_ENTRIES, list.size).clear()
        save(ctx, list)
    }

    fun getAll(ctx: Context): List<YtDownloadHistoryEntry> {
        val json = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                YtDownloadHistoryEntry(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    title = o.optString("title", "Unknown"),
                    outputPath = o.optString("outputPath", ""),
                    isAudioOnly = o.optBoolean("isAudioOnly", false),
                    timestampMs = o.optLong("timestampMs", 0L),
                    succeeded = o.optBoolean("succeeded", true),
                    errorMsg = o.optString("errorMsg", "")
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    fun removeById(ctx: Context, id: String) {
        val list = getAll(ctx).toMutableList()
        list.removeAll { it.id == id }
        save(ctx, list)
    }

    private fun save(ctx: Context, list: List<YtDownloadHistoryEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("title", e.title)
                put("outputPath", e.outputPath)
                put("isAudioOnly", e.isAudioOnly)
                put("timestampMs", e.timestampMs)
                put("succeeded", e.succeeded)
                put("errorMsg", e.errorMsg)
            })
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString()).apply()
    }
}

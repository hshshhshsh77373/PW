package dev.sumanth.spd.utils

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class YoutubeWatchHistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSec: Long,
    val positionMs: Long,
    val lastWatchedMs: Long,
    val completed: Boolean
) {
    val progressFraction: Float
        get() = if (durationSec <= 0L) {
            0f
        } else {
            (positionMs.toFloat() / (durationSec * 1000L).toFloat()).coerceIn(0f, 1f)
        }
}

object YoutubeWatchHistoryManager {
    private const val PREFS = "yt_watch_history_prefs"
    private const val KEY = "watch_history_json"
    private const val MAX_ENTRIES = 100

    fun updateProgress(
        context: Context,
        info: YoutubeVideoInfo,
        positionMs: Long,
        durationMs: Long
    ) {
        val storedDurationMs = maxOf(durationMs, info.durationSec * 1000L)
        val safePositionMs = positionMs.coerceAtLeast(0L).let { position ->
            if (storedDurationMs > 0L) position.coerceAtMost(storedDurationMs) else position
        }
        val completed = storedDurationMs > 0L &&
            safePositionMs >= (storedDurationMs - 5_000L).coerceAtLeast(0L)
        val existing = getAll(context).firstOrNull { it.url == info.url }
        val entry = YoutubeWatchHistoryEntry(
            id = existing?.id ?: UUID.randomUUID().toString(),
            url = info.url,
            title = info.title,
            channelName = info.channelName,
            thumbnailUrl = info.thumbnailUrl,
            durationSec = (storedDurationMs / 1000L).takeIf { it > 0L } ?: info.durationSec,
            positionMs = safePositionMs,
            lastWatchedMs = System.currentTimeMillis(),
            completed = completed
        )
        val list = getAll(context).toMutableList()
        list.removeAll { it.url == info.url }
        list.add(0, entry)
        if (list.size > MAX_ENTRIES) list.subList(MAX_ENTRIES, list.size).clear()
        save(context, list)
    }

    fun getAll(context: Context): List<YoutubeWatchHistoryEntry> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                YoutubeWatchHistoryEntry(
                    id = item.optString("id", UUID.randomUUID().toString()),
                    url = item.optString("url", ""),
                    title = item.optString("title", "Untitled video"),
                    channelName = item.optString("channelName", ""),
                    thumbnailUrl = item.optString("thumbnailUrl", "").ifBlank { null },
                    durationSec = item.optLong("durationSec", 0L),
                    positionMs = item.optLong("positionMs", 0L),
                    lastWatchedMs = item.optLong("lastWatchedMs", 0L),
                    completed = item.optBoolean("completed", false)
                )
            }.filter { it.url.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun removeById(context: Context, id: String) {
        save(context, getAll(context).filterNot { it.id == id })
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .apply()
    }

    private fun save(context: Context, entries: List<YoutubeWatchHistoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().apply {
                put("id", entry.id)
                put("url", entry.url)
                put("title", entry.title)
                put("channelName", entry.channelName)
                put("thumbnailUrl", entry.thumbnailUrl ?: "")
                put("durationSec", entry.durationSec)
                put("positionMs", entry.positionMs)
                put("lastWatchedMs", entry.lastWatchedMs)
                put("completed", entry.completed)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, array.toString())
            .apply()
    }
}
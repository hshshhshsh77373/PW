package dev.sumanth.spd.utils

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList.YouTube
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMusicSearchExtractor
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory

enum class HealthStatus {
    CHECKING,
    OK,
    YOUTUBE_BOT_DETECTED,
    YOUTUBE_BROKEN,
    NETWORK_ERROR,
    UNKNOWN_ERROR
}

data class HealthResult(
    val status: HealthStatus,
    val title: String,
    val detail: String,
    val checkedAt: Long = System.currentTimeMillis()
)

object ApiHealthChecker {

    private const val PREFS_NAME = "health_check_prefs"
    private const val KEY_LAST_CHECK_TIME = "last_check_time"
    private const val KEY_LAST_STATUS = "last_status"
    private const val KEY_LAST_TITLE = "last_title"
    private const val KEY_LAST_DETAIL = "last_detail"
    private const val KEY_FAIL_COUNT = "consecutive_fail_count"

    private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val FAIL_TRIGGER_THRESHOLD = 3

    suspend fun runFullCheck(context: Context): HealthResult = withContext(Dispatchers.IO) {
        try {
            val youtubeIssue = testYouTubeStreams()
            if (youtubeIssue != null) {
                saveResult(context, youtubeIssue)
                return@withContext youtubeIssue
            }

            val final = HealthResult(
                status = HealthStatus.OK,
                title = "All systems working",
                detail = "YouTube downloads and streaming are working normally."
            )
            saveResult(context, final)
            final
        } catch (e: Exception) {
            val result = HealthResult(
                status = HealthStatus.NETWORK_ERROR,
                title = "Cannot verify status",
                detail = "Check your internet connection and try again."
            )
            saveResult(context, result)
            result
        }
    }

    private fun testYouTubeStreams(): HealthResult? {
        return try {
            val extra = YouTube.getSearchExtractor(
                "Shape of You Ed Sheeran",
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                null
            ) as YoutubeMusicSearchExtractor
            extra.fetchPage()

            val link = extra.initialPage.items.firstOrNull()?.url
                ?: return HealthResult(
                    status = HealthStatus.YOUTUBE_BROKEN,
                    title = "YouTube Music search not working",
                    detail = "Search returned no results. YouTube may have changed their API. Update the app."
                )

            val extractor = YouTube.getStreamExtractor(link)
            extractor.fetchPage()
            val streams = extractor.audioStreams

            if (streams.isNullOrEmpty()) {
                HealthResult(
                    status = HealthStatus.YOUTUBE_BOT_DETECTED,
                    title = "YouTube is blocking downloads",
                    detail = "YouTube detected automated access and returned no audio streams. The app needs an update — check GitHub for a new release."
                )
            } else {
                null
            }
        } catch (e: Exception) {
            val msg = e.message ?: ""
            when {
                msg.contains("LOGIN_REQUIRED", ignoreCase = true) ||
                msg.contains("bot", ignoreCase = true) ||
                msg.contains("sign in", ignoreCase = true) ->
                    HealthResult(
                        status = HealthStatus.YOUTUBE_BOT_DETECTED,
                        title = "YouTube is blocking downloads",
                        detail = "YouTube requires sign-in or detected automation. This is a known issue — update the app to fix it."
                    )

                msg.contains("ReCaptcha", ignoreCase = true) ||
                msg.contains("captcha", ignoreCase = true) ->
                    HealthResult(
                        status = HealthStatus.YOUTUBE_BOT_DETECTED,
                        title = "YouTube captcha triggered",
                        detail = "YouTube is asking for verification. Wait a few hours or update the app."
                    )

                msg.contains("timeout", ignoreCase = true) ||
                msg.contains("connect", ignoreCase = true) ||
                msg.contains("network", ignoreCase = true) ->
                    HealthResult(
                        status = HealthStatus.NETWORK_ERROR,
                        title = "Network error",
                        detail = "Could not reach YouTube. Check your internet connection."
                    )

                else ->
                    HealthResult(
                        status = HealthStatus.YOUTUBE_BROKEN,
                        title = "YouTube extraction failed",
                        detail = "Unexpected error: $msg\n\nYouTube may have changed their API. Check for an app update."
                    )
            }
        }
    }

    fun shouldRunCheck(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
        return System.currentTimeMillis() - last > CHECK_INTERVAL_MS
    }

    fun shouldRunCheckFromFailures(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_FAIL_COUNT, 0) >= FAIL_TRIGGER_THRESHOLD
    }

    fun recordDownloadFailure(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val count = prefs.getInt(KEY_FAIL_COUNT, 0) + 1
        prefs.edit().putInt(KEY_FAIL_COUNT, count).apply()
    }

    fun recordDownloadSuccess(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_FAIL_COUNT, 0).apply()
    }

    fun getSavedResult(context: Context): HealthResult? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val statusStr = prefs.getString(KEY_LAST_STATUS, null) ?: return null
        return try {
            HealthResult(
                status = HealthStatus.valueOf(statusStr),
                title = prefs.getString(KEY_LAST_TITLE, "") ?: "",
                detail = prefs.getString(KEY_LAST_DETAIL, "") ?: "",
                checkedAt = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun saveResult(context: Context, result: HealthResult) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK_TIME, result.checkedAt)
            .putString(KEY_LAST_STATUS, result.status.name)
            .putString(KEY_LAST_TITLE, result.title)
            .putString(KEY_LAST_DETAIL, result.detail)
            .apply()
    }
}

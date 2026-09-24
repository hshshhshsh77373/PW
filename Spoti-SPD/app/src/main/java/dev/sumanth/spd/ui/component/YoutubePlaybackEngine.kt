package dev.sumanth.spd.ui.component

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

/**
 * Shared online playback policy.
 *
 * YouTube stream URLs are signed and time-limited, so the cache is intentionally
 * a rolling byte cache rather than a permanent download. It keeps recently
 * watched ranges available while the load control keeps a healthy forward
 * buffer for normal network variation.
 */
internal object YoutubePlaybackEngine {
    private const val CACHE_SIZE_BYTES = 192L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    @Volatile
    private var cache: SimpleCache? = null

    @Synchronized
    private fun mediaCache(context: Context): SimpleCache {
        return cache ?: SimpleCache(
            File(context.cacheDir, "youtube-playback"),
            LeastRecentlyUsedCacheEvictor(CACHE_SIZE_BYTES),
            StandaloneDatabaseProvider(context.applicationContext)
        ).also { cache = it }
    }

    fun dataSourceFactory(context: Context): DataSource.Factory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("SPD YouTube Player")

        val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)
        return CacheDataSource.Factory()
            .setCache(mediaCache(context))
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun loadControl(): DefaultLoadControl {
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                20_000,
                120_000,
                500,
                2_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    }

    fun createPlayer(context: Context): ExoPlayer {
        return ExoPlayer.Builder(context)
            .setLoadControl(loadControl())
            .build()
    }
}
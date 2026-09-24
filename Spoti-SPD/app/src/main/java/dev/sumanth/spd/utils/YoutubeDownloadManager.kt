package dev.sumanth.spd.utils

import android.util.Base64
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.Level
import com.arthenica.ffmpegkit.ReturnCode
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList.YouTube
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class YoutubeSearchResult(
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSec: Long,
    val viewCount: Long? = null
)

data class YoutubeSearchPage(
    val results: List<YoutubeSearchResult>,
    val hasNextPage: Boolean
)

/**
 * Holds the NewPipe search extractor for one query so continuation pages are
 * fetched from the same YouTube search session and retain YouTube's ordering.
 */
class YoutubeSearchSession internal constructor(query: String) {
    private val extractor = YouTube.getSearchExtractor(
        query,
        listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
        null
    )
    private var nextPage: Page? = null
    private val seenUrls = LinkedHashSet<String>()

    fun loadInitialPage(): YoutubeSearchPage {
        extractor.fetchPage()
        return consumePage(extractor.initialPage)
    }

    fun loadNextPage(): YoutubeSearchPage {
        val page = nextPage ?: return YoutubeSearchPage(emptyList(), false)
        return consumePage(extractor.getPage(page))
    }

    private fun consumePage(page: org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<InfoItem>): YoutubeSearchPage {
        nextPage = if (page.hasNextPage()) page.nextPage else null
        val results = page.items
            .filterIsInstance<StreamInfoItem>()
            .map { item ->
                YoutubeSearchResult(
                    url = item.url,
                    title = item.name,
                    channelName = item.uploaderName ?: "",
                    thumbnailUrl = item.thumbnails.firstOrNull()?.url,
                    durationSec = item.duration,
                    viewCount = if (item.viewCount >= 0) item.viewCount else null
                )
            }
            .filter { seenUrls.add(it.url) }
        return YoutubeSearchPage(results, nextPage != null)
    }
}

data class VideoQualityOption(
    val label: String,
    val height: Int,
    val isAudioOnly: Boolean,
    val needsMuxing: Boolean,
    val streamUrl: String,
    val audioStreamUrl: String? = null,
    val audioLanguageId: String? = null,
    val videoSizeBytes: Long = -1L,
    val audioSizeBytes: Long = -1L,
    val sizeBytes: Long = -1L,
    val fallbackVideoOnlyUrl: String? = null,
    val fallbackVideoOnlySizeBytes: Long = -1L
)

data class YoutubeAudioOption(
    val id: String,
    val label: String,
    val languageTag: String?,
    val streamUrl: String,
    val bitrate: Int,
    val codec: String,
    val sizeBytes: Long,
    val isDefault: Boolean
)

data class YoutubeVideoInfo(
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSec: Long,
    val qualities: List<VideoQualityOption>,
    val audioOptions: List<YoutubeAudioOption>,
    /**
     * A data URI containing the adaptive DASH manifest generated from the
     * extractor's video-only and audio representations. This is the same
     * strategy used by Stube and lets Media3 select representations while
     * buffering instead of locking playback to one progressive URL.
     */
    val adaptiveDashUri: String? = null,
    val hlsUrl: String? = null
)

private fun addKnownSizes(first: Long, second: Long): Long {
    return if (first > 0L && second > 0L) first + second else -1L
}

fun VideoQualityOption.withAudio(audio: YoutubeAudioOption?): VideoQualityOption {
    if (audio == null) return this

    val changedAudio = audioLanguageId != audio.id
    val shouldUseVideoOnly = !isAudioOnly && changedAudio && fallbackVideoOnlyUrl != null
    val selectedVideoSize = if (shouldUseVideoOnly) fallbackVideoOnlySizeBytes else videoSizeBytes
    val selectedSize = when {
        isAudioOnly -> audio.sizeBytes
        shouldUseVideoOnly -> addKnownSizes(selectedVideoSize, audio.sizeBytes)
        else -> sizeBytes
    }

    return copy(
        streamUrl = if (shouldUseVideoOnly) fallbackVideoOnlyUrl!! else if (isAudioOnly) audio.streamUrl else streamUrl,
        audioStreamUrl = audio.streamUrl,
        audioLanguageId = audio.id,
        needsMuxing = if (shouldUseVideoOnly) true else needsMuxing,
        audioSizeBytes = audio.sizeBytes,
        sizeBytes = selectedSize
    )
}

data class YoutubePlaylistInfo(
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val videos: List<YoutubeSearchResult>
)

object YoutubeDownloadManager {

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .readTimeout(120, TimeUnit.SECONDS)
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    fun searchVideos(query: String): List<YoutubeSearchResult> {
        return createSearchSession(query).loadInitialPage().results
    }

    fun createSearchSession(query: String): YoutubeSearchSession {
        return YoutubeSearchSession(query)
    }

    fun getVideoInfo(url: String, resolveStreamSizes: Boolean = true): YoutubeVideoInfo {
        val extractor = YouTube.getStreamExtractor(url)
        extractor.fetchPage()

        val extractedAudioStreams = extractor.audioStreams
            .filter { it.content.isNotBlank() }
            .filter { it.format?.suffix == "m4a" || it.format?.suffix == "webm" }
        val extractedVideoOnlyStreams = extractor.videoOnlyStreams
        val extractedVideoStreams = extractor.videoStreams

        val audioOptions = extractedAudioStreams
            .groupBy { audioTrackKey(it) }
            .values
            .map { streams -> streams.maxBy { it.bitrate } }
            .sortedWith(
                compareByDescending<AudioStream> { it.audioTrackType?.name == "ORIGINAL" }
                    .thenByDescending { it.bitrate }
            )
            .mapIndexed { index, stream ->
                val locale = stream.audioLocale
                YoutubeAudioOption(
                    id = stream.audioTrackId?.takeIf { it.isNotBlank() } ?: "${audioTrackKey(stream)}-$index",
                    label = audioLabel(stream, locale),
                    languageTag = locale?.toLanguageTag(),
                    streamUrl = stream.content,
                    bitrate = stream.bitrate,
                    codec = stream.codec.orEmpty(),
                    sizeBytes = if (resolveStreamSizes) resolveStreamSize(stream.content) else -1L,
                    isDefault = index == 0
                )
            }

        val defaultAudio = audioOptions.firstOrNull()
        val videoOnlyByHeight = extractedVideoOnlyStreams
            .filter { it.height > 0 && supportedVideoFormat(it) }
            .groupBy { it.height }
            .mapValues { (_, streams) ->
                streams.maxWithOrNull(compareBy<VideoStream> { it.bitrate }.thenBy { it.fps })!!
            }

        val qualities = mutableListOf<VideoQualityOption>()
        defaultAudio?.let { audio ->
            qualities.add(
                VideoQualityOption(
                    label = "Audio only",
                    height = 0,
                    isAudioOnly = true,
                    needsMuxing = false,
                    streamUrl = audio.streamUrl,
                    audioStreamUrl = audio.streamUrl,
                    audioLanguageId = audio.id,
                    audioSizeBytes = audio.sizeBytes,
                    sizeBytes = audio.sizeBytes
                )
            )
        }

        val seenVideoOptions = mutableSetOf<String>()
        extractedVideoStreams
            .filter { it.height > 0 && supportedVideoFormat(it) }
            .sortedWith(compareByDescending<VideoStream> { it.height }.thenByDescending { it.fps }.thenByDescending { it.bitrate })
            .forEach { vs ->
                val fallback = videoOnlyByHeight[vs.height]
                val optionKey = "${vs.height}|${vs.fps}|${vs.codec}|${vs.format?.suffix}|${fallback?.content != null}"
                if (seenVideoOptions.add(optionKey)) {
                    val videoSize = if (resolveStreamSizes) resolveStreamSize(vs.content) else -1L
                    qualities.add(
                        VideoQualityOption(
                            label = videoLabel(vs),
                            height = vs.height,
                            isAudioOnly = false,
                            needsMuxing = false,
                            streamUrl = vs.content,
                            audioStreamUrl = defaultAudio?.streamUrl,
                            audioLanguageId = defaultAudio?.id,
                            videoSizeBytes = videoSize,
                            audioSizeBytes = defaultAudio?.sizeBytes ?: -1L,
                            sizeBytes = videoSize,
                            fallbackVideoOnlyUrl = fallback?.content,
                            fallbackVideoOnlySizeBytes = fallback?.let {
                                if (resolveStreamSizes) resolveStreamSize(it.content) else -1L
                            } ?: -1L
                        )
                    )
                }
            }

        extractedVideoOnlyStreams
            .filter { it.height > 0 && supportedVideoFormat(it) }
            .sortedWith(compareByDescending<VideoStream> { it.height }.thenByDescending { it.fps }.thenByDescending { it.bitrate })
            .forEach { vs ->
                val audio = defaultAudio ?: return@forEach
                val videoSize = if (resolveStreamSizes) resolveStreamSize(vs.content) else -1L
                val optionKey = "video-only|${vs.height}|${vs.fps}|${vs.codec}|${vs.format?.suffix}"
                if (seenVideoOptions.add(optionKey)) {
                    qualities.add(
                        VideoQualityOption(
                            label = "${videoLabel(vs)} · video only",
                            height = vs.height,
                            isAudioOnly = false,
                            needsMuxing = true,
                            streamUrl = vs.content,
                            audioStreamUrl = audio.streamUrl,
                            audioLanguageId = audio.id,
                            videoSizeBytes = videoSize,
                            audioSizeBytes = audio.sizeBytes,
                            sizeBytes = addKnownSizes(videoSize, audio.sizeBytes)
                        )
                    )
                }
            }

        qualities.sortWith(compareBy { if (it.isAudioOnly) -1 else -it.height })

        return YoutubeVideoInfo(
            url = url,
            title = extractor.name,
            channelName = extractor.uploaderName ?: "",
            thumbnailUrl = extractor.thumbnails.firstOrNull()?.url,
            durationSec = extractor.length,
            qualities = qualities,
            audioOptions = audioOptions,
            adaptiveDashUri = buildAdaptiveDashUri(
                durationSec = extractor.length,
                videoStreams = extractedVideoOnlyStreams,
                audioStreams = extractedAudioStreams
            ) ?: extractor.dashMpdUrl.takeIf { it.isNotBlank() },
            hlsUrl = extractor.hlsUrl.takeIf { it.isNotBlank() }
        )
    }

    /**
     * Builds the same self-contained DASH manifest that Stube uses. NewPipe
     * exposes the byte ranges required by SegmentBase, so the manifest can
     * reference YouTube's signed URLs directly while keeping adaptive
     * selection inside Media3.
     */
    private fun buildAdaptiveDashUri(
        durationSec: Long,
        videoStreams: List<VideoStream>,
        audioStreams: List<AudioStream>
    ): String? {
        val validVideos = videoStreams
            .filter { it.isVideoOnly && it.content.startsWith("http") }
            .filter { it.format?.mimeType != null && it.codec.isNotBlank() }
            .filter { it.initStart >= 0 && it.initEnd >= it.initStart }
            .filter { it.indexStart >= 0 && it.indexEnd >= it.indexStart }

        val validAudios = audioStreams
            .filter { it.content.startsWith("http") }
            .filter { it.format?.mimeType != null && it.codec.isNotBlank() }
            .filter { it.initStart >= 0 && it.initEnd >= it.initStart }
            .filter { it.indexStart >= 0 && it.indexEnd >= it.indexStart }

        if (validVideos.isEmpty() || validAudios.isEmpty()) return null

        fun esc(value: String): String = value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        fun segmentBase(stream: VideoStream): String =
            """<SegmentBase indexRange="${stream.indexStart}-${stream.indexEnd}"><Initialization range="${stream.initStart}-${stream.initEnd}"/></SegmentBase>"""

        fun audioSegmentBase(stream: AudioStream): String =
            """<SegmentBase indexRange="${stream.indexStart}-${stream.indexEnd}"><Initialization range="${stream.initStart}-${stream.initEnd}"/></SegmentBase>"""

        val videoRepresentations = validVideos
            .groupBy { it.format?.mimeType.orEmpty() }
            .entries
            .joinToString("") { (mimeType, streams) ->
                val reps = streams.joinToString("") { stream ->
                    val frameRate = stream.fps.takeIf { it > 0 } ?: 30
                    """<Representation codecs="${esc(stream.codec)}" bandwidth="${stream.bitrate}" width="${stream.width}" height="${stream.height}" maxPlayoutRate="1" frameRate="$frameRate"><BaseURL>${esc(stream.content)}</BaseURL>${segmentBase(stream)}</Representation>"""
                }
                """<AdaptationSet mimeType="${esc(mimeType)}" startWithSAP="1" subsegmentAlignment="true" scanType="progressive">$reps</AdaptationSet>"""
            }

        val audioRepresentations = validAudios
            .groupBy {
                "${it.audioTrackId.orEmpty()}|${it.audioLocale?.toLanguageTag().orEmpty()}|${it.format?.mimeType.orEmpty()}"
            }
            .values
            .joinToString("") { streams ->
                val first = streams.first()
                val mimeType = first.format?.mimeType.orEmpty()
                val language = first.audioLocale?.toLanguageTag()?.let { """ lang="${esc(it)}"""" }.orEmpty()
                val reps = streams.joinToString("") { stream ->
                    """<Representation bandwidth="${stream.bitrate}" codecs="${esc(stream.codec)}" mimeType="${esc(mimeType)}"><AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="2"/><BaseURL>${esc(stream.content)}</BaseURL>${audioSegmentBase(stream)}</Representation>"""
                }
                """<AdaptationSet mimeType="${esc(mimeType)}" startWithSAP="1" subsegmentAlignment="true"$language>$reps</AdaptationSet>"""
            }

        val duration = durationSec.coerceAtLeast(1L)
        val manifest = """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:full:2011" minBufferTime="PT1.5S" type="static" mediaPresentationDuration="PT${duration}S"><Period>$videoRepresentations$audioRepresentations</Period></MPD>"""

        val encoded = Base64.encodeToString(
            manifest.toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        return "data:application/dash+xml;charset=utf-8;base64,$encoded"
    }

    private fun supportedVideoFormat(stream: VideoStream): Boolean {
        return stream.format?.suffix == "mp4" || stream.format?.suffix == "webm"
    }

    private fun videoLabel(stream: VideoStream): String {
        val fps = if (stream.fps > 0) " · ${stream.fps}fps" else ""
        val codec = stream.codec.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        val container = stream.format?.suffix?.uppercase(Locale.US)?.let { " · $it" }.orEmpty()
        return "${stream.height}p$fps$codec$container"
    }

    private fun audioTrackKey(stream: AudioStream): String {
        return stream.audioTrackId?.takeIf { it.isNotBlank() }
            ?: stream.audioLocale?.toLanguageTag()
            ?: stream.audioTrackName?.takeIf { it.isNotBlank() }
            ?: "default"
    }

    private fun audioLabel(stream: AudioStream, locale: Locale?): String {
        val name = stream.audioTrackName?.trim().orEmpty()
        val language = locale?.getDisplayLanguage(Locale.getDefault())?.takeIf { it.isNotBlank() }
        val base = name.ifBlank { language ?: "Default audio" }
        val trackType = stream.audioTrackType?.name
            ?.lowercase(Locale.US)
            ?.replaceFirstChar { it.titlecase(Locale.US) }
            ?.takeUnless { it.equals("Original", ignoreCase = true) }
        val bitrate = if (stream.bitrate > 0) " · ${stream.bitrate / 1000} kbps" else ""
        return listOfNotNull(base, trackType, stream.codec.takeIf { it.isNotBlank() }, bitrate).joinToString(" · ")
    }

    private fun resolveStreamSize(url: String): Long {
        val querySize = Regex("[?&](?:clen|size)=(\\d+)").find(url)
            ?.groupValues
            ?.getOrNull(1)
            ?.toLongOrNull()
        if (querySize != null && querySize > 0L) return querySize

        return try {
            val request = okhttp3.Request.Builder().url(url).head().build()
            downloadClient.newCall(request).execute().use { response ->
                response.body?.contentLength()?.takeIf { it > 0L } ?: -1L
            }
        } catch (_: Exception) {
            -1L
        }
    }

    fun getPlaylistInfo(url: String): YoutubePlaylistInfo {
        val extractor = YouTube.getPlaylistExtractor(url)
        extractor.fetchPage()
        val items = extractor.initialPage.items.filterIsInstance<StreamInfoItem>()
        return YoutubePlaylistInfo(
            title = extractor.name,
            channelName = extractor.uploaderName ?: "",
            thumbnailUrl = extractor.thumbnails.firstOrNull()?.url,
            videos = items.map { item ->
                YoutubeSearchResult(
                    url = item.url,
                    title = item.name,
                    channelName = item.uploaderName ?: "",
                    thumbnailUrl = item.thumbnails.firstOrNull()?.url,
                    durationSec = item.duration
                )
            }
        )
    }

    fun detectUrlType(input: String): UrlType {
        val normalizedInput = input.lowercase(Locale.ROOT)
        return when {
            normalizedInput.contains("youtube.com/playlist") || normalizedInput.contains("list=") ->
                UrlType.PLAYLIST
            normalizedInput.contains("youtube.com/watch") ||
                normalizedInput.contains("youtu.be/") ||
                normalizedInput.contains("youtube.com/shorts/") ||
                normalizedInput.contains("youtube.com/live/") ||
                normalizedInput.contains("youtube.com/embed/") ||
                normalizedInput.contains("youtube.com/v/") -> UrlType.VIDEO
            else -> UrlType.SEARCH
        }
    }

    enum class UrlType { VIDEO, PLAYLIST, SEARCH }

    fun downloadStream(
        url: String,
        outputPath: String,
        onProgress: ((Long, Long) -> Unit)? = null
    ) {
        val request = okhttp3.Request.Builder()
            .url(url)
            .addHeader("Range", "bytes=0-")
            .build()

        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val total = body.contentLength()
            File(outputPath).parentFile?.mkdirs()
            var totalRead = 0L
            val buffer = ByteArray(65536)
            body.byteStream().use { input ->
                FileOutputStream(File(outputPath)).use { output ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        totalRead += read
                        onProgress?.invoke(totalRead, total)
                    }
                }
            }
        }
    }

    fun muxVideoAudio(videoPath: String, audioPath: String, outputPath: String): Boolean {
        FFmpegKitConfig.setLogLevel(Level.AV_LOG_QUIET)
        val cmd = "-i \"$videoPath\" -i \"$audioPath\" -c:v copy -c:a aac -y \"$outputPath\""
        val session = FFmpegKit.execute(cmd)
        File(videoPath).delete()
        File(audioPath).delete()
        return ReturnCode.isSuccess(session.returnCode)
    }

    fun convertToMp3(
        inputPath: String,
        outputPath: String,
        title: String,
        artist: String,
        thumbnailUrl: String? = null
    ): Boolean {
        FFmpegKitConfig.setLogLevel(Level.AV_LOG_QUIET)
        val cmd = "-i \"$inputPath\" -map 0:a -c:a libmp3lame -ab 192k -ar 44100 " +
                "-metadata title=\"$title\" -metadata artist=\"$artist\" -y \"$outputPath\""
        val session = FFmpegKit.execute(cmd)
        if (ReturnCode.isSuccess(session.returnCode)) {
            File(inputPath).delete()
            // Artwork is added after conversion so both direct YouTube downloads
            // and Spotify's YouTube-resolved audio use the same library-readable MP3 tags.
            DownloadManager.embedThumbnail(outputPath, thumbnailUrl, title, artist)
            return true
        }
        return false
    }
}

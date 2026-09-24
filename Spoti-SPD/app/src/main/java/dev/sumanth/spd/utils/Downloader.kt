package dev.sumanth.spd.utils

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.Level
import com.arthenica.ffmpegkit.ReturnCode
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.ServiceList.YouTube
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMusicSearchExtractor
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class FileMeta(
    val url: String,
    val name: String,
    val extention: String,
    val thumbnailUrl: String? = null
)

object DownloadManager {
    private data class DownloadedThumbnail(
        val file: File,
        val mimeType: String?
    )

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .readTimeout(60, TimeUnit.SECONDS)
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun getFileMeta(title: String, artist: String): FileMeta {
        val query = "$title $artist"

        // Step 1: Try YouTube Music search first, fall back to regular YouTube search
        val musicSearchLinks = try {
            val extra = YouTube.getSearchExtractor(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                null
            ) as YoutubeMusicSearchExtractor
            extra.fetchPage()
            extra.initialPage.items.take(3).mapNotNull { it?.url }
        } catch (_: Exception) { emptyList() }

        val youtubeFallbackLinks = try {
            val extra = YouTube.getSearchExtractor(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                null
            )
            extra.fetchPage()
            extra.initialPage.items.take(3).mapNotNull { it?.url }
        } catch (_: Exception) { emptyList() }

        val candidates = (musicSearchLinks + youtubeFallbackLinks).distinct()
        if (candidates.isEmpty()) throw IOException("No search results found for $title")

        // Step 2: Try each candidate URL until we get a valid audio stream
        var lastError: Exception = IOException("No audio streams found for $title")
        for (link in candidates) {
            try {
                val extractor = YouTube.getStreamExtractor(link)
                extractor.fetchPage()
                val streams = extractor.audioStreams
                if (streams.isNullOrEmpty()) continue

                // Prefer m4a → then webm/opus → then anything available
                val bestStream =
                    streams.filter { it.format?.suffix == "m4a" }.maxByOrNull { it.bitrate }
                        ?: streams.filter { it.format?.suffix == "webm" }.maxByOrNull { it.bitrate }
                        ?: streams.maxByOrNull { it.bitrate }
                        ?: continue

                val ext = when (bestStream.format?.suffix) {
                    "webm" -> "webm"
                    else -> "m4a"
                }
                return FileMeta(
                    url = bestStream.content,
                    name = extractor.name,
                    extention = ext,
                    thumbnailUrl = extractor.thumbnails.firstOrNull()?.url
                        ?.takeIf { it.isNotBlank() }
                        ?: fallbackYoutubeThumbnail(link)
                )
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError
    }

    /**
     * NewPipe normally exposes thumbnails, but some Spotify-search resolutions
     * return a valid video stream with an empty thumbnail list. YouTube's
     * stable image endpoint gives the downloader a second reliable source.
     */
    private fun fallbackYoutubeThumbnail(url: String): String? {
        val videoId = Regex(
            "(?:[?&]v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})"
        ).find(url)?.groupValues?.getOrNull(1)
        return videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
    }

    fun downloadFile(url: String, path: String, onProgress: ((Long, Long) -> Unit)? = null) {
        val request = okhttp3.Request.Builder()
            .url(url)
            .addHeader("Range", "bytes=0-")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Unexpected code $response")

            val body = response.body
            val totalSize = body.contentLength()

            File(path).parentFile?.mkdirs()

            body.byteStream().use { input ->
                FileOutputStream(File(path)).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    var totalRead = 0L

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        totalRead += bytesRead
                        onProgress?.invoke(totalRead, totalSize)
                    }
                }
            }
        }
    }

    fun tagFile(
        filePath: String,
        ext: String,
        trackName: String,
        artist: String,
        thumbnailUrl: String? = null
    ) {
        val inputPath = "$filePath.$ext"
        val tempPath = "$filePath.tmp.$ext"
        val thumbnail = thumbnailUrl?.let(::downloadThumbnail)

        try {
            if (thumbnail != null &&
                supportsEmbeddedArtwork(ext) &&
                SongMetadataEditor.embedDownloadedArtwork(
                    filePath = inputPath,
                    artworkBytes = thumbnail.file.readBytes(),
                    mimeType = thumbnail.mimeType,
                    title = trackName,
                    artist = artist
                )
            ) {
                return
            }

            val command = StringBuilder("-i \"$inputPath\" ")
            if (thumbnail != null && supportsEmbeddedArtwork(ext)) {
                appendArtworkInput(command, thumbnail.file, ext)
            }
            command.append("-metadata title=\"$trackName\" ")
            command.append("-metadata artist=\"$artist\" ")
            if (thumbnail == null || !supportsEmbeddedArtwork(ext)) {
                command.append("-codec copy ")
            }
            command.append("-y \"$tempPath\"")
            runFfmpegAndReplace(inputPath, tempPath, command.toString())
        } finally {
            thumbnail?.file?.delete()
        }
    }

    fun convertToMp3(
        filePath: String,
        ext: String,
        trackName: String,
        artist: String,
        thumbnailUrl: String? = null
    ) {
        val inputPath = "$filePath.$ext"
        val outputPath = "$filePath.mp3"
        if (ext == "mp3") {
            if (thumbnailUrl != null) {
                embedThumbnail(outputPath, thumbnailUrl, trackName, artist)
            }
            return
        }

        val thumbnail = thumbnailUrl?.let(::downloadThumbnail)
        val tempOutputPath = "$outputPath.tmp"
        try {
            val command = StringBuilder("-i \"$inputPath\" ")
            if (thumbnail != null) {
                appendArtworkInput(command, thumbnail.file, "mp3", includeAudioCodec = false)
            } else {
                command.append("-map 0:a:0 ")
            }
            command.append("-c:a libmp3lame -ab 192k -ar 44100 ")
            if (thumbnail != null) {
                command.append("-c:v mjpeg -id3v2_version 3 ")
                command.append("-metadata:s:v title=\"Album cover\" ")
                command.append("-metadata:s:v comment=\"Cover (Front)\" ")
            }
            command.append("-metadata title=\"$trackName\" ")
            command.append("-metadata artist=\"$artist\" ")
            command.append("-y \"$tempOutputPath\"")

            if (runFfmpegToOutput(tempOutputPath, command.toString())) {
                val outputFile = File(outputPath)
                outputFile.delete()
                if (File(tempOutputPath).renameTo(outputFile)) {
                    File(inputPath).delete()
                }
            }
        } finally {
            thumbnail?.file?.delete()
            File(tempOutputPath).delete()
        }
    }

    private fun downloadThumbnail(url: String): DownloadedThumbnail? {
        return try {
            val request = okhttp3.Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val tempFile = File.createTempFile("thumb", ".jpg")
                response.body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                DownloadedThumbnail(
                    file = tempFile,
                    mimeType = response.header("Content-Type")?.substringBefore(";")?.trim()
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Adds a downloaded image as embedded front-cover artwork to an existing MP3/M4A file.
     * Artwork failures are intentionally non-fatal so a successful audio download remains usable.
     */
    fun embedThumbnail(
        filePath: String,
        thumbnailUrl: String?,
        title: String? = null,
        artist: String? = null
    ): Boolean {
        if (thumbnailUrl.isNullOrBlank()) return false
        val input = File(filePath)
        if (!input.isFile || !supportsEmbeddedArtwork(input.extension)) return false

        val thumbnail = downloadThumbnail(thumbnailUrl) ?: return false
        val tempPath = "${input.absolutePath}.artwork.tmp"
        return try {
            if (SongMetadataEditor.embedDownloadedArtwork(
                    filePath = input.absolutePath,
                    artworkBytes = thumbnail.file.readBytes(),
                    mimeType = thumbnail.mimeType,
                    title = title,
                    artist = artist
                )
            ) {
                true
            } else {
                val command = StringBuilder("-i \"${input.absolutePath}\" ")
                appendArtworkInput(command, thumbnail.file, input.extension)
                command.append("-metadata title=\"${title.orEmpty()}\" ")
                command.append("-metadata artist=\"${artist.orEmpty()}\" ")
                command.append("-y \"$tempPath\"")
                runFfmpegAndReplace(input.absolutePath, tempPath, command.toString())
            }
        } finally {
            thumbnail.file.delete()
            File(tempPath).delete()
        }
    }

    private fun supportsEmbeddedArtwork(extension: String): Boolean {
        return extension.lowercase() == "mp3" || extension.lowercase() == "m4a"
    }

    private fun appendArtworkInput(
        command: StringBuilder,
        thumbnail: File,
        extension: String,
        includeAudioCodec: Boolean = true
    ) {
        command.append("-i \"${thumbnail.absolutePath}\" ")
        command.append("-map 0:a:0 -map 1:v:0 ")
        if (includeAudioCodec) {
            command.append("-c:a copy ")
        }
        command.append("-c:v mjpeg -disposition:v attached_pic ")
        command.append("-metadata:s:v title=\"Album cover\" ")
        command.append("-metadata:s:v comment=\"Cover (Front)\" ")
        if (extension.lowercase() == "mp3") {
            command.append("-id3v2_version 3 ")
        } else {
            command.append("-movflags use_metadata_tags ")
        }
    }

    private fun runFfmpegAndReplace(
        inputPath: String,
        outputPath: String,
        command: String
    ): Boolean {
        if (!runFfmpegToOutput(outputPath, command)) return false

        val originalFile = File(inputPath)
        val tempFile = File(outputPath)
        if (!originalFile.delete()) {
            tempFile.delete()
            return false
        }
        if (!tempFile.renameTo(originalFile)) {
            tempFile.delete()
            return false
        }
        return true
    }

    private fun runFfmpegToOutput(outputPath: String, command: String): Boolean {
        FFmpegKitConfig.setLogLevel(Level.AV_LOG_QUIET)
        val session = FFmpegKit.execute(command)
        if (!ReturnCode.isSuccess(session.returnCode)) {
            File(outputPath).delete()
            return false
        }
        return File(outputPath).isFile
    }

    fun createZipFile(files: List<File>, zipFilePath: String) {
        ZipOutputStream(FileOutputStream(zipFilePath)).use { zipOut ->
            files.forEach { file ->
                if (file.exists()) {
                    FileInputStream(file).use { fis ->
                        val zipEntry = ZipEntry(file.name)
                        zipOut.putNextEntry(zipEntry)
                        fis.copyTo(zipOut)
                        zipOut.closeEntry()
                    }
                }
            }
        }
    }
}

class NewPipeDownloader private constructor() : Downloader() {
    
    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()
        
        var requestBody = dataToSend?.toRequestBody()

        if (requestBody == null && (httpMethod == "POST" || httpMethod == "PUT" || httpMethod == "PATCH")) {
            requestBody = "".toRequestBody()
        }

        val requestBuilder = okhttp3.Request.Builder()
            .method(httpMethod, requestBody)
            .url(url)
            .addHeader("User-Agent", USER_AGENT)

        headers.forEach { (name, values) ->
            values.forEach { value ->
                requestBuilder.addHeader(name, value)
            }
        }

        val response = DownloadManager.client.newCall(requestBuilder.build()).execute()
        
        if (response.code == 429) {
            response.close()
            throw ReCaptchaException("reCaptcha Challenge requested", url)
        }

        val bodyString = response.body?.string() ?: ""
        val latestUrl = response.request.url.toString()
        
        return Response(
            response.code,
            response.message,
            response.headers.toMultimap(),
            bodyString,
            latestUrl
        )
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private var instance: NewPipeDownloader? = null

        fun getInstance(): NewPipeDownloader {
            if (instance == null) {
                instance = NewPipeDownloader()
            }
            return instance!!
        }
    }
}

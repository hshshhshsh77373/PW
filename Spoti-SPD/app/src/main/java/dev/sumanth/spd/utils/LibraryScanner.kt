package dev.sumanth.spd.utils

import android.content.Context
import android.media.MediaMetadataRetriever
import dev.sumanth.spd.model.LocalSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class LibraryScanner(private val context: Context) {

    private data class DeepTagData(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val genre: String? = null,
        val composer: String? = null,
        val artwork: ByteArray? = null
    )

    suspend fun scanDirectory(
        directoryPath: String,
        onProgress: suspend (Int, Int) -> Unit = { _, _ -> }
    ): List<LocalSong> = withContext(Dispatchers.IO) {
        val dir = File(directoryPath)
        if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()

        val audioFiles = mutableListOf<File>()
        dir.walkTopDown().forEach { file ->
            if (file.isFile && isAudioFile(file.extension)) {
                audioFiles.add(file)
            }
        }

        val total = audioFiles.size
        val result = mutableListOf<LocalSong>()
        for ((index, file) in audioFiles.withIndex()) {
            onProgress(index + 1, total)
            extractSong(file)?.let { result.add(it) }
        }
        result
    }

    private fun extractSong(file: File): LocalSong? {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)

            val trackNumberStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            val trackNumber = trackNumberStr?.split("/")?.firstOrNull()?.trim()?.toIntOrNull() ?: 0

            val discNumberStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
            val discNumber = discNumberStr?.split("/")?.firstOrNull()?.trim()?.toIntOrNull()

            val bitrateStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            val bitrate = bitrateStr?.toIntOrNull()

            val mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            val deepTags = readDeepTags(file)
            val embeddedArt = extractAndCacheAlbumArt(retriever, file)
                ?: deepTags.artwork?.let { cacheAlbumArt(file, it) }

            val song = LocalSong(
                filePath = file.absolutePath,
                title = firstNonBlank(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                    deepTags.title,
                    file.nameWithoutExtension
                ),
                artist = firstNonBlank(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    deepTags.artist,
                    "Unknown Artist"
                ),
                album = firstNonBlank(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    deepTags.album,
                    "Unknown Album"
                ),
                duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L,
                size = file.length(),
                dateModified = file.lastModified(),
                albumArtUri = embeddedArt,
                genre = firstNonBlankOrNull(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE),
                    deepTags.genre
                ),
                albumArtist = firstNonBlankOrNull(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                    deepTags.albumArtist
                ),
                trackNumber = trackNumber,
                discNumber = discNumber,
                bitrate = bitrate,
                sampleRate = null, // MediaMetadataRetriever doesn't expose sample rate for audio
                mimeType = mimeType,
                composer = firstNonBlankOrNull(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER),
                    deepTags.composer
                ),
            )
            retriever.release()
            song
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun readDeepTags(file: File): DeepTagData {
        return try {
            val tag = AudioFileIO.read(file).tag ?: return DeepTagData()
            DeepTagData(
                title = readTagField(tag, FieldKey.TITLE),
                artist = readTagField(tag, FieldKey.ARTIST),
                album = readTagField(tag, FieldKey.ALBUM),
                albumArtist = readTagField(tag, FieldKey.ALBUM_ARTIST),
                genre = readTagField(tag, FieldKey.GENRE),
                composer = readTagField(tag, FieldKey.COMPOSER),
                artwork = tag.getFirstArtwork()?.binaryData
            )
        } catch (_: Exception) {
            DeepTagData()
        }
    }

    private fun readTagField(tag: org.jaudiotagger.tag.Tag, key: FieldKey): String? {
        return runCatching { tag.getFirst(key) }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun firstNonBlank(vararg values: String?): String {
        return values.firstOrNull { !it.isNullOrBlank() }!!.trim()
    }

    private fun firstNonBlankOrNull(vararg values: String?): String? {
        return values.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    /**
     * Extracts the embedded cover art (if any) from the audio file's tags and caches it to a
     * per-song file in the app cache dir, keyed by a hash of the file path + last-modified time
     * so stale art is invalidated if the file changes. Returns the cached file's absolute path,
     * or null if the track has no embedded artwork.
     */
    private fun extractAndCacheAlbumArt(retriever: MediaMetadataRetriever, file: File): String? {
        return try {
            val artBytes = retriever.embeddedPicture ?: return null
            cacheAlbumArt(file, artBytes)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun cacheAlbumArt(file: File, artBytes: ByteArray): String? {
        return try {
            val cacheDir = File(context.cacheDir, "album_art").apply { mkdirs() }
            val key = "${file.absolutePath}_${file.lastModified()}"
            val hash = MessageDigest.getInstance("MD5").digest(key.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val artFile = File(cacheDir, "$hash.jpg")
            if (!artFile.exists()) {
                FileOutputStream(artFile).use { it.write(artBytes) }
            }
            artFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun isAudioFile(extension: String): Boolean {
        return extension.lowercase() in setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus", "wma")
    }
}

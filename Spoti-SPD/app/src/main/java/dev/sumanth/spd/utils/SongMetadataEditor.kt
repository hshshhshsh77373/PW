package dev.sumanth.spd.utils

import android.content.Context
import android.media.MediaScannerConnection
import dev.sumanth.spd.ui.components.CoverArtUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v23Frame
import org.jaudiotagger.tag.id3.ID3v23Frames
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Frame
import org.jaudiotagger.tag.id3.ID3v24Frames
import org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX
import org.jaudiotagger.tag.images.AndroidArtwork
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

enum class MetadataEditError {
    FILE_NOT_FOUND,
    NO_WRITE_PERMISSION,
    INVALID_INPUT,
    UNSUPPORTED_FORMAT,
    IO_ERROR,
    UNKNOWN
}

data class SongMetadataEditResult(
    val success: Boolean,
    val updatedAlbumArtPath: String? = null,
    val error: MetadataEditError? = null,
    val errorMessage: String? = null
)

/**
 * Fields that [MediaMetadataRetriever]-based scanning (used by LibraryScanner) can't reliably
 * extract -- lyrics and ReplayGain have no standard MediaMetadataRetriever keys. Read lazily,
 * on-demand, via JAudioTagger -- same "deep scan on open" idea PixelPlayer uses when opening its
 * song info/edit sheet, instead of relying solely on the shallow library scan.
 */
data class DeepScannedSongMetadata(
    val lyrics: String? = null,
    val replayGainTrackGainDb: String? = null,
    val replayGainAlbumGainDb: String? = null,
)

private const val REPLAYGAIN_TRACK_GAIN_KEY = "REPLAYGAIN_TRACK_GAIN"
private const val REPLAYGAIN_ALBUM_GAIN_KEY = "REPLAYGAIN_ALBUM_GAIN"

/**
 * Writes edited metadata (and, optionally, cover art) directly into the audio file's embedded
 * tags using JAudioTagger -- the same durable, on-disk approach PixelPlayer uses, instead of
 * only updating the app's in-memory library state.
 */
object SongMetadataEditor {

    /**
     * Embeds artwork into a freshly downloaded audio file.
     *
     * Downloaded files are already writable by SPD, so this uses the same
     * JAudioTagger/AndroidArtwork path as the Edit Song flow without showing a
     * MediaStore permission dialog. The original is only replaced after the
     * tagged temporary copy has been committed successfully.
     */
    fun embedDownloadedArtwork(
        filePath: String,
        artworkBytes: ByteArray,
        mimeType: String?,
        title: String?,
        artist: String?
    ): Boolean {
        if (artworkBytes.isEmpty()) return false

        val originalFile = File(filePath)
        if (!originalFile.isFile || !originalFile.canWrite()) return false

        val extension = originalFile.extension.lowercase(Locale.ROOT)
        if (extension != "mp3" && extension != "m4a") return false

        val temporaryFile = File(
            originalFile.parentFile,
            ".${originalFile.name}.artwork_${System.nanoTime()}.$extension"
        )

        return try {
            originalFile.inputStream().use { input ->
                FileOutputStream(temporaryFile).use { output -> input.copyTo(output) }
            }

            val audioFile = AudioFileIO.read(temporaryFile)
            val tag = audioFile.tag ?: audioFile.createDefaultTag()
            runCatching { tag.deleteArtworkField() }

            val artwork = AndroidArtwork().apply {
                binaryData = artworkBytes
                this.mimeType = mimeType?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                pictureType = 3 // front cover
            }
            tag.setField(artwork)
            title?.takeIf { it.isNotBlank() }?.let { setFieldSafely(tag, FieldKey.TITLE, it) }
            artist?.takeIf { it.isNotBlank() }?.let { setFieldSafely(tag, FieldKey.ARTIST, it) }
            audioFile.commit()

            temporaryFile.inputStream().use { input ->
                FileOutputStream(originalFile, false).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            temporaryFile.delete()
        }
    }

    suspend fun editSongMetadata(
        context: Context,
        filePath: String,
        newTitle: String,
        newArtist: String,
        newAlbum: String,
        newAlbumArtist: String?,
        newComposer: String?,
        newGenre: String,
        newLyrics: String,
        newTrackNumber: Int,
        newDiscNumber: Int?,
        newReplayGainTrackGainDb: String?,
        newReplayGainAlbumGainDb: String?,
        coverArtUpdate: CoverArtUpdate?,
    ): SongMetadataEditResult = withContext(Dispatchers.IO) {
        if (newTitle.isBlank()) {
            return@withContext SongMetadataEditResult(
                success = false,
                error = MetadataEditError.INVALID_INPUT,
                errorMessage = "Title cannot be empty"
            )
        }

        val originalFile = File(filePath)
        if (!originalFile.exists()) {
            return@withContext SongMetadataEditResult(
                success = false,
                error = MetadataEditError.FILE_NOT_FOUND,
                errorMessage = "Could not find the audio file on disk"
            )
        }

        val extension = filePath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val tempFile = File(context.cacheDir, "metadata_edit_${System.nanoTime()}.$extension")

        try {
            originalFile.inputStream().use { input ->
                FileOutputStream(tempFile).use { out -> input.copyTo(out) }
            }

            val audioFile = try {
                AudioFileIO.read(tempFile)
            } catch (e: Exception) {
                return@withContext SongMetadataEditResult(
                    success = false,
                    error = MetadataEditError.UNSUPPORTED_FORMAT,
                    errorMessage = "This file format could not be read for editing: ${e.localizedMessage}"
                )
            }

            val tag: Tag = audioFile.tag ?: audioFile.createDefaultTag()

            setFieldSafely(tag, FieldKey.TITLE, newTitle)
            setFieldSafely(tag, FieldKey.ARTIST, newArtist)
            setFieldSafely(tag, FieldKey.ALBUM, newAlbum)
            setFieldSafely(tag, FieldKey.ALBUM_ARTIST, newAlbumArtist.orEmpty())
            setFieldSafely(tag, FieldKey.COMPOSER, newComposer.orEmpty())
            setFieldSafely(tag, FieldKey.GENRE, newGenre)
            setFieldSafely(tag, FieldKey.LYRICS, newLyrics)
            if (newTrackNumber > 0) {
                setFieldSafely(tag, FieldKey.TRACK, newTrackNumber.toString())
            } else {
                clearFieldSafely(tag, FieldKey.TRACK)
            }
            if (newDiscNumber != null && newDiscNumber > 0) {
                setFieldSafely(tag, FieldKey.DISC_NO, newDiscNumber.toString())
            } else {
                clearFieldSafely(tag, FieldKey.DISC_NO)
            }

            writeReplayGain(tag, REPLAYGAIN_TRACK_GAIN_KEY, newReplayGainTrackGainDb)
            writeReplayGain(tag, REPLAYGAIN_ALBUM_GAIN_KEY, newReplayGainAlbumGainDb)

            var updatedAlbumArtPath: String? = null
            coverArtUpdate?.let { update ->
                if (update.isDeletion) {
                    runCatching { tag.deleteArtworkField() }
                } else if (update.bytes != null) {
                    runCatching { tag.deleteArtworkField() }
                    val artwork = AndroidArtwork()
                    artwork.binaryData = update.bytes
                    artwork.mimeType = update.mimeType ?: "image/jpeg"
                    artwork.pictureType = 3 // front cover
                    tag.setField(artwork)

                    val artCacheDir = File(context.cacheDir, "album_art").apply { mkdirs() }
                    val artFile = File(artCacheDir, "edited_${System.nanoTime()}.jpg")
                    artFile.writeBytes(update.bytes)
                    updatedAlbumArtPath = artFile.absolutePath
                }
            }

            try {
                audioFile.commit()
            } catch (e: Exception) {
                return@withContext SongMetadataEditResult(
                    success = false,
                    error = MetadataEditError.IO_ERROR,
                    errorMessage = "Failed to write tags: ${e.localizedMessage}"
                )
            }

            val writeBackSuccess = writeBack(context, originalFile, tempFile)
            if (!writeBackSuccess) {
                return@withContext SongMetadataEditResult(
                    success = false,
                    error = MetadataEditError.NO_WRITE_PERMISSION,
                    errorMessage = "Could not save changes back to the original file"
                )
            }

            forceMediaRescan(context, originalFile.absolutePath)

            SongMetadataEditResult(success = true, updatedAlbumArtPath = updatedAlbumArtPath)
        } catch (e: SecurityException) {
            SongMetadataEditResult(
                success = false,
                error = MetadataEditError.NO_WRITE_PERMISSION,
                errorMessage = "Permission denied: ${e.localizedMessage}"
            )
        } catch (e: Exception) {
            SongMetadataEditResult(
                success = false,
                error = MetadataEditError.UNKNOWN,
                errorMessage = e.localizedMessage ?: "Unknown error while editing metadata"
            )
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    /**
     * Reads lyrics and ReplayGain directly from the file's embedded tags via JAudioTagger.
     * Called on-demand when the Edit Song sheet opens, since the library scan (which uses
     * MediaMetadataRetriever) never populates these fields.
     */
    suspend fun readDeepMetadata(filePath: String): DeepScannedSongMetadata = withContext(Dispatchers.IO) {
        try {
            val file = File(filePath)
            if (!file.exists()) return@withContext DeepScannedSongMetadata()

            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag ?: return@withContext DeepScannedSongMetadata()

            val lyrics = runCatching { tag.getFirst(FieldKey.LYRICS) }.getOrNull()?.takeIf { it.isNotBlank() }

            val (trackGain, albumGain) = readReplayGain(tag)

            DeepScannedSongMetadata(
                lyrics = lyrics,
                replayGainTrackGainDb = trackGain,
                replayGainAlbumGainDb = albumGain,
            )
        } catch (_: Exception) {
            DeepScannedSongMetadata()
        }
    }

    private fun readReplayGain(tag: Tag): Pair<String?, String?> {
        return try {
            when (tag) {
                is VorbisCommentTag -> {
                    val trackGain = parseReplayGainValue(tag.getFirst(REPLAYGAIN_TRACK_GAIN_KEY))
                    val albumGain = parseReplayGainValue(tag.getFirst(REPLAYGAIN_ALBUM_GAIN_KEY))
                    trackGain to albumGain
                }
                is AbstractID3v2Tag -> {
                    val trackGain = parseReplayGainValue(readId3TxxxField(tag, REPLAYGAIN_TRACK_GAIN_KEY))
                    val albumGain = parseReplayGainValue(readId3TxxxField(tag, REPLAYGAIN_ALBUM_GAIN_KEY))
                    trackGain to albumGain
                }
                else -> null to null
            }
        } catch (_: Exception) {
            null to null
        }
    }

    private fun readId3TxxxField(tag: AbstractID3v2Tag, fieldKey: String): String? {
        val frameId = if (tag is ID3v23Tag) {
            ID3v23Frames.FRAME_ID_V3_USER_DEFINED_INFO
        } else {
            ID3v24Frames.FRAME_ID_USER_DEFINED_INFO
        }
        return try {
            val frames = tag.getFields(frameId) ?: return null
            for (frame in frames) {
                val f = frame as? AbstractID3v2Frame ?: continue
                val body = f.body as? FrameBodyTXXX ?: continue
                if (body.description == fieldKey) return body.text
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /** Strips a trailing "dB" and returns just the numeric string, e.g. "-6.50 dB" -> "-6.50". */
    private fun parseReplayGainValue(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val normalized = trimmed
            .replace(Regex("(?i)\\s*d\\s*b\\s*$"), "")
            .trim()
        return normalized.toFloatOrNull()?.let { String.format(Locale.US, "%.2f", it) }
    }

    private fun setFieldSafely(tag: Tag, key: FieldKey, value: String) {
        try {
            if (value.isBlank()) {
                tag.deleteField(key)
            } else {
                tag.setField(key, value)
            }
        } catch (_: Exception) {
            // Some formats don't support every field (e.g. LYRICS on certain containers) --
            // skip silently rather than failing the whole edit.
        }
    }

    private fun clearFieldSafely(tag: Tag, key: FieldKey) {
        try {
            tag.deleteField(key)
        } catch (_: Exception) {
        }
    }

    /**
     * ReplayGain has no standard [FieldKey] in JAudioTagger, so it's written as a raw
     * Vorbis comment field for FLAC/OGG, or an ID3v2 TXXX frame for MP3/WAV -- matching how
     * ReplayGain tags are conventionally stored in each container.
     */
    private fun writeReplayGain(tag: Tag, fieldKey: String, rawValue: String?) {
        val trimmed = rawValue?.trim().orEmpty()
        val formatted = if (trimmed.isEmpty()) {
            null
        } else {
            val normalized = trimmed
                .replace(',', '.')
                .replace(Regex("(?i)\\s*d\\s*b\\s*$"), "")
                .trim()
            val gainDb = normalized.toFloatOrNull() ?: return
            String.format(Locale.US, "%.2f dB", gainDb)
        }

        try {
            when (tag) {
                is VorbisCommentTag -> {
                    if (formatted != null) {
                        tag.setField(fieldKey, formatted)
                    } else {
                        runCatching { tag.deleteField(fieldKey) }
                    }
                }
                is AbstractID3v2Tag -> {
                    removeId3TxxxField(tag, fieldKey)
                    if (formatted != null) {
                        val frame = if (tag is ID3v23Tag) {
                            ID3v23Frame(ID3v23Frames.FRAME_ID_V3_USER_DEFINED_INFO)
                        } else {
                            ID3v24Frame(ID3v24Frames.FRAME_ID_USER_DEFINED_INFO)
                        }
                        frame.body = FrameBodyTXXX().apply {
                            setDescription(fieldKey)
                            setText(formatted)
                        }
                        tag.setField(frame)
                    }
                }
                else -> {
                    // Unsupported container for ReplayGain writing (e.g. some MP4 tags) --
                    // skip rather than fail the whole edit.
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun removeId3TxxxField(tag: AbstractID3v2Tag, fieldKey: String) {
        val frameId = if (tag is ID3v23Tag) {
            ID3v23Frames.FRAME_ID_V3_USER_DEFINED_INFO
        } else {
            ID3v24Frames.FRAME_ID_USER_DEFINED_INFO
        }
        try {
            val frames = tag.getFields(frameId) ?: return
            val iterator = frames.listIterator()
            while (iterator.hasNext()) {
                val frame = iterator.next() as? AbstractID3v2Frame ?: continue
                val body = frame.body as? FrameBodyTXXX ?: continue
                if (body.description == fieldKey) {
                    if (frames.size <= 1) {
                        tag.removeFrame(frameId)
                    } else {
                        iterator.remove()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Writes the edited temp file back over the original: directly if the file is writable on
     * the raw filesystem, otherwise via the MediaStore ContentResolver using the write
     * permission the user already granted through the system dialog.
     */
    private fun writeBack(context: Context, originalFile: File, tempFile: File): Boolean {
        return try {
            if (originalFile.canWrite()) {
                tempFile.inputStream().use { input ->
                    FileOutputStream(originalFile, false).use { out ->
                        input.copyTo(out)
                        out.fd.sync()
                    }
                }
                true
            } else {
                val uri = MediaStoreFileHelper.getMediaStoreUriForPath(context, originalFile.absolutePath)
                if (uri != null) {
                    val wroteBytes = context.contentResolver.openFileDescriptor(uri, "rwt")?.use { pfd ->
                        FileOutputStream(pfd.fileDescriptor).use { output ->
                            tempFile.inputStream().use { input -> input.copyTo(output) }
                        }
                        true
                    } ?: false
                    wroteBytes
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun forceMediaRescan(context: Context, filePath: String) {
        try {
            MediaScannerConnection.scanFile(context, arrayOf(filePath), null, null)
        } catch (_: Exception) {
        }
    }
}

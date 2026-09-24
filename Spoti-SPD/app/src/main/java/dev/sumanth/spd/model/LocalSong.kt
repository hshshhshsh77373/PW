package dev.sumanth.spd.model

data class LocalSong(
    val filePath: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val size: Long,
    val dateModified: Long,
    val isFavorite: Boolean = false,
    val albumArtUri: String? = null,
    // Extended metadata fields
    val genre: String? = null,
    val albumArtist: String? = null,
    val trackNumber: Int = 0,
    val discNumber: Int? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val mimeType: String? = null,
    val composer: String? = null,
    val lyrics: String? = null,
    val replayGainTrackGainDb: String? = null,
    val replayGainAlbumGainDb: String? = null,
)

data class LocalPlaybackItem(
    val filePath: String,
    val title: String,
    val artist: String,
    val albumArtUri: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val mimeType: String? = null,
    val lyrics: String? = null,
)

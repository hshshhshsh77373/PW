package dev.sumanth.spd.model

data class LocalVideo(
    val filePath: String,
    val title: String,
    val channelName: String,
    val duration: Long,
    val size: Long,
    val dateModified: Long,
    val thumbnailPath: String? = null,
    val isFavorite: Boolean = false
)

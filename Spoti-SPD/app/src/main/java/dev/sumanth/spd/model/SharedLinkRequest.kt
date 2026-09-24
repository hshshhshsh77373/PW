package dev.sumanth.spd.model

enum class SharedLinkDestination {
    SPOTIFY,
    YOUTUBE
}

data class SharedLinkRequest(
    val id: Long,
    val url: String,
    val destination: SharedLinkDestination
)
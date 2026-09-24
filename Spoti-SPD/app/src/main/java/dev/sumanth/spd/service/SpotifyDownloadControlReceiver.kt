package dev.sumanth.spd.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class SpotifyDownloadControlReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_CANCEL = "dev.sumanth.spd.SPOTIFY_DL_CANCEL"
        const val ACTION_PAUSE  = "dev.sumanth.spd.SPOTIFY_DL_PAUSE"
        const val ACTION_RESUME = "dev.sumanth.spd.SPOTIFY_DL_RESUME"

        var cancelCallback: (() -> Unit)? = null
        var pauseCallback:  (() -> Unit)? = null
        var resumeCallback: (() -> Unit)? = null
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_CANCEL -> cancelCallback?.invoke()
            ACTION_PAUSE  -> pauseCallback?.invoke()
            ACTION_RESUME -> resumeCallback?.invoke()
        }
    }
}

package com.pwlive.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Receives PAUSE / RESUME / CANCEL broadcasts from download notification action buttons
 * and forwards them to DownloadService.
 */
class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val serviceIntent = Intent(context, DownloadService::class.java).apply {
            action = intent.action
            putExtra(
                DownloadService.EXTRA_DOWNLOAD_ID,
                intent.getIntExtra(DownloadService.EXTRA_DOWNLOAD_ID, -1)
            )
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}

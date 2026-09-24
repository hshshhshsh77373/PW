package dev.sumanth.spd

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.sumanth.spd.service.MusicPlayerService
import dev.sumanth.spd.ui.component.SleepTimerDialog

class SleepTimerDialogActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
        val endTime = prefs.getLong("widget_sleep_end_time", 0L)
        val remaining = ((endTime - System.currentTimeMillis()) / 1000).coerceAtLeast(0L)

        setContent {
            var showDialog by remember { mutableStateOf(true) }
            if (showDialog) {
                SleepTimerDialog(
                    currentRemainingSeconds = remaining,
                    onSet = { seconds ->
                        sendToService(MusicPlayerService.ACTION_SET_WIDGET_SLEEP_TIMER) {
                            putExtra(MusicPlayerService.EXTRA_SLEEP_DURATION_SECONDS, seconds)
                        }
                        showDialog = false
                        finish()
                    },
                    onCancel = {
                        sendToService(MusicPlayerService.ACTION_CANCEL_WIDGET_SLEEP_TIMER)
                        showDialog = false
                        finish()
                    },
                    onDismiss = {
                        showDialog = false
                        finish()
                    }
                )
            }
        }
    }

    private fun sendToService(action: String, extras: (Intent.() -> Unit)? = null) {
        val intent = Intent(this, MusicPlayerService::class.java).apply {
            this.action = action
            extras?.invoke(this)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
            try { startService(intent) } catch (_: Exception) {}
        }
    }
}

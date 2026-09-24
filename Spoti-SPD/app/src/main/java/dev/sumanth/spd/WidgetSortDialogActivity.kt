package dev.sumanth.spd

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.sumanth.spd.service.MusicPlayerWidgetProvider
import dev.sumanth.spd.ui.component.WidgetSortDialog

class WidgetSortDialogActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
        val currentSort = prefs.getString("widget_sort_order", "recent") ?: "recent"

        setContent {
            var showDialog by remember { mutableStateOf(true) }
            if (showDialog) {
                WidgetSortDialog(
                    currentSort = currentSort,
                    onSelect = { sort ->
                        prefs.edit()
                            .putString("widget_sort_order", sort)
                            .putBoolean("widget_list_refreshing", true)
                            .apply()
                        MusicPlayerWidgetProvider.updateLibraryStatusAllWidgets(this)
                        MusicPlayerWidgetProvider.notifySongListChangedAllWidgets(this)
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
}

package com.pwlive.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * Quick Settings tile for the system-wide annotation overlay.
 *
 * The tile uses the same preference and foreground service as MainActivity, so
 * opening the app or opening the Quick Settings panel cannot create a second
 * source of truth.
 */
class GlobalAnnotationTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        updateTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE)
        val currentlyEnabled =
            prefs.getBoolean(MainActivity.PREF_GLOBAL_ANNOTATION, false)

        if (currentlyEnabled) {
            prefs.edit()
                .putBoolean(MainActivity.PREF_GLOBAL_ANNOTATION, false)
                .apply()
            stopService(
                Intent(this, AnnotationOverlayService::class.java).apply {
                    action = AnnotationOverlayService.ACTION_STOP
                }
            )
            setTileState(false)
            Toast.makeText(this, "Global annotation disabled", Toast.LENGTH_SHORT).show()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            setTileState(false)
            Toast.makeText(
                this,
                "Allow Display over other apps, then tap the tile again",
                Toast.LENGTH_LONG
            ).show()
            @Suppress("DEPRECATION")
            startActivityAndCollapse(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }

        prefs.edit()
            .putBoolean(MainActivity.PREF_GLOBAL_ANNOTATION, true)
            .apply()
        ContextCompat.startForegroundService(
            this,
            Intent(this, AnnotationOverlayService::class.java).apply {
                action = AnnotationOverlayService.ACTION_START
            }
        )
        setTileState(true)
        Toast.makeText(this, "Global annotation enabled", Toast.LENGTH_SHORT).show()
    }

    private fun updateTileState() {
        val enabled = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(MainActivity.PREF_GLOBAL_ANNOTATION, false)
        setTileState(enabled)
    }

    private fun setTileState(enabled: Boolean) {
        qsTile?.apply {
            label = getString(R.string.quick_tile_global_annotation)
            icon = android.graphics.drawable.Icon.createWithResource(
                this@GlobalAnnotationTileService,
                R.drawable.ic_quick_annotation
            )
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    companion object {
        fun requestRefresh(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, GlobalAnnotationTileService::class.java)
                )
            }
        }
    }
}
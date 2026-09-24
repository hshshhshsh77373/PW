package dev.sumanth.spd.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView

@Composable
internal fun KeepScreenOnWhilePlaying(keepScreenOn: Boolean) {
    val view = LocalView.current

    SideEffect {
        view.keepScreenOn = keepScreenOn
    }

    DisposableEffect(view) {
        onDispose {
            view.keepScreenOn = false
        }
    }
}
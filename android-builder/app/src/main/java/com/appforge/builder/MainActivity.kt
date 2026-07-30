package com.appforge.builder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.appforge.builder.ui.nav.AppNav
import com.appforge.builder.ui.theme.AppForgeTheme
import com.appforge.builder.viewmodel.BuildViewModel

class MainActivity : ComponentActivity() {

    private val buildViewModel: BuildViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppForgeTheme {
                AppNav(buildViewModel = buildViewModel)
            }
        }
    }
}

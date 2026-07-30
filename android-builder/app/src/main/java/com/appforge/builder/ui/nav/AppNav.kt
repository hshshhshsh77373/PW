package com.appforge.builder.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.appforge.builder.data.prefs.PrefsStore
import com.appforge.builder.ui.screens.*
import com.appforge.builder.ui.theme.Background
import com.appforge.builder.ui.theme.Violet600
import com.appforge.builder.viewmodel.BuildViewModel
import com.appforge.builder.viewmodel.HistoryViewModel
import kotlinx.coroutines.flow.first

@Composable
fun AppNav(buildViewModel: BuildViewModel) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "check") {

        composable("check") {
            val context = LocalContext.current
            val prefsStore = remember { PrefsStore(context) }
            LaunchedEffect(Unit) {
                val pat = prefsStore.pat.first()
                if (pat.isNullOrEmpty()) {
                    navController.navigate("pat_setup") { popUpTo("check") { inclusive = true } }
                } else {
                    navController.navigate("home") { popUpTo("check") { inclusive = true } }
                }
            }
            Box(
                Modifier.fillMaxSize().background(Background),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator(color = Violet600) }
        }

        composable("pat_setup") {
            PatSetupScreen(onSuccess = {
                navController.navigate("home") { popUpTo("pat_setup") { inclusive = true } }
            })
        }

        composable("home") {
            val historyVm: HistoryViewModel = viewModel()
            HomeScreen(
                historyVm = historyVm,
                buildVm = buildViewModel,
                onNewBuild = {
                    buildViewModel.resetToIdle()
                    navController.navigate("new_build")
                },
                onOpenBuild = { buildId -> navController.navigate("monitor/$buildId") },
                onHistory = { navController.navigate("history") },
                onSettings = { navController.navigate("settings") }
            )
        }

        composable("new_build") {
            NewBuildScreen(
                buildVm = buildViewModel,
                onBack = { navController.popBackStack() },
                onNavigateToMonitor = { buildId ->
                    navController.navigate("monitor/$buildId") {
                        popUpTo("new_build") { inclusive = false }
                    }
                }
            )
        }

        composable("monitor/{buildId}") { backStack ->
            val buildId = backStack.arguments?.getString("buildId")?.toLongOrNull() ?: 0L
            MonitorScreen(
                buildVm = buildViewModel,
                buildId = buildId,
                onBack = { navController.popBackStack() },
                onNewBuild = {
                    buildViewModel.resetToIdle()
                    navController.navigate("new_build") { popUpTo("home") }
                }
            )
        }

        composable("history") {
            val historyVm: HistoryViewModel = viewModel()
            HistoryScreen(
                historyVm = historyVm,
                onBack = { navController.popBackStack() },
                onOpenBuild = { buildId -> navController.navigate("monitor/$buildId") }
            )
        }

        composable("settings") {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onSignOut = {
                    navController.navigate("pat_setup") {
                        popUpTo("home") { inclusive = true }
                    }
                }
            )
        }
    }
}

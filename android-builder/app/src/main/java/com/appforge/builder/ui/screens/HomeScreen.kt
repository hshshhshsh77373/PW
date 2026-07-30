package com.appforge.builder.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appforge.builder.data.db.BuildRecord
import com.appforge.builder.data.db.BuildStatus
import com.appforge.builder.data.prefs.PrefsStore
import com.appforge.builder.ui.components.*
import com.appforge.builder.ui.theme.*
import com.appforge.builder.viewmodel.HistoryViewModel
import com.appforge.builder.viewmodel.BuildViewModel
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    historyVm: HistoryViewModel,
    buildVm: BuildViewModel,
    onNewBuild: () -> Unit,
    onOpenBuild: (Long) -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit
) {
    val context = LocalContext.current
    val prefsStore = remember { PrefsStore(context) }
    val userLogin by prefsStore.userLogin.collectAsStateWithLifecycle(null)
    val allBuilds by historyVm.allBuilds.collectAsStateWithLifecycle()
    val recentBuilds = remember(allBuilds) { allBuilds.take(5) }
    val activeBuilds = remember(allBuilds) { allBuilds.filter { it.status == BuildStatus.BUILDING || it.status == BuildStatus.APPLYING } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Brush.linearGradient(listOf(Violet600, Blue600))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Build, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("AppForge", fontWeight = FontWeight.Bold, color = OnBackground)
                    }
                },
                actions = {
                    IconButton(onClick = onHistory) {
                        Icon(Icons.Outlined.History, "History", tint = OnSurfaceVariant)
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Outlined.Settings, "Settings", tint = OnSurfaceVariant)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewBuild,
                containerColor = Violet600,
                contentColor = Color.White,
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("New Build", fontWeight = FontWeight.SemiBold) }
            )
        },
        containerColor = Background
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Welcome card
            item {
                GradientCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape)
                                .background(Violet600.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Person, null, tint = Violet300, modifier = Modifier.size(28.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (userLogin != null) "Hey, @$userLogin 👋" else "Welcome back",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = OnBackground
                            )
                            Text(
                                "Build Android APKs from any website",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Active build banner
            if (activeBuilds.isNotEmpty()) {
                item {
                    val build = activeBuilds.first()
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Blue500.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, Blue500.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenBuild(build.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Blue400
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${build.appName} is building…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Blue400
                                )
                                Text(
                                    build.domain,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = OnSurfaceVariant
                                )
                            }
                            Icon(Icons.Filled.ChevronRight, null, tint = Blue400)
                        }
                    }
                }
            }

            // Recent builds header
            item {
                SectionHeader(
                    title = if (recentBuilds.isEmpty()) "No builds yet" else "Recent Builds",
                    action = if (recentBuilds.size >= 3) ({
                        TextButton(onClick = onHistory) {
                            Text("See all", color = Violet300, style = MaterialTheme.typography.labelMedium)
                        }
                    }) else null
                )
            }

            if (recentBuilds.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.RocketLaunch,
                        title = "No builds yet",
                        subtitle = "Tap New Build to generate your first APK"
                    )
                }
            } else {
                items(recentBuilds, key = { it.id }) { build ->
                    BuildCard(build = build, onClick = { onOpenBuild(build.id) })
                }
            }

            item { Spacer(Modifier.height(80.dp)) } // FAB clearance
        }
    }
}

@Composable
fun BuildCard(build: BuildRecord, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = SurfaceVariant,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App icon letter
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(Violet600.copy(alpha = 0.4f), Blue600.copy(alpha = 0.4f)))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    build.appName.firstOrNull()?.uppercase() ?: "?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    build.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = OnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    build.domain,
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                StatusBadge(build.status)
                Spacer(Modifier.height(4.dp))
                Text(
                    build.createdAt.toRelativeDate(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Subtle
                )
            }
        }
    }
}

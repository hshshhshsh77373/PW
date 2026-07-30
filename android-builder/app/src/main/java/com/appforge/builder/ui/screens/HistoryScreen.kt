package com.appforge.builder.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appforge.builder.data.db.BuildRecord
import com.appforge.builder.data.db.BuildStatus
import com.appforge.builder.ui.components.*
import com.appforge.builder.ui.theme.*
import com.appforge.builder.viewmodel.HistoryViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    historyVm: HistoryViewModel,
    onBack: () -> Unit,
    onOpenBuild: (Long) -> Unit
) {
    val allBuilds by historyVm.allBuilds.collectAsStateWithLifecycle()
    val uiState by historyVm.uiState.collectAsStateWithLifecycle()
    val filteredBuilds by historyVm.filteredBuilds.collectAsStateWithLifecycle()

    var showDeleteAllDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Build History", fontWeight = FontWeight.SemiBold, color = OnBackground)
                        Text("${allBuilds.size} builds", style = MaterialTheme.typography.labelSmall, color = OnSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "Back", tint = OnSurfaceVariant)
                    }
                },
                actions = {
                    if (allBuilds.isNotEmpty()) {
                        IconButton(onClick = { showDeleteAllDialog = true }) {
                            Icon(Icons.Outlined.DeleteSweep, "Clear all", tint = OnSurfaceVariant)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
            )
        },
        containerColor = Background
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Filter chips
            val filters = listOf(
                null to "All",
                BuildStatus.BUILDING to "Building",
                BuildStatus.SUCCESS to "Success",
                BuildStatus.FAILURE to "Failed"
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filters.forEach { (status, label) ->
                    FilterChip(
                        selected = uiState.filter == status,
                        onClick = { historyVm.setFilter(status) },
                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Violet600.copy(alpha = 0.2f),
                            selectedLabelColor = Violet300,
                            containerColor = SurfaceVariant,
                            labelColor = OnSurfaceVariant
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = uiState.filter == status,
                            selectedBorderColor = Violet600.copy(alpha = 0.5f),
                            borderColor = SurfaceBright
                        )
                    )
                }
            }

            if (filteredBuilds.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.History,
                    title = if (allBuilds.isEmpty()) "No builds yet" else "No builds match filter",
                    subtitle = if (allBuilds.isEmpty()) "Your APK builds will appear here" else "Try a different filter"
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredBuilds, key = { it.id }) { build ->
                        HistoryBuildItem(build = build, onClick = { onOpenBuild(build.id) }, onDelete = { historyVm.deleteBuild(build) })
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            icon = { Icon(Icons.Filled.DeleteForever, null, tint = Red400) },
            title = { Text("Clear All History") },
            text = { Text("Delete all ${allBuilds.size} build records? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { historyVm.deleteAll(); showDeleteAllDialog = false }) {
                    Text("Delete All", color = Red400)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) { Text("Cancel") }
            },
            containerColor = SurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryBuildItem(build: BuildRecord, onClick: () -> Unit, onDelete: () -> Unit) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) { onDelete(); true } else false
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Red500.copy(alpha = 0.15f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.Delete, null, tint = Red400)
                    Text("Delete", color = Red400, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
            shape = RoundedCornerShape(14.dp),
            color = SurfaceVariant,
            tonalElevation = 0.dp
        ) {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                // Icon with status overlay
                Box {
                    Box(
                        Modifier.size(46.dp).background(
                            Brush.linearGradient(listOf(Violet600.copy(alpha = 0.3f), Blue600.copy(alpha = 0.3f))),
                            RoundedCornerShape(12.dp)
                        ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            build.appName.firstOrNull()?.uppercase() ?: "?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(build.appName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = OnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(build.domain, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(build.repo, style = MaterialTheme.typography.labelSmall, color = Subtle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (build.runNumber != null) {
                            Text("#${build.runNumber}", style = MaterialTheme.typography.labelSmall, color = Subtle)
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    StatusBadge(build.status)
                    Spacer(Modifier.height(4.dp))
                    Text(build.createdAt.toRelativeDate(), style = MaterialTheme.typography.labelSmall, color = Subtle)
                    if (build.elapsedMs > 0) {
                        ElapsedTimeText(build.elapsedMs, color = Subtle)
                    }
                }
            }
        }
    }
}

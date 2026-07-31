package com.appforge.builder.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    var searchQuery by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current

    // Stats
    val totalBuilds   = allBuilds.size
    val successBuilds = allBuilds.count { it.status == BuildStatus.SUCCESS }
    val failedBuilds  = allBuilds.count { it.status == BuildStatus.FAILURE }
    val buildingCount = allBuilds.count { it.status == BuildStatus.BUILDING || it.status == BuildStatus.APPLYING }
    val successRate   = if (totalBuilds > 0) (successBuilds * 100 / totalBuilds) else 0
    val avgElapsedMs  = allBuilds.filter { it.elapsedMs > 0 }.map { it.elapsedMs }
        .let { if (it.isEmpty()) 0L else it.average().toLong() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Build History", fontWeight = FontWeight.SemiBold, color = OnBackground)
                        Text("${allBuilds.size} builds total", style = MaterialTheme.typography.labelSmall, color = OnSurfaceVariant)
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

            // Stats summary card (shown when there are builds)
            if (totalBuilds > 0) {
                HistoryStatsCard(
                    totalBuilds = totalBuilds,
                    successBuilds = successBuilds,
                    failedBuilds = failedBuilds,
                    buildingCount = buildingCount,
                    successRate = successRate,
                    avgElapsedMs = avgElapsedMs,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { q ->
                    searchQuery = q
                    historyVm.setSearch(q)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = {
                    Text(
                        "Search by name, domain, or repo…",
                        style = MaterialTheme.typography.bodySmall,
                        color = Subtle
                    )
                },
                leadingIcon = {
                    Icon(Icons.Outlined.Search, null, tint = Subtle, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = {
                            searchQuery = ""
                            historyVm.setSearch("")
                            focusManager.clearFocus()
                        }) {
                            Icon(Icons.Filled.Close, "Clear search", tint = Subtle, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = SurfaceVariant,
                    unfocusedContainerColor = SurfaceVariant,
                    focusedBorderColor = Violet600.copy(alpha = 0.6f),
                    unfocusedBorderColor = SurfaceBright,
                    cursorColor = Violet300,
                    focusedTextColor = OnSurface,
                    unfocusedTextColor = OnSurface
                ),
                textStyle = MaterialTheme.typography.bodySmall
            )

            // Filter chips
            val filters = listOf(
                null to "All",
                BuildStatus.BUILDING to "Building",
                BuildStatus.SUCCESS to "Success",
                BuildStatus.FAILURE to "Failed"
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filters.forEach { (status, label) ->
                    val count = when (status) {
                        null -> totalBuilds
                        BuildStatus.BUILDING -> buildingCount
                        BuildStatus.SUCCESS -> successBuilds
                        BuildStatus.FAILURE -> failedBuilds
                        else -> allBuilds.count { it.status == status }
                    }
                    FilterChip(
                        selected = uiState.filter == status,
                        onClick = { historyVm.setFilter(status) },
                        label = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, style = MaterialTheme.typography.labelMedium)
                                if (count > 0) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (uiState.filter == status) Violet600.copy(alpha = 0.3f) else SurfaceBright
                                    ) {
                                        Text(
                                            "$count",
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (uiState.filter == status) Violet300 else Subtle,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }
                        },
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
                        HistoryBuildItem(
                            build = build,
                            onClick = { onOpenBuild(build.id) },
                            onDelete = { historyVm.deleteBuild(build) }
                        )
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

// ─── History Stats Card ───────────────────────────────────────────────────────

@Composable
private fun HistoryStatsCard(
    totalBuilds: Int,
    successBuilds: Int,
    failedBuilds: Int,
    buildingCount: Int,
    successRate: Int,
    avgElapsedMs: Long,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = SurfaceVariant,
        border = BorderStroke(1.dp, SurfaceBright)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Top: success rate bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        "Build Success Rate",
                        style = MaterialTheme.typography.labelSmall,
                        color = OnSurfaceVariant
                    )
                    Text(
                        "$successRate%",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            successRate >= 80 -> Green400
                            successRate >= 50 -> Amber400
                            else -> Red400
                        }
                    )
                }
                // Pie-like circle indicator
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { successRate / 100f },
                        modifier = Modifier.size(52.dp),
                        color = when {
                            successRate >= 80 -> Green400
                            successRate >= 50 -> Amber400
                            else -> Red400
                        },
                        strokeWidth = 5.dp,
                        trackColor = SurfaceBright
                    )
                    Text(
                        "$successRate%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = OnBackground,
                        fontSize = 10.sp
                    )
                }
            }

            // Progress bar
            LinearProgressIndicator(
                progress = { successRate / 100f },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = when {
                    successRate >= 80 -> Green400
                    successRate >= 50 -> Amber400
                    else -> Red400
                },
                trackColor = SurfaceBright
            )

            // Stats grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MiniStat(Modifier.weight(1f), "$totalBuilds", "Total", Violet300)
                MiniStat(Modifier.weight(1f), "$successBuilds", "Success", Green400)
                MiniStat(Modifier.weight(1f), "$failedBuilds", "Failed", Red400)
                if (buildingCount > 0) {
                    MiniStat(Modifier.weight(1f), "$buildingCount", "Active", Blue400)
                } else if (avgElapsedMs > 0) {
                    val m = (avgElapsedMs / 60_000).toInt()
                    val s = ((avgElapsedMs % 60_000) / 1000).toInt()
                    MiniStat(Modifier.weight(1f), if (m > 0) "${m}m ${s}s" else "${s}s", "Avg Time", Emerald400)
                }
            }
        }
    }
}

@Composable
private fun MiniStat(modifier: Modifier, value: String, label: String, color: Color) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.08f))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = OnSurfaceVariant, fontSize = 9.sp)
    }
}

// ─── History Build Item ───────────────────────────────────────────────────────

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
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Icon with status colour overlay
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
                        Text(
                            build.appId,
                            style = MaterialTheme.typography.labelSmall,
                            color = Subtle,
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
                        if (build.elapsedMs > 0) {
                            val s = (build.elapsedMs / 1000).toInt()
                            val m = s / 60; val sec = s % 60
                            Text(
                                if (m > 0) "${m}m ${sec}s" else "${sec}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = Subtle
                            )
                        }
                    }
                }

                // Details strip: repo, branch, run #
                val hasStrip = build.repo.isNotEmpty() || build.runNumber != null || build.commitSha != null
                if (hasStrip) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = SurfaceBright, thickness = 0.5.dp)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (build.repo.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Icon(Icons.Outlined.Code, null, tint = Subtle, modifier = Modifier.size(10.dp))
                                Text(
                                    build.repo,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Subtle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 10.sp,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                        }
                        if (build.branch.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.Outlined.AccountTree, null, tint = Violet300.copy(alpha = 0.7f), modifier = Modifier.size(10.dp))
                                Text(
                                    build.branch,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Violet300.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        if (build.runNumber != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.Outlined.Tag, null, tint = Blue400.copy(alpha = 0.7f), modifier = Modifier.size(10.dp))
                                Text(
                                    "#${build.runNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Blue400.copy(alpha = 0.85f),
                                    fontSize = 10.sp
                                )
                            }
                        }
                        if (build.commitSha != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.Outlined.Commit, null, tint = Subtle, modifier = Modifier.size(10.dp))
                                Text(
                                    build.commitSha!!.take(7),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Subtle,
                                    fontSize = 10.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                                )
                            }
                        }
                    }
                }

                // Release tag / APK available pill
                if (build.releaseTag != null || build.apkUrl != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (build.releaseTag != null) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = Green400.copy(alpha = 0.12f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Outlined.LocalOffer, null, tint = Green400, modifier = Modifier.size(10.dp))
                                    Text(
                                        build.releaseTag!!,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Green400,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                        if (build.apkUrl != null) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = Violet600.copy(alpha = 0.12f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Filled.Download, null, tint = Violet300, modifier = Modifier.size(10.dp))
                                    Text(
                                        "APK ready",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Violet300,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

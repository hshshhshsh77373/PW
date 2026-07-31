package com.appforge.builder.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appforge.builder.github.WorkflowJob
import com.appforge.builder.github.WorkflowStep
import com.appforge.builder.ui.components.*
import com.appforge.builder.ui.theme.*
import com.appforge.builder.viewmodel.BuildPhase
import com.appforge.builder.viewmodel.BuildViewModel
import kotlinx.coroutines.delay

// ─── Screen ───────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen(
    buildVm: BuildViewModel,
    buildId: Long,
    onBack: () -> Unit,
    onNewBuild: () -> Unit
) {
    val uiState by buildVm.uiState.collectAsStateWithLifecycle()
    val phase = uiState.phase
    val monitorState = uiState.monitorState
    val isCancelling = uiState.isCancelling
    val pollCountdown = uiState.pollCountdownSecs
    val context = LocalContext.current

    var showCancelDialog by remember { mutableStateOf(false) }

    // Attach to this build on first composition
    LaunchedEffect(buildId) { buildVm.attachBuild(buildId) }

    // One-shot: open the resolved CDN URL in the browser, then clear it so it
    // doesn't re-fire on recomposition.
    val resolvedDownloadUrl = uiState.resolvedDownloadUrl
    LaunchedEffect(resolvedDownloadUrl) {
        resolvedDownloadUrl?.let { url ->
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            buildVm.clearResolvedDownloadUrl()
        }
    }

    // Live total elapsed counter (updates every second while building)
    var displayedElapsed by remember { mutableLongStateOf(monitorState?.elapsedMs ?: 0L) }
    LaunchedEffect(phase, monitorState?.startedAt) {
        if (phase is BuildPhase.Building) {
            val started = monitorState?.startedAt ?: System.currentTimeMillis()
            while (true) {
                displayedElapsed = System.currentTimeMillis() - started
                delay(1000)
            }
        } else {
            displayedElapsed = monitorState?.elapsedMs ?: 0L
        }
    }

    // Live wall-clock tick used by job cards for per-step timers
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(phase) {
        while (phase is BuildPhase.Building) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    val runUrl    = monitorState?.runUrl    ?: ""
    val runNumber = monitorState?.runNumber ?: 0

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (runNumber > 0) "Build #$runNumber" else "Building…",
                            fontWeight = FontWeight.SemiBold,
                            color = OnBackground
                        )
                        when {
                            isCancelling -> Text(
                                "Cancelling…",
                                style = MaterialTheme.typography.labelSmall,
                                color = Red400.copy(alpha = 0.8f)
                            )
                            phase is BuildPhase.Building && pollCountdown > 0 -> Text(
                                "Refreshing in ${pollCountdown}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = OnSurfaceVariant.copy(alpha = 0.6f)
                            )
                            displayedElapsed > 0 -> ElapsedTimeText(displayedElapsed, color = OnSurfaceVariant)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "Back", tint = OnSurfaceVariant)
                    }
                },
                actions = {
                    if (phase !is BuildPhase.Building && !isCancelling) {
                        IconButton(onClick = { buildVm.refreshBuild(buildId) }) {
                            Icon(Icons.Filled.Refresh, "Refresh", tint = OnSurfaceVariant)
                        }
                    }
                    when {
                        isCancelling -> {
                            Box(
                                modifier = androidx.compose.ui.Modifier.size(48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = androidx.compose.ui.Modifier.size(20.dp),
                                    color = Red400,
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                        phase is BuildPhase.Building -> {
                            IconButton(onClick = { showCancelDialog = true }) {
                                Icon(Icons.Filled.Stop, "Cancel Build", tint = Red400)
                            }
                        }
                    }
                    if (runUrl.isNotEmpty()) {
                        IconButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(runUrl)))
                        }) {
                            Icon(Icons.Outlined.OpenInBrowser, "Open in GitHub", tint = OnSurfaceVariant)
                        }
                    }
                    when {
                        isCancelling -> BuildStatusChip("Cancelling", Red400, spinning = true)
                        phase is BuildPhase.Building -> BuildStatusChip("Building", Blue400, spinning = true)
                        phase is BuildPhase.Complete -> BuildStatusChip("Success", Green400)
                        phase is BuildPhase.Failed && phase.message.contains("Cancelled", ignoreCase = true) ->
                            BuildStatusChip("Cancelled", Amber400)
                        phase is BuildPhase.Failed -> BuildStatusChip("Failed", Red400)
                        else -> {}
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
            )
        },
        containerColor = Background
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (phase is BuildPhase.Complete) {
                item {
                    CompleteCard(
                        monitorState = monitorState,
                        context = context,
                        isResolvingDownload = uiState.isResolvingApkDownload,
                        onDownloadClick = { buildVm.requestApkDownload() }
                    )
                }
            }
            if (phase is BuildPhase.Failed) {
                item { FailedCard(message = phase.message, runUrl = runUrl, context = context, onNewBuild = onNewBuild) }
            }

            // Jobs section
            val jobs = monitorState?.jobs ?: emptyList()
            if (jobs.isNotEmpty()) {
                item { SectionHeader(title = "Build Jobs") }
                items(jobs, key = { it.id }) { job ->
                    JobCard(job = job, nowMs = nowMs)
                }
            } else if (phase is BuildPhase.Building) {
                item {
                    Surface(shape = RoundedCornerShape(12.dp), color = SurfaceVariant) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Violet600)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "Waiting for GitHub Actions to start…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = OnSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Build details card
            val hasBuildDetails = monitorState != null &&
                (monitorState.appId.isNotEmpty() || monitorState.commitSha.isNotEmpty())
            if (hasBuildDetails) {
                item { BuildInfoCard(monitorState = monitorState!!) }
            }

            // Changes applied card
            val patches = monitorState?.patches ?: emptyList()
            if (patches.isNotEmpty()) {
                item { ChangesCard(patches = patches) }
            }

            // Log viewer
            val logs = monitorState?.logs ?: emptyList()
            if (logs.isNotEmpty()) {
                item { LogViewer(logs = logs) }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    // ─── Cancel confirmation dialog ───────────────────────────────────────────
    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            icon = {
                Icon(Icons.Filled.Stop, null, tint = Red400, modifier = Modifier.size(28.dp))
            },
            title = { Text("Cancel Build?", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "This will send a cancellation request to GitHub Actions and stop the workflow immediately. Any progress so far will be lost.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCancelDialog = false
                        buildVm.cancelBuild()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Red500.copy(alpha = 0.85f),
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Filled.Stop, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop Build", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) {
                    Text("Keep Running", color = OnSurfaceVariant)
                }
            },
            containerColor = SurfaceVariant,
            titleContentColor = OnBackground,
            textContentColor = OnSurfaceVariant
        )
    }
}

// ─── Elapsed time text ────────────────────────────────────────────────────────

/**
 * Formats a millisecond duration as "Xm Ys" or "Xs" and renders it as a
 * small caption.  Used in the top bar (total build time) and inside job cards
 * (per-step duration).
 */
@Composable
fun ElapsedTimeText(elapsedMs: Long, color: Color = OnSurfaceVariant, small: Boolean = false) {
    val text = formatElapsed(elapsedMs)
    Text(
        text = text,
        style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
        color = color
    )
}

private fun formatElapsed(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
}

// ─── Status chip ──────────────────────────────────────────────────────────────

@Composable
private fun BuildStatusChip(label: String, color: Color, spinning: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = color.copy(alpha = 0.15f),
        modifier = Modifier.padding(end = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (spinning) {
                CircularProgressIndicator(Modifier.size(10.dp), color = color, strokeWidth = 1.5.dp)
            } else {
                Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

// ─── Complete / Failed cards ──────────────────────────────────────────────────

@Composable
private fun CompleteCard(
    monitorState: com.appforge.builder.viewmodel.MonitorState?,
    context: android.content.Context,
    isResolvingDownload: Boolean = false,
    onDownloadClick: () -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Green400.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, Green400.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = Green400, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Build Successful!",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Green400
                )
                Spacer(Modifier.weight(1f))
                if ((monitorState?.elapsedMs ?: 0) > 0) {
                    ElapsedTimeText(monitorState!!.elapsedMs, color = Subtle)
                }
            }

            val apkUrl = monitorState?.apkUrl
            val releaseUrl = monitorState?.releaseUrl

            if (apkUrl != null) {
                // onDownloadClick calls BuildViewModel.requestApkDownload(), which:
                //   1. Walks the GitHub redirect chain with the stored PAT
                //   2. Emits the final CDN URL (no auth needed) via resolvedDownloadUrl
                //   3. MonitorScreen's LaunchedEffect opens it in the browser
                // This resolves fresh every tap — CDN URLs expire in ~5 min so we never cache them.
                Button(
                    onClick = onDownloadClick,
                    enabled = !isResolvingDownload,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Green400.copy(alpha = 0.2f),
                        contentColor = Green400
                    )
                ) {
                    if (isResolvingDownload) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Green400,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Preparing download…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download APK", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (releaseUrl != null) {
                OutlinedButton(
                    onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl))) },
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SurfaceBright),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurfaceVariant)
                ) {
                    Icon(Icons.Outlined.OpenInNew, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("View Release", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (apkUrl == null) {
                Text(
                    "APK is available in the GitHub release.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FailedCard(
    message: String,
    runUrl: String,
    context: android.content.Context,
    onNewBuild: () -> Unit
) {
    val isCancelled = message.contains("Cancelled", ignoreCase = true)
    val accentColor = if (isCancelled) Amber400 else Red400
    val bgColor     = if (isCancelled) Amber400.copy(alpha = 0.08f) else Red500.copy(alpha = 0.08f)
    val borderColor = if (isCancelled) Amber400.copy(alpha = 0.3f)  else Red500.copy(alpha = 0.3f)
    val titleText   = if (isCancelled) "Build Cancelled" else "Build Failed"
    val titleIcon   = if (isCancelled) Icons.Filled.Block else Icons.Filled.Cancel

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(titleIcon, null, tint = accentColor, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    titleText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
            Text(message, style = MaterialTheme.typography.bodySmall, color = accentColor.copy(alpha = 0.8f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (runUrl.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(runUrl))) },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor)
                    ) {
                        Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isCancelled) "View Run" else "View Logs", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Button(
                    onClick = onNewBuild,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SurfaceVariant,
                        contentColor = OnSurfaceVariant
                    )
                ) {
                    Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New Build", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

// ─── Job card with per-step timing ───────────────────────────────────────────

@Composable
private fun JobCard(job: WorkflowJob, nowMs: Long) {
    var expanded by remember { mutableStateOf(true) }

    // Total job elapsed
    val jobElapsed: Long? = remember(job.startedAt, job.completedAt, nowMs) {
        val start = job.startedAt?.parseIsoMsUI() ?: return@remember null
        val end   = job.completedAt?.parseIsoMsUI() ?: nowMs
        (end - start).coerceAtLeast(0L)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SurfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            // Job header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                JobStatusIcon(job.status, job.conclusion)
                Spacer(Modifier.width(10.dp))
                Text(
                    job.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = OnSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // Total job duration
                if (jobElapsed != null && jobElapsed > 0L) {
                    Text(
                        formatElapsed(jobElapsed),
                        style = MaterialTheme.typography.labelSmall,
                        color = Subtle,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    null, tint = Subtle, modifier = Modifier.size(18.dp)
                )
            }

            // Steps list
            AnimatedVisibility(expanded && job.steps.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(start = 40.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    job.steps.forEach { step ->
                        StepRow(step = step, nowMs = nowMs)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepRow(step: WorkflowStep, nowMs: Long) {
    val stepElapsed: Long? = remember(step.startedAt, step.completedAt, nowMs) {
        val start = step.startedAt?.parseIsoMsUI() ?: return@remember null
        val end   = step.completedAt?.parseIsoMsUI()
            ?: if (step.status == "in_progress") nowMs else return@remember null
        (end - start).coerceAtLeast(0L)
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        JobStatusIcon(step.status, step.conclusion, size = 14)
        Spacer(Modifier.width(8.dp))
        Text(
            step.name,
            style = MaterialTheme.typography.bodySmall,
            color = if (step.status == "in_progress") OnSurface else OnSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        // Per-step duration
        if (stepElapsed != null && stepElapsed > 0L) {
            Spacer(Modifier.width(4.dp))
            Text(
                formatElapsed(stepElapsed),
                style = MaterialTheme.typography.labelSmall,
                color = when (step.conclusion) {
                    "success"  -> Green400.copy(alpha = 0.7f)
                    "failure"  -> Red400.copy(alpha = 0.7f)
                    else       -> Subtle
                }
            )
        } else if (step.status == "in_progress") {
            Spacer(Modifier.width(4.dp))
            Text("…", style = MaterialTheme.typography.labelSmall, color = Blue400)
        }
    }
}

@Composable
private fun JobStatusIcon(status: String, conclusion: String?, size: Int = 16) {
    val (icon, color) = when {
        conclusion == "success"                               -> Icons.Filled.CheckCircle to Green400
        conclusion == "failure" || conclusion == "cancelled" -> Icons.Filled.Cancel to Red400
        status == "in_progress"                              -> null to Blue400
        else                                                 -> Icons.Outlined.RadioButtonUnchecked to Subtle
    }
    if (icon != null) {
        Icon(icon, null, tint = color, modifier = Modifier.size(size.dp))
    } else {
        CircularProgressIndicator(Modifier.size(size.dp), color = color, strokeWidth = 1.5.dp)
    }
}

// ─── Build Info Card ──────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BuildInfoCard(monitorState: com.appforge.builder.viewmodel.MonitorState) {
    val context = LocalContext.current
    val rows = buildList<Triple<String, String, Color>> {
        if (monitorState.repo.isNotEmpty())
            add(Triple("Repository", monitorState.repo, OnSurface))
        if (monitorState.branch.isNotEmpty())
            add(Triple("Branch", monitorState.branch, Violet300))
        if (monitorState.appId.isNotEmpty())
            add(Triple("Application ID", monitorState.appId, OnSurface))
        if (monitorState.homeUrl.isNotEmpty())
            add(Triple("Home URL", monitorState.homeUrl, Blue400))
        if (monitorState.runNumber > 0)
            add(Triple("Run", "#${monitorState.runNumber}", OnSurface))
        if (monitorState.commitSha.isNotEmpty())
            add(Triple("Commit SHA", monitorState.commitSha.take(12), Emerald400))
        if (monitorState.elapsedMs > 0) {
            val s = (monitorState.elapsedMs / 1000).toInt()
            val m = s / 60; val sec = s % 60
            add(Triple("Duration", if (m > 0) "${m}m ${sec}s" else "${sec}s", Amber400))
        }
    }
    if (rows.isEmpty()) return

    // Clipboard copy helper
    fun copyToClipboard(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
    }

    var copiedLabel by remember { mutableStateOf<String?>(null) }

    Column {
        SectionHeader(title = "Build Details", action = {
            Text(
                "Long-press to copy",
                style = MaterialTheme.typography.labelSmall,
                color = Subtle
            )
        })
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = SurfaceVariant,
            border = BorderStroke(1.dp, SurfaceBright),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(4.dp)) {
                rows.forEachIndexed { idx, (label, value, valueColor) ->
                    val isCopied = copiedLabel == label
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (idx % 2 == 0) Modifier.background(Color(0x08FFFFFF))
                                else Modifier
                            )
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    copyToClipboard(label, value)
                                    copiedLabel = label
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = OnSurfaceVariant,
                            modifier = Modifier.width(108.dp)
                        )
                        if (isCopied) {
                            LaunchedEffect(label) {
                                delay(1500)
                                copiedLabel = null
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Filled.Check,
                                    null,
                                    tint = Green400,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    "Copied!",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Green400
                                )
                            }
                        } else {
                            Text(
                                value,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = valueColor,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            Icons.Outlined.ContentCopy,
                            null,
                            tint = if (isCopied) Green400 else Subtle.copy(alpha = 0.4f),
                            modifier = Modifier.size(12.dp).padding(start = 0.dp)
                        )
                    }
                    if (idx < rows.lastIndex) {
                        HorizontalDivider(
                            color = SurfaceBright,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                }
            }
        }
    }
}

// ─── Changes Applied Card ─────────────────────────────────────────────────────

@Composable
private fun ChangesCard(patches: List<com.appforge.builder.viewmodel.FilePatch>) {
    Column {
        SectionHeader(
            title = "Changes Applied",
            action = {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Green400.copy(alpha = 0.12f)
                ) {
                    Text(
                        "${patches.size} files",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Green400
                    )
                }
            }
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF060D1A),
            border = BorderStroke(1.dp, SurfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                patches.forEach { patch ->
                    PatchFileSection(patch = patch)
                }
            }
        }
    }
}

@Composable
private fun PatchFileSection(patch: com.appforge.builder.viewmodel.FilePatch) {
    val categoryColor = when (patch.category) {
        "kotlin" -> Color(0xFF7F52FF)
        "xml"    -> Color(0xFF4CAF50)
        "gradle" -> Color(0xFF03A9F4)
        "yaml"   -> Color(0xFFFFC107)
        "icon"   -> Color(0xFFFF7043)
        else     -> Subtle
    }
    val categoryLabel = when (patch.category) {
        "kotlin" -> "KT"
        "xml"    -> "XML"
        "gradle" -> "GR"
        "yaml"   -> "YML"
        "icon"   -> "IMG"
        else     -> "?"
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // File header
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = categoryColor.copy(alpha = 0.18f)
            ) {
                Text(
                    categoryLabel,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = categoryColor,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
            }
            Text(
                patch.displayName,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                color = OnSurface,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
            )
            Text(
                "(${patch.changes.size} change${if (patch.changes.size > 1) "s" else ""})",
                style = MaterialTheme.typography.labelSmall,
                color = Subtle
            )
        }

        // Changes
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0A1525))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            patch.changes.forEach { change ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "  ${change.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Subtle
                    )
                    if (change.from != "—" && change.from != change.to) {
                        Text(
                            "- ${change.from}",
                            style = androidx.compose.ui.text.TextStyle(
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = Color(0xFFFF6B6B)
                            ),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        "+ ${change.to}",
                        style = androidx.compose.ui.text.TextStyle(
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = Color(0xFF69DB7C)
                        ),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ─── Log viewer ───────────────────────────────────────────────────────────────

@Composable
private fun LogViewer(logs: List<com.appforge.builder.viewmodel.LogLine>) {
    val listState = rememberLazyListState()

    // Auto-scroll to bottom on new lines
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.scrollToItem(logs.size - 1)
    }

    Column {
        SectionHeader(
            title = "Build Logs",
            action = {
                Text(
                    "${logs.size} lines",
                    style = MaterialTheme.typography.labelSmall,
                    color = Subtle
                )
            }
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF050A14),
            border = BorderStroke(1.dp, SurfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 400.dp)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                itemsIndexed(logs, key = { index, _ -> index }) { _, line ->
                    Text(
                        text = line.text,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = logLineColor(line.type)
                        )
                    )
                }
            }
        }
    }
}

// ─── ISO-8601 parser for UI use (API 26+) ─────────────────────────────────────

/**
 * Parses GitHub API ISO timestamps (e.g. "2020-01-20T09:46:47.000Z") to
 * epoch-milliseconds for computing per-step durations in the UI.
 */
private fun String.parseIsoMsUI(): Long {
    return try {
        val normalised = trim().replace(Regex("""\.\d+Z$""")) { m ->
            "." + m.value.drop(1).dropLast(1).take(3).padEnd(3, '0') + "Z"
        }
        java.time.Instant.parse(normalised).toEpochMilli()
    } catch (e: Exception) { 0L }
}

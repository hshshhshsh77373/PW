package com.appforge.builder.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appforge.builder.ui.components.*
import com.appforge.builder.ui.theme.*
import com.appforge.builder.viewmodel.BuildPhase
import com.appforge.builder.viewmodel.BuildViewModel
import com.appforge.builder.viewmodel.DiffLine
import com.appforge.builder.viewmodel.DiffLineType
import com.appforge.builder.viewmodel.IconSource
import com.appforge.builder.viewmodel.PreviewFileDiff

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewBuildScreen(
    buildVm: BuildViewModel,
    onBack: () -> Unit,
    onNavigateToMonitor: (Long) -> Unit
) {
    val uiState by buildVm.uiState.collectAsStateWithLifecycle()
    val phase = uiState.phase
    val form = uiState.form

    // Navigate to monitor when build starts
    LaunchedEffect(phase) {
        if (phase is BuildPhase.Building) {
            onNavigateToMonitor(phase.buildId)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New Build", fontWeight = FontWeight.SemiBold, color = OnBackground) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "Back", tint = OnSurfaceVariant)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
            )
        },
        containerColor = Background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (phase) {
                is BuildPhase.Idle, is BuildPhase.LoadingFavicon, is BuildPhase.Preview -> {
                    FormSection(
                        buildVm = buildVm,
                        uiState = uiState,
                        loading = phase is BuildPhase.LoadingFavicon
                    )
                }
                is BuildPhase.Applying -> {
                    ApplyingSection(phase = phase)
                }
                is BuildPhase.Failed -> {
                    ErrorSection(message = phase.message, onRetry = {
                        buildVm.backToPreview()
                    })
                }
                else -> {}
            }
        }
    }

    uiState.branchOverwritePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = buildVm::cancelBranchOverwrite,
            title = { Text("This GitHub branch already exists") },
            text = {
                Text(
                    "AppForge will force-update ${prompt.repository}/${prompt.branch} with the new build commit. " +
                        "Commits that exist only on that branch may become unreachable. No changes have been pushed yet."
                )
            },
            confirmButton = {
                TextButton(onClick = buildVm::confirmBranchOverwrite) {
                    Text("Update branch and build", color = Red400)
                }
            },
            dismissButton = {
                TextButton(onClick = buildVm::cancelBranchOverwrite) {
                    Text("Cancel")
                }
            },
            containerColor = SurfaceVariant
        )
    }
}

@Composable
private fun FormSection(
    buildVm: BuildViewModel,
    uiState: com.appforge.builder.viewmodel.BuildUiState,
    loading: Boolean
) {
    val form = uiState.form
    val phase = uiState.phase
    val isPreview = phase is BuildPhase.Preview
    val error = uiState.error
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var branchMenuExpanded by remember(form.repo) { mutableStateOf(false) }
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                buildVm.selectUploadedIcon(input.readBytes())
            } ?: buildVm.selectUploadedIcon(ByteArray(0))
        } catch (_: Exception) {
            buildVm.selectUploadedIcon(ByteArray(0))
        }
    }

    // Target URL field
    SectionHeader(title = "Target Website")
    OutlinedTextField(
        value = form.homeUrl,
        onValueChange = buildVm::updateUrl,
        label = { Text("Website URL") },
        placeholder = { Text("m.youtube.com or https://example.com/", color = Subtle) },
        supportingText = {
            Text(
                if (loading) {
                    "Checking the website before contacting GitHub…"
                } else {
                    "A domain without https:// is accepted. AppForge checks reachability before GitHub or build work."
                }
            )
        },
        leadingIcon = { Icon(Icons.Outlined.Language, null, tint = OnSurfaceVariant) },
        trailingIcon = {
            TextButton(
                onClick = {
                    clipboardManager.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let(buildVm::updateUrl)
                },
                enabled = !isPreview && !loading
            ) {
                Text("Paste")
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
        enabled = !isPreview && !loading,
        colors = fieldColors()
    )

    // App Name field
    OutlinedTextField(
        value = form.appName,
        onValueChange = buildVm::updateAppName,
        label = { Text("App Name") },
        placeholder = { Text("My App", color = Subtle) },
        leadingIcon = { Icon(Icons.Outlined.Android, null, tint = OnSurfaceVariant) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
        enabled = !isPreview && !loading,
        colors = fieldColors()
    )

    // GitHub Repo field
    SectionHeader(title = "GitHub Repository")
    OutlinedTextField(
        value = form.repo,
        onValueChange = buildVm::updateRepo,
        label = { Text("Repository") },
        placeholder = { Text("owner/repo", color = Subtle) },
        leadingIcon = { Icon(Icons.Outlined.Code, null, tint = OnSurfaceVariant) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
        enabled = !isPreview && !loading,
        colors = fieldColors()
    )

    // Branch and App ID (auto-generated)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) {
            OutlinedTextField(
                value = form.branch,
                onValueChange = buildVm::updateBranch,
                label = { Text("Output branch") },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            branchMenuExpanded = true
                            buildVm.loadRepositoryBranches()
                        },
                        enabled = !isPreview && !loading && !uiState.isLoadingBranches
                    ) {
                        if (uiState.isLoadingBranches) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = "Load GitHub branches")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                enabled = !isPreview && !loading,
                colors = fieldColors()
            )
            DropdownMenu(
                expanded = branchMenuExpanded,
                onDismissRequest = { branchMenuExpanded = false },
                modifier = Modifier.heightIn(max = 360.dp)
            ) {
                when {
                    uiState.isLoadingBranches -> {
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Loading GitHub branches…")
                                }
                            },
                            onClick = {},
                            enabled = false
                        )
                    }
                    uiState.branchLoadError != null -> {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    uiState.branchLoadError.orEmpty(),
                                    color = Red400,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {},
                            enabled = false
                        )
                    }
                    uiState.availableBranches.isEmpty() -> {
                        DropdownMenuItem(
                            text = { Text("No branches found") },
                            onClick = {},
                            enabled = false
                        )
                    }
                    else -> uiState.availableBranches.forEach { branch ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    branch.name +
                                        if (branch.name == uiState.defaultRepositoryBranch) " · default" else ""
                                )
                            },
                            onClick = {
                                buildVm.updateBranch(branch.name)
                                branchMenuExpanded = false
                            }
                        )
                    }
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Refresh branches", color = Blue400) },
                    onClick = { buildVm.loadRepositoryBranches() },
                    enabled = !uiState.isLoadingBranches
                )
            }
        }
        OutlinedTextField(
            value = form.appId,
            onValueChange = buildVm::updateAppId,
            label = { Text("App ID") },
            singleLine = true,
            modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            enabled = !isPreview && !loading,
            colors = fieldColors()
        )
    }
    Text(
        "Choose a GitHub branch or type a new one. AppForge asks before updating an existing branch.",
        style = MaterialTheme.typography.labelSmall,
        color = Subtle
    )

    // Error
    error?.let { msg ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Error, null, tint = Red400, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(msg, color = Red400, style = MaterialTheme.typography.bodySmall)
        }
    }

    // Preview card
    AnimatedVisibility(isPreview && uiState.previewBitmap != null) {
        PreviewCard(
            buildVm = buildVm,
            uiState = uiState,
            onPickUploadedIcon = {
                imagePicker.launch(arrayOf("image/png", "image/webp"))
            }
        )
    }

    // Buttons
    if (!isPreview) {
        Button(
            onClick = buildVm::loadFavicon,
            enabled = !loading && form.homeUrl.isNotBlank() && form.appName.isNotBlank() && form.repo.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Violet600)
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Loading preview…")
            } else {
                Icon(Icons.Filled.Preview, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Load Preview", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    Spacer(Modifier.height(8.dp))
}

@Composable
private fun PreviewCard(
    buildVm: BuildViewModel,
    uiState: com.appforge.builder.viewmodel.BuildUiState,
    onPickUploadedIcon: () -> Unit
) {
    val form   = uiState.form
    val bitmap = uiState.previewBitmap
    val diffs  = uiState.previewDiffs
    val hasWebsiteIcon = uiState.faviconBitmap != null
    val iconChoiceBitmap = uiState.faviconBitmap ?: uiState.generatedFallbackBitmap

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            // App icon + name
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bitmap != null && !bitmap.isRecycled) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "App Icon",
                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp))
                    )
                } else {
                    Box(
                        Modifier.size(64.dp).clip(RoundedCornerShape(16.dp))
                            .background(Brush.linearGradient(listOf(Violet600, Blue600))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            form.appName.firstOrNull()?.uppercase() ?: "?",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(form.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = OnBackground)
                    Text(form.domain, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
                    Text(form.appId, style = MaterialTheme.typography.labelSmall, color = Subtle)
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Choose app icon",
                style = MaterialTheme.typography.labelLarge,
                color = OnSurfaceVariant,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconSourceChoice(
                    title = if (hasWebsiteIcon) "Website icon" else "Generated fallback",
                    subtitle = if (hasWebsiteIcon) {
                        uiState.faviconStatus ?: "Use the icon found for this website"
                    } else {
                        "No usable website icon was found"
                    },
                    bitmap = iconChoiceBitmap,
                    selected = uiState.iconSource == IconSource.FAVICON ||
                        uiState.iconSource == IconSource.GENERATED,
                    enabled = iconChoiceBitmap != null,
                    onClick = {
                        if (hasWebsiteIcon) buildVm.selectFaviconIcon()
                        else buildVm.selectGeneratedIcon()
                    },
                    modifier = Modifier.weight(1f)
                )
                IconSourceChoice(
                    title = "Transparent upload",
                    subtitle = if (uiState.uploadedBitmap != null) {
                        "Use uploaded artwork"
                    } else {
                        "No background or border"
                    },
                    bitmap = uiState.uploadedBitmap,
                    selected = uiState.iconSource == IconSource.UPLOADED,
                    enabled = true,
                    onClick = {
                        if (uiState.uploadedBitmap != null) {
                            buildVm.selectUploadedIcon()
                        } else {
                            onPickUploadedIcon()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    onAction = onPickUploadedIcon
                )
            }
            uiState.faviconStatus?.let { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasWebsiteIcon) Color(0xFF65D6A3) else Color(0xFFFFC66D),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            uiState.websiteStatus?.let { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = OnSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Text(
                "Uploaded PNG/WebP artwork is kept transparent without adding a white background, rounded corners, or a boundary.",
                style = MaterialTheme.typography.labelSmall,
                color = Subtle,
                modifier = Modifier.padding(top = 8.dp)
            )

            Divider(modifier = Modifier.padding(vertical = 12.dp), color = SurfaceBright)
            ConfigRow("Branch", form.branch)
            ConfigRow("Repo", form.repo)
            ConfigRow("URL", form.homeUrl, maxLines = 1)

            Spacer(Modifier.height(14.dp))

            // ── Real file diffs ──────────────────────────────────────────
            if (diffs.isNotEmpty()) {
                FileDiffSection(diffs = diffs)
            } else {
                // Still loading diffs
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Background)
                        .padding(10.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(12.dp), color = Violet600, strokeWidth = 1.5.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Fetching real file diffs from GitHub…",
                        style = MaterialTheme.typography.labelSmall, color = Subtle)
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = buildVm::editForm,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Edit") }
                Button(
                    onClick = buildVm::startBuild,
                    modifier = Modifier.weight(2f).height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    enabled = uiState.canBuild,
                    colors = ButtonDefaults.buttonColors(containerColor = Violet600)
                ) {
                    Icon(Icons.Filled.RocketLaunch, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Apply & Build", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun IconSourceChoice(
    title: String,
    subtitle: String,
    bitmap: android.graphics.Bitmap?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAction: (() -> Unit)? = null
) {
    val borderColor = if (selected) Violet300 else SurfaceBright
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Violet600.copy(alpha = 0.14f) else Background,
        border = BorderStroke(1.dp, borderColor.copy(alpha = if (enabled) 1f else 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (bitmap != null && !bitmap.isRecycled) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = title,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(9.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(SurfaceBright),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.FileUpload, null, tint = Subtle)
                    }
                }
                Icon(
                    if (selected) Icons.Filled.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (selected) "Selected" else "Not selected",
                    tint = if (selected) Violet300 else Subtle,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) OnBackground else Subtle,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) OnSurfaceVariant else Subtle,
                maxLines = 2
            )
            if (onAction != null) {
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth().height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    enabled = enabled,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Outlined.FileUpload, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (bitmap == null) "Upload" else "Replace",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigRow(label: String, value: String, maxLines: Int = 2) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Subtle, modifier = Modifier.width(56.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = OnSurfaceVariant,
            maxLines = maxLines,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ApplyingSection(phase: BuildPhase.Applying) {
    val steps = listOf(
        1 to "Fetching source files",
        2 to "Generating icons",
        3 to "Committing changes",
        4 to "Waiting for build to start"
    )

    Surface(shape = RoundedCornerShape(16.dp), color = SurfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("Applying Changes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = OnBackground)

            LinearProgressIndicator(
                progress = { phase.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = Violet600,
                trackColor = SurfaceBright
            )

            Text(
                phase.stepName,
                style = MaterialTheme.typography.bodyMedium,
                color = OnSurfaceVariant
            )

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                steps.forEach { (num, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            phase.step > num -> Icon(Icons.Filled.CheckCircle, null, tint = Green400, modifier = Modifier.size(18.dp))
                            phase.step == num -> CircularProgressIndicator(Modifier.size(18.dp), color = Violet600, strokeWidth = 2.dp)
                            else -> Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = Subtle, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (phase.step >= num) OnSurface else Subtle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorSection(message: String, onRetry: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Red500.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, Red500.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Error, null, tint = Red400, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Build Failed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Red400)
            }
            Text(message, style = MaterialTheme.typography.bodySmall, color = Red400.copy(alpha = 0.8f))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = Red400.copy(alpha = 0.2f), contentColor = Red400)
            ) {
                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("Back to Preview")
            }
        }
    }
}

// ── Real File Diff Composables ────────────────────────────────────────────────

@Composable
private fun FileDiffSection(diffs: List<PreviewFileDiff>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "📄 File Changes",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = OnSurfaceVariant
        )
        diffs.forEach { diff -> FileDiffCard(diff) }
        // Icon files note
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Background,
            border = BorderStroke(1.dp, SurfaceBright),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🟡", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("App Icons — 10 PNG files",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold, color = Blue400)
                    Text("mipmap-mdpi/hdpi/xhdpi/xxhdpi/xxxhdpi · generated at apply time",
                        style = MaterialTheme.typography.labelSmall, color = Subtle)
                }
            }
        }
    }
}

@Composable
private fun FileDiffCard(diff: PreviewFileDiff) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Background,
        border = BorderStroke(1.dp, SurfaceBright),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            // File header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(diff.severity, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        diff.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Blue400,
                        maxLines = 1
                    )
                    Text(
                        diff.desc,
                        style = MaterialTheme.typography.labelSmall,
                        color = Subtle,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (diff.addCount > 0) Text(
                        "+${diff.addCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Green400,
                        fontFamily = FontFamily.Monospace
                    )
                    if (diff.delCount > 0) Text(
                        "−${diff.delCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Red400,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Diff lines
            if (diff.lines.isNotEmpty()) {
                Divider(color = SurfaceBright)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .background(Color(0xFF030814))
                        .verticalScroll(rememberScrollState())
                ) {
                    Column { diff.lines.forEach { line -> DiffLineRow(line) } }
                }
            }
        }
    }
}

@Composable
private fun DiffLineRow(line: DiffLine) {
    when (line.type) {
        DiffLineType.HUNK_HEADER -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A1929))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    line.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = Blue400.copy(alpha = 0.6f),
                    fontFamily = FontFamily.Monospace,
                    fontStyle = FontStyle.Italic
                )
            }
        }
        else -> {
            val bg = when (line.type) {
                DiffLineType.ADD -> Color(0xFF0B2211)
                DiffLineType.DEL -> Color(0xFF220B0B)
                else -> Color.Transparent
            }
            val textColor = when (line.type) {
                DiffLineType.ADD -> Color(0xFFBBF7D0)
                DiffLineType.DEL -> Color(0xFFFECACA)
                else -> Muted
            }
            val sign = when (line.type) {
                DiffLineType.ADD -> "+"; DiffLineType.DEL -> "−"; else -> " "
            }
            val signColor = when (line.type) {
                DiffLineType.ADD -> Green400; DiffLineType.DEL -> Red400; else -> Color.Transparent
            }
            Row(
                modifier = Modifier.fillMaxWidth().background(bg),
                verticalAlignment = Alignment.Top
            ) {
                // Old line number
                Text(
                    text = line.oldNo?.toString() ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = Subtle.copy(alpha = 0.5f),
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(28.dp).padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                )
                // New line number
                Text(
                    text = line.newNo?.toString() ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = Subtle.copy(alpha = 0.5f),
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(28.dp).padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                )
                // +/- sign
                Text(
                    text = sign,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = signColor,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(12.dp).padding(top = 2.dp, bottom = 2.dp)
                )
                // Code content
                Text(
                    text = " " + line.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor,
                    fontFamily = FontFamily.Monospace,
                    softWrap = false,
                    modifier = Modifier.weight(1f).padding(top = 2.dp, bottom = 2.dp, end = 4.dp)
                )
            }
        }
    }
}


@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Violet600,
    focusedLabelColor = Violet600,
    unfocusedBorderColor = SurfaceBright,
    unfocusedLabelColor = OnSurfaceVariant,
    disabledBorderColor = SurfaceBright,
    disabledLabelColor = Subtle,
    disabledTextColor = OnSurfaceVariant
)

private val com.appforge.builder.viewmodel.FormState.domain: String get() = try {
    java.net.URL(homeUrl).host.removePrefix("www.")
} catch (e: Exception) { homeUrl }

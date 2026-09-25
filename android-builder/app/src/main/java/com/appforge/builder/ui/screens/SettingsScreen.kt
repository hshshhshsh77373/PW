package com.appforge.builder.ui.screens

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appforge.builder.BuildConfig
import com.appforge.builder.data.db.AppDatabase
import com.appforge.builder.data.prefs.PrefsStore
import com.appforge.builder.github.GitHubClient
import com.appforge.builder.github.RepositoryBranch
import com.appforge.builder.ui.components.GradientCard
import com.appforge.builder.ui.components.SectionHeader
import com.appforge.builder.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onSignOut: () -> Unit) {
    val context = LocalContext.current
    val prefsStore = remember { PrefsStore(context) }
    val scope = rememberCoroutineScope()

    val userLogin by prefsStore.userLogin.collectAsStateWithLifecycle(null)
    val defaultRepo by prefsStore.defaultRepo.collectAsStateWithLifecycle("shakti-shakti/PW")
    val notifyEnabled by prefsStore.notifyOnComplete.collectAsStateWithLifecycle(true)

    // PAT change dialog state
    var showPatDialog by remember { mutableStateOf(false) }
    var showRepoDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showSignOutDialog by remember { mutableStateOf(false) }

    // Repository branch management state
    val pat by prefsStore.pat.collectAsStateWithLifecycle(null)
    var branches by remember(defaultRepo) { mutableStateOf<List<RepositoryBranch>>(emptyList()) }
    var repositoryDefaultBranch by remember(defaultRepo) { mutableStateOf<String?>(null) }
    var branchesLoading by remember(defaultRepo) { mutableStateOf(false) }
    var branchesError by remember(defaultRepo) { mutableStateOf<String?>(null) }
    var deletingBranch by remember { mutableStateOf<String?>(null) }
    var branchToDelete by remember { mutableStateOf<RepositoryBranch?>(null) }

    fun repositoryParts(value: String): Pair<String, String>? {
        val parts = value.trim().split("/", limit = 2)
        return parts.takeIf { it.size == 2 && it[0].isNotBlank() && it[1].isNotBlank() }
            ?.let { it[0].trim() to it[1].trim() }
    }

    fun refreshBranches() {
        val token = pat?.trim().orEmpty()
        val parts = repositoryParts(defaultRepo)
        if (token.isBlank()) {
            branchesError = "Connect a GitHub token to manage repository branches."
            return
        }
        if (parts == null) {
            branchesError = "Set the default repository in owner/repo format first."
            return
        }

        branchesLoading = true
        branchesError = null
        scope.launch {
            try {
                val client = GitHubClient(token)
                val defaultBranch = client.getDefaultBranch(parts.first, parts.second)
                val loadedBranches = client.listBranches(parts.first, parts.second)
                repositoryDefaultBranch = defaultBranch
                branches = loadedBranches.sortedWith(
                    compareBy<RepositoryBranch>(
                        { if (it.name == "main" || it.name == defaultBranch) 0 else 1 },
                        { it.name.lowercase() }
                    )
                )
            } catch (e: Exception) {
                branchesError = e.message ?: "Could not load branches."
            } finally {
                branchesLoading = false
            }
        }
    }

    LaunchedEffect(defaultRepo, pat) {
        refreshBranches()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.SemiBold, color = OnBackground) },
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
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // GitHub Account
            SettingsSection(title = "GitHub Account") {
                SettingsTile(
                    icon = Icons.Outlined.AccountCircle,
                    title = if (userLogin != null) "@$userLogin" else "Connected",
                    subtitle = "GitHub account",
                    tint = Violet300
                )
                SettingsTile(
                    icon = Icons.Outlined.Key,
                    title = "Change Token",
                    subtitle = "Update your Personal Access Token",
                    tint = OnSurfaceVariant,
                    onClick = { showPatDialog = true }
                )
            }

            // Repository
            SettingsSection(title = "Build Defaults") {
                SettingsTile(
                    icon = Icons.Outlined.Code,
                    title = "Default Repository",
                    subtitle = defaultRepo,
                    tint = Blue400,
                    onClick = { showRepoDialog = true }
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Notifications, null, tint = OnSurfaceVariant, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Build Notifications", style = MaterialTheme.typography.bodyMedium, color = OnSurface, fontWeight = FontWeight.Medium)
                        Text("Notify when build completes", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
                    }
                    Switch(
                        checked = notifyEnabled,
                        onCheckedChange = { scope.launch { prefsStore.setNotifyOnComplete(it) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Violet600)
                    )
                }
            }

            // Danger Zone
            SettingsSection(title = "Danger Zone") {
                SettingsTile(
                    icon = Icons.Outlined.DeleteSweep,
                    title = "Clear Build History",
                    subtitle = "Delete all saved build records",
                    tint = Red400,
                    onClick = { showClearHistoryDialog = true }
                )
                SettingsTile(
                    icon = Icons.Outlined.Logout,
                    title = "Disconnect GitHub",
                    subtitle = "Remove your PAT and sign out",
                    tint = Red400,
                    onClick = { showSignOutDialog = true }
                )
            }

            // About
            SettingsSection(title = "About") {
                SettingsTile(
                    icon = Icons.Outlined.Info,
                    title = "🌐➡️📱",
                    subtitle = "Version ${com.appforge.builder.BuildConfig.VERSION_NAME} — Build Android APKs from any website",
                    tint = Subtle
                )
            }

            RepositoryBranchesCard(
                defaultRepo = defaultRepo,
                defaultBranch = repositoryDefaultBranch,
                branches = branches,
                loading = branchesLoading,
                error = branchesError,
                deletingBranch = deletingBranch,
                onRefresh = { refreshBranches() },
                onDelete = { branch ->
                    if (branch.name != "main" && branch.name != repositoryDefaultBranch) {
                        branchToDelete = branch
                    }
                }
            )

            Spacer(Modifier.height(32.dp))
        }
    }

    // Change PAT dialog
    if (showPatDialog) {
        ChangePatDialog(
            prefsStore = prefsStore,
            onDismiss = { showPatDialog = false }
        )
    }

    // Change default repo dialog
    if (showRepoDialog) {
        SimpleInputDialog(
            title = "Default Repository",
            label = "Repository (owner/repo)",
            currentValue = defaultRepo,
            onConfirm = { value ->
                scope.launch { prefsStore.setDefaultRepo(value) }
                showRepoDialog = false
            },
            onDismiss = { showRepoDialog = false }
        )
    }

    // Clear history confirmation
    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            icon = { Icon(Icons.Filled.DeleteForever, null, tint = Red400) },
            title = { Text("Clear Build History") },
            text = { Text("Delete all build records? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        AppDatabase.getInstance(context).buildDao().deleteAll()
                        showClearHistoryDialog = false
                    }
                }) { Text("Delete All", color = Red400) }
            },
            dismissButton = { TextButton(onClick = { showClearHistoryDialog = false }) { Text("Cancel") } },
            containerColor = SurfaceVariant
        )
    }

    // Sign out confirmation
    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            icon = { Icon(Icons.Outlined.Logout, null, tint = Red400) },
            title = { Text("Disconnect GitHub") },
            text = { Text("Remove your GitHub token and sign out?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        prefsStore.clearPat()
                        showSignOutDialog = false
                        onSignOut()
                    }
                }) { Text("Disconnect", color = Red400) }
            },
            dismissButton = { TextButton(onClick = { showSignOutDialog = false }) { Text("Cancel") } },
            containerColor = SurfaceVariant
        )
    }

    branchToDelete?.let { branch ->
        AlertDialog(
            onDismissRequest = { if (deletingBranch == null) branchToDelete = null },
            icon = { Icon(Icons.Outlined.DeleteOutline, null, tint = Red400) },
            title = { Text("Delete branch?") },
            text = {
                Text(
                    "Delete “${branch.name}” from $defaultRepo? This removes the remote branch and cannot be undone.",
                    color = OnSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    enabled = deletingBranch == null,
                    onClick = {
                        val token = pat?.trim().orEmpty()
                        val parts = repositoryParts(defaultRepo)
                        val isProtected = branch.name == "main" || branch.name == repositoryDefaultBranch
                        if (token.isBlank() || parts == null || isProtected) {
                            branchToDelete = null
                            return@TextButton
                        }

                        deletingBranch = branch.name
                        scope.launch {
                            try {
                                GitHubClient(token).deleteBranch(parts.first, parts.second, branch.name)
                                branches = branches.filterNot { it.name == branch.name }
                                branchToDelete = null
                                branchesError = null
                            } catch (e: Exception) {
                                branchesError = e.message ?: "Could not delete branch."
                                branchToDelete = null
                            } finally {
                                deletingBranch = null
                            }
                        }
                    }
                ) {
                    if (deletingBranch != null) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Red400, strokeWidth = 2.dp)
                    } else {
                        Text("Delete", color = Red400)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = deletingBranch == null,
                    onClick = { branchToDelete = null }
                ) { Text("Cancel") }
            },
            containerColor = SurfaceVariant
        )
    }
}

@Composable
private fun RepositoryBranchesCard(
    defaultRepo: String,
    defaultBranch: String?,
    branches: List<RepositoryBranch>,
    loading: Boolean,
    error: String?,
    deletingBranch: String?,
    onRefresh: () -> Unit,
    onDelete: (RepositoryBranch) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            title = "Repository Management",
            modifier = Modifier.padding(bottom = 0.dp)
        )
        GradientCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Violet600.copy(alpha = 0.2f)
                    ) {
                        Icon(
                            Icons.Outlined.AccountTree,
                            contentDescription = null,
                            tint = Violet300,
                            modifier = Modifier.padding(10.dp).size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Default repository branches",
                            color = OnSurface,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Refresh, inspect, and safely clean up build branches",
                            color = OnSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50.dp),
                        color = Emerald500.copy(alpha = 0.15f)
                    ) {
                        Text(
                            "PAT ACCESS",
                            color = Emerald400,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Background.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, Violet500.copy(alpha = 0.18f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Code, null, tint = Blue400, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("DEFAULT REPO", color = Subtle, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(
                                defaultRepo,
                                color = OnSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = onRefresh, enabled = !loading) {
                            if (loading) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = Violet300, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Refresh, "Refresh branches", tint = Violet300)
                            }
                        }
                    }
                }

                if (defaultBranch != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Lock, null, tint = Amber400, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "Protected: main and $defaultBranch",
                            color = OnSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                error?.let {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Red500.copy(alpha = 0.12f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.ErrorOutline, null, tint = Red400, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(it, color = Red400, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                when {
                    loading && branches.isEmpty() -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), color = Violet300, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Loading branches…", color = OnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    !loading && branches.isEmpty() && error == null -> {
                        Text(
                            "No branches found. Tap refresh to try again.",
                            color = OnSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                    branches.isNotEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "${branches.size} branch${if (branches.size == 1) "" else "es"}",
                                color = Subtle,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            branches.forEach { branch ->
                                val isDefault = branch.name == defaultBranch
                                val isMain = branch.name == "main"
                                val isProtected = isDefault || isMain
                                val protectionLabel = when {
                                    isDefault && isMain -> "DEFAULT"
                                    isDefault -> "DEFAULT"
                                    isMain -> "MAIN"
                                    else -> null
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Surface.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isProtected) Amber400.copy(alpha = 0.25f)
                                        else Color.White.copy(alpha = 0.06f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            if (isProtected) Icons.Outlined.Lock else Icons.Outlined.AccountTree,
                                            null,
                                            tint = if (isProtected) Amber400 else Violet300,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.width(9.dp))
                                        Text(
                                            branch.name,
                                            color = OnSurface,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        protectionLabel?.let {
                                            Surface(
                                                shape = RoundedCornerShape(50.dp),
                                                color = Amber400.copy(alpha = 0.14f)
                                            ) {
                                                Text(
                                                    it,
                                                    color = Amber400,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                                )
                                            }
                                        } ?: run {
                                            IconButton(
                                                onClick = { onDelete(branch) },
                                                enabled = deletingBranch == null,
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                if (deletingBranch == branch.name) {
                                                    CircularProgressIndicator(
                                                        Modifier.size(17.dp),
                                                        color = Red400,
                                                        strokeWidth = 2.dp
                                                    )
                                                } else {
                                                    Icon(Icons.Outlined.DeleteOutline, "Delete ${branch.name}", tint = Red400)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        SectionHeader(title = title, modifier = Modifier.padding(bottom = 8.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = SurfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: androidx.compose.ui.graphics.Color = OnSurfaceVariant,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = OnSurface, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        }
        if (onClick != null) {
            Icon(Icons.Filled.ChevronRight, null, tint = Subtle, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ChangePatDialog(prefsStore: PrefsStore, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pat by remember { mutableStateOf("") }
    var showPat by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Key, null, tint = Violet300) },
        title = { Text("Update GitHub Token") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter a new Personal Access Token with repo and workflow scopes.", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
                OutlinedTextField(
                    value = pat,
                    onValueChange = { pat = it; error = null },
                    label = { Text("New PAT") },
                    singleLine = true,
                    visualTransformation = if (showPat) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    trailingIcon = {
                        IconButton(onClick = { showPat = !showPat }) {
                            Icon(if (showPat) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null, tint = OnSurfaceVariant)
                        }
                    },
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = Red400, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (pat.isBlank()) return@Button
                    loading = true; error = null
                    scope.launch {
                        try {
                            val login = GitHubClient(pat.trim()).validatePat()
                            prefsStore.setPat(pat.trim())
                            prefsStore.setUserLogin(login)
                            onDismiss()
                        } catch (e: Exception) {
                            error = e.message ?: "Invalid token"
                        } finally { loading = false }
                    }
                },
                enabled = pat.isNotBlank() && !loading,
                colors = ButtonDefaults.buttonColors(containerColor = Violet600)
            ) {
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                else Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = SurfaceVariant
    )
}

@Composable
private fun SimpleInputDialog(title: String, label: String, currentValue: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(currentValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(value) }, enabled = value.isNotBlank(), colors = ButtonDefaults.buttonColors(containerColor = Violet600)) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = SurfaceVariant
    )
}

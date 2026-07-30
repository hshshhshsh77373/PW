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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appforge.builder.BuildConfig
import com.appforge.builder.data.db.AppDatabase
import com.appforge.builder.data.prefs.PrefsStore
import com.appforge.builder.github.GitHubClient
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
    val defaultRepo by prefsStore.defaultRepo.collectAsStateWithLifecycle("neet-ctrl/PW")
    val notifyEnabled by prefsStore.notifyOnComplete.collectAsStateWithLifecycle(true)

    // PAT change dialog state
    var showPatDialog by remember { mutableStateOf(false) }
    var showRepoDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showSignOutDialog by remember { mutableStateOf(false) }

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
                    title = "AppForge",
                    subtitle = "Version ${com.appforge.builder.BuildConfig.VERSION_NAME} — Build Android APKs from any website",
                    tint = Subtle
                )
            }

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
            text = { Text("Remove your GitHub token and sign out of AppForge?") },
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

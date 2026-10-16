package com.appforge.builder.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.builder.data.db.AppDatabase
import com.appforge.builder.data.db.BuildRecord
import com.appforge.builder.data.db.BuildStatus
import com.appforge.builder.data.prefs.PrefsStore
import com.appforge.builder.github.GitHubClient
import com.appforge.builder.github.RepositoryBranch
import com.appforge.builder.github.TreeEntry
import com.appforge.builder.github.WorkflowJob
import com.appforge.builder.util.IconUtils
import com.appforge.builder.util.PatchUtils
import com.appforge.builder.util.TargetWebsiteInspector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ─── State ───────────────────────────────────────────────────────────────────

data class FormState(
    val homeUrl: String = "",
    val appName: String = "PW",
    val repo: String = "shakti-shakti/PW",
    val branch: String = "build/sciencelesson",
    val appId: String = "com.sciencelesson.app",
    val urlEdited: Boolean = false,
    val branchEdited: Boolean = false,
    val appIdEdited: Boolean = false
)

enum class IconSource {
    FAVICON,
    GENERATED,
    UPLOADED
}

sealed class BuildPhase {
    object Idle : BuildPhase()
    object LoadingFavicon : BuildPhase()
    object Preview : BuildPhase()
    data class Applying(val step: Int, val stepName: String, val progress: Float) : BuildPhase()
    data class Building(val buildId: Long) : BuildPhase()
    data class Complete(val buildId: Long) : BuildPhase()
    data class Failed(val message: String) : BuildPhase()
}

data class LogLine(val text: String, val type: LogLineType)
enum class LogLineType { NORMAL, ERROR, WARNING, SUCCESS, COMMAND }

data class PatchChange(val label: String, val from: String, val to: String)
data class FilePatch(val displayName: String, val category: String, val changes: List<PatchChange>)

// ─── Diff types (for preview) ─────────────────────────────────────────────────

enum class DiffLineType { ADD, DEL, CTX, HUNK_HEADER }

data class DiffLine(
    val type: DiffLineType,
    val oldNo: Int?,
    val newNo: Int?,
    val text: String
)

data class PreviewFileDiff(
    val displayName: String,
    val path: String,
    val severity: String,
    val desc: String,
    val lines: List<DiffLine>,
    val addCount: Int,
    val delCount: Int
)

data class MonitorState(
    val buildId: Long,
    val runId: Long,
    val runUrl: String,
    val runNumber: Int,
    val jobs: List<WorkflowJob>,
    val logs: List<LogLine>,
    val startedAt: Long,
    val elapsedMs: Long,
    val apkUrl: String? = null,
    val releaseUrl: String? = null,
    val appId: String = "",
    val homeUrl: String = "",
    val commitSha: String = "",
    val branch: String = "",
    val repo: String = "",
    val patches: List<FilePatch> = emptyList()
)

data class BuildUiState(
    val phase: BuildPhase = BuildPhase.Idle,
    val form: FormState = FormState(),
    val availableBranches: List<RepositoryBranch> = emptyList(),
    val defaultRepositoryBranch: String? = null,
    val isLoadingBranches: Boolean = false,
    val branchLoadError: String? = null,
    val branchOverwritePrompt: BranchOverwritePrompt? = null,
    val previewBitmap: Bitmap? = null,
    val faviconBitmap: Bitmap? = null,
    val generatedFallbackBitmap: Bitmap? = null,
    val uploadedBitmap: Bitmap? = null,
    val iconSource: IconSource = IconSource.FAVICON,
    val faviconStatus: String? = null,
    val websiteStatus: String? = null,
    val canBuild: Boolean = false,
    val previewDiffs: List<PreviewFileDiff> = emptyList(),
    val monitorState: MonitorState? = null,
    val error: String? = null,
    val isCancelling: Boolean = false,
    val pollCountdownSecs: Int = 0,
    // Download resolution state — resolved CDN URL is emitted here, consumed once, then cleared
    val isResolvingApkDownload: Boolean = false,
    val resolvedDownloadUrl: String? = null
)

data class BranchOverwritePrompt(
    val repository: String,
    val branch: String
)

// ─── ViewModel ───────────────────────────────────────────────────────────────

class BuildViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val buildDao = db.buildDao()
    private val prefsStore = PrefsStore(application)

    private val _uiState = MutableStateFlow(BuildUiState())
    val uiState: StateFlow<BuildUiState> = _uiState.asStateFlow()

    private var buildJob: Job? = null
    private var monitorJob: Job? = null
    private var branchLoadJob: Job? = null
    private var confirmedBranchOverwriteFor: BranchOverwritePrompt? = null

    init {
        viewModelScope.launch {
            val defaultRepo = prefsStore.defaultRepo.first()
            _uiState.update { it.copy(form = it.form.copy(repo = defaultRepo)) }
        }
    }

    // ─── Form Updates ─────────────────────────────────────────────────────────

    fun updateUrl(url: String) {
        branchLoadJob?.cancel()
        val form = _uiState.value.form.copy(homeUrl = url, urlEdited = true)
        val updated = autoFill(form)
        _uiState.update {
            it.copy(
                form = updated,
                isLoadingBranches = false,
                branchLoadError = null,
                previewBitmap = null,
                faviconBitmap = null,
                generatedFallbackBitmap = null,
                faviconStatus = null,
                websiteStatus = null,
                canBuild = false,
                previewDiffs = emptyList(),
                error = null
            )
        }
    }

    fun updateAppName(name: String) {
        _uiState.update {
            it.copy(form = it.form.copy(appName = name), canBuild = false, error = null)
        }
    }

    fun updateRepo(repo: String) {
        branchLoadJob?.cancel()
        confirmedBranchOverwriteFor = null
        _uiState.update {
            it.copy(
                form = it.form.copy(repo = repo),
                availableBranches = emptyList(),
                defaultRepositoryBranch = null,
                isLoadingBranches = false,
                branchLoadError = null,
                branchOverwritePrompt = null,
                canBuild = false,
                error = null
            )
        }
    }

    fun loadRepositoryBranches() {
        branchLoadJob?.cancel()
        val repository = _uiState.value.form.repo.trim()
        val parts = repository.split("/", limit = 2).map { it.trim() }
        if (
            parts.size != 2 ||
            parts.any { !it.matches(Regex("^[A-Za-z0-9_.-]+$")) } ||
            repository != parts.joinToString("/")
        ) {
            _uiState.update {
                it.copy(
                    availableBranches = emptyList(),
                    defaultRepositoryBranch = null,
                    isLoadingBranches = false,
                    branchLoadError = "Repository must use owner/repo format, for example owner/repo."
                )
            }
            return
        }
        val targetUrl = try {
            TargetWebsiteInspector.normalizeUrl(_uiState.value.form.homeUrl)
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    availableBranches = emptyList(),
                    defaultRepositoryBranch = null,
                    isLoadingBranches = false,
                    branchLoadError = e.message ?: "Enter a valid website address before loading GitHub branches."
                )
            }
            return
        }

        branchLoadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingBranches = true, branchLoadError = null) }
            try {
                TargetWebsiteInspector.inspect(targetUrl)
                val token = prefsStore.pat.first()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw Exception("Connect a GitHub token before loading branches.")
                val client = GitHubClient(token)
                val defaultBranch = client.getDefaultBranch(parts[0], parts[1])
                val branches = client.listBranches(parts[0], parts[1]).sortedWith(
                    compareBy<RepositoryBranch>(
                        { if (it.name == defaultBranch) 0 else 1 },
                        { it.name.lowercase(Locale.ROOT) }
                    )
                )
                _uiState.update { current ->
                    if (current.form.repo.trim() != repository) current
                    else current.copy(
                        availableBranches = branches,
                        defaultRepositoryBranch = defaultBranch,
                        branchLoadError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { current ->
                    if (current.form.repo.trim() != repository) current
                    else current.copy(branchLoadError = e.message ?: "Could not load repository branches.")
                }
            } finally {
                _uiState.update { current ->
                    if (current.form.repo.trim() != repository) current
                    else current.copy(isLoadingBranches = false)
                }
            }
        }
    }

    fun updateBranch(branch: String) {
        confirmedBranchOverwriteFor = null
        _uiState.update {
            it.copy(
                form = it.form.copy(branch = branch, branchEdited = true),
                branchOverwritePrompt = null,
                canBuild = false,
                error = null
            )
        }
    }

    fun cancelBranchOverwrite() {
        _uiState.update { it.copy(branchOverwritePrompt = null) }
    }

    fun confirmBranchOverwrite() {
        val prompt = _uiState.value.branchOverwritePrompt ?: return
        confirmedBranchOverwriteFor = prompt
        _uiState.update { it.copy(branchOverwritePrompt = null) }
        startBuild()
    }

    fun updateAppId(id: String) {
        _uiState.update {
            it.copy(form = it.form.copy(appId = id, appIdEdited = true), canBuild = false, error = null)
        }
    }

    fun resetToIdle() {
        buildJob?.cancel()
        monitorJob?.cancel()
        branchLoadJob?.cancel()
        confirmedBranchOverwriteFor = null
        _uiState.update { BuildUiState(form = FormState()) }
        viewModelScope.launch {
            val defaultRepo = prefsStore.defaultRepo.first()
            _uiState.update { it.copy(form = it.form.copy(repo = defaultRepo)) }
        }
    }

    fun editForm() {
        confirmedBranchOverwriteFor = null
        _uiState.update {
            it.copy(
                phase = BuildPhase.Idle,
                previewBitmap = null,
                faviconBitmap = null,
                generatedFallbackBitmap = null,
                uploadedBitmap = null,
                iconSource = IconSource.FAVICON,
                faviconStatus = null,
                websiteStatus = null,
                canBuild = false,
                previewDiffs = emptyList(),
                error = null
            )
        }
    }

    fun selectFaviconIcon() {
        val favicon = _uiState.value.faviconBitmap ?: return
        _uiState.update {
            it.copy(previewBitmap = favicon, iconSource = IconSource.FAVICON, error = null)
        }
    }

    fun selectGeneratedIcon() {
        val generated = _uiState.value.generatedFallbackBitmap ?: return
        _uiState.update {
            it.copy(previewBitmap = generated, iconSource = IconSource.GENERATED, error = null)
        }
    }

    fun selectUploadedIcon() {
        val uploaded = _uiState.value.uploadedBitmap ?: return
        _uiState.update { it.copy(previewBitmap = uploaded, iconSource = IconSource.UPLOADED, error = null) }
    }

    fun selectUploadedIcon(bytes: ByteArray) {
        viewModelScope.launch(Dispatchers.Default) {
            val bitmap = IconUtils.decodeBytes(bytes)
            withContext(Dispatchers.Main) {
                if (bitmap == null) {
                    _uiState.update { it.copy(error = "That file could not be decoded as an image.") }
                } else {
                    _uiState.update {
                        it.copy(
                            previewBitmap = bitmap,
                            uploadedBitmap = bitmap,
                            iconSource = IconSource.UPLOADED,
                            error = null
                        )
                    }
                }
            }
        }
    }

    fun backToPreview() {
        _uiState.update { it.copy(phase = BuildPhase.Preview, error = null) }
    }

    private fun autoFill(form: FormState): FormState {
        return try {
            val normalizedUrl = TargetWebsiteInspector.normalizeUrl(form.homeUrl)
            val host = URL(normalizedUrl).host ?: return form
            val domain = host.removePrefix("www.")
            val parts = domain.split(".")
            val newBranch = if (!form.branchEdited) {
                "build/${parts.firstOrNull()?.lowercase()?.replace(Regex("[^a-z0-9]"), "") ?: "app"}"
            } else form.branch
            val newAppId = if (!form.appIdEdited && parts.size >= 2) {
                val second = parts.getOrElse(parts.size - 2) { "app" }.lowercase()
                    .replace(Regex("[^a-z0-9]"), "")
                "com.${second}.app"
            } else form.appId
            form.copy(branch = newBranch, appId = newAppId)
        } catch (e: Exception) { form }
    }

    // ─── Diff Engine (for real file-change preview) ───────────────────────────

    private companion object {
        private val INVALID_GIT_REF_CHARS = setOf('~', '^', ':', '?', '*', '[', '\\')
        // A full LCS matrix is quadratic in the number of lines. The target
        // project's MainActivity.kt is large enough that the matrix alone can
        // exceed a phone's entire app heap.
        private const val MAX_EXACT_DIFF_CELLS = 1_000_000L
        private const val LARGE_DIFF_LOOKAHEAD = 96
        private const val MAX_LARGE_DIFF_CHANGES = 600

        private fun isValidOutputBranch(name: String): Boolean {
            if (
                name.isBlank() ||
                name != name.trim() ||
                name == "@" ||
                name.startsWith("/") ||
                name.endsWith("/") ||
                name.endsWith(".") ||
                name.contains("..") ||
                name.contains("@{") ||
                name.any { it.isWhitespace() || it.code < 32 || it.code == 127 || it in INVALID_GIT_REF_CHARS }
            ) return false

            return name.split('/').all { part ->
                part.isNotEmpty() &&
                    !part.startsWith(".") &&
                    !part.endsWith(".") &&
                    !part.endsWith(".lock", ignoreCase = true)
            }
        }
    }

    /**
     * Computes a line diff without allowing a large source file to allocate a
     * quadratic LCS matrix. Small files retain the exact diff; large files use
     * a bounded, resynchronising diff that is enough for the preview while
     * keeping memory proportional to the file size.
     */
    private fun computeLineDiff(oldText: String, newText: String): List<DiffLine> {
        val a = oldText.split('\n')
        val b = newText.split('\n')
        val m = a.size; val n = b.size

        if (m.toLong() * n.toLong() > MAX_EXACT_DIFF_CELLS) {
            return computeBoundedLineDiff(a, b)
        }

        // Suffix LCS: dp[i][j] = LCS of a[i..m-1] and b[j..n-1]
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1
                           else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val ops = mutableListOf<DiffLine>()
        var i = 0; var j = 0; var oi = 1; var ni = 1
        while (i < m || j < n) {
            when {
                i < m && j < n && a[i] == b[j] -> {
                    ops.add(DiffLine(DiffLineType.CTX, oi++, ni++, a[i])); i++; j++
                }
                i < m && (j >= n || dp[i + 1][j] >= dp[i][j + 1]) -> {
                    ops.add(DiffLine(DiffLineType.DEL, oi++, null, a[i])); i++
                }
                else -> {
                    ops.add(DiffLine(DiffLineType.ADD, null, ni++, b[j])); j++
                }
            }
        }
        return ops
    }

    /**
     * Produces a useful preview for large files without building an
     * old-lines × new-lines matrix. At each mismatch it looks for a nearby
     * unchanged anchor, emits the changed window, and then resumes from that
     * anchor. If a generated file has an unusually large changed region, the
     * preview is truncated rather than consuming the app heap.
     */
    private fun computeBoundedLineDiff(a: List<String>, b: List<String>): List<DiffLine> {
        val result = ArrayList<DiffLine>()
        var i = 0
        var j = 0
        var oldNo = 1
        var newNo = 1
        var changedLines = 0

        while (i < a.size || j < b.size) {
            if (i < a.size && j < b.size && a[i] == b[j]) {
                result += DiffLine(DiffLineType.CTX, oldNo++, newNo++, a[i])
                i++
                j++
                continue
            }

            if (changedLines >= MAX_LARGE_DIFF_CHANGES) {
                result += DiffLine(
                    DiffLineType.HUNK_HEADER,
                    null,
                    null,
                    "··· large-file diff truncated to keep preview safe ···"
                )
                break
            }

            val anchor = findNearbyAnchor(a, b, i, j)
            if (anchor != null) {
                while (i < anchor.first) {
                    result += DiffLine(DiffLineType.DEL, oldNo++, null, a[i++])
                    changedLines++
                }
                while (j < anchor.second) {
                    result += DiffLine(DiffLineType.ADD, null, newNo++, b[j++])
                    changedLines++
                }
            } else {
                // No nearby stable line means the remaining region is too
                // different to render safely as individual rows.
                if (i < a.size) {
                    result += DiffLine(DiffLineType.DEL, oldNo++, null, a[i++])
                    changedLines++
                }
                if (j < b.size && changedLines < MAX_LARGE_DIFF_CHANGES) {
                    result += DiffLine(DiffLineType.ADD, null, newNo++, b[j++])
                    changedLines++
                }
            }
        }
        return result
    }

    /**
     * Finds the closest matching line in a small window around the mismatch.
     * Ignoring blank/punctuation-only lines avoids synchronising on common
     * braces when a patch inserted a block.
     */
    private fun findNearbyAnchor(
        a: List<String>,
        b: List<String>,
        oldStart: Int,
        newStart: Int
    ): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestDistance = Int.MAX_VALUE
        val oldEnd = minOf(a.size, oldStart + LARGE_DIFF_LOOKAHEAD)
        val newEnd = minOf(b.size, newStart + LARGE_DIFF_LOOKAHEAD)

        for (oldIndex in oldStart until oldEnd) {
            if (!isStableAnchor(a[oldIndex])) continue
            for (newIndex in newStart until newEnd) {
                if (a[oldIndex] != b[newIndex] || !isStableAnchor(b[newIndex])) continue
                val distance = (oldIndex - oldStart) + (newIndex - newStart)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = oldIndex to newIndex
                }
            }
        }
        return best
    }

    private fun isStableAnchor(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.length >= 8 &&
            trimmed.any { it.isLetterOrDigit() } &&
            trimmed !in setOf("else -> {", "else ->", "return false")
    }

    /** Collapse unchanged runs into HUNK_HEADER entries (±3 context lines). */
    private fun buildDiffHunks(ops: List<DiffLine>): List<DiffLine> {
        val ctx = 3
        val changed = ops.indices.filter { ops[it].type != DiffLineType.CTX }.toSet()
        val visible = mutableSetOf<Int>()
        changed.forEach { idx ->
            (maxOf(0, idx - ctx)..minOf(ops.size - 1, idx + ctx)).forEach { visible.add(it) }
        }
        val result = mutableListOf<DiffLine>()
        var k = 0
        while (k < ops.size) {
            if (visible.contains(k)) {
                result.add(ops[k]); k++
            } else {
                var count = 0
                while (k < ops.size && !visible.contains(k)) { count++; k++ }
                result.add(DiffLine(DiffLineType.HUNK_HEADER, null, null,
                    "··· $count unchanged line${if (count == 1) "" else "s"} ···"))
            }
        }
        return result
    }

    private fun buildFileDiff(
        displayName: String, path: String, severity: String, desc: String,
        old: String, new: String
    ): PreviewFileDiff {
        val raw    = computeLineDiff(old, new)
        val hunked = buildDiffHunks(raw)
        return PreviewFileDiff(
            displayName = displayName, path = path, severity = severity, desc = desc,
            lines    = hunked,
            addCount = raw.count { it.type == DiffLineType.ADD },
            delCount = raw.count { it.type == DiffLineType.DEL }
        )
    }

    // ─── Favicon Load ─────────────────────────────────────────────────────────

    fun loadFavicon() {
        val enteredForm = _uiState.value.form
        if (enteredForm.homeUrl.isBlank() || enteredForm.appName.isBlank() || enteredForm.repo.isBlank()) {
            _uiState.update { it.copy(error = "Please fill in the website URL, app name, and repository.") }
            return
        }

        val normalizedUrl = try {
            TargetWebsiteInspector.normalizeUrl(enteredForm.homeUrl)
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    error = "${e.message ?: "Enter a valid website address."} No GitHub requests or build were started.",
                    canBuild = false
                )
            }
            return
        }

        val repoParts = enteredForm.repo.trim().split("/")
        if (repoParts.size != 2 || repoParts.any { it.isBlank() }) {
            _uiState.update {
                it.copy(error = "Repository must use owner/repo format, for example shakti-shakti/PW.", canBuild = false)
            }
            return
        }
        if (repoParts.any { !it.matches(Regex("^[A-Za-z0-9_.-]+$")) }) {
            _uiState.update {
                it.copy(error = "Repository owner and name may contain only letters, numbers, dots, hyphens, and underscores.", canBuild = false)
            }
            return
        }
        if (!isValidOutputBranch(enteredForm.branch)) {
            _uiState.update {
                it.copy(
                    error = "Enter a valid output branch name, such as build/my-app.",
                    canBuild = false
                )
            }
            return
        }

        val form = enteredForm.copy(homeUrl = normalizedUrl)
        _uiState.update {
            it.copy(
                form = form,
                phase = BuildPhase.LoadingFavicon,
                previewBitmap = null,
                faviconBitmap = null,
                generatedFallbackBitmap = null,
                uploadedBitmap = null,
                iconSource = IconSource.FAVICON,
                faviconStatus = "Checking the website and looking for its declared icon…",
                websiteStatus = null,
                canBuild = false,
                previewDiffs = emptyList(),
                error = null
            )
        }

        viewModelScope.launch {
            try {
                // This must finish before reading the PAT or making any GitHub
                // requests. Invalid, missing, or unreachable targets stop here.
                val website = TargetWebsiteInspector.inspect(normalizedUrl)
                val domain = URL(normalizedUrl).host.removePrefix("www.")
                val pat = prefsStore.pat.first() ?: throw Exception("No PAT configured")
                val (owner, repo) = repoParts[0].trim() to repoParts[1].trim()
                val client = GitHubClient(pat)

                // Only after the target responds do we start independent icon
                // discovery and GitHub source inspection.
                val (favicon, files) = coroutineScope {
                    val faviconJob = async { TargetWebsiteInspector.findFavicon(website) }
                    val filesJob = async {
                        listOf(
                            client.getFile(owner, repo, PatchUtils.PATH_MAIN_ACTIVITY),
                            client.getFile(owner, repo, PatchUtils.PATH_DOWNLOAD_SERVICE),
                            client.getFile(owner, repo, PatchUtils.PATH_ANNOTATION),
                            client.getFile(owner, repo, PatchUtils.PATH_ADBLOCK),
                            client.getFile(owner, repo, PatchUtils.PATH_STRINGS),
                            client.getFile(owner, repo, PatchUtils.PATH_WORKFLOW),
                            client.getFile(owner, repo, PatchUtils.PATH_BUILD_GRADLE)
                        )
                    }
                    Pair(faviconJob.await(), filesJob.await())
                }

                val faviconBitmap = favicon?.let { IconUtils.decodeBytes(it.bytes) }
                val fallbackBitmap = IconUtils.generateLetterIcon(form.appName.firstOrNull() ?: 'A')
                val previewBitmap = faviconBitmap ?: fallbackBitmap

                // Diffing the large Kotlin source must not run on the main
                // thread. The large-file path is bounded, but it still does
                // enough string work that Compose should remain responsive.
                val diffs = withContext(Dispatchers.Default) {
                    val maFile = files[0]
                    val dsFile = files[1]
                    val aoFile = files[2]
                    val abFile = files[3]
                    val sxFile = files[4]
                    val wfFile = files[5]
                    val bgFile = files[6]
                    listOf(
                        buildFileDiff("MainActivity.kt",    PatchUtils.PATH_MAIN_ACTIVITY,    "🔴",
                            "Startup URL, whitelist & toast",
                            maFile.content, PatchUtils.patchMainActivity(maFile.content, domain, form.appName)),
                        buildFileDiff("DownloadService.kt", PatchUtils.PATH_DOWNLOAD_SERVICE,  "🔴",
                            "HTTP Referer header",
                            dsFile.content, PatchUtils.patchDownloadService(dsFile.content, domain)),
                        buildFileDiff("AnnotationOverlayController.kt", PatchUtils.PATH_ANNOTATION, "🟡",
                            "Screenshot storage branding",
                            aoFile.content, PatchUtils.patchAnnotationOverlayController(aoFile.content, form.appName)),
                        buildFileDiff("AdBlockEngine.kt", PatchUtils.PATH_ADBLOCK, "🟡",
                            "Filter-list updater user agent",
                            abFile.content, PatchUtils.patchAdBlockEngine(abFile.content, form.appName)),
                        buildFileDiff("strings.xml",        PatchUtils.PATH_STRINGS,           "🟡",
                            "App name",
                            sxFile.content, PatchUtils.patchStrings(sxFile.content, form.appName)),
                        buildFileDiff("build.yml",          PatchUtils.PATH_WORKFLOW,          "🟡",
                            "CI icon URLs, APK name, release title",
                            wfFile.content, PatchUtils.patchWorkflow(wfFile.content, form.branch, form.appName, domain)),
                        buildFileDiff("build.gradle",       PatchUtils.PATH_BUILD_GRADLE,      "🔴",
                            "Application ID (package name)",
                            bgFile.content, PatchUtils.patchBuildGradle(bgFile.content, form.appId))
                    )
                }

                _uiState.update {
                    it.copy(
                        phase = BuildPhase.Preview,
                        previewBitmap = previewBitmap,
                        faviconBitmap = faviconBitmap,
                        generatedFallbackBitmap = fallbackBitmap,
                        uploadedBitmap = null,
                        iconSource = if (faviconBitmap != null) IconSource.FAVICON else IconSource.GENERATED,
                        faviconStatus = if (faviconBitmap != null) {
                            "Loaded a usable icon from ${favicon?.source ?: "a verified icon source"}."
                        } else {
                            "No usable icon was found in the page or fallback sources. The generated app-name icon is selected."
                        },
                        websiteStatus = "Target website responded successfully (HTTP ${website.statusCode}).",
                        canBuild = diffs.isNotEmpty(),
                        previewDiffs = diffs
                    )
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.e("BuildViewModel", "loadFavicon failed", e)
                _uiState.update {
                    it.copy(
                        phase = BuildPhase.Idle,
                        previewBitmap = null,
                        faviconBitmap = null,
                        generatedFallbackBitmap = null,
                        faviconStatus = null,
                        websiteStatus = null,
                        canBuild = false,
                        previewDiffs = emptyList(),
                        error = e.message ?: "Could not verify the website or load the GitHub preview."
                    )
                }
            }
        }
    }

    // ─── Main Build Flow ──────────────────────────────────────────────────────

    fun startBuild() {
        if (!_uiState.value.canBuild || _uiState.value.previewDiffs.isEmpty()) {
            _uiState.update {
                it.copy(error = "Load a verified website and GitHub preview before starting a build.")
            }
            return
        }
        if (buildJob?.isActive == true) return

        buildJob?.cancel()
        buildJob = viewModelScope.launch {
            val startingForm = _uiState.value.form
            step(1, "Verifying target website…", 0.02f)

            val normalizedUrl = try {
                TargetWebsiteInspector.normalizeUrl(startingForm.homeUrl)
            } catch (e: Exception) {
                confirmedBranchOverwriteFor = null
                _uiState.update {
                    it.copy(
                        phase = BuildPhase.Preview,
                        canBuild = false,
                        error = "${e.message ?: "Enter a valid website address."} No GitHub requests or build were started."
                    )
                }
                return@launch
            }
            if (!isValidOutputBranch(startingForm.branch)) {
                confirmedBranchOverwriteFor = null
                _uiState.update {
                    it.copy(
                        phase = BuildPhase.Preview,
                        canBuild = false,
                        error = "Enter a valid output branch name, such as build/my-app. No GitHub requests or build were started."
                    )
                }
                return@launch
            }

            // Re-check immediately before any PAT, database, or GitHub work.
            // The preview check alone may be stale if the site went offline.
            val website = try {
                TargetWebsiteInspector.inspect(normalizedUrl)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                confirmedBranchOverwriteFor = null
                _uiState.update {
                    it.copy(
                        phase = BuildPhase.Preview,
                        canBuild = false,
                        error = e.message
                            ?: "The target website could not be reached. No GitHub requests or build were started."
                    )
                }
                return@launch
            }
            val form = startingForm.copy(homeUrl = normalizedUrl)
            _uiState.update {
                it.copy(
                    form = form,
                    websiteStatus = "Target website responded successfully (HTTP ${website.statusCode}).",
                    error = null
                )
            }

            try {
                val pat = prefsStore.pat.first() ?: throw Exception("No GitHub PAT configured. Please set it in Settings.")
                val client = GitHubClient(pat)
                val (owner, repo) = form.repo.split("/", limit = 2).let {
                    if (it.size != 2) throw Exception("Invalid repo format. Use owner/repo")
                    Pair(it[0].trim(), it[1].trim())
                }
                val prompt = BranchOverwritePrompt("$owner/$repo", form.branch)
                val existingBranch = try {
                    client.getBranch(owner, repo, form.branch)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    confirmedBranchOverwriteFor = null
                    _uiState.update {
                        it.copy(
                            phase = BuildPhase.Preview,
                            error = "Could not verify output branch ${form.branch}: ${e.message ?: "GitHub request failed"}. No repository changes or build were started."
                        )
                    }
                    return@launch
                }
                val overwriteConfirmed = confirmedBranchOverwriteFor == prompt
                confirmedBranchOverwriteFor = null
                if (existingBranch != null && !overwriteConfirmed) {
                    _uiState.update {
                        it.copy(
                            phase = BuildPhase.Preview,
                            branchOverwritePrompt = prompt,
                            error = null
                        )
                    }
                    return@launch
                }
                val domain = try { URL(form.homeUrl).host.removePrefix("www.") } catch (e: Exception) {
                    throw Exception("Invalid URL: ${form.homeUrl}")
                }
                val previewBitmap = _uiState.value.previewBitmap

                // Save pending record
                val buildRecord = BuildRecord(
                    homeUrl = form.homeUrl,
                    domain = domain,
                    appName = form.appName,
                    appId = form.appId,
                    repo = form.repo,
                    branch = form.branch,
                    status = BuildStatus.APPLYING
                )
                val buildId = buildDao.insert(buildRecord)

                // STEP 1: Fetch source files
                step(1, "Fetching source files…", 0.0f)
                val mainActivity = client.getFile(owner, repo, PatchUtils.PATH_MAIN_ACTIVITY)
                val downloadService = client.getFile(owner, repo, PatchUtils.PATH_DOWNLOAD_SERVICE)
                val annotationController = client.getFile(owner, repo, PatchUtils.PATH_ANNOTATION)
                val adBlockEngine = client.getFile(owner, repo, PatchUtils.PATH_ADBLOCK)
                val strings = client.getFile(owner, repo, PatchUtils.PATH_STRINGS)
                val buildGradle = client.getFile(owner, repo, PatchUtils.PATH_BUILD_GRADLE)
                val workflow = client.getFile(owner, repo, PatchUtils.PATH_WORKFLOW)

                // Patch files (PatchUtils auto-detects the old domain from HOME_URL)
                val patchedMain = PatchUtils.patchMainActivity(mainActivity.content, domain, form.appName)
                val patchedService = PatchUtils.patchDownloadService(downloadService.content, domain)
                val patchedAnnotation = PatchUtils.patchAnnotationOverlayController(annotationController.content, form.appName)
                val patchedAdBlock = PatchUtils.patchAdBlockEngine(adBlockEngine.content, form.appName)
                val patchedStrings = PatchUtils.patchStrings(strings.content, form.appName)
                val patchedGradle = PatchUtils.patchBuildGradle(buildGradle.content, form.appId)
                val patchedWorkflow = PatchUtils.patchWorkflow(workflow.content, form.branch, form.appName, domain)

                // STEP 2: Generate icons
                step(2, "Generating icons…", 0.2f)
                val iconSource = _uiState.value.iconSource
                val iconBitmap = previewBitmap ?: IconUtils.generateLetterIcon(form.appName.firstOrNull() ?: 'A')
                val iconMap = IconUtils.generateAllIcons(
                    iconBitmap,
                    preserveTransparency = iconSource != IconSource.GENERATED
                )

                // STEP 3: Create commit
                step(3, "Committing changes…", 0.5f)
                val mainBranch = client.getMainBranch(owner, repo)

                // Create text file blobs
                val textBlobs = mapOf(
                    PatchUtils.PATH_MAIN_ACTIVITY to client.createBlob(owner, repo, Base64.encodeToString(patchedMain.toByteArray(), Base64.NO_WRAP), "base64"),
                    PatchUtils.PATH_DOWNLOAD_SERVICE to client.createBlob(owner, repo, Base64.encodeToString(patchedService.toByteArray(), Base64.NO_WRAP), "base64"),
                    PatchUtils.PATH_ANNOTATION to client.createBlob(owner, repo, Base64.encodeToString(patchedAnnotation.toByteArray(), Base64.NO_WRAP), "base64"),
                    PatchUtils.PATH_ADBLOCK to client.createBlob(owner, repo, Base64.encodeToString(patchedAdBlock.toByteArray(), Base64.NO_WRAP), "base64"),
                    PatchUtils.PATH_STRINGS to client.createBlob(owner, repo, Base64.encodeToString(patchedStrings.toByteArray(), Base64.NO_WRAP), "base64"),
                    PatchUtils.PATH_BUILD_GRADLE to client.createBlob(owner, repo, Base64.encodeToString(patchedGradle.toByteArray(), Base64.NO_WRAP), "base64"),
                    PatchUtils.PATH_WORKFLOW to client.createBlob(owner, repo, Base64.encodeToString(patchedWorkflow.toByteArray(), Base64.NO_WRAP), "base64")
                )
                step(3, "Creating icon blobs…", 0.62f)
                val iconBlobs = iconMap.map { (path, base64) ->
                    path to client.createBlob(owner, repo, base64, "base64")
                }.toMap()

                step(3, "Creating tree & commit…", 0.75f)
                val treeEntries = (textBlobs + iconBlobs).map { (path, sha) ->
                    TreeEntry(path = path, sha = sha)
                }
                val newTreeSha = client.createTree(owner, repo, mainBranch.treeSha, treeEntries)
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val commitMsg = "🌐➡️📱: configure ${form.appName} for $domain [$date]"
                val commitSha = client.createCommit(owner, repo, commitMsg, newTreeSha, listOf(mainBranch.commitSha))

                step(3, "Pushing branch…", 0.88f)
                client.upsertBranch(owner, repo, form.branch, commitSha)

                buildDao.getBuildById(buildId)?.let { record ->
                    buildDao.update(record.copy(commitSha = commitSha, status = BuildStatus.BUILDING))
                }

                // STEP 4: Wait for workflow run
                step(4, "Waiting for build to start…", 0.92f)
                var run: com.appforge.builder.github.WorkflowRun? = null
                var attempts = 0
                while (run == null && attempts < 60) {
                    delay(5000)
                    attempts++
                    val runs = client.listWorkflowRuns(owner, repo, form.branch)
                    run = runs.firstOrNull { it.headSha == commitSha || it.headBranch == form.branch }
                    step(4, "Waiting for build… (${attempts * 5}s)", 0.92f + (attempts / 120f).coerceAtMost(0.07f))
                }
                if (run == null) throw Exception("Build did not start within 5 minutes. Check GitHub Actions.")

                buildDao.getBuildById(buildId)?.let { record ->
                    buildDao.update(record.copy(
                        runId = run.id,
                        runUrl = run.htmlUrl,
                        runNumber = run.runNumber,
                        status = BuildStatus.BUILDING
                    ))
                }

                // Compute what was changed for display on the monitor screen
                val oldAppName = Regex("""<string name="app_name">\s*(.*?)\s*</string>""")
                    .find(strings.content)?.groupValues?.get(1) ?: ""
                val oldAppId = Regex("""applicationId\s+"([^"]+)"""")
                    .find(buildGradle.content)?.groupValues?.get(1) ?: ""
                val oldUrl = Regex("""loadUrl\("(https?://[^"]+)"""")
                    .find(mainActivity.content)?.groupValues?.get(1)
                    ?: Regex("""https?://(?!github\.com|gradle\.org|maven)[a-zA-Z0-9.-]+\.[a-z]{2,}[^\s"'\\]*""")
                        .find(mainActivity.content)?.value ?: ""
                val filePatchSummary = listOf(
                    FilePatch("MainActivity.kt", "kotlin", listOf(
                        PatchChange("Home URL", oldUrl.ifEmpty { "—" }, "https://$domain")
                    )),
                    FilePatch("strings.xml", "xml", listOf(
                        PatchChange("App name", oldAppName.ifEmpty { "—" }, form.appName)
                    )),
                    FilePatch("AnnotationOverlayController.kt", "kotlin", listOf(
                        PatchChange("Screenshot storage branding", "PW", form.appName)
                    )),
                    FilePatch("AdBlockEngine.kt", "kotlin", listOf(
                        PatchChange("Filter-list updater user agent", "PWLive", form.appName)
                    )),
                    FilePatch("build.gradle", "gradle", listOf(
                        PatchChange("Application ID", oldAppId.ifEmpty { "—" }, form.appId)
                    )),
                    FilePatch("build.yml", "yaml", listOf(
                        PatchChange("Branch", "main", form.branch),
                        PatchChange("Domain", oldUrl.ifEmpty { "—" }, domain)
                    )),
                    FilePatch("${PatchUtils.ICON_PATHS.size} Icon Files", "icon", listOf(
                        PatchChange("Source", "—", domain)
                    ))
                )

                _uiState.update { it.copy(phase = BuildPhase.Building(buildId)) }
                startMonitoring(
                    buildId, run.id, owner, repo, form.branch,
                    form.appId, form.homeUrl, commitSha, filePatchSummary
                )

            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                confirmedBranchOverwriteFor = null
                Log.e("BuildViewModel", "Build failed", e)
                _uiState.update { it.copy(phase = BuildPhase.Failed(e.message ?: "Unknown error"), error = e.message) }
            }
        }
    }

    private fun step(step: Int, name: String, progress: Float) {
        _uiState.update { it.copy(phase = BuildPhase.Applying(step, name, progress)) }
    }

    // ─── Resume Build Monitoring ──────────────────────────────────────────────

    fun refreshBuild(buildId: Long) {
        val savedPatches = _uiState.value.monitorState?.patches ?: emptyList()
        monitorJob?.cancel()
        monitorJob = null
        viewModelScope.launch {
            val record = buildDao.getBuildById(buildId) ?: return@launch
            when (record.status) {
                BuildStatus.BUILDING -> {
                    val runId = record.runId ?: return@launch
                    val (owner, repo) = record.repo.split("/", limit = 2).map { it.trim() }
                    _uiState.update { it.copy(phase = BuildPhase.Building(buildId)) }
                    startMonitoring(buildId, runId, owner, repo, record.branch,
                        appId = record.appId, homeUrl = record.homeUrl,
                        commitSha = record.commitSha ?: "",
                        patches = savedPatches.ifEmpty { reconstructPatches(record) })
                }
                BuildStatus.SUCCESS -> {
                    val monitor = MonitorState(
                        buildId = buildId,
                        runId = record.runId ?: 0L,
                        runUrl = record.runUrl ?: "",
                        runNumber = record.runNumber ?: 0,
                        jobs = emptyList(),
                        logs = parseSavedLogs(record.lastLogs),
                        startedAt = record.createdAt,
                        elapsedMs = record.elapsedMs,
                        apkUrl = record.apkUrl,
                        releaseUrl = record.releaseUrl,
                        appId = record.appId,
                        homeUrl = record.homeUrl,
                        commitSha = record.commitSha ?: "",
                        branch = record.branch,
                        repo = record.repo,
                        patches = savedPatches.ifEmpty { reconstructPatches(record) }
                    )
                    _uiState.update { it.copy(phase = BuildPhase.Complete(buildId), monitorState = monitor) }
                }
                BuildStatus.FAILURE, BuildStatus.CANCELLED -> {
                    val monitor = MonitorState(
                        buildId = buildId,
                        runId = record.runId ?: 0L,
                        runUrl = record.runUrl ?: "",
                        runNumber = record.runNumber ?: 0,
                        jobs = emptyList(),
                        logs = parseSavedLogs(record.lastLogs),
                        startedAt = record.createdAt,
                        elapsedMs = record.elapsedMs,
                        appId = record.appId,
                        homeUrl = record.homeUrl,
                        commitSha = record.commitSha ?: "",
                        branch = record.branch,
                        repo = record.repo,
                        patches = savedPatches.ifEmpty { reconstructPatches(record) }
                    )
                    _uiState.update { it.copy(
                        phase = BuildPhase.Failed(record.errorMessage ?: "Build ${record.status.name.lowercase()}"),
                        monitorState = monitor
                    )}
                }
                else -> {}
            }
        }
    }

    fun attachBuild(buildId: Long) {
        viewModelScope.launch {
            val record = buildDao.getBuildById(buildId) ?: return@launch
            val currentPhase = _uiState.value.phase
            if (currentPhase is BuildPhase.Building && currentPhase.buildId == buildId) return@launch
            if (currentPhase is BuildPhase.Complete && currentPhase.buildId == buildId) return@launch

            when (record.status) {
                BuildStatus.BUILDING -> {
                    val runId = record.runId ?: return@launch
                    val (owner, repo) = record.repo.split("/", limit = 2).map { it.trim() }
                    _uiState.update { it.copy(phase = BuildPhase.Building(buildId)) }
                    startMonitoring(buildId, runId, owner, repo, record.branch,
                        appId = record.appId, homeUrl = record.homeUrl, commitSha = record.commitSha ?: "",
                        patches = reconstructPatches(record))
                }
                BuildStatus.SUCCESS -> {
                    val monitor = MonitorState(
                        buildId = buildId,
                        runId = record.runId ?: 0L,
                        runUrl = record.runUrl ?: "",
                        runNumber = record.runNumber ?: 0,
                        jobs = emptyList(),
                        logs = parseSavedLogs(record.lastLogs),
                        startedAt = record.createdAt,
                        elapsedMs = record.elapsedMs,
                        apkUrl = record.apkUrl,
                        releaseUrl = record.releaseUrl,
                        appId = record.appId,
                        homeUrl = record.homeUrl,
                        commitSha = record.commitSha ?: "",
                        branch = record.branch,
                        repo = record.repo,
                        patches = reconstructPatches(record)
                    )
                    _uiState.update { it.copy(phase = BuildPhase.Complete(buildId), monitorState = monitor) }
                }
                BuildStatus.FAILURE, BuildStatus.CANCELLED -> {
                    val monitor = MonitorState(
                        buildId = buildId,
                        runId = record.runId ?: 0L,
                        runUrl = record.runUrl ?: "",
                        runNumber = record.runNumber ?: 0,
                        jobs = emptyList(),
                        logs = parseSavedLogs(record.lastLogs),
                        startedAt = record.createdAt,
                        elapsedMs = record.elapsedMs,
                        appId = record.appId,
                        homeUrl = record.homeUrl,
                        commitSha = record.commitSha ?: "",
                        branch = record.branch,
                        repo = record.repo,
                        patches = reconstructPatches(record)
                    )
                    _uiState.update { it.copy(
                        phase = BuildPhase.Failed(record.errorMessage ?: "Build ${record.status.name.lowercase()}"),
                        monitorState = monitor
                    )}
                }
                else -> {}
            }
        }
    }

    /**
     * Reconstructs a "Changes Applied" summary from a stored BuildRecord.
     * Used when viewing completed/failed builds from history where the live
     * patch objects are no longer in memory.
     */
    private fun reconstructPatches(record: BuildRecord): List<FilePatch> = listOf(
        FilePatch("MainActivity.kt", "kotlin", listOf(
            PatchChange("Home URL", "—", record.homeUrl.ifEmpty { "https://${record.domain}/" })
        )),
        FilePatch("strings.xml", "xml", listOf(
            PatchChange("App name", "—", record.appName)
        )),
        FilePatch("AnnotationOverlayController.kt", "kotlin", listOf(
            PatchChange("Screenshot storage branding", "PW", record.appName)
        )),
        FilePatch("AdBlockEngine.kt", "kotlin", listOf(
            PatchChange("Filter-list updater user agent", "PWLive", record.appName)
        )),
        FilePatch("build.gradle", "gradle", listOf(
            PatchChange("Application ID", "—", record.appId)
        )),
        FilePatch("build.yml", "yaml", listOf(
            PatchChange("Branch", "main", record.branch),
            PatchChange("Domain", "—", record.domain)
        )),
        FilePatch("${com.appforge.builder.util.PatchUtils.ICON_PATHS.size} Icon Files", "icon", listOf(
            PatchChange("Source", "—", record.domain)
        ))
    )

    // ─── Monitoring Loop ──────────────────────────────────────────────────────

    private fun startMonitoring(
        buildId: Long, runId: Long, owner: String, repo: String, branch: String,
        appId: String = "", homeUrl: String = "", commitSha: String = "",
        patches: List<FilePatch> = emptyList()
    ) {
        monitorJob?.cancel()
        monitorJob = viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            val pat = prefsStore.pat.first() ?: return@launch
            val client = GitHubClient(pat)
            val fullRepo = "$owner/$repo"

            while (isActive) {
                try {
                    val jobs = client.getJobs(owner, repo, runId)
                    val elapsed = System.currentTimeMillis() - startTime

                    // Fetch logs from the active job and convert timestamps to [MM:SS]
                    val activeJob = jobs.firstOrNull { it.status == "in_progress" }
                        ?: jobs.lastOrNull { it.conclusion != null }
                    val newLogs = if (activeJob != null) {
                        try {
                            val raw = client.getJobLogs(owner, repo, activeJob.id)
                            parseAndClassifyLogs(raw, activeJob.startedAt)
                        } catch (e: Exception) {
                            _uiState.value.monitorState?.logs ?: emptyList()
                        }
                    } else {
                        _uiState.value.monitorState?.logs ?: emptyList()
                    }

                    val runs = client.listWorkflowRuns(owner, repo, branch)
                    val run = runs.firstOrNull { it.id == runId }

                    _uiState.update { state ->
                        state.copy(monitorState = MonitorState(
                            buildId = buildId,
                            runId = runId,
                            runUrl = run?.htmlUrl ?: state.monitorState?.runUrl ?: "",
                            runNumber = run?.runNumber ?: state.monitorState?.runNumber ?: 0,
                            jobs = jobs,
                            logs = newLogs,
                            startedAt = startTime,
                            elapsedMs = elapsed,
                            apkUrl = state.monitorState?.apkUrl,
                            releaseUrl = state.monitorState?.releaseUrl,
                            appId = state.monitorState?.appId?.takeIf { it.isNotEmpty() } ?: appId,
                            homeUrl = state.monitorState?.homeUrl?.takeIf { it.isNotEmpty() } ?: homeUrl,
                            commitSha = state.monitorState?.commitSha?.takeIf { it.isNotEmpty() } ?: commitSha,
                            branch = state.monitorState?.branch?.takeIf { it.isNotEmpty() } ?: branch,
                            repo = state.monitorState?.repo?.takeIf { it.isNotEmpty() } ?: fullRepo,
                            patches = state.monitorState?.patches?.takeIf { it.isNotEmpty() } ?: patches
                        ))
                    }

                    if (run?.status == "completed") {
                        val success = run.conclusion == "success"
                        if (success) {
                            val release = try { client.getLatestRelease(owner, repo) } catch (e: Exception) { null }
                            val apkAsset = release?.assets?.firstOrNull { it.name.endsWith(".apk") }

                            // Store the PERSISTENT API URL (never expires), not the
                            // time-limited CDN URL.  Resolution to the CDN URL happens
                            // fresh on every Download tap via requestApkDownload().
                            val persistentApkUrl: String? = apkAsset?.let { asset ->
                                asset.apiUrl.ifEmpty { asset.browserDownloadUrl }
                            }

                            _uiState.update { state ->
                                state.copy(
                                    phase = BuildPhase.Complete(buildId),
                                    monitorState = state.monitorState?.copy(
                                        apkUrl = persistentApkUrl,
                                        releaseUrl = release?.htmlUrl,
                                        elapsedMs = elapsed
                                    )
                                )
                            }

                            buildDao.getBuildById(buildId)?.let { record ->
                                buildDao.update(record.copy(
                                    status = BuildStatus.SUCCESS,
                                    apkUrl = persistentApkUrl,
                                    apkName = apkAsset?.name,
                                    releaseUrl = release?.htmlUrl,
                                    releaseTag = release?.tagName,
                                    elapsedMs = elapsed,
                                    lastLogs = serializeLogs(newLogs)
                                ))
                            }
                        } else {
                            val errorMsg = "Build ${run.conclusion ?: "failed"}"
                            _uiState.update { state ->
                                state.copy(phase = BuildPhase.Failed(errorMsg))
                            }
                            buildDao.getBuildById(buildId)?.let { record ->
                                buildDao.update(record.copy(
                                    status = BuildStatus.FAILURE,
                                    elapsedMs = elapsed,
                                    errorMessage = errorMsg,
                                    lastLogs = serializeLogs(newLogs)
                                ))
                            }
                        }
                        return@launch
                    }

                    // Countdown 5 → 0 before next poll so the UI can show it
                    for (remaining in 5 downTo 1) {
                        if (!isActive) return@launch
                        _uiState.update { it.copy(pollCountdownSecs = remaining) }
                        delay(1000)
                    }
                    _uiState.update { it.copy(pollCountdownSecs = 0) }
                } catch (e: CancellationException) { return@launch }
                catch (e: Exception) {
                    Log.w("BuildViewModel", "Monitor error: ${e.message}")
                    for (remaining in 10 downTo 1) {
                        if (!isActive) return@launch
                        _uiState.update { it.copy(pollCountdownSecs = remaining) }
                        delay(1000)
                    }
                    _uiState.update { it.copy(pollCountdownSecs = 0) }
                }
            }
        }
    }

    // ─── APK Download Resolution ──────────────────────────────────────────────

    /**
     * Resolves the stored (persistent) asset API URL to a fresh, credential-free
     * CDN pre-signed URL and emits it via [BuildUiState.resolvedDownloadUrl].
     *
     * The CDN URL is only valid for ~5 min (X-Amz-Expires=300), so we always
     * resolve fresh on each Download tap instead of caching it.
     *
     * Call [clearResolvedDownloadUrl] after the URL has been consumed (browser opened).
     */
    fun requestApkDownload() {
        val apkUrl = _uiState.value.monitorState?.apkUrl ?: return
        if (_uiState.value.isResolvingApkDownload) return
        viewModelScope.launch {
            _uiState.update { it.copy(isResolvingApkDownload = true) }
            try {
                val pat = prefsStore.pat.first()
                    ?: throw Exception("No PAT configured")
                val client = GitHubClient(pat)
                val resolved = client.resolveAssetDownloadUrl(apkUrl)
                _uiState.update { it.copy(
                    isResolvingApkDownload = false,
                    resolvedDownloadUrl = resolved
                ) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.w("BuildViewModel", "APK URL resolve failed: ${e.message}")
                // Fallback: emit the raw URL (may prompt login for private repos,
                // but better than a silent failure)
                _uiState.update { it.copy(
                    isResolvingApkDownload = false,
                    resolvedDownloadUrl = apkUrl
                ) }
            }
        }
    }

    /** Clears the one-shot resolved download URL after the browser has been opened. */
    fun clearResolvedDownloadUrl() {
        _uiState.update { it.copy(resolvedDownloadUrl = null) }
    }

    // ─── Log Parsing ──────────────────────────────────────────────────────────

    // Matches GitHub's log line timestamp prefix: 2024-01-01T12:34:56.1234567Z
    private val timestampRe = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d+Z\s*""")
    private val errorRe   = Regex("""error|FAILED|Exception|fatal|Error:""", RegexOption.IGNORE_CASE)
    private val warnRe    = Regex("""warning|warn:""", RegexOption.IGNORE_CASE)
    private val successRe = Regex("""BUILD SUCCESSFUL|BUILD SUCCESS|release apk|\bSUCCESS\b""", RegexOption.IGNORE_CASE)
    private val commandRe = Regex("""^(> Task :|##\[group\]|##\[endgroup\]|\+ )""")

    /**
     * Parses raw GitHub Actions log text.
     * Converts the absolute ISO-8601 timestamp on each line to a relative
     * [MM:SS] prefix anchored to the job's own startedAt time, so the viewer
     * shows per-line elapsed time within the job rather than wall-clock UTC.
     *
     * @param raw        Raw log text (may contain up to thousands of lines)
     * @param jobStartedAt  ISO-8601 string from GitHub's "started_at" field on the job
     */
    private fun parseAndClassifyLogs(raw: String, jobStartedAt: String? = null): List<LogLine> {
        val baseMs = jobStartedAt?.parseIsoMs() ?: 0L
        return raw.lines()
            .takeLast(300)
            .mapNotNull { line ->
                val tsMatch = timestampRe.find(line)

                // Build [MM:SS] prefix from relative time within the job
                val prefix = if (tsMatch != null && baseMs > 0L) {
                    val lineMs = tsMatch.value.trim().parseIsoMs()
                    val elapsed = (lineMs - baseMs).coerceAtLeast(0L)
                    val mm = (elapsed / 60_000).toInt()
                    val ss = ((elapsed % 60_000) / 1000).toInt()
                    "[%02d:%02d] ".format(mm, ss)
                } else ""

                val content = if (tsMatch != null) {
                    timestampRe.replace(line, "").trim()
                } else line.trim()

                if (content.isEmpty() || content == "\r") return@mapNotNull null

                val text = prefix + content
                val type = when {
                    commandRe.containsMatchIn(content) -> LogLineType.COMMAND
                    successRe.containsMatchIn(content) -> LogLineType.SUCCESS
                    errorRe.containsMatchIn(content) && !commandRe.containsMatchIn(content) -> LogLineType.ERROR
                    warnRe.containsMatchIn(content) -> LogLineType.WARNING
                    else -> LogLineType.NORMAL
                }
                LogLine(text = text, type = type)
            }
    }

    private fun serializeLogs(logs: List<LogLine>): String =
        logs.takeLast(100).joinToString("\n") { "${it.type.name}|${it.text}" }

    private fun parseSavedLogs(serialized: String?): List<LogLine> {
        if (serialized.isNullOrEmpty()) return emptyList()
        return serialized.lines().mapNotNull { line ->
            val idx = line.indexOf('|')
            if (idx < 0) return@mapNotNull null
            val type = try { LogLineType.valueOf(line.substring(0, idx)) } catch (e: Exception) { LogLineType.NORMAL }
            LogLine(text = line.substring(idx + 1), type = type)
        }
    }

    fun cancelBuild() {
        val monitor = _uiState.value.monitorState
        if (_uiState.value.isCancelling) return   // already in-flight

        // 1. Immediately show cancelling state and stop polling
        _uiState.update { it.copy(isCancelling = true, pollCountdownSecs = 0) }
        monitorJob?.cancel()
        monitorJob = null
        buildJob?.cancel()
        buildJob = null

        // 2. Fire GitHub API cancel in background, then finalize UI & DB
        viewModelScope.launch {
            if (monitor != null && monitor.runId > 0) {
                try {
                    val pat = prefsStore.pat.first() ?: ""
                    if (pat.isNotEmpty()) {
                        val parts = monitor.repo.split("/", limit = 2)
                        if (parts.size == 2) {
                            val client = GitHubClient(pat)
                            client.cancelWorkflowRun(parts[0].trim(), parts[1].trim(), monitor.runId)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("BuildViewModel", "Cancel API call failed: ${e.message}")
                }
            }

            // 3. Persist cancelled status
            val buildId = monitor?.buildId
                ?: (_uiState.value.phase as? BuildPhase.Building)?.buildId
            if (buildId != null) {
                buildDao.getBuildById(buildId)?.let { record ->
                    buildDao.update(record.copy(
                        status = BuildStatus.CANCELLED,
                        errorMessage = "Cancelled by user"
                    ))
                }
            }

            // 4. Update UI to cancelled state
            _uiState.update { it.copy(
                phase = BuildPhase.Failed("Cancelled by user"),
                isCancelling = false
            )}
        }
    }
}

// ─── ISO-8601 parser (API 26+) ────────────────────────────────────────────────

/**
 * Parses GitHub's ISO-8601 timestamps (e.g. "2024-01-01T12:34:56.1234567Z")
 * to epoch-milliseconds.  The fractional-seconds part may be 1–9 digits;
 * we strip it to 3 before handing to java.time.Instant.
 */
private fun String.parseIsoMs(): Long {
    return try {
        // Normalise: keep only 3 fractional digits and ensure trailing Z
        val normalised = trim()
            .replace(Regex("""\.\d+Z$""")) { match ->
                val frac = match.value.drop(1).dropLast(1) // digits only
                "." + frac.take(3).padEnd(3, '0') + "Z"
            }
        java.time.Instant.parse(normalised).toEpochMilli()
    } catch (e: Exception) { 0L }
}

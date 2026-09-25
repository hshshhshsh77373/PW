package com.appforge.builder.github

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GitHubClient(private val pat: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val noRedirectClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private val mediaTypeJson = "application/json".toMediaType()

    private fun Request.Builder.githubAuth(): Request.Builder = this
        .header("Authorization", "Bearer $pat")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .header("User-Agent", "WebToApp/1.0")

    private fun String.toJsonBody(): RequestBody = this.toRequestBody(mediaTypeJson)

    private fun extractError(body: String, code: Int): String {
        return try { JSONObject(body).optString("message", "HTTP $code") } catch (e: Exception) { "HTTP $code" }
    }

    suspend fun validatePat(): String = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder().url("https://api.github.com/user").githubAuth().build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) throw Exception(extractError(body, response.code))
        JSONObject(body).getString("login")
    }

    suspend fun getFile(owner: String, repo: String, path: String): FileContent = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/${path.trimStart('/')}")
                .githubAuth().build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) throw Exception("Failed to get $path: ${extractError(body, response.code)}")
        val json = JSONObject(body)
        val encodedContent = json.getString("content").replace("\n", "").replace("\r", "")
        val decoded = String(Base64.decode(encodedContent, Base64.DEFAULT))
        FileContent(
            path = path,
            sha = json.getString("sha"),
            content = decoded,
            encoding = json.optString("encoding", "base64")
        )
    }

    suspend fun createBlob(owner: String, repo: String, content: String, encoding: String = "base64"): String = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("content", content)
            put("encoding", encoding)
        }
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/blobs")
                .githubAuth()
                .post(json.toString().toJsonBody())
                .build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) throw Exception("Failed to create blob: ${extractError(body, response.code)}")
        JSONObject(body).getString("sha")
    }

    suspend fun getBranch(owner: String, repo: String, branch: String): BranchInfo? = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/branches/${branch.encodeForUrl()}")
                .githubAuth().build()
        ).execute()
        if (response.code == 404) { response.close(); return@withContext null }
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) throw Exception("Failed to get branch: ${extractError(body, response.code)}")
        val json = JSONObject(body)
        val commit = json.getJSONObject("commit")
        val commitSha = commit.getString("sha")
        val treeSha = commit.getJSONObject("commit").getJSONObject("tree").getString("sha")
        BranchInfo(name = branch, commitSha = commitSha, treeSha = treeSha)
    }

    suspend fun getMainBranch(owner: String, repo: String): BranchInfo = withContext(Dispatchers.IO) {
        // Try main, then master
        getBranch(owner, repo, "main")
            ?: getBranch(owner, repo, "master")
            ?: throw Exception("Could not find main or master branch")
    }

    suspend fun getDefaultBranch(owner: String, repo: String): String = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo")
                .githubAuth().build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) {
            throw Exception("Failed to load repository: ${extractError(body, response.code)}")
        }
        JSONObject(body).optString("default_branch").takeIf { it.isNotBlank() }
            ?: throw Exception("GitHub did not return a default branch")
    }

    suspend fun listBranches(owner: String, repo: String): List<RepositoryBranch> = withContext(Dispatchers.IO) {
        val branches = mutableListOf<RepositoryBranch>()
        var page = 1
        val pageSize = 100

        while (true) {
            val response = client.newCall(
                Request.Builder()
                    .url("https://api.github.com/repos/$owner/$repo/branches?per_page=$pageSize&page=$page")
                    .githubAuth().build()
            ).execute()
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw Exception("Failed to load branches: ${extractError(body, response.code)}")
            }

            val pageBranches = JSONArray(body)
            for (index in 0 until pageBranches.length()) {
                val branch = pageBranches.getJSONObject(index)
                branches += RepositoryBranch(
                    name = branch.getString("name"),
                    commitSha = branch.getJSONObject("commit").optString("sha")
                )
            }

            if (pageBranches.length() < pageSize) break
            page++
        }

        branches
    }

    suspend fun deleteBranch(owner: String, repo: String, branch: String) = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/refs/heads/${branch.encodeForUrl()}")
                .githubAuth()
                .delete()
                .build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) {
            throw Exception("Failed to delete branch: ${extractError(body, response.code)}")
        }
    }

    suspend fun createTree(
        owner: String,
        repo: String,
        baseTree: String,
        entries: List<TreeEntry>
    ): String = withContext(Dispatchers.IO) {
        val arr = JSONArray().apply {
            entries.forEach { entry ->
                put(JSONObject().apply {
                    put("path", entry.path)
                    put("mode", entry.mode)
                    put("type", entry.type)
                    put("sha", entry.sha)
                })
            }
        }
        val json = JSONObject().apply {
            put("base_tree", baseTree)
            put("tree", arr)
        }
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/trees")
                .githubAuth()
                .post(json.toString().toJsonBody())
                .build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) throw Exception("Failed to create tree: ${extractError(body, response.code)}")
        JSONObject(body).getString("sha")
    }

    suspend fun createCommit(
        owner: String,
        repo: String,
        message: String,
        treeSha: String,
        parents: List<String>
    ): String = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("message", message)
            put("tree", treeSha)
            put("parents", JSONArray(parents))
        }
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/commits")
                .githubAuth()
                .post(json.toString().toJsonBody())
                .build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) throw Exception("Failed to create commit: ${extractError(body, response.code)}")
        JSONObject(body).getString("sha")
    }

    suspend fun upsertBranch(owner: String, repo: String, branch: String, sha: String) = withContext(Dispatchers.IO) {
        // Try update (PATCH) first
        val updateJson = JSONObject().apply {
            put("sha", sha)
            put("force", true)
        }
        val updateResponse = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/refs/heads/${branch.encodeForUrl()}")
                .githubAuth()
                .method("PATCH", updateJson.toString().toJsonBody())
                .build()
        ).execute()
        val updateBody = updateResponse.body?.string() ?: ""
        if (updateResponse.isSuccessful) return@withContext

        // Create new ref
        val createJson = JSONObject().apply {
            put("ref", "refs/heads/$branch")
            put("sha", sha)
        }
        val createResponse = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/refs")
                .githubAuth()
                .post(createJson.toString().toJsonBody())
                .build()
        ).execute()
        val createBody = createResponse.body?.string() ?: ""
        if (!createResponse.isSuccessful) {
            throw Exception("Failed to create/update branch: ${extractError(createBody, createResponse.code)}")
        }
    }

    suspend fun listWorkflowRuns(
        owner: String,
        repo: String,
        branch: String,
        perPage: Int = 10
    ): List<WorkflowRun> = withContext(Dispatchers.IO) {
        val url = "https://api.github.com/repos/$owner/$repo/actions/runs" +
                "?branch=${branch.encodeForUrl()}&per_page=$perPage&event=push"
        val response = client.newCall(
            Request.Builder().url(url).githubAuth().build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) return@withContext emptyList()
        val json = JSONObject(body)
        val runs = json.optJSONArray("workflow_runs") ?: return@withContext emptyList()
        (0 until runs.length()).map { i ->
            val run = runs.getJSONObject(i)
            WorkflowRun(
                id = run.getLong("id"),
                name = run.optString("name", "Build"),
                status = run.getString("status"),
                conclusion = run.optString("conclusion").takeIf { it.isNotEmpty() && it != "null" },
                htmlUrl = run.getString("html_url"),
                createdAt = run.getString("created_at"),
                updatedAt = run.getString("updated_at"),
                runNumber = run.getInt("run_number"),
                headBranch = run.optString("head_branch", branch),
                headSha = run.optString("head_sha", "")
            )
        }
    }

    suspend fun getJobs(owner: String, repo: String, runId: Long): List<WorkflowJob> = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/jobs?per_page=20")
                .githubAuth().build()
        ).execute()
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) return@withContext emptyList()
        val json = JSONObject(body)
        val jobs = json.optJSONArray("jobs") ?: return@withContext emptyList()
        (0 until jobs.length()).map { i ->
            val job = jobs.getJSONObject(i)
            val stepsArr = job.optJSONArray("steps") ?: JSONArray()
            val steps = (0 until stepsArr.length()).mapNotNull { si ->
                val step = stepsArr.getJSONObject(si)
                val name = step.getString("name")
                if (name == "Set up job" || name == "Complete job") null
                else WorkflowStep(
                    name = name,
                    status = step.getString("status"),
                    conclusion = step.optString("conclusion").takeIf { it.isNotEmpty() && it != "null" },
                    number = step.getInt("number"),
                    startedAt = step.optString("started_at").takeIf { it.isNotEmpty() && it != "null" },
                    completedAt = step.optString("completed_at").takeIf { it.isNotEmpty() && it != "null" }
                )
            }
            WorkflowJob(
                id = job.getLong("id"),
                name = job.getString("name"),
                status = job.getString("status"),
                conclusion = job.optString("conclusion").takeIf { it.isNotEmpty() && it != "null" },
                startedAt = job.optString("started_at").takeIf { it.isNotEmpty() && it != "null" },
                completedAt = job.optString("completed_at").takeIf { it.isNotEmpty() && it != "null" },
                steps = steps,
                htmlUrl = job.optString("html_url", "")
            )
        }
    }

    /** Sends a cancellation request to GitHub Actions for the given run. Returns silently on any error. */
    suspend fun cancelWorkflowRun(owner: String, repo: String, runId: Long) = withContext(Dispatchers.IO) {
        try {
            val response = client.newCall(
                Request.Builder()
                    .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/cancel")
                    .githubAuth()
                    .post("{}".toRequestBody(mediaTypeJson))
                    .build()
            ).execute()
            response.close() // 202 Accepted = queued; ignore other codes
        } catch (e: Exception) {
            Log.w("GitHubClient", "cancelWorkflowRun failed: ${e.message}")
        }
    }

    suspend fun getJobLogs(owner: String, repo: String, jobId: Long): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/jobs/$jobId/logs")
            .githubAuth()
            .build()
        // Get redirect location without following it (S3 signed URL must not have our auth header)
        val response = noRedirectClient.newCall(request).execute()
        val redirectUrl = response.header("Location")
        response.close()
        if (redirectUrl.isNullOrEmpty()) return@withContext ""
        try {
            val plainRequest = Request.Builder().url(redirectUrl).build()
            client.newCall(plainRequest).execute().use { it.body?.string() ?: "" }
        } catch (e: Exception) {
            Log.w("GitHubClient", "Failed to fetch logs: ${e.message}")
            ""
        }
    }

    suspend fun getLatestRelease(owner: String, repo: String): Release? = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/releases/latest")
                .githubAuth().build()
        ).execute()
        if (response.code == 404) { response.close(); return@withContext null }
        val body = response.body?.string() ?: ""
        if (!response.isSuccessful) return@withContext null
        try {
            val json = JSONObject(body)
            val assetsArr = json.optJSONArray("assets") ?: JSONArray()
            val assets = (0 until assetsArr.length()).map { i ->
                val a = assetsArr.getJSONObject(i)
                ReleaseAsset(
                    name = a.getString("name"),
                    browserDownloadUrl = a.getString("browser_download_url"),
                    size = a.getLong("size"),
                    // `url` is the API endpoint — used by resolveAssetDownloadUrl
                    // to walk the full redirect chain with auth, yielding a CDN URL
                    apiUrl = a.optString("url", "")
                )
            }
            Release(
                id = json.getLong("id"),
                tagName = json.getString("tag_name"),
                name = json.optString("name", ""),
                htmlUrl = json.getString("html_url"),
                assets = assets
            )
        } catch (e: Exception) { null }
    }

    /**
     * Walks the GitHub redirect chain for a release asset and returns the final
     * pre-signed CDN URL (objects.githubusercontent.com) that can be opened in
     * any browser without GitHub authentication.
     *
     * Auth header logic (mirrors the documented pattern):
     *  - Hop 0: api.github.com  → Bearer token sent → 302 to github.com
     *  - Hop 1: github.com      → Bearer token sent → 302 to objects.githubusercontent.com
     *  - Hop 2+: CDN/S3 host   → NO auth header   → final URL (no more redirects)
     *
     * Sending the Authorization header to objects.githubusercontent.com causes
     * AWS to return 400 ("Only one auth mechanism allowed"), so we guard it.
     */
    suspend fun resolveAssetDownloadUrl(assetUrl: String): String = withContext(Dispatchers.IO) {
        val noRedirect = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        var currentUrl = assetUrl
        var hops = 0

        while (hops < 5) {
            val isGitHubHost = currentUrl.contains("://api.github.com") ||
                               currentUrl.contains("://github.com/")

            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("Accept", "application/octet-stream")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "WebToApp/1.0")
            if (isGitHubHost) reqBuilder.header("Authorization", "Bearer $pat")

            val location = noRedirect.newCall(reqBuilder.build()).execute().use { resp ->
                resp.header("Location")
            } ?: break   // no Location header → we've reached the final URL

            currentUrl = location
            hops++
        }

        currentUrl
    }

    suspend fun fetchFaviconBytes(domain: String): ByteArray? = withContext(Dispatchers.IO) {
        val urls = listOf(
            "https://logo.clearbit.com/$domain?size=256",
            "https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://$domain&size=256",
            "https://$domain/apple-touch-icon.png",
            "https://www.$domain/apple-touch-icon.png",
            "https://$domain/apple-touch-icon-precomposed.png",
            "https://$domain/favicon-192.png",
            "https://$domain/favicon-256.png",
            "https://www.$domain/favicon-192.png",
            "https://$domain/logo192.png",
            "https://icons.duckduckgo.com/ip3/$domain.ico",
            "https://$domain/favicon.ico",
            "https://www.$domain/favicon.ico"
        )
        val faviconClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        for (url in urls) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                val resp = faviconClient.newCall(request).execute()
                if (!resp.isSuccessful) { resp.close(); continue }
                val contentType = resp.header("Content-Type", "") ?: ""
                val bytes = resp.body?.bytes() ?: byteArrayOf()
                resp.close()
                if (bytes.size < 100) continue
                val isImage = contentType.startsWith("image/") ||
                        contentType.contains("icon") ||
                        contentType.contains("octet") ||
                        isPngOrJpeg(bytes)
                if (isImage) return@withContext bytes
            } catch (e: Exception) { continue }
        }
        null
    }

    private fun isPngOrJpeg(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        // PNG
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) return true
        // JPEG
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return true
        // GIF
        if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte()) return true
        // WebP: RIFF????WEBP
        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()) return true
        return false
    }

    private fun String.encodeForUrl(): String = java.net.URLEncoder.encode(this, "UTF-8")
}

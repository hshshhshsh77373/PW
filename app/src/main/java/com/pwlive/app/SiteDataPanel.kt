package com.pwlive.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.view.Gravity
import android.view.View
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject
import java.util.Locale

/**
 * Per-origin website storage controls for Main PW's floating Site Data chip.
 * This class intentionally never calls WebView's global clear methods.
 */
internal class SiteDataPanel(
    private val context: Context,
    private val webView: WebView,
    private val onRefreshPanel: () -> Unit
) {
    private data class SiteOrigin(
        val scheme: String,
        val host: String,
        val port: Int,
        val value: String
    )

    private data class OriginStorage(
        val site: SiteOrigin,
        val usage: Long,
        val quota: Long
    )

    private data class PageStorageStats(
        val localCount: Int = 0,
        val localBytes: Long = 0L,
        val sessionCount: Int = 0,
        val sessionBytes: Long = 0L
    )

    private data class CookieExpiry(
        val url: String,
        val value: String
    )

    private val selectedCategories = linkedSetOf<String>()
    private var siteOrigin: SiteOrigin? = null
    private var currentPageUrl = ""
    private var pageStats = PageStorageStats()
    private var originStorage = emptyList<OriginStorage>()
    private var relatedStorageOrigins = emptyList<OriginStorage>()
    private var cookieNames = emptyList<String>()
    private var includeSubdomains = false
    private var isLoading = false
    private var isClearing = false
    private var hasSnapshot = false
    private var generation = 0
    private var loadingParts = 0
    private var panelError: String? = null
    private var lastActionMessage: String? = null

    fun buildView(
        accent: Int,
        accent2: Int,
        textColor: Int,
        subColor: Int,
        rowColor: Int,
        dividerColor: Int,
        dangerColor: Int
    ): View {
        val currentUrl = currentPageUrl.takeIf { it.isNotBlank() } ?: webView.url.orEmpty()
        val currentScope = parseSiteOrigin(currentUrl)
        if (currentScope == null) {
            siteOrigin = null
            return emptyState(
                "No website is open",
                "Open an http or https page to manage its data.",
                accent,
                textColor,
                subColor
            )
        }
        if (siteOrigin?.value != currentScope.value) {
            resetForNewSite(currentScope, currentUrl)
        } else if (currentPageUrl != currentUrl) {
            currentPageUrl = currentUrl
            hasSnapshot = false
        }
        if (!hasSnapshot && !isLoading) refresh()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(), 9.dp(), 12.dp(), 7.dp())
        }

        val headingCard = panelCard(accent)
        val headingRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headingColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headingColumn.addView(TextView(context).apply {
            text = "Website Data"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
        })
        headingColumn.addView(TextView(context).apply {
            text = currentScope.value
            textSize = 10.5f
            setTextColor(subColor)
            setPadding(0, 3.dp(), 0, 0)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        headingRow.addView(headingColumn)
        headingRow.addView(pill(
            if (isLoading) "Loading…" else "Refresh",
            rowColor,
            accent2,
            accent,
            enabled = !isLoading && !isClearing
        ) { refresh() })
        headingCard.addView(headingRow)
        headingCard.addView(TextView(context).apply {
            text = "Scope is limited to this website origin. Other sites are never cleared."
            textSize = 10.5f
            setTextColor(subColor)
            setPadding(0, 8.dp(), 0, 0)
        })
        root.addView(headingCard)

        val usageCard = panelCard(accent2)
        val exactStorage = originStorage.firstOrNull { it.site.value == currentScope.value }
        val includedStorage = if (includeSubdomains) relatedStorageOrigins else emptyList()
        val totalBytes = (listOfNotNull(exactStorage) + includedStorage).sumOf { it.usage }
        val totalQuota = (listOfNotNull(exactStorage) + includedStorage).sumOf { it.quota }
        usageCard.addView(TextView(context).apply {
            text = if (includeSubdomains) "Storage in selected site origins" else "Storage for this origin"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
        })
        usageCard.addView(TextView(context).apply {
            text = if (!hasSnapshot) {
                "Checking website storage…"
            } else if (exactStorage == null && includedStorage.isEmpty()) {
                "No stored WebView data reported for this origin."
            } else {
                "${formatBytes(totalBytes)} used" +
                    if (totalQuota > 0L) " · ${formatBytes(totalQuota)} quota" else ""
            }
            textSize = 11f
            setTextColor(subColor)
            setPadding(0, 4.dp(), 0, 0)
        })
        usageCard.addView(TextView(context).apply {
            text = "Local storage: ${pageStats.localCount} items · approx. ${formatBytes(pageStats.localBytes)}"
            textSize = 10.5f
            setTextColor(subColor)
            setPadding(0, 9.dp(), 0, 0)
        })
        usageCard.addView(TextView(context).apply {
            text = "Session storage: ${pageStats.sessionCount} items · approx. ${formatBytes(pageStats.sessionBytes)}"
            textSize = 10.5f
            setTextColor(subColor)
            setPadding(0, 3.dp(), 0, 0)
        })
        if (includeSubdomains) {
            usageCard.addView(TextView(context).apply {
                text = "Including ${includedStorage.size} detected subdomain origin(s)."
                textSize = 10f
                setTextColor(accent2)
                setPadding(0, 7.dp(), 0, 0)
            })
        }
        root.addView(usageCard)

        val subdomainCard = panelCard(rowColor)
        val includeCheck = CheckBox(context).apply {
            text = "Include related subdomains"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            isChecked = includeSubdomains
            setOnClickListener {
                if (isChecked) {
                    isChecked = false
                    confirmIncludeSubdomains(currentScope)
                } else {
                    includeSubdomains = false
                    onRefreshPanel()
                }
            }
        }
        subdomainCard.addView(includeCheck)
        subdomainCard.addView(TextView(context).apply {
            text = "Subdomains are excluded by default. Confirmation expands WebStorage data only; cookie and local/session actions stay on this exact origin."
            textSize = 10f
            setTextColor(subColor)
            setPadding(3.dp(), 0, 3.dp(), 0)
        })
        root.addView(subdomainCard)

        val cookiesCard = panelCard(accent)
        val cookiesHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cookiesHeader.addView(TextView(context).apply {
            text = "Cookies"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        cookiesHeader.addView(TextView(context).apply {
            text = if (hasSnapshot) "${cookieNames.size} found" else "Checking…"
            textSize = 10.5f
            setTextColor(accent2)
        })
        cookiesCard.addView(cookiesHeader)
        cookiesCard.addView(TextView(context).apply {
            text = "Cookie values are never shown. Android WebView does not expose every cookie's domain or path, so shared or path-specific cookies may remain."
            textSize = 9.5f
            setTextColor(subColor)
            setPadding(0, 4.dp(), 0, 6.dp())
        })
        if (cookieNames.isEmpty()) {
            cookiesCard.addView(TextView(context).apply {
                text = if (hasSnapshot) "No cookies are visible to this page." else "Loading cookie names…"
                textSize = 10.5f
                setTextColor(subColor)
                setPadding(0, 3.dp(), 0, 2.dp())
            })
        } else {
            cookieNames.take(MAX_COOKIE_NAMES_SHOWN).forEach { cookieName ->
                val cookieRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 4.dp(), 0, 4.dp())
                }
                cookieRow.addView(TextView(context).apply {
                    text = cookieName.take(MAX_COOKIE_NAME_LENGTH)
                    textSize = 10.5f
                    setTextColor(textColor)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                cookieRow.addView(TextView(context).apply {
                    text = "Present · value hidden"
                    textSize = 9f
                    setTextColor(subColor)
                    setPadding(8.dp(), 0, 0, 0)
                })
                cookiesCard.addView(cookieRow)
            }
            if (cookieNames.size > MAX_COOKIE_NAMES_SHOWN) {
                cookiesCard.addView(TextView(context).apply {
                    text = "${cookieNames.size - MAX_COOKIE_NAMES_SHOWN} more cookie names not shown"
                    textSize = 9.5f
                    setTextColor(subColor)
                    setPadding(0, 4.dp(), 0, 0)
                })
            }
        }
        root.addView(cookiesCard)

        val categoriesCard = panelCard(rowColor)
        categoriesCard.addView(TextView(context).apply {
            text = "CLEAR CATEGORIES"
            textSize = 9.5f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(subColor)
            setPadding(2.dp(), 0, 0, 6.dp())
        })
        addCategory(
            categoriesCard, "cookies", "Cookies",
            "Cookies visible to the current page · values remain hidden",
            "${cookieNames.size} found",
            accent, accent2, textColor, subColor
        )
        addDivider(categoriesCard, dividerColor)
        addCategory(
            categoriesCard, "local", "Local storage",
            "Only this exact website origin",
            "${pageStats.localCount} items",
            accent, accent2, textColor, subColor
        )
        addDivider(categoriesCard, dividerColor)
        addCategory(
            categoriesCard, "session", "Session storage",
            "This origin in the current tab",
            "${pageStats.sessionCount} items",
            accent, accent2, textColor, subColor
        )
        addDivider(categoriesCard, dividerColor)
        addCategory(
            categoriesCard, "allStorage", "WebStorage data",
            "Origin-scoped storage reported by Android WebView; cookies and HTTP cache are separate",
            formatBytes(totalBytes),
            accent, accent2, textColor, subColor
        )
        categoriesCard.addView(TextView(context).apply {
            text = "The HTTP network cache is not included: Android only exposes a global cache clear, which this manager never uses."
            textSize = 9.5f
            setTextColor(subColor)
            setPadding(2.dp(), 8.dp(), 2.dp(), 2.dp())
        })
        root.addView(categoriesCard)

        val canClear = selectedCategories.isNotEmpty() && !isClearing && hasSnapshot
        root.addView(pill(
            if (isClearing) "Clearing selected data…" else "Clear selected categories",
            if (canClear) accent else rowColor,
            if (canClear) Color.WHITE else subColor,
            accent,
            enabled = canClear
        ) {
            confirmClearSelected(currentScope)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 42.dp()
            ).apply { topMargin = 2.dp(); bottomMargin = 10.dp() }
        })

        lastActionMessage?.let { message ->
            root.addView(TextView(context).apply {
                text = message
                textSize = 10f
                setTextColor(subColor)
                setPadding(3.dp(), 0, 3.dp(), 7.dp())
            })
        }
        panelError?.let { error ->
            root.addView(TextView(context).apply {
                text = error
                textSize = 10f
                setTextColor(dangerColor)
                setPadding(3.dp(), 2.dp(), 3.dp(), 7.dp())
            })
        }
        return root
    }

    fun onMainPageStarted(url: String) {
        val parsed = parseSiteOrigin(url)
        if (parsed?.value != siteOrigin?.value) {
            includeSubdomains = false
            selectedCategories.clear()
        } else {
            // Require a fresh selection after every navigation.
            selectedCategories.clear()
        }
        generation++
        siteOrigin = parsed
        currentPageUrl = url
        pageStats = PageStorageStats()
        originStorage = emptyList()
        relatedStorageOrigins = emptyList()
        cookieNames = emptyList()
        hasSnapshot = false
        isLoading = false
        panelError = null
        lastActionMessage = null
    }

    fun onMainPageFinished(url: String, isActive: Boolean) {
        val parsed = parseSiteOrigin(url)
        if (parsed?.value != siteOrigin?.value) {
            onMainPageStarted(url)
        } else {
            currentPageUrl = url
        }
        if (isActive && parsed != null) refresh()
    }

    fun onPanelHidden() {
        generation++
        isLoading = false
        includeSubdomains = false
        selectedCategories.clear()
        hasSnapshot = false
        pageStats = PageStorageStats()
        originStorage = emptyList()
        relatedStorageOrigins = emptyList()
        cookieNames = emptyList()
    }

    fun dispose() {
        generation++
        isLoading = false
    }

    private fun refresh() {
        val pageUrl = currentPageUrl.takeIf { it.isNotBlank() } ?: webView.url.orEmpty()
        val scope = parseSiteOrigin(pageUrl)
        if (scope == null) {
            panelError = "No http or https website is open."
            hasSnapshot = false
            onRefreshPanel()
            return
        }

        siteOrigin = scope
        currentPageUrl = pageUrl
        val requestGeneration = ++generation
        isLoading = true
        hasSnapshot = false
        panelError = null
        pageStats = PageStorageStats()
        originStorage = emptyList()
        relatedStorageOrigins = emptyList()
        cookieNames = readCookieNames(pageUrl)
        loadingParts = 2
        onRefreshPanel()

        try {
            WebStorage.getInstance().getOrigins { origins ->
                if (requestGeneration != generation) return@getOrigins
                try {
                    val records = origins.values.mapNotNull { rawOrigin ->
                        val origin = rawOrigin as? WebStorage.Origin
                            ?: throw IllegalStateException("Unexpected WebStorage origin record.")
                        val parsed = parseSiteOrigin(origin.origin) ?: return@mapNotNull null
                        OriginStorage(parsed, origin.usage, origin.quota)
                    }
                    originStorage = records.filter { it.site.value == scope.value }
                    relatedStorageOrigins = records
                        .filter { isChildOrigin(scope, it.site) }
                        .distinctBy { it.site.value }
                        .sortedBy { it.site.value }
                } catch (error: Exception) {
                    panelError = "Could not read this origin's WebView storage."
                }
                finishRefreshPart(requestGeneration)
            }
        } catch (error: Exception) {
            panelError = "Could not read this origin's WebView storage."
            finishRefreshPart(requestGeneration)
        }

        try {
            webView.evaluateJavascript(pageStatsScript(scope.value)) { rawResult ->
                if (requestGeneration != generation) return@evaluateJavascript
                try {
                    val result = JSONObject(rawResult ?: "{}")
                    if (result.optBoolean("available")) {
                        pageStats = PageStorageStats(
                            localCount = result.optInt("localCount"),
                            localBytes = result.optLong("localBytes"),
                            sessionCount = result.optInt("sessionCount"),
                            sessionBytes = result.optLong("sessionBytes")
                        )
                    } else {
                        panelError = "This page did not allow storage details to be read."
                    }
                } catch (_: Exception) {
                    panelError = "This page did not allow storage details to be read."
                }
                finishRefreshPart(requestGeneration)
            }
        } catch (_: RuntimeException) {
            panelError = "This page did not allow storage details to be read."
            finishRefreshPart(requestGeneration)
        }
    }

    private fun finishRefreshPart(requestGeneration: Int) {
        if (requestGeneration != generation) return
        loadingParts--
        if (loadingParts <= 0) {
            isLoading = false
            hasSnapshot = true
            onRefreshPanel()
        }
    }

    private fun confirmIncludeSubdomains(current: SiteOrigin) {
        val candidates = relatedStorageOrigins
            .filter { isChildOrigin(current, it.site) }
            .map { it.site.value }
            .distinct()
        val candidateText = if (candidates.isEmpty()) {
            "No related subdomain origins with stored data were detected. The current origin will remain the only target."
        } else {
            "Detected origins:\n" + candidates.take(MAX_SUBDOMAINS_IN_DIALOG).joinToString("\n") +
                if (candidates.size > MAX_SUBDOMAINS_IN_DIALOG) {
                    "\n…and ${candidates.size - MAX_SUBDOMAINS_IN_DIALOG} more"
                } else ""
        }
        AlertDialog.Builder(context)
            .setTitle("Include related subdomains?")
            .setMessage(
                "This expands the WebStorage data category from ${current.value} to the detected child subdomains below. " +
                    "Other domains will not be touched.\n\n$candidateText"
            )
            .setNegativeButton("Keep current site only", null)
            .setPositiveButton("Include listed origins") { _, _ ->
                includeSubdomains = candidates.isNotEmpty()
                if (includeSubdomains) {
                    lastActionMessage = "Subdomain scope enabled after confirmation."
                    refresh()
                } else {
                    lastActionMessage = "No related subdomain storage was detected; scope remains this origin only."
                    onRefreshPanel()
                }
            }
            .setOnDismissListener {
                // Refresh the checkbox after either explicit choice or dismissal.
                onRefreshPanel()
            }
            .show()
    }

    private fun confirmClearSelected(current: SiteOrigin) {
        val currentScope = parseSiteOrigin(webView.url)
        if (currentScope?.value != current.value) {
            lastActionMessage = "The open website changed. Refresh this panel before clearing anything."
            onRefreshPanel()
            return
        }
        val chosen = selectedCategories.toSet()
        if (chosen.isEmpty()) return

        val selectedLabels = buildList {
            if ("cookies" in chosen) add("Cookies visible to the current page")
            if ("local" in chosen) add("Local storage for ${current.value}")
            if ("session" in chosen) add("Session storage for ${current.value}")
            if ("allStorage" in chosen) {
                add("WebStorage data for ${targetOriginValues(current)}")
            }
        }
        val message = buildString {
            append("Clear only the selected data for this site?\n\n")
            append(selectedLabels.joinToString("\n"))
            append("\n\nCookie values are hidden. Some shared-domain or path-specific cookies may remain because WebView does not expose their scope.")
            if (includeSubdomains && "allStorage" in chosen) {
                append("\n\nRelated subdomain origins were explicitly included.")
            }
        }
        AlertDialog.Builder(context)
            .setTitle("Clear selected website data?")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear selected") { _, _ ->
                clearSelected(current, chosen)
            }
            .show()
    }

    private fun clearSelected(current: SiteOrigin, chosen: Set<String>) {
        val liveScope = parseSiteOrigin(webView.url)
        if (liveScope?.value != current.value) {
            lastActionMessage = "The website changed before clearing began. Nothing was cleared."
            onRefreshPanel()
            return
        }
        if (isClearing) return
        isClearing = true
        panelError = null
        lastActionMessage = null
        onRefreshPanel()

        val clearWebStorage = "allStorage" in chosen
        var storageFailures = 0
        if (clearWebStorage) {
            targetOriginValues(current).forEach { origin ->
                try {
                    WebStorage.getInstance().deleteOrigin(origin)
                } catch (_: Exception) {
                    storageFailures++
                }
            }
        }

        val clearLocal = "local" in chosen
        val clearSession = "session" in chosen
        val cookiesRequested = "cookies" in chosen
        val cookieRequests = if (cookiesRequested) {
            cookieExpiryRequests(current, currentPageUrl)
        } else {
            emptyList()
        }
        var pending = cookieRequests.size + if (clearLocal || clearSession) 1 else 0
        var cookieFailures = 0

        fun completeOne() {
            pending--
            if (pending <= 0) finishClear(cookieFailures, storageFailures, cookiesRequested)
        }

        if (clearLocal || clearSession) {
            val script = clearPageStorageScript(
                expectedOrigin = current.value,
                clearLocal = clearLocal,
                clearSession = clearSession
            )
            try {
                webView.evaluateJavascript(script) { result ->
                    val cleared = try {
                        JSONObject(result ?: "{}").optBoolean("cleared", false)
                    } catch (_: Exception) {
                        false
                    }
                    if (!cleared) storageFailures++
                    completeOne()
                }
            } catch (_: RuntimeException) {
                storageFailures++
                completeOne()
            }
        }

        if (cookieRequests.isNotEmpty()) {
            val cookieManager = CookieManager.getInstance()
            cookieRequests.forEach { request ->
                try {
                    cookieManager.setCookie(request.url, request.value) { success ->
                        if (success != true) cookieFailures++
                        completeOne()
                    }
                } catch (_: RuntimeException) {
                    cookieFailures++
                    completeOne()
                }
            }
        }

        if (pending == 0) finishClear(cookieFailures, storageFailures, cookiesRequested)
    }

    private fun finishClear(
        cookieFailures: Int,
        storageFailures: Int,
        cookiesRequested: Boolean
    ) {
        if (!isClearing) return
        CookieManager.getInstance().flush()
        isClearing = false
        selectedCategories.clear()
        val remainingCookies = if (cookiesRequested) readCookieNames(currentPageUrl).size else 0
        lastActionMessage = when {
            remainingCookies > 0 ->
                "$remainingCookies cookie name(s) remain visible. WebView hides their domain/path details; no global clearing was used."
            cookieFailures > 0 || storageFailures > 0 ->
                "Some selected data could not be cleared. Shared/path-specific cookies may remain."
            else -> "Selected data clear was requested for this site. Reload the page if it still appears signed in."
        }
        refresh()
    }

    private fun cookieExpiryRequests(
        current: SiteOrigin,
        pageUrl: String
    ): List<CookieExpiry> {
        val requests = linkedSetOf<CookieExpiry>()
        val names = readCookieNames(pageUrl)
        val paths = cookiePaths(pageUrl)
        val isSecure = current.scheme == "https"
        val cookieUrl = "${current.value}/"
        names.forEach { name ->
            paths.forEach { path ->
                val safePath = path.replace(";", "%3B").replace("\r", "").replace("\n", "")
                val secureAttribute = if (isSecure) "; Secure" else ""
                requests.add(CookieExpiry(
                    cookieUrl,
                    "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=$safePath$secureAttribute"
                ))
            }
        }
        return requests.toList()
    }

    private fun cookiePaths(pageUrl: String): List<String> {
        val rawPath = try {
            Uri.parse(pageUrl).encodedPath.orEmpty()
        } catch (_: RuntimeException) {
            ""
        }
        val paths = linkedSetOf("/")
        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        for (length in 1..segments.size) {
            paths.add("/" + segments.take(length).joinToString("/"))
        }
        rawPath.takeIf { it.startsWith("/") }?.let(paths::add)
        return paths.toList()
    }

    private fun targetOriginValues(current: SiteOrigin): List<String> {
        val targets = linkedSetOf(current.value)
        if (includeSubdomains) {
            relatedStorageOrigins
                .filter { isChildOrigin(current, it.site) }
                .forEach { targets.add(it.site.value) }
        }
        return targets.toList()
    }

    private fun readCookieNames(url: String): List<String> {
        val raw = try {
            CookieManager.getInstance().getCookie(url).orEmpty()
        } catch (_: RuntimeException) {
            ""
        }
        return parseCookieNames(raw)
    }

    private fun parseCookieNames(header: String): List<String> =
        header.split(';')
            .mapNotNull { pair ->
                val name = pair.substringBefore('=', "").trim()
                name.takeIf { it.isNotBlank() && isCookieName(name) }
            }
            .distinct()
            .sorted()

    private fun isCookieName(name: String): Boolean =
        name.all { char ->
            char.isLetterOrDigit() || char in "!#$%&'*+-.^_`|~"
        }

    private fun addCategory(
        parent: LinearLayout,
        id: String,
        title: String,
        subtitle: String,
        status: String,
        accent: Int,
        accent2: Int,
        textColor: Int,
        subColor: Int
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8.dp(), 0, 8.dp())
        }
        val check = CheckBox(context).apply {
            isChecked = id in selectedCategories
            buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnCheckedChangeListener { _, checked ->
                if (checked) selectedCategories.add(id) else selectedCategories.remove(id)
                onRefreshPanel()
            }
        }
        row.addView(check)
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { check.isChecked = !check.isChecked }
        }
        labels.addView(TextView(context).apply {
            text = title
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
        })
        labels.addView(TextView(context).apply {
            text = subtitle
            textSize = 9.5f
            setTextColor(subColor)
            setPadding(0, 2.dp(), 0, 0)
            maxLines = 2
        })
        row.addView(labels)
        row.addView(TextView(context).apply {
            text = status
            textSize = 9.5f
            setTextColor(accent2)
            setPadding(5.dp(), 0, 0, 0)
            maxLines = 1
        })
        parent.addView(row)
    }

    private fun addDivider(parent: LinearLayout, color: Int) {
        parent.addView(View(context).apply {
            setBackgroundColor(color)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1
            )
        })
    }

    private fun emptyState(
        title: String,
        detail: String,
        accent: Int,
        textColor: Int,
        subColor: Int
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16.dp(), 14.dp(), 16.dp(), 14.dp())
        background = panelBackground(accent)
        addView(TextView(context).apply {
            text = title
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
        })
        addView(TextView(context).apply {
            text = detail
            textSize = 11f
            setTextColor(subColor)
            setPadding(0, 5.dp(), 0, 0)
        })
    }

    private fun panelCard(accent: Int): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(12.dp(), 11.dp(), 12.dp(), 11.dp())
        background = panelBackground(accent)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 9.dp() }
    }

    private fun panelBackground(accent: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#292653"), Color.parseColor("#211E45"))
        ).apply {
            cornerRadius = 16.dp().toFloat()
            setStroke(1.dp(), Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }

    private fun pill(
        label: String,
        backgroundColor: Int,
        foregroundColor: Int,
        accent: Int,
        enabled: Boolean = true,
        action: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        textSize = 10.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(foregroundColor)
        setPadding(11.dp(), 7.dp(), 11.dp(), 7.dp())
        background = GradientDrawable().apply {
            cornerRadius = 17.dp().toFloat()
            setColor(backgroundColor)
            setStroke(1.dp(), Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.6f
        setOnClickListener { if (isEnabled) action() }
    }

    private fun resetForNewSite(scope: SiteOrigin, url: String) {
        generation++
        siteOrigin = scope
        currentPageUrl = url
        pageStats = PageStorageStats()
        originStorage = emptyList()
        relatedStorageOrigins = emptyList()
        cookieNames = emptyList()
        includeSubdomains = false
        selectedCategories.clear()
        isLoading = false
        hasSnapshot = false
        panelError = null
        lastActionMessage = null
    }

    private fun isChildOrigin(parent: SiteOrigin, candidate: SiteOrigin): Boolean =
        candidate.scheme == parent.scheme &&
            candidate.port == parent.port &&
            candidate.host != parent.host &&
            candidate.host.endsWith(".${parent.host}")

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun Int.dp(): Int =
        (this * context.resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val MAX_COOKIE_NAMES_SHOWN = 50
        private const val MAX_COOKIE_NAME_LENGTH = 72
        private const val MAX_SUBDOMAINS_IN_DIALOG = 12

        fun originForUrl(url: String?): String? = parseSiteOrigin(url)?.value

        private fun parseSiteOrigin(rawUrl: String?): SiteOrigin? {
            if (rawUrl.isNullOrBlank()) return null
            return try {
                val uri = Uri.parse(rawUrl)
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
                if (scheme != "http" && scheme != "https") return null
                val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
                if (host.isBlank()) return null
                val port = uri.port.takeUnless {
                    (scheme == "https" && it == 443) || (scheme == "http" && it == 80)
                } ?: -1
                val hostForOrigin = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
                val value = "$scheme://$hostForOrigin" + if (port >= 0) ":$port" else ""
                SiteOrigin(scheme, host, port, value)
            } catch (_: RuntimeException) {
                null
            }
        }

        private fun pageStatsScript(expectedOrigin: String): String =
            """
            (function(expectedOrigin) {
              if (location.origin !== expectedOrigin) return {available:false};
              function measure(storage) {
                try {
                  var count = storage.length, bytes = 0;
                  for (var i = 0; i < count; i++) {
                    var key = storage.key(i) || '';
                    var value = storage.getItem(key) || '';
                    bytes += (key.length + value.length) * 2;
                  }
                  return {available:true, count:count, bytes:bytes};
                } catch (_) { return {available:false, count:0, bytes:0}; }
              }
              var local = measure(window.localStorage);
              var session = measure(window.sessionStorage);
              if (!local.available || !session.available) return {available:false};
              return {
                available:true,
                localCount:local.count,
                localBytes:local.bytes,
                sessionCount:session.count,
                sessionBytes:session.bytes
              };
            })(${JSONObject.quote(expectedOrigin)})
            """.trimIndent()

        private fun clearPageStorageScript(
            expectedOrigin: String,
            clearLocal: Boolean,
            clearSession: Boolean
        ): String =
            """
            (function(expectedOrigin) {
              if (location.origin !== expectedOrigin) return {cleared:false};
              var cleared = true;
              try { if ($clearLocal) window.localStorage.clear(); } catch (_) { cleared = false; }
              try { if ($clearSession) window.sessionStorage.clear(); } catch (_) { cleared = false; }
              return {cleared:cleared};
            })(${JSONObject.quote(expectedOrigin)})
            """.trimIndent()
    }
}

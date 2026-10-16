package com.pwlive.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * A lightweight Adblock Plus filter-list reader for the app's WebView.
 *
 * WebView does not expose Brave's browser-core filtering API. This engine
 * applies the network and cosmetic rules that can be safely evaluated from
 * shouldInterceptRequest and page-level CSS injection.
 */
internal class AdBlockEngine(
    context: Context,
    private val onRulesUpdated: () -> Unit
) {
    enum class ResourceType {
        DOCUMENT, SUBDOCUMENT, SCRIPT, STYLESHEET, IMAGE, FONT, MEDIA,
        XMLHTTPREQUEST, OBJECT, WEBSOCKET, OTHER
    }

    private data class DomainOptions(
        val included: List<String>,
        val excluded: List<String>
    )

    private data class FilterRule(
        val rawPattern: String,
        val exception: Boolean,
        val important: Boolean,
        val hostAnchor: String?,
        val hostTail: Regex?,
        val matcher: Regex?,
        val needle: String?,
        val signature: String,
        val badFilter: Boolean,
        val matchCase: Boolean,
        val includedTypes: Set<ResourceType>,
        val excludedTypes: Set<ResourceType>,
        val domainOptions: DomainOptions?,
        val thirdParty: Boolean?
    )

    private data class CosmeticRule(
        val includedDomains: List<String>,
        val excludedDomains: List<String>,
        val selector: String,
        val exception: Boolean
    )

    private data class Snapshot(
        val hostRules: Map<String, List<FilterRule>> = emptyMap(),
        val genericRulesByTrigram: Map<String, List<FilterRule>> = emptyMap(),
        val shortGenericRules: List<FilterRule> = emptyList(),
        val genericCosmeticRules: List<CosmeticRule> = emptyList(),
        val cosmeticRulesByDomain: Map<String, List<CosmeticRule>> = emptyMap(),
        val ruleCount: Int = 0
    )

    private val appContext = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PW-AdBlockLists").apply { isDaemon = true }
    }
    private val updating = AtomicBoolean(false)
    private val preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val listDirectory = File(appContext.filesDir, "adblock-filters")
    private val lists = listOf(
        FilterList("easylist.txt", "https://easylist.to/easylist/easylist.txt"),
        FilterList("easyprivacy.txt", "https://easylist.to/easylist/easyprivacy.txt"),
        FilterList("adguard-base.txt", "https://filters.adtidy.org/extension/firefox/filters/2.txt"),
        FilterList(
            "peter-lowe-adservers.txt",
            "https://pgl.yoyo.org/as/serverlist.php?hostformat=adblockplus"
        ),
        FilterList(
            "adguard-mobile-ads.txt",
            "https://filters.adtidy.org/extension/ublock/filters/11.txt"
        )
    )

    @Volatile
    private var snapshot = Snapshot()

    val ruleCount: Int
        get() = snapshot.ruleCount

    init {
        worker.execute {
            loadCachedLists()
            refreshListsIfStale()
        }
    }

    /**
     * Returns true/false for a matching block/allow rule, or null if no
     * community-list rule matched (the caller may then use its legacy rules).
     */
    fun evaluate(
        url: String,
        host: String,
        firstPartyUrl: String,
        resourceType: ResourceType
    ): Boolean? {
        val normalizedHost = normalizeHost(host)
        if (normalizedHost.isEmpty()) return null

        val rules = snapshot
        val candidates = LinkedHashSet<FilterRule>()
        var domain = normalizedHost
        while (domain.isNotEmpty()) {
            rules.hostRules[domain]?.let(candidates::addAll)
            val dot = domain.indexOf('.')
            if (dot < 0) break
            domain = domain.substring(dot + 1)
        }

        val normalizedUrl = url.lowercase(Locale.ROOT)
        val grams = HashSet<String>()
        if (normalizedUrl.length >= TRIGRAM_SIZE) {
            for (index in 0..normalizedUrl.length - TRIGRAM_SIZE) {
                grams.add(normalizedUrl.substring(index, index + TRIGRAM_SIZE))
            }
        }
        for (gram in grams) rules.genericRulesByTrigram[gram]?.let(candidates::addAll)
        candidates.addAll(rules.shortGenericRules)

        val firstPartyHost = try {
            normalizeHost(Uri.parse(firstPartyUrl).host.orEmpty())
        } catch (_: Exception) {
            ""
        }
        var ordinaryBlock = false
        var importantBlock = false
        var allowed = false

        for (rule in candidates) {
            if (!matches(rule, url, normalizedHost, firstPartyHost, resourceType)) continue
            if (rule.exception) {
                allowed = true
            } else if (rule.important) {
                importantBlock = true
            } else {
                ordinaryBlock = true
            }
        }

        return when {
            importantBlock -> true
            allowed -> false
            ordinaryBlock -> true
            else -> null
        }
    }

    fun cosmeticSelectorsFor(pageUrl: String): List<String> {
        val host = try {
            normalizeHost(Uri.parse(pageUrl).host.orEmpty())
        } catch (_: Exception) {
            ""
        }
        if (host.isEmpty()) return emptyList()

        val rules = snapshot
        val matchingCandidates = LinkedHashSet<CosmeticRule>()
        matchingCandidates.addAll(rules.genericCosmeticRules)
        var domain = host
        while (domain.isNotEmpty()) {
            rules.cosmeticRulesByDomain[domain]?.let(matchingCandidates::addAll)
            val dot = domain.indexOf('.')
            if (dot < 0) break
            domain = domain.substring(dot + 1)
        }

        val matching = ArrayList<CosmeticRule>()
        for (rule in matchingCandidates) {
            val applies = rule.includedDomains.isEmpty() ||
                rule.includedDomains.any { domainMatches(host, it) }
            val excluded = rule.excludedDomains.any { domainMatches(host, it) }
            if (applies && !excluded) matching.add(rule)
        }

        val exceptions = matching.asSequence()
            .filter { it.exception }
            .map { it.selector }
            .toHashSet()

        return matching.asSequence()
            .filterNot { it.exception || it.selector in exceptions }
            .map { it.selector }
            .distinct()
            .take(MAX_COSMETIC_SELECTORS)
            .toList()
    }

    fun refreshListsIfStale() {
        if (!updating.compareAndSet(false, true)) return
        worker.execute {
            try {
                listDirectory.mkdirs()
                val now = System.currentTimeMillis()
                var downloadedAny = false
                for (list in lists) {
                    val target = File(listDirectory, list.filename)
                    val updateKey = "$KEY_LIST_LAST_UPDATE_PREFIX${list.filename}"
                    val priorUpdate = preferences.getLong(updateKey, 0L)
                    if (target.isFile && now - priorUpdate < REFRESH_INTERVAL_MS) continue

                    try {
                        val content = downloadList(list.url)
                        if (content.length < MIN_FILTER_LIST_CHARS) continue
                        writeAtomically(target, content)
                        preferences.edit().putLong(updateKey, now).apply()
                        downloadedAny = true
                    } catch (_: Exception) {
                        // Keep the last successfully downloaded copy of this list.
                    }
                }
                if (downloadedAny) {
                    loadCachedLists()
                }
            } finally {
                updating.set(false)
            }
        }
    }

    private fun loadCachedLists() {
        val contents = lists.mapNotNull { list ->
            File(listDirectory, list.filename).takeIf { it.isFile }?.let { file ->
                try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    null
                }
            }
        }
        if (contents.isNotEmpty()) {
            snapshot = compile(contents)
            onRulesUpdated()
        }
    }

    private fun downloadList(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "text/plain,*/*;q=0.8")
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Filter list HTTP ${connection.responseCode}")
            }
            val output = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                var total = 0
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_FILTER_LIST_CHARS) {
                        throw IllegalStateException("Filter list exceeded size limit")
                    }
                    output.append(buffer, 0, count)
                }
            }
            return output.toString()
        } finally {
            connection.disconnect()
        }
    }

    private fun writeAtomically(file: File, content: String) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(content, Charsets.UTF_8)
        if (!temporary.renameTo(file)) {
            temporary.copyTo(file, overwrite = true)
            temporary.delete()
        }
    }

    private fun compile(contents: List<String>): Snapshot {
        val hostRules = HashMap<String, MutableList<FilterRule>>()
        val genericByTrigram = HashMap<String, MutableList<FilterRule>>()
        val shortGenericRules = ArrayList<FilterRule>()
        val cosmeticRules = ArrayList<CosmeticRule>()
        val parsedNetworkRules = ArrayList<FilterRule>()
        var count = 0

        for (content in contents) {
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("!") || line.startsWith("[Adblock")) continue
                val cosmetic = parseCosmeticRule(line)
                if (cosmetic != null) {
                    cosmeticRules.addAll(cosmetic)
                    count += cosmetic.size
                    continue
                }
                val rule = parseNetworkRule(line) ?: continue
                parsedNetworkRules.add(rule)
            }
        }

        val disabledRules = parsedNetworkRules.asSequence()
            .filter { it.badFilter }
            .map { it.signature }
            .toHashSet()
        for (rule in parsedNetworkRules) {
            if (rule.badFilter || rule.signature in disabledRules) continue
            count++
            val anchor = rule.hostAnchor
            if (anchor != null) {
                hostRules.getOrPut(anchor) { ArrayList() }.add(rule)
            } else {
                val needle = rule.needle
                if (needle == null || needle.length < TRIGRAM_SIZE) {
                    shortGenericRules.add(rule)
                } else {
                    // A matching URL must contain this trigram because it is
                    // selected from the rule's longest literal segment.
                    val gramOffset = (needle.length - TRIGRAM_SIZE) / 2
                    val gram = needle.substring(gramOffset, gramOffset + TRIGRAM_SIZE)
                    genericByTrigram.getOrPut(gram) { ArrayList() }.add(rule)
                }
            }
        }

        val genericCosmeticRules = ArrayList<CosmeticRule>()
        val cosmeticsByDomain = HashMap<String, MutableList<CosmeticRule>>()
        for (rule in cosmeticRules) {
            if (rule.includedDomains.isEmpty()) {
                genericCosmeticRules.add(rule)
            } else {
                rule.includedDomains.forEach { includedDomain ->
                    val normalizedDomain = normalizeHost(includedDomain)
                    if (normalizedDomain.isNotEmpty()) {
                        cosmeticsByDomain.getOrPut(normalizedDomain) { ArrayList() }.add(rule)
                    }
                }
            }
        }

        return Snapshot(
            hostRules = hostRules.mapValues { it.value.toList() },
            genericRulesByTrigram = genericByTrigram.mapValues { it.value.distinct() },
            shortGenericRules = shortGenericRules.toList(),
            genericCosmeticRules = genericCosmeticRules.toList(),
            cosmeticRulesByDomain = cosmeticsByDomain.mapValues { it.value.distinct() },
            ruleCount = count
        )
    }

    private fun parseNetworkRule(line: String): FilterRule? {
        if (line.startsWith("#") || line.startsWith("@@#")) return null
        val exceptionPrefixLength = if (line.startsWith("@@")) 2 else 0
        val possiblePattern = line.substring(exceptionPrefixLength)
        val regexEnd = if (possiblePattern.startsWith("/")) possiblePattern.lastIndexOf('/') else -1
        val lastDollar = line.lastIndexOf('$')
        val optionIndex = when {
            regexEnd >= 0 && lastDollar > exceptionPrefixLength + regexEnd -> lastDollar
            regexEnd >= 0 -> -1
            else -> lastDollar
        }
        val patternWithException = if (optionIndex >= 0) line.substring(0, optionIndex) else line
        val options = if (optionIndex >= 0) line.substring(optionIndex + 1) else ""
        if (patternWithException.isBlank()) return null

        val exception = patternWithException.startsWith("@@")
        val pattern = if (exception) patternWithException.substring(2) else patternWithException
        if (pattern.isEmpty()) return null
        val optionParts = options.split(',')
        val includedTypes = HashSet<ResourceType>()
        val excludedTypes = HashSet<ResourceType>()
        var hasPositiveType = false
        var domainOptions: DomainOptions? = null
        var thirdParty: Boolean? = null
        var important = false
        var badFilter = false
        var matchCase = false
        var unsupportedOption = false

        for (rawOption in optionParts) {
            val option = rawOption.trim().lowercase(Locale.ROOT)
            when {
                option == "important" -> important = true
                option == "badfilter" -> badFilter = true
                option == "match-case" -> matchCase = true
                option == "third-party" || option == "3p" || option == "~1p" -> thirdParty = true
                option == "~third-party" || option == "~3p" || option == "1p" -> thirdParty = false
                option.startsWith("domain=") -> {
                    val included = ArrayList<String>()
                    val excluded = ArrayList<String>()
                    for (item in option.substringAfter('=').split('|')) {
                        val value = item.trim().removePrefix("~").trim('.')
                        if (value.isBlank()) continue
                        if (item.trim().startsWith("~")) excluded.add(value) else included.add(value)
                    }
                    domainOptions = DomainOptions(included, excluded)
                }
                option.startsWith("~") && resourceType(option.drop(1)) != null ->
                    excludedTypes.add(resourceType(option.drop(1))!!)
                resourceType(option) != null -> {
                    hasPositiveType = true
                    includedTypes.add(resourceType(option)!!)
                }
                option.isEmpty() || option == "all" || option == "collapse" || option == "empty" -> Unit
                else -> unsupportedOption = true
            }
        }
        // Do not misapply modifiers this engine cannot implement (for example
        // redirect, removeparam, popup, or cosmetic-only exceptions) as simple
        // request blocks. Skipping is safer than breaking a site's own assets.
        if (unsupportedOption) return null

        val hostAnchor = extractHostAnchor(pattern)
        val tail = if (hostAnchor != null) {
            val anchorEnd = pattern.indexOfAny(charArrayOf('^', '*', '|', '/', '?', '#'), startIndex = 2)
            pattern.substring(if (anchorEnd < 0) pattern.length else anchorEnd)
        } else {
            ""
        }
        val hostTail = if (hostAnchor != null && tail.isNotEmpty()) {
            compileAbpPattern(tail, anchorAtStart = true, anchorAtEnd = false, matchCase = matchCase)
        } else {
            null
        }
        val matcher = if (hostAnchor == null) {
            compileAbpPattern(
                pattern,
                anchorAtStart = pattern.startsWith("|"),
                anchorAtEnd = pattern.endsWith("|"),
                matchCase = matchCase
            )
        } else {
            null
        }
        val isRegexPattern = pattern.length >= 2 && pattern.startsWith("/") && pattern.endsWith("/")
        val needle = if (hostAnchor == null && !isRegexPattern) longestLiteral(pattern) else null
        val signature = buildString {
            append(pattern)
            append('|')
            append(exception)
            append('|')
            append(optionParts.asSequence()
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it != "badfilter" }
                .sorted()
                .joinToString(","))
        }

        return FilterRule(
            rawPattern = pattern,
            exception = exception,
            important = important,
            hostAnchor = hostAnchor,
            hostTail = hostTail,
            matcher = matcher,
            needle = needle,
            signature = signature,
            badFilter = badFilter,
            matchCase = matchCase,
            includedTypes = if (hasPositiveType) includedTypes else emptySet(),
            excludedTypes = excludedTypes,
            domainOptions = domainOptions,
            thirdParty = thirdParty
        )
    }

    private fun parseCosmeticRule(line: String): List<CosmeticRule>? {
        val markers = listOf("##", "#@#", "#?#")
        val marker = markers.mapNotNull { candidate ->
            line.indexOf(candidate).takeIf { it >= 0 }?.let { it to candidate }
        }.minByOrNull { it.first } ?: return null

        val domainText = line.substring(0, marker.first)
        val selectorText = line.substring(marker.first + marker.second.length).trim()
        if (selectorText.isEmpty() || selectorText.length > MAX_SELECTOR_LENGTH) return emptyList()
        // :has-text(), :contains() and procedural operators are not CSS selectors.
        if (":has-text(" in selectorText || ":contains(" in selectorText || "xpath(" in selectorText) {
            return emptyList()
        }

        val selectors = splitCssSelectorList(selectorText)
            .filter { selector ->
                selector.isNotBlank() &&
                    selector.length <= MAX_SELECTOR_LENGTH &&
                    '{' !in selector && '}' !in selector &&
                    ';' !in selector && '\n' !in selector && '\r' !in selector
            }
            .take(MAX_SELECTORS_PER_RULE)
        if (selectors.isEmpty()) return emptyList()

        val domains = domainText.split(',').map { it.trim().lowercase(Locale.ROOT) }
        val included = domains.filter { it.isNotEmpty() && !it.startsWith("~") }
        val excluded = domains.filter { it.startsWith("~") }
            .map { it.drop(1).trim().trim('.') }
            .filter { it.isNotEmpty() }
        val isException = marker.second == "#@#"
        return selectors.map { selector ->
            CosmeticRule(included, excluded, selector, isException)
        }
    }

    private fun matches(
        rule: FilterRule,
        url: String,
        host: String,
        firstPartyHost: String,
        type: ResourceType
    ): Boolean {
        if (rule.includedTypes.isNotEmpty() && type !in rule.includedTypes) return false
        if (type in rule.excludedTypes) return false

        val domains = rule.domainOptions
        if (domains != null) {
            if (domains.excluded.any { domainMatches(firstPartyHost, it) }) return false
            if (domains.included.isNotEmpty() &&
                domains.included.none { domainMatches(firstPartyHost, it) }) return false
        }
        if (rule.thirdParty != null && firstPartyHost.isNotEmpty()) {
            val isThirdParty = !sameSite(host, firstPartyHost)
            if (isThirdParty != rule.thirdParty) return false
        }

        if (rule.hostAnchor != null) {
            if (!domainMatches(host, rule.hostAnchor)) return false
            if (rule.hostTail == null) return true
            val uri = try {
                Uri.parse(url)
            } catch (_: Exception) {
                return false
            }
            val pathAndQuery = buildString {
                val path = uri.encodedPath.orEmpty()
                append(if (rule.matchCase) path else path.lowercase(Locale.ROOT))
                uri.encodedQuery?.let {
                    append('?')
                    append(if (rule.matchCase) it else it.lowercase(Locale.ROOT))
                }
            }
            return rule.hostTail.containsMatchIn(pathAndQuery)
        }
        return rule.matcher?.containsMatchIn(url) == true
    }

    private fun extractHostAnchor(pattern: String): String? {
        if (!pattern.startsWith("||")) return null
        val end = pattern.indexOfAny(charArrayOf('^', '*', '|', '/', '?', '#'), startIndex = 2)
        val host = pattern.substring(2, if (end < 0) pattern.length else end)
            .trimEnd('.')
            .lowercase(Locale.ROOT)
        if (host.isEmpty() || host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        return host
    }

    private fun compileAbpPattern(
        source: String,
        anchorAtStart: Boolean,
        anchorAtEnd: Boolean,
        matchCase: Boolean = false
    ): Regex? {
        if (source.length >= 2 && source.startsWith("/") && source.endsWith("/")) {
            return try {
                Pattern.compile(
                    source.substring(1, source.length - 1),
                    if (matchCase) 0 else Pattern.CASE_INSENSITIVE
                ).toRegex()
            } catch (_: Exception) {
                null
            }
        }
        var pattern = source
        if (anchorAtStart && pattern.startsWith("|")) pattern = pattern.drop(1)
        if (anchorAtEnd && pattern.endsWith("|")) pattern = pattern.dropLast(1)
        val regex = StringBuilder()
        if (anchorAtStart) regex.append('^')
        var index = 0
        while (index < pattern.length) {
            when (val char = pattern[index]) {
                '*' -> regex.append(".*")
                '^' -> regex.append("(?:[^a-zA-Z0-9_.%-]|$)")
                '|' -> regex.append("\\|")
                else -> {
                    if (char in "\\.[]{}()+?$^") regex.append('\\')
                    regex.append(char)
                }
            }
            index++
        }
        if (anchorAtEnd) regex.append('$')
        return try {
            Pattern.compile(
                regex.toString(),
                if (matchCase) 0 else Pattern.CASE_INSENSITIVE
            ).toRegex()
        } catch (_: Exception) {
            null
        }
    }

    private fun longestLiteral(pattern: String): String? {
        val chunks = pattern.split(Regex("[*^|/\\\\?:=&%#@!+()\\[\\]{}$.,_'\"\\s-]+"))
        return chunks.maxByOrNull { it.length }?.takeIf { it.length >= TRIGRAM_SIZE }
            ?.lowercase(Locale.ROOT)
    }

    private fun splitCssSelectorList(value: String): List<String> {
        val result = ArrayList<String>()
        var start = 0
        var parentheses = 0
        var brackets = 0
        var quote: Char? = null
        var escaped = false
        for (index in value.indices) {
            val char = value[index]
            if (escaped) {
                escaped = false
                continue
            }
            if (char == '\\') {
                escaped = true
                continue
            }
            if (quote != null) {
                if (char == quote) quote = null
                continue
            }
            when (char) {
                '"', '\'' -> quote = char
                '(' -> parentheses++
                ')' -> parentheses = (parentheses - 1).coerceAtLeast(0)
                '[' -> brackets++
                ']' -> brackets = (brackets - 1).coerceAtLeast(0)
                ',' -> if (parentheses == 0 && brackets == 0) {
                    result.add(value.substring(start, index).trim())
                    start = index + 1
                }
            }
        }
        result.add(value.substring(start).trim())
        return result
    }

    private fun resourceType(value: String): ResourceType? = when (value) {
        "document" -> ResourceType.DOCUMENT
        "subdocument" -> ResourceType.SUBDOCUMENT
        "script" -> ResourceType.SCRIPT
        "stylesheet" -> ResourceType.STYLESHEET
        "image" -> ResourceType.IMAGE
        "font" -> ResourceType.FONT
        "media" -> ResourceType.MEDIA
        "xmlhttprequest", "xhr" -> ResourceType.XMLHTTPREQUEST
        "object" -> ResourceType.OBJECT
        "websocket" -> ResourceType.WEBSOCKET
        "other", "ping", "beacon" -> ResourceType.OTHER
        else -> null
    }

    private fun domainMatches(host: String, domain: String): Boolean {
        val normalizedDomain = normalizeHost(domain)
        return host == normalizedDomain || host.endsWith(".$normalizedDomain")
    }

    private fun sameSite(first: String, second: String): Boolean {
        if (first == second) return true
        return registrableDomain(first) == registrableDomain(second)
    }

    private fun registrableDomain(host: String): String {
        val labels = host.split('.')
        if (labels.size < 2) return host
        val commonMultiLabelSuffixes = setOf(
            "ac.in", "co.in", "firm.in", "gen.in", "ind.in", "net.in", "org.in",
            "co.uk", "org.uk", "ac.uk", "gov.uk", "sch.uk",
            "com.au", "net.au", "org.au", "edu.au", "gov.au",
            "co.nz", "org.nz", "net.nz", "ac.nz", "govt.nz",
            "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
            "com.br", "net.br", "org.br", "com.cn", "net.cn", "org.cn",
            "com.sg", "com.my", "com.tr", "com.mx", "com.ar", "co.za"
        )
        val lastTwo = labels.takeLast(2).joinToString(".")
        val domainLength = if (lastTwo in commonMultiLabelSuffixes) 3 else 2
        return labels.takeLast(domainLength.coerceAtMost(labels.size)).joinToString(".")
    }

    private fun normalizeHost(host: String): String =
        host.lowercase(Locale.ROOT).trim().trimEnd('.')

    private companion object {
        private const val PREFS = "pw_adblock_filters"
        private const val KEY_LIST_LAST_UPDATE_PREFIX = "last_successful_update_"
        private const val REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MIN_FILTER_LIST_CHARS = 2_000
        private const val MAX_FILTER_LIST_CHARS = 8 * 1024 * 1024
        private const val TRIGRAM_SIZE = 3
        private const val MAX_COSMETIC_SELECTORS = 2_500
        private const val MAX_SELECTORS_PER_RULE = 200
        private const val MAX_SELECTOR_LENGTH = 1_200
        private const val USER_AGENT = "PWLive/1.0 (Android; WebView filter-list updater)"
    }

    private data class FilterList(val filename: String, val url: String)
}
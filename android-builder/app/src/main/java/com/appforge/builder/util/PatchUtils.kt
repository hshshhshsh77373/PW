package com.appforge.builder.util

/**
 * Replicates the exact patching logic from the web app (server.mjs / index.html).
 * All target source files are patched the same way as the web interface.
 */
object PatchUtils {

    // ── File paths in the target repo (shakti-shakti/PW) ─────────────────────
    const val PATH_MAIN_ACTIVITY    = "app/src/main/java/com/pwlive/app/MainActivity.kt"
    const val PATH_DOWNLOAD_SERVICE = "app/src/main/java/com/pwlive/app/DownloadService.kt"
    const val PATH_ANNOTATION       = "app/src/main/java/com/pwlive/app/AnnotationOverlayController.kt"
    const val PATH_ADBLOCK          = "app/src/main/java/com/pwlive/app/AdBlockEngine.kt"
    const val PATH_STRINGS          = "app/src/main/res/values/strings.xml"
    const val PATH_BUILD_GRADLE     = "app/build.gradle"
    const val PATH_WORKFLOW         = ".github/workflows/build.yml"

    // ── Icon paths: mipmap-{density}/ic_launcher{suffix}.png ─────────────────
    val ICON_PATHS: Map<String, Int> = mapOf(
        "app/src/main/res/mipmap-mdpi/ic_launcher.png"         to 48,
        "app/src/main/res/mipmap-mdpi/ic_launcher_round.png"   to 48,
        "app/src/main/res/mipmap-hdpi/ic_launcher.png"         to 72,
        "app/src/main/res/mipmap-hdpi/ic_launcher_round.png"   to 72,
        "app/src/main/res/mipmap-xhdpi/ic_launcher.png"        to 96,
        "app/src/main/res/mipmap-xhdpi/ic_launcher_round.png"  to 96,
        "app/src/main/res/mipmap-xxhdpi/ic_launcher.png"       to 144,
        "app/src/main/res/mipmap-xxhdpi/ic_launcher_round.png" to 144,
        "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png"      to 192,
        "app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" to 192
    )

    fun isRoundIcon(path: String) = path.endsWith("_round.png")

    /**
     * Patch MainActivity.kt — mirrors the web app's patchMainActivity:
     * 1. Replace HOME_URL constant
     * 2. Replace URL whitelist with the target domain and all subdomains
     * 3. Replace Reset toast message
     * 4. Replace AI provider metadata
     */
    fun patchMainActivity(content: String, newDomain: String, appName: String = ""): String {
        var result = content

        // Detect the current domain from HOME_URL so we know what to replace
        val currentDomain = Regex("""HOME_URL\s*=\s*"https?://(?:www\.)?([^/"]+)""")
            .find(result)?.groupValues?.getOrElse(1) { "" } ?: ""

        // 1. Replace HOME_URL constant (matches both 'private const val' and 'const val')
        result = result.replace(
            Regex("""(private\s+const\s+val\s+HOME_URL\s*=\s*")[^"]*""""),
            """${"$"}1https://$newDomain/"
        private const val HOME_HOST = "$newDomain"

        private fun isHomeDomainUrl(url: String): Boolean {
            val host = Uri.parse(url).host ?: return false
            return host == HOME_HOST || host.endsWith(".$newDomain")
        }"""
        )
        // Fallback if no 'private':
        result = result.replace(
            Regex("""(?<!private\s)(const\s+val\s+HOME_URL\s*=\s*")[^"]*""""),
            """${"$"}1https://$newDomain/""""
        )

        // 2. Replace all domain occurrences (catches URL whitelist, Referer, shouldOverride, etc.)
        if (currentDomain.isNotEmpty() && currentDomain != newDomain) {
            result = result.replace(currentDomain, newDomain)
        }

        // These bundled scripts are PW Live-specific. Keep their domain filters
        // unchanged even though the general rebrand replaces other pw.live URLs.
        for (scriptId in listOf(
            "CS_ID_PW_NEXT_LECTURE_V24",
            "CS_ID_PW_SUBJECT_NAV_V52"
        )) {
            val scriptDomainFilter = Regex(
                """(id\s*=\s*$scriptId,[\s\S]*?domains\s*=\s*")[^"]*(")"""
            )
            result = scriptDomainFilter.replace(result) { match ->
                "${match.groupValues[1]}www.pw.live${match.groupValues[2]}"
            }
        }

        // Replace the two URL-routing blocks with the safe host-based check.
        result = result.replace(
            Regex("""url\.startsWith\("https://www\.$newDomain"\)\s*\|\|\s*\n(?:\s*url\.startsWith\("[^"]*"\)\s*\|\|\s*\n)*\s*url\.startsWith\("[^"]*"\)\s*->\s*false"""),
            "isHomeDomainUrl(url) -> false"
        )
        result = result.replace(
            Regex("""val isPwUrl\s*=\s*\n(?:\s*url\.startsWith\("[^"]*"\)\s*\|\|\s*\n)*\s*url\.startsWith\("[^"]*"\)"""),
            "val isTargetDomainUrl = isHomeDomainUrl(url)"
        )
        result = result.replace(Regex("""\bisPwUrl\s*->"""), "isTargetDomainUrl ->")
        result = result.replace("Always load pw.live URLs", "Always load target-domain URLs")

        // Replace Reset toast (matches even if currentDomain was already replaced above)
        result = result.replace(
            Regex("""(Toast\.makeText\(this[^,]*,\s*"Reset to )[^"]*""""),
            """${"$"}1$newDomain home""""
        )

        // Replace the AI provider title while retaining the target URL as referer.
        if (appName.isNotBlank()) {
            result = result.replace(
                Regex("""(setRequestProperty\("X-Title"\s*,\s*")[^"]*"""),
                """${"$"}1${escapeKotlin(appName)}"""
            )
        }

        return result
    }

    /**
     * Patch DownloadService.kt:
     * Replace the Referer header value with the new domain URL.
     * Mirrors web: setRequestProperty("Referer", "https://<domain>/")
     */
    fun patchDownloadService(content: String, newDomain: String): String {
        return content.replace(
            Regex("""(setRequestProperty\("Referer"\s*,\s*"https?://)[^"]*""""),
            """${"$"}1$newDomain/""""
        )
    }

    fun patchAnnotationOverlayController(content: String, appName: String): String {
        val folderName = safeName(appName)
        return content
            .replace("PW_Annotation_", "${folderName}_Annotation_")
            .replace(Regex("""Pictures/PW\b"""), "Pictures/$folderName")
    }

    fun patchAdBlockEngine(content: String, appName: String): String {
        val agentName = safeUserAgentName(appName)
        return content.replace(
            Regex("""USER_AGENT\s*=\s*"PWLive/1\.0\s*\([^"]*\)""""),
            """USER_AGENT = "$agentName/1.0 (Android; WebView filter-list updater)""""
        )
    }

    /**
     * Patch strings.xml:
     * Replace app_name string value.
     */
    fun patchStrings(content: String, appName: String): String {
        return content.replace(
            Regex("""(<string\s+name="app_name">)[^<]*(</string>)"""),
            """${"$"}1${escapeXml(appName)}${"$"}2"""
        )
    }

    /**
     * Patch app/build.gradle (Groovy DSL):
     * Replace applicationId only — namespace must stay as 'com.pwlive.app' to
     * avoid breaking ViewBinding imports (ActivityMainBinding etc.).
     */
    fun patchBuildGradle(content: String, appId: String): String {
        return content.replace(
            Regex("""(applicationId\s*["'])[^"']*(["'])"""),
            """${"$"}1$appId${"$"}2"""
        )
    }

    /**
     * Patch .github/workflows/build.yml — mirrors patchBuildYml in the web app:
     * - Add new branch to push trigger branches list
     * - Update release condition to include new branch
     * - Update favicon URL list in Python script
     * - Replace PW fallback icon text with app-name initials
     * - Replace artifact & release names (PW-Live → safeName)
     * - Replace domain references in release body
     */
    fun patchWorkflow(
        content: String,
        branch: String,
        appName: String,
        newDomain: String
    ): String {
        var result = content
        val safeName   = appName.replace(Regex("[^a-zA-Z0-9]+"), "-").trim('-')
        val firstTwo   = appName.take(2).uppercase()

        // 0. Add branch to push trigger: branches: [ main ] → branches: [ main, '<branch>' ]
        result = result.replace(
            Regex("""(on:\s*\n\s*push:\s*\n\s*branches:\s*\[)([^\]]*?)(\])""")
        ) { mr ->
            val existing = mr.groupValues[2]
                .split(",").map { it.trim().trim('\'', '"') }.filter { it.isNotEmpty() }
            val merged = if (branch in existing) existing else existing + branch
            val branchList = merged.joinToString(", ") { b -> " $b" }
            "${mr.groupValues[1]}$branchList ${mr.groupValues[3]}"
        }

        // 1. Update release-step condition to also fire on new branch
        result = result.replace(
            "github.ref == 'refs/heads/main' && (github.event_name == 'push' || github.event.inputs.release == 'true')",
            "(github.ref == 'refs/heads/main' || github.ref == 'refs/heads/$branch') && (github.event_name == 'push' || github.event.inputs.release == 'true')"
        )

        // 2. Replace icon fetch URLs array (Python list literal inside heredoc)
        result = result.replace(
            Regex("""urls\s*=\s*\[[\s\S]*?\]""")
        ) {
            """urls = [
              'https://logo.clearbit.com/$newDomain?size=256',
              'https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://$newDomain&size=256',
              'https://$newDomain/apple-touch-icon.png',
              'https://www.$newDomain/apple-touch-icon.png',
              'https://$newDomain/apple-touch-icon-precomposed.png',
              'https://$newDomain/favicon-192.png',
              'https://www.$newDomain/favicon-192.png',
              'https://$newDomain/favicon-256.png',
              'https://$newDomain/logo192.png',
              'https://icons.duckduckgo.com/ip3/$newDomain.ico',
              'https://$newDomain/favicon.ico',
              'https://www.$newDomain/favicon.ico',
          ]"""
        }

        // 3. Replace PW fallback icon text with app-name initials
        result = result.replace(Regex("""draw\.text\(\(x,\s*y\),\s*'PW'"""), "draw.text((x, y), '$firstTwo'")
        result = result.replace(Regex("""draw\.textbbox\(\(0,0\),\s*'PW'"""), "draw.textbbox((0,0), '$firstTwo'")
        result = result.replace("print('Generating PW fallback icon')", "print('Generating $appName fallback icon')")

        // 4. APK artifact/release names: PW-Live → safeName
        result = result.replace("PW-Live", safeName)

        // 5. Release title line
        result = result.replace(Regex("""name:\s*"PW Live App v"""), """name: "$appName v""")

        // 6. Release body domain references
        result = result.replace("pw.live", newDomain)
        result = result.replace("PW Live Android App", "$appName Android App")

        return result
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun escapeXml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun safeName(text: String): String =
        text.replace(Regex("[^a-zA-Z0-9]+"), "-").trim('-').ifEmpty { "App" }

    private fun safeUserAgentName(text: String): String =
        safeName(text).replace(Regex("[^a-zA-Z0-9]"), "").ifEmpty { "App" }

    private fun escapeKotlin(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("$", "\\$")
        .replace("\r", " ")
        .replace("\n", " ")
}

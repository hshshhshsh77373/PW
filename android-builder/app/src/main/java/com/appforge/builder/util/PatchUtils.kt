package com.appforge.builder.util

/**
 * Replicates the exact patching logic from the web app.
 * All 5 target files are patched the same way as the server-side JS.
 */
object PatchUtils {

    // File paths in the target repo
    const val PATH_MAIN_ACTIVITY = "app/src/main/java/in/sciencelesson/pw/MainActivity.kt"
    const val PATH_DOWNLOAD_SERVICE = "app/src/main/java/in/sciencelesson/pw/DownloadService.kt"
    const val PATH_STRINGS = "app/src/main/res/values/strings.xml"
    const val PATH_BUILD_GRADLE = "app/build.gradle"
    const val PATH_WORKFLOW = ".github/workflows/build.yml"

    // Icon paths (mipmap-{density}/ic_launcher{suffix}.png)
    val ICON_PATHS: Map<String, Int> = mapOf(
        "app/src/main/res/mipmap-mdpi/ic_launcher.png" to 48,
        "app/src/main/res/mipmap-mdpi/ic_launcher_round.png" to 48,
        "app/src/main/res/mipmap-hdpi/ic_launcher.png" to 72,
        "app/src/main/res/mipmap-hdpi/ic_launcher_round.png" to 72,
        "app/src/main/res/mipmap-xhdpi/ic_launcher.png" to 96,
        "app/src/main/res/mipmap-xhdpi/ic_launcher_round.png" to 96,
        "app/src/main/res/mipmap-xxhdpi/ic_launcher.png" to 144,
        "app/src/main/res/mipmap-xxhdpi/ic_launcher_round.png" to 144,
        "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" to 192,
        "app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" to 192
    )

    fun isRoundIcon(path: String) = path.endsWith("_round.png")

    /**
     * Patch MainActivity.kt:
     * - Replace HOME_URL constant with new URL
     * - Replace old domain with new domain (catches URL whitelist patterns too)
     */
    fun patchMainActivity(content: String, homeUrl: String, oldDomain: String, newDomain: String): String {
        var result = content

        // Replace HOME_URL value
        result = result.replace(
            Regex("""(val\s+HOME_URL\s*=\s*")[^"]*""""),
            """${"$"}1$homeUrl""""
        )

        // Replace all occurrences of the old domain (URL whitelist, shouldOverrideUrlLoading, etc.)
        if (oldDomain.isNotEmpty() && oldDomain != newDomain) {
            result = result.replace(oldDomain, newDomain)
        }

        return result
    }

    /**
     * Patch DownloadService.kt:
     * - Replace the Referer header value with the new domain URL
     */
    fun patchDownloadService(content: String, newDomain: String): String {
        return content.replace(
            Regex("""("Referer"\s*,\s*"https?://)[^"]*""""),
            """${"$"}1$newDomain/""""
        )
    }

    /**
     * Patch strings.xml:
     * - Replace app_name string value
     */
    fun patchStrings(content: String, appName: String): String {
        return content.replace(
            Regex("""(<string\s+name="app_name">)[^<]*(</string>)"""),
            """${"$"}1${escapeXml(appName)}${"$"}2"""
        )
    }

    /**
     * Patch build.gradle (Groovy DSL):
     * - Replace applicationId value only
     */
    fun patchBuildGradle(content: String, appId: String): String {
        // Handle both Groovy DSL: applicationId "..." and KTS DSL: applicationId = "..."
        return content.replace(
            Regex("""(applicationId\s*=?\s*["'])[^"']*(["'])"""),
            """${"$"}1$appId${"$"}2"""
        )
    }

    /**
     * Patch build.yml workflow:
     * - Add new branch to push trigger (alongside main)
     * - Add new branch to release/dispatch condition
     * - Replace APK filename prefix
     * - Replace release artifact name prefix
     * - Update favicon URLs to new domain
     */
    fun patchWorkflow(
        content: String,
        branch: String,
        appName: String,
        oldDomain: String,
        newDomain: String
    ): String {
        var result = content
        val safeName = appName.replace(Regex("[^a-zA-Z0-9]"), "-").trim('-')

        // Add branch to push trigger branches list
        // Handles: branches: [ main ] or branches: [main] or multi-line
        result = result.replace(
            Regex("""(branches:\s*\[\s*main\s*)(\])"""),
            """${"$"}1, '$branch'${"$"}2"""
        )
        // Also handle: branches:\n  - main  (multi-line YAML)
        if (!result.contains("- '$branch'") && result.contains("- main\n")) {
            result = result.replace(
                Regex("""(branches:\n\s*- main\n)"""),
                """${"$"}1      - '$branch'\n"""
            )
        }

        // Update condition for release/dispatch: add branch check
        // github.ref == 'refs/heads/main' → include new branch too
        result = result.replace(
            Regex("""(github\.ref\s*==\s*'refs/heads/main')"""),
            """(${"$"}1 || github.ref == 'refs/heads/$branch')"""
        )

        // Update APK naming: replace "PW-Live-v" with "${safeName}-v"
        result = result.replace("PW-Live-v", "$safeName-v")
        // Update artifact name: replace "PW-Live-APK" with "${safeName}-APK"
        result = result.replace("PW-Live-APK", "$safeName-APK")
        // Also handle generic "PW" in release/artifact names (title, body)
        result = result.replace(
            Regex("""(name:\s*"?)PW(\s+Live)"""),
            """${"$"}1$appName${"$"}2"""
        )

        // Replace old domain with new domain in favicon URLs
        if (oldDomain.isNotEmpty() && oldDomain != newDomain) {
            result = result.replace(oldDomain, newDomain)
        }

        return result
    }

    private fun escapeXml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}

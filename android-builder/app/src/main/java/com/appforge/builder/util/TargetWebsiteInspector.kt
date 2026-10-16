package com.appforge.builder.util

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class WebsiteInspection(
    val requestedUrl: String,
    val finalUrl: String,
    val statusCode: Int,
    val pageHtml: String
)

data class WebsiteFavicon(
    val bytes: ByteArray,
    val source: String
)

/**
 * Normalizes and checks the target before AppForge makes any GitHub requests.
 * Favicon discovery prefers icons declared by the site, then its common icon
 * paths, and only then external favicon services.
 */
object TargetWebsiteInspector {
    private const val MAX_PAGE_BYTES = 256 * 1024
    private const val MAX_ICON_BYTES = 3 * 1024 * 1024
    private const val MAX_DECLARED_ICONS = 4
    private const val MAX_ICON_CANDIDATES = 12
    private const val MAX_FAVICON_SEARCH_MS = 12_000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private data class IconCandidate(val url: String, val source: String, val rank: Int)

    fun normalizeUrl(input: String): String {
        val value = input.trim()
        require(value.isNotEmpty()) {
            "Enter a domain such as m.youtube.com or a full http(s) URL."
        }

        val candidate = when {
            value.startsWith("https://", ignoreCase = true) ||
                value.startsWith("http://", ignoreCase = true) -> value
            value.contains("://") -> throw IllegalArgumentException(
                "Only http:// and https:// website addresses are supported."
            )
            else -> "https://$value"
        }

        val uri = try {
            URI(candidate).normalize()
        } catch (_: Exception) {
            throw IllegalArgumentException(
                "That website address is not valid. Enter a domain such as m.youtube.com."
            )
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https") {
            "Only http:// and https:// website addresses are supported."
        }
        require(uri.host?.isNotBlank() == true) {
            "That address has no valid website host. Check the domain and try again."
        }
        require(uri.rawUserInfo == null) {
            "Website addresses must not contain a username or password."
        }
        require(uri.port in -1..65535) {
            "The port in that website address is invalid."
        }

        return uri.toASCIIString().replaceFirst(
            Regex("^[A-Za-z][A-Za-z0-9+.-]*://"),
            "$scheme://"
        )
    }

    suspend fun inspect(input: String): WebsiteInspection = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeUrl(input)
        val request = Request.Builder()
            .url(normalizedUrl)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
            )
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .get()
            .build()

        val response = try {
            http.newCall(request).execute()
        } catch (error: Exception) {
            throw IOException(reachabilityMessage(normalizedUrl, error), error)
        }

        response.use { result ->
            val code = result.code
            if (code !in 200..299) {
                val reason = when (code) {
                    401 -> "The site requires sign-in (HTTP 401). AppForge could not verify the page."
                    403 -> "The site blocked the verification request (HTTP 403). AppForge could not verify the page."
                    429 -> "The site is temporarily rate-limiting verification (HTTP 429). Try again later."
                    404, 410 -> "The page was not found (HTTP $code). Check the address."
                    in 500..599 -> "The site is temporarily unavailable (HTTP $code). Try again later."
                    in 300..399 -> "AppForge could not complete the website redirect (HTTP $code). Check the address and try again."
                    else -> "The site returned HTTP $code, so AppForge could not verify the page."
                }
                throw IOException("$reason No GitHub requests or build were started.")
            }

            val contentType = result.header("Content-Type").orEmpty()
            val html = if (contentType.contains("html", ignoreCase = true) || contentType.isBlank()) {
                result.body?.byteStream()?.let { readPrefix(it, MAX_PAGE_BYTES) }
                    ?.toString(Charsets.UTF_8)
                    .orEmpty()
            } else {
                ""
            }

            WebsiteInspection(
                requestedUrl = normalizedUrl,
                finalUrl = result.request.url.toString(),
                statusCode = code,
                pageHtml = html
            )
        }
    }

    suspend fun findFavicon(site: WebsiteInspection): WebsiteFavicon? = withContext(Dispatchers.IO) {
        val candidates = iconCandidates(site)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_FAVICON_SEARCH_MS)

        for (candidate in candidates) {
            if (System.nanoTime() >= deadline) break
            val found = try {
                val request = Request.Builder()
                    .url(candidate.url)
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
                    )
                    .header("Referer", site.finalUrl)
                    .header("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
                    .get()
                    .build()

                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        null
                    } else {
                        val bytes = response.body?.byteStream()?.let {
                            readLimited(it, MAX_ICON_BYTES)
                        }
                        if (bytes != null && isDecodableImage(bytes)) {
                            WebsiteFavicon(bytes, candidate.source)
                        } else {
                            null
                        }
                    }
                }
            } catch (_: Exception) {
                null
            }
            if (found != null) return@withContext found
        }

        null
    }

    private fun iconCandidates(site: WebsiteInspection): List<IconCandidate> {
        val declared = Regex("(?is)<link\\b[^>]*>")
            .findAll(site.pageHtml)
            .mapNotNull { match ->
                val tag = match.value
                val rel = attribute(tag, "rel").orEmpty().lowercase(Locale.ROOT)
                val href = attribute(tag, "href")?.trim().orEmpty()
                if (href.isBlank() || !rel.contains("icon")) return@mapNotNull null

                val resolved = runCatching {
                    URI(site.finalUrl).resolve(href).normalize()
                }.getOrNull() ?: return@mapNotNull null
                if (resolved.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") ||
                    resolved.host.isNullOrBlank()
                ) return@mapNotNull null

                val sizes = attribute(tag, "sizes").orEmpty()
                val size = Regex("""(\d+)\s*x\s*(\d+)""")
                    .find(sizes)
                    ?.let { it.groupValues[1].toLongOrNull()?.times(it.groupValues[2].toLongOrNull() ?: 0L) }
                    ?: 0L
                val priority = when {
                    rel.contains("apple-touch-icon") -> 3
                    sizes.equals("any", ignoreCase = true) -> 2
                    else -> 1
                }
                IconCandidate(
                    url = resolved.toASCIIString(),
                    source = "Site-declared icon",
                    rank = priority * 1_000_000 + size.coerceAtMost(999_999).toInt()
                )
            }
            .distinctBy { it.url }
            .sortedByDescending { it.rank }
            .take(MAX_DECLARED_ICONS)
            .toList()

        val pageUri = runCatching { URI(site.finalUrl) }.getOrNull() ?: return declared
        val origin = "${pageUri.scheme}://${pageUri.rawAuthority}"
        val standard = listOf(
            "/apple-touch-icon.png" to "apple-touch-icon.png",
            "/apple-touch-icon-precomposed.png" to "apple-touch-icon-precomposed.png",
            "/favicon-192.png" to "favicon-192.png",
            "/favicon-256.png" to "favicon-256.png",
            "/favicon.ico" to "favicon.ico"
        ).map { (path, label) ->
            IconCandidate("$origin$path", label, rank = 0)
        }

        val host = pageUri.host.orEmpty()
        val encodedUrl = URLEncoder.encode(site.finalUrl, Charsets.UTF_8.name())
        val services = listOf(
            IconCandidate(
                "https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=$encodedUrl&size=256",
                "Google favicon service",
                rank = 0
            ),
            IconCandidate(
                "https://icons.duckduckgo.com/ip3/$host.ico",
                "DuckDuckGo favicon service",
                rank = 0
            ),
            IconCandidate(
                "https://logo.clearbit.com/$host?size=256",
                "Clearbit logo service",
                rank = 0
            )
        )

        return (declared + standard + services)
            .distinctBy { it.url }
            .take(MAX_ICON_CANDIDATES)
    }

    private fun attribute(tag: String, name: String): String? {
        val regex = Regex(
            """(?is)\b${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))"""
        )
        val match = regex.find(tag) ?: return null
        return (1..3).firstNotNullOfOrNull { index -> match.groupValues[index].takeIf { it.isNotEmpty() } }
    }

    private fun isDecodableImage(bytes: ByteArray): Boolean {
        if (bytes.size < 32 || bytes.size > MAX_ICON_BYTES) return false
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return false
        if (options.outWidth > 8192 || options.outHeight > 8192) return false
        return options.outWidth.toLong() * options.outHeight.toLong() <= 25_000_000L
    }

    private fun readPrefix(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (output.size() < maxBytes) {
            val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size()))
            if (count <= 0) break
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun readLimited(input: InputStream, maxBytes: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > maxBytes) return null
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun reachabilityMessage(url: String, error: Exception): String {
        val cause = generateSequence(error as Throwable?) { it.cause }.firstOrNull {
            it is UnknownHostException || it is SocketTimeoutException || it is SSLException
        } ?: error
        val host = runCatching { URI(url).host }.getOrNull().orEmpty()
        val message = when (cause) {
            is UnknownHostException -> "Couldn't find $host. Check the spelling and try again."
            is SocketTimeoutException -> "No response from $host before the check timed out."
            is SSLException -> "A secure connection to $host could not be verified."
            else -> "Couldn't reach $host. Check the URL and your internet connection."
        }
        return "$message No GitHub requests or build were started."
    }
}

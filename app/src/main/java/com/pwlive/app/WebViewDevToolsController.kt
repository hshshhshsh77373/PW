package com.pwlive.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID
import kotlin.concurrent.thread

internal class WebViewDevToolsController(
    private val activity: Activity,
    private val inspectedWebView: WebView,
    private val onClosed: () -> Unit
) {
    companion object {
        private const val TAG = "WebViewDevTools"
        private const val TARGET_DISCOVERY_ATTEMPTS = 24
        private const val TARGET_DISCOVERY_DELAY_MS = 250L
        private const val SERVER_READ_TIMEOUT_MS = 5_000
    }

    private val closed = AtomicBoolean(false)
    private var bridge: CDPBridge? = null
    private var assetServer: DevToolsAssetServer? = null
    private var frontendWebView: WebView? = null
    private var dialog: Dialog? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    @SuppressLint("SetJavaScriptEnabled")
    fun show() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "DevTools must be opened on the main thread"
        }
        check(!closed.get()) { "DevTools controller has already been closed" }

        try {
            WebView.setWebContentsDebuggingEnabled(true)
            logWebViewProviderVersion()

            val frontendServer = DevToolsAssetServer(activity).also {
                it.start(SERVER_READ_TIMEOUT_MS, false)
            }
            assetServer = frontendServer
            val accessToken = UUID.randomUUID().toString().replace("-", "")
            val cdpBridge = CDPBridge(
                allowedWebSocketOrigin = "http://127.0.0.1:${frontendServer.listeningPort}",
                accessToken = accessToken
            ).also { it.start() }
            bridge = cdpBridge

            val frontend = WebView(activity).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                webViewClient = WebViewClient()
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        Log.d(TAG, "Frontend: ${message.message()}")
                        return true
                    }
                }
            }
            frontendWebView = frontend

            val content = FrameLayout(activity).apply {
                setBackgroundColor(Color.BLACK)
                addView(
                    frontend,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
            val devToolsDialog = Dialog(activity).apply {
                setCancelable(true)
                setCanceledOnTouchOutside(false)
                setContentView(content)
                setOnDismissListener { finish(notify = true) }
            }
            dialog = devToolsDialog
            devToolsDialog.show()
            devToolsDialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.BLACK))
                setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                decorView.systemUiVisibility = activity.window.decorView.systemUiVisibility
            }

            val expectedUrl = inspectedWebView.url.orEmpty()
            thread(name = "devtools-target-discovery", isDaemon = true) {
                try {
                    readBackendVersion(cdpBridge.httpPort, accessToken)?.let { version ->
                        Log.i(TAG, "CDP backend: $version")
                    } ?: Log.w(TAG, "WebView CDP version endpoint is unavailable")
                    val pageId = findInspectedPage(
                        cdpBridge.httpPort,
                        expectedUrl,
                        accessToken
                    )
                    val wsValue = "127.0.0.1:${cdpBridge.webSocketPort}" +
                        "/devtools/page/$pageId?token=$accessToken"
                    val devToolsUrl = "http://127.0.0.1:${frontendServer.listeningPort}" +
                        "/devtools_app.html?ws=" +
                        URLEncoder.encode(wsValue, StandardCharsets.UTF_8.name())
                    activity.runOnUiThread {
                        if (!closed.get() && devToolsDialog.isShowing) {
                            frontend.loadUrl(devToolsUrl)
                        }
                    }
                } catch (exception: Exception) {
                    Log.e(TAG, "Could not connect DevTools to the app WebView", exception)
                    activity.runOnUiThread {
                        if (!closed.get() && devToolsDialog.isShowing) {
                            Toast.makeText(
                                activity,
                                "Could not connect DevTools to the current page",
                                Toast.LENGTH_LONG
                            ).show()
                            devToolsDialog.dismiss()
                        }
                    }
                }
            }
        } catch (exception: Exception) {
            Log.e(TAG, "Could not start Chromium DevTools", exception)
            finish(notify = false)
            throw exception
        }
    }

    fun close() {
        if (dialog?.isShowing == true) {
            dialog?.dismiss()
        } else {
            finish(notify = true)
        }
    }

    fun dispose() {
        dialog?.setOnDismissListener(null)
        if (dialog?.isShowing == true) dialog?.dismiss()
        finish(notify = false)
    }

    private fun finish(notify: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        frontendWebView?.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        frontendWebView = null
        assetServer?.stop()
        assetServer = null
        bridge?.stop()
        bridge = null
        WebView.setWebContentsDebuggingEnabled(false)
        dialog = null
        if (notify && !activity.isFinishing && !activity.isDestroyed) onClosed()
    }

    private fun findInspectedPage(
        httpPort: Int,
        expectedUrl: String,
        accessToken: String
    ): String {
        var lastException: Exception? = null
        repeat(TARGET_DISCOVERY_ATTEMPTS) { attempt ->
            if (closed.get()) throw IOException("DevTools was closed")
            try {
                val connection = URL(
                    "http://127.0.0.1:$httpPort/json?token=$accessToken"
                )
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 2_000
                connection.readTimeout = 2_000
                try {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val targets = JSONArray(response)
                    val matchingPageIds = mutableListOf<String>()
                    for (index in 0 until targets.length()) {
                        val target = targets.optJSONObject(index) ?: continue
                        if (target.optString("type") == "page" &&
                            target.optString("url") == expectedUrl
                        ) {
                            val pageId = target.optString("id")
                            if (pageId.isNotBlank()) matchingPageIds.add(pageId)
                        }
                    }
                    if (matchingPageIds.size > 1) {
                        throw IllegalStateException(
                            "Multiple WebView targets share the current page URL; " +
                                "refusing to attach to an ambiguous target"
                        )
                    }
                    matchingPageIds.singleOrNull()?.let { return it }
                } finally {
                    connection.disconnect()
                }
            } catch (exception: Exception) {
                if (exception is IllegalStateException) throw exception
                lastException = exception
            }
            if (attempt < TARGET_DISCOVERY_ATTEMPTS - 1) {
                Thread.sleep(TARGET_DISCOVERY_DELAY_MS)
            }
        }
        throw IOException(
            "The current WebView page was not listed by the WebView debugging endpoint",
            lastException
        )
    }

    private fun logWebViewProviderVersion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Log.i(TAG, "WebView provider version is unavailable before Android 8.0")
            return
        }
        val provider = WebView.getCurrentWebViewPackage()
        if (provider == null) {
            Log.w(TAG, "No current WebView provider package was reported")
            return
        }
        Log.i(
            TAG,
            "WebView provider: ${provider.packageName} ${provider.versionName.orEmpty()}"
        )
    }

    private fun readBackendVersion(httpPort: Int, accessToken: String): String? {
        val connection = URL(
            "http://127.0.0.1:$httpPort/json/version?token=$accessToken"
        ).openConnection() as HttpURLConnection
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val version = org.json.JSONObject(payload)
            listOf(
                version.optString("Browser").takeIf { it.isNotBlank() },
                version.optString("Protocol-Version").takeIf { it.isNotBlank() }
                    ?.let { "CDP $it" }
            ).filterNotNull().joinToString(" · ").ifBlank { null }
        } catch (exception: IOException) {
            Log.w(TAG, "Unable to read WebView CDP version endpoint", exception)
            null
        } catch (exception: JSONException) {
            Log.w(TAG, "WebView returned invalid CDP version metadata", exception)
            null
        } finally {
            connection.disconnect()
        }
    }

}

package com.pwlive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.pwlive.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var cameraImageUri: Uri? = null
    private var insetsController: WindowInsetsControllerCompat? = null

    // Vol Up + Vol Down combo → settings panel
    private var volUpMs  = 0L
    private var volDownMs = 0L
    // Reference to folder label in the currently open settings sheet
    private var settingsFolderLabel: TextView? = null

    companion object {
        private const val HOME_URL   = "https://www.pw.live/"
        const val PREFS_NAME         = "pw_settings"
        const val PREF_PTR           = "pull_to_refresh_enabled"
        const val PREF_DOWNLOAD_URI  = "download_folder_uri"
        private val RUNTIME_PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            arrayOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        }
        private const val PERMISSION_REQUEST_CODE = 100
    }

    // File chooser launcher
    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data
                val results: Array<Uri>? = when {
                    data?.clipData != null -> {
                        val count = data.clipData!!.itemCount
                        Array(count) { i -> data.clipData!!.getItemAt(i).uri }
                    }
                    data?.data != null -> arrayOf(data.data!!)
                    cameraImageUri != null -> arrayOf(cameraImageUri!!)
                    else -> null
                }
                fileChooserCallback?.onReceiveValue(results)
            } else {
                fileChooserCallback?.onReceiveValue(null)
            }
            fileChooserCallback = null
        }

    // SAF folder picker — called from settings panel
    private val folderPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(PREF_DOWNLOAD_URI, uri.toString()).apply()
                settingsFolderLabel?.text = friendlyFolderName(uri)
                Toast.makeText(this, "Download folder updated ✓", Toast.LENGTH_SHORT).show()
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen on
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Force transparent bars BEFORE layout so there is no black-bar flash on launch
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT

        // Inflate layout FIRST — then apply insets controller (requires attached DecorView)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Full screen AFTER setContentView so window is fully attached
        makeFullScreen()

        requestAllPermissions()
        setupWebView()
        setupSwipeRefresh()

        if (savedInstanceState != null) {
            binding.webView.restoreState(savedInstanceState)
        } else {
            binding.webView.loadUrl(HOME_URL)
        }
    }

    private fun makeFullScreen() {
        try {
            // Use AndroidX WindowCompat — safe on all API levels
            WindowCompat.setDecorFitsSystemWindows(window, false)

            insetsController = WindowInsetsControllerCompat(window, binding.root).also { ctrl ->
                ctrl.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                ctrl.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } catch (e: Exception) {
            // Fallback for very old devices
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.webView

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            // Strip WebView identifier so site treats it as mobile Chrome
            userAgentString = userAgentString.replace("wv", "").replace("Version/4.0 ", "")
        }

        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                shouldHandleUrl(view, request.url.toString())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                shouldHandleUrl(view, url)

            private fun shouldHandleUrl(view: WebView, url: String): Boolean {
                return when {
                    // Keep PW domains inside the WebView
                    url.startsWith("https://www.pw.live") ||
                    url.startsWith("https://pw.live") ||
                    url.startsWith("https://api.pw.live") ||
                    url.startsWith("https://cdn.pw.live") ||
                    url.startsWith("https://learn.pw.live") -> false

                    // System intents
                    url.startsWith("mailto:") || url.startsWith("tel:") ||
                    url.startsWith("whatsapp:") || url.startsWith("intent:") -> {
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        catch (e: ActivityNotFoundException) { /* ignore */ }
                        true
                    }

                    // Everything else → default browser
                    else -> {
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        catch (e: Exception) { view.loadUrl(url) }
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                binding.progressBar.visibility = View.VISIBLE
                injectBlobHooks(view)
            }

            override fun onPageFinished(view: WebView, url: String) {
                binding.progressBar.visibility = View.GONE
                binding.swipeRefresh.isRefreshing = false
                // Dismiss "Get PW App" / "Open in App" overlay
                view.evaluateJavascript(
                    """(function(){
                        document.querySelectorAll('[class*="modal"],[class*="popup"],[class*="bottomsheet"],[class*="app-banner"],[class*="AppBanner"],[class*="appBanner"]')
                          .forEach(function(el){
                            var t=el.innerText||'';
                            if(t.includes('Get PW App')||t.includes('Open in App')||t.includes('Continue in Web'))
                              el.style.display='none';
                          });
                    })();""", null
                )
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    binding.progressBar.visibility = View.GONE
                    binding.swipeRefresh.isRefreshing = false
                    if (!isNetworkAvailable()) showNoInternetPage(view)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback

                val intent = fileChooserParams.createIntent()
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)

                val chooserIntent = Intent.createChooser(intent, "Choose File")

                // Also offer camera
                val cameraIntent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                createTempImageFile()?.let { f ->
                    cameraImageUri = androidx.core.content.FileProvider.getUriForFile(
                        this@MainActivity, "${packageName}.fileprovider", f
                    )
                    cameraIntent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, cameraImageUri)
                    chooserIntent.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
                }

                return try {
                    fileChooserLauncher.launch(chooserIntent)
                    true
                } catch (e: ActivityNotFoundException) {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String, callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin,
                    ContextCompat.checkSelfPermission(this@MainActivity,
                        Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED,
                    false)
            }

            override fun onCreateWindow(
                view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message
            ): Boolean {
                val newWebView = WebView(this@MainActivity)
                newWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                        return true
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = newWebView
                resultMsg.sendToTarget()
                return true
            }

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                binding.progressBar.progress = newProgress
                binding.progressBar.visibility = if (newProgress == 100) View.GONE else View.VISIBLE
            }

            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.confirm(); return true
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.confirm(); return true
            }

            // Fullscreen video
            private var customView: View? = null
            private var customViewCallback: CustomViewCallback? = null

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                customView = view
                customViewCallback = callback
                binding.fullscreenContainer.addView(view)
                binding.fullscreenContainer.visibility = View.VISIBLE
                binding.webView.visibility = View.INVISIBLE
                makeFullScreen()
            }

            override fun onHideCustomView() {
                binding.fullscreenContainer.removeView(customView)
                binding.fullscreenContainer.visibility = View.GONE
                binding.webView.visibility = View.VISIBLE
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                makeFullScreen()
            }
        }

        // JavaScript interface — receives blob data from WebView JS and hands it to DownloadService
        webView.addJavascriptInterface(BlobDownloadInterface(), "AndroidDownload")

        // Download listener — delegates everything to DownloadService (foreground, with progress notification)
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val fileName   = URLUtil.guessFileName(url, contentDisposition, mimetype)
            val downloadId = DownloadService.nextId()

            if (url.startsWith("blob:")) {
                // blob: URLs live only in the WebView JS sandbox and may be revoked
                // immediately after the download is triggered.
                // Strategy: check __blobStore (populated by our createObjectURL patch +
                // click interceptor) with a short poll so the async FileReader can finish.
                val safeFile = fileName.replace("'", "\\'")
                val safeMime = mimetype.replace("'", "\\'")
                val js = """
                    (function(){
                        var dlId    = $downloadId;
                        var blobUrl = '$url';
                        var fname   = '$safeFile';
                        var mhint   = '$safeMime';

                        function err(msg){ AndroidDownload.receiveBlob('','','ERR:'+msg,dlId); }

                        function processBlob(blob){
                            try {
                                var reader = new FileReader();
                                reader.onloadend = function(){
                                    var b64 = reader.result ? reader.result.split(',')[1] : '';
                                    if(!b64){ err('FileReader produced empty result'); return; }
                                    AndroidDownload.receiveBlob(b64, blob.type||mhint, fname, dlId);
                                };
                                reader.onerror = function(){ err('FileReader error'); };
                                reader.readAsDataURL(blob);
                            } catch(e){ err('FileReader exception: '+e.message); }
                        }

                        function tryFetchXhr(){
                            fetch(blobUrl)
                                .then(function(r){ return r.blob(); })
                                .then(processBlob)
                                .catch(function(fetchErr){
                                    try {
                                        var xhr = new XMLHttpRequest();
                                        xhr.open('GET', blobUrl, true);
                                        xhr.responseType = 'blob';
                                        xhr.onload = function(){
                                            if(xhr.status===200||xhr.status===0) processBlob(xhr.response);
                                            else err('HTTP '+xhr.status);
                                        };
                                        xhr.onerror = function(){ err('fetch+XHR both failed'); };
                                        xhr.send();
                                    } catch(xhrEx){ err(xhrEx.message); }
                                });
                        }

                        // Poll __blobStore up to 2 s (click interceptor / createObjectURL patch
                        // reads the blob async; it's usually ready within a few ms)
                        var tries = 0;
                        function poll(){
                            var entry = window.__blobStore && window.__blobStore[blobUrl];
                            if(entry && entry.ready){
                                var b64 = entry.data ? entry.data.split(',')[1] : '';
                                if(b64){ AndroidDownload.receiveBlob(b64, entry.type||mhint, fname, dlId); return; }
                            }
                            if(++tries < 40){ setTimeout(poll, 50); }   // 40 × 50 ms = 2 s max
                            else { tryFetchXhr(); }                      // last resort
                        }
                        poll();
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
                return@setDownloadListener
            }

            // Normal http/https — start service immediately
            ContextCompat.startForegroundService(this,
                Intent(this, DownloadService::class.java).apply {
                    action = DownloadService.ACTION_START
                    putExtra(DownloadService.EXTRA_DOWNLOAD_ID, downloadId)
                    putExtra(DownloadService.EXTRA_URL,         url)
                    putExtra(DownloadService.EXTRA_FILE_NAME,   fileName)
                    putExtra(DownloadService.EXTRA_MIME_TYPE,   mimetype)
                    putExtra(DownloadService.EXTRA_COOKIES,     CookieManager.getInstance().getCookie(url) ?: "")
                    putExtra(DownloadService.EXTRA_USER_AGENT,  userAgent)
                    putExtra(DownloadService.EXTRA_IS_BLOB,     false)
                })
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    }

    private fun setupSwipeRefresh() {
        val enabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(PREF_PTR, false)
        binding.swipeRefresh.isEnabled = enabled
        binding.swipeRefresh.setOnRefreshListener { binding.webView.reload() }
        binding.swipeRefresh.setColorSchemeResources(android.R.color.holo_blue_bright)
    }

    private fun showNoInternetPage(view: WebView) {
        view.loadData("""
            <!DOCTYPE html><html><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{font-family:sans-serif;text-align:center;padding:60px 20px;background:#f5f5f5;color:#333}
            h2{color:#e53935}button{background:#5B4FCF;color:#fff;border:none;padding:14px 32px;
            border-radius:8px;font-size:16px;cursor:pointer;margin-top:24px}</style></head>
            <body><h2>No Internet</h2><p>Please check your connection and try again.</p>
            <button onclick="window.location.href='$HOME_URL'">Retry</button></body></html>
        """.trimIndent(), "text/html", "UTF-8")
    }

    /**
     * Shows an interactive full-error dialog instantly when any download fails.
     * Called on the main thread via DownloadService.errorCallback (while in foreground)
     * or directly from BlobDownloadInterface (blob JS errors).
     */
    private fun showDownloadErrorDialog(report: ErrorReport) {
        if (isFinishing || isDestroyed) return
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val fullLog = buildString {
            appendLine("╔══════════ DOWNLOAD ERROR LOG ══════════╗")
            appendLine("  File    : ${report.fileName}")
            appendLine("  Time    : ${sdf.format(Date(report.timestampMs))}")
            appendLine("  Type    : ${if (report.isBlob) "Blob URL (in-page resource)" else "HTTP URL"}")
            if (!report.isBlob) appendLine("  URL     : ${report.url}")
            if (report.httpCode >= 400) appendLine("  HTTP    : ${report.httpCode}")
            appendLine("╠════════════════════════════════════════╣")
            appendLine("  Error   :")
            report.error.lines().forEach { line -> appendLine("    $line") }
            appendLine("╠════════════════════════════════════════╣")
            appendLine("  Device  : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("  Android : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            append("╚════════════════════════════════════════╝")
        }

        // ── Root container ───────────────────────────────────────────────────
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = null
        }

        // ── Red header ───────────────────────────────────────────────────────
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#B71C1C"))
            setPadding(20.dp(), 18.dp(), 20.dp(), 18.dp())
        }
        header.addView(TextView(this).apply {
            text = "❌  Download Failed"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
        })
        header.addView(TextView(this).apply {
            text = report.fileName
            setTextColor(Color.parseColor("#FFCDD2"))
            textSize = 12f
            setPadding(0, 4.dp(), 0, 0)
        })
        root.addView(header)

        // ── Scrollable monospace log ─────────────────────────────────────────
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 230.dp()
            )
        }
        scroll.addView(TextView(this).apply {
            text = fullLog
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#B71C1C"))
            setBackgroundColor(Color.parseColor("#FFF5F5"))
            setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
            setTextIsSelectable(true)   // user can long-press to select too
        })
        root.addView(scroll)

        // ── Button row ───────────────────────────────────────────────────────
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F8F8F8"))
            setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
        }

        // "Copy Log" button
        btnRow.addView(Button(this).apply {
            text = "📋  Copy Log"
            setTextColor(Color.parseColor("#5B4FCF"))
            background = null
            textSize = 13f
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Download Error", fullLog))
                Toast.makeText(this@MainActivity, "Error log copied!", Toast.LENGTH_SHORT).show()
            }
        })

        // Spacer
        btnRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(8.dp(), 1)
        })

        root.addView(btnRow)

        // Build dialog — "Close" is the positive button
        val dialog = AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton("✕  Close", null)
            .setCancelable(true)
            .create()

        dialog.show()
        // Style the positive button after show so it's accessible
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(Color.parseColor("#757575"))
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ── Vol Up + Vol Down combo ──────────────────────────────────────────────

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val now = System.currentTimeMillis()
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (now - volDownMs < 600L) {
                    volUpMs = 0L; volDownMs = 0L
                    openSettingsPanel(); true
                } else { volUpMs = now; super.onKeyDown(keyCode, event) }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (now - volUpMs < 600L) {
                    volUpMs = 0L; volDownMs = 0L
                    openSettingsPanel(); true
                } else { volDownMs = now; super.onKeyDown(keyCode, event) }
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    // ── Settings bottom sheet ────────────────────────────────────────────────

    private fun openSettingsPanel() {
        val prefs  = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val dp     = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        val sheet = BottomSheetDialog(this)

        /* ── Root layout ── */
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F8F8FF"))
        }

        /* ── Purple header ── */
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#5B4FCF"))
            setPadding(20.dp(), 22.dp(), 20.dp(), 18.dp())
        }.also { hdr ->
            hdr.addView(TextView(this).apply {
                text = "⚙  App Settings"
                setTextColor(Color.WHITE)
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
            })
            hdr.addView(TextView(this).apply {
                text = "Vol ↑ + Vol ↓ to open anytime"
                setTextColor(Color.parseColor("#C5BBFF"))
                textSize = 11f
                setPadding(0, 4.dp(), 0, 0)
            })
        })

        /* ── Helper: section divider ── */
        fun divider() = View(this).apply {
            setBackgroundColor(Color.parseColor("#E0E0E0"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        }

        /* ── Helper: build a row card ── */
        fun rowCard(block: LinearLayout.() -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(20.dp(), 16.dp(), 20.dp(), 16.dp())
            gravity = Gravity.CENTER_VERTICAL
            block()
        }

        /* ── Helper: label + sub-label column ── */
        fun labelCol(title: String, sub: String, subRef: ((TextView) -> Unit)? = null): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#212121"))
                })
                addView(TextView(this@MainActivity).apply {
                    text = sub
                    textSize = 12f
                    setTextColor(Color.parseColor("#757575"))
                    subRef?.invoke(this)
                })
            }

        /* ── 1. Pull-to-refresh toggle ── */
        root.addView(divider())
        val ptrOn = prefs.getBoolean(PREF_PTR, false)
        root.addView(rowCard {
            addView(labelCol("Pull to Refresh", "Swipe down on page to reload"))
            addView(SwitchCompat(this@MainActivity).apply {
                isChecked = ptrOn
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(PREF_PTR, checked).apply()
                    binding.swipeRefresh.isEnabled = checked
                }
            })
        })

        /* ── 2. Download folder ── */
        root.addView(divider())
        val savedUri = prefs.getString(PREF_DOWNLOAD_URI, null)
        val folderSub = if (savedUri != null) friendlyFolderName(Uri.parse(savedUri))
                        else "Downloads folder (default)"
        var folderSubTv: TextView? = null
        root.addView(rowCard {
            addView(labelCol("Download Location", folderSub) { tv ->
                folderSubTv = tv
                tv.setTextColor(Color.parseColor("#5B4FCF"))
            })
            addView(Button(this@MainActivity).apply {
                text = "Change"
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding(14.dp(), 0, 14.dp(), 0)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#5B4FCF"))
                    cornerRadius = 20f
                }
                setOnClickListener {
                    settingsFolderLabel = folderSubTv
                    folderPickerLauncher.launch(null)
                    sheet.dismiss()
                }
            })
        })

        /* ── 3. Reset download folder ── */
        if (savedUri != null) {
            root.addView(divider())
            root.addView(rowCard {
                addView(labelCol("Reset Download Location", "Go back to Downloads folder"))
                addView(Button(this@MainActivity).apply {
                    text = "Reset"
                    textSize = 12f
                    setTextColor(Color.parseColor("#E53935"))
                    setPadding(14.dp(), 0, 14.dp(), 0)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#FFF5F5"))
                        cornerRadius = 20f
                    }
                    setOnClickListener {
                        prefs.edit().remove(PREF_DOWNLOAD_URI).apply()
                        Toast.makeText(this@MainActivity, "Reset to default Downloads folder", Toast.LENGTH_SHORT).show()
                        sheet.dismiss()
                    }
                })
            })
        }

        root.addView(divider())
        /* ── Bottom padding for nav bar ── */
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 24.dp())
        })

        sheet.setContentView(root)
        sheet.setOnDismissListener { settingsFolderLabel = null }
        sheet.show()
    }

    private fun friendlyFolderName(uri: Uri): String {
        val seg = uri.lastPathSegment ?: return "Custom folder"
        return seg.substringAfter(':').ifBlank { "Custom folder" }
    }

    private fun createTempImageFile(): java.io.File? = try {
        java.io.File.createTempFile("camera_", ".jpg", getExternalFilesDir(Environment.DIRECTORY_PICTURES))
    } catch (e: Exception) { null }

    private fun requestAllPermissions() {
        val missing = RUNTIME_PERMISSIONS.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty())
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), PERMISSION_REQUEST_CODE)
    }

    /**
     * Injected on every page load. Two mechanisms to capture blob data before
     * the page can revoke the URL:
     *
     * 1. createObjectURL patch — stores base64 data as soon as a Blob URL is created.
     * 2. Click interceptor (capture phase) — fires synchronously on the user's tap,
     *    before the page's own handler can call revokeObjectURL. Reads the blob
     *    immediately and sends it to Android, bypassing setDownloadListener entirely.
     */
    private fun injectBlobHooks(view: WebView) {
        view.evaluateJavascript("""
            (function(){
                if(window.__pwBlobHookInstalled) return;
                window.__pwBlobHookInstalled = true;

                /* ── 1. Patch createObjectURL ─────────────────────── */
                var _create = URL.createObjectURL.bind(URL);
                var store   = {};
                window.__blobStore = store;

                URL.createObjectURL = function(obj){
                    var url = _create(obj);
                    if(obj instanceof Blob){
                        store[url] = { data: null, type: obj.type, ready: false };
                        try {
                            var r = new FileReader();
                            r.onloadend = function(){
                                var e = store[url];
                                if(e){ e.data = r.result; e.ready = true; }
                            };
                            r.readAsDataURL(obj);
                        } catch(ex){}
                    }
                    return url;
                };

                /* ── 2. Click interceptor (capture phase) ────────── */
                document.addEventListener('click', function(e){
                    /* Walk up the DOM to find an <a download> element */
                    var a = e.target;
                    while(a && a.nodeName !== 'A') a = a.parentElement;
                    if(!a) return;
                    var href = a.getAttribute('href') || '';
                    if(!href.startsWith('blob:')) return;
                    if(!a.hasAttribute('download') && a.target !== '_blank') return;

                    e.preventDefault();
                    e.stopImmediatePropagation();

                    var fname = (a.getAttribute('download') || '').trim() || href.split('/').pop() || 'download';
                    var mhint = a.type || '';
                    var dlId  = (Date.now() % 2000000) + Math.floor(Math.random()*1000);

                    function send(b64, type){
                        AndroidDownload.receiveBlob(b64, type||mhint, fname, dlId);
                    }
                    function sendErr(msg){
                        AndroidDownload.receiveBlob('','','ERR:'+msg, dlId);
                    }
                    function readBlob(blob){
                        var fr = new FileReader();
                        fr.onloadend = function(){
                            var b64 = fr.result ? fr.result.split(',')[1] : '';
                            if(b64) send(b64, blob.type); else sendErr('FileReader empty');
                        };
                        fr.onerror = function(){ sendErr('FileReader error'); };
                        fr.readAsDataURL(blob);
                    }

                    /* Check store first (data may already be ready from patch above) */
                    var entry = store[href];
                    if(entry && entry.ready && entry.data){
                        var b64 = entry.data.split(',')[1];
                        if(b64){ send(b64, entry.type); return; }
                    }

                    /* Fetch directly — we're in the same tick as the user gesture */
                    fetch(href)
                        .then(function(r){ return r.blob(); })
                        .then(readBlob)
                        .catch(function(){
                            /* If fetch failed but store entry has data now, use it */
                            entry = store[href];
                            if(entry && entry.ready && entry.data){
                                var b64 = entry.data.split(',')[1];
                                if(b64){ send(b64, entry.type); return; }
                            }
                            sendErr('fetch failed and blob store empty');
                        });
                }, true);   /* true = capture phase, runs before page handlers */
            })();
        """.trimIndent(), null)
    }

    override fun onBackPressed() {
        when {
            binding.fullscreenContainer.visibility == View.VISIBLE -> {
                binding.webView.webChromeClient // no-op; onHideCustomView handles it
            }
            binding.webView.canGoBack() -> binding.webView.goBack()
            else -> super.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        binding.webView.onResume()
        makeFullScreen()
        // Receive download errors directly when activity is visible
        DownloadService.errorCallback = { report -> showDownloadErrorDialog(report) }
    }

    override fun onPause() {
        super.onPause()
        binding.webView.onPause()
        CookieManager.getInstance().flush()
        // Let errors fall back to the notification while we're in background
        DownloadService.errorCallback = null
    }

    override fun onDestroy() {
        binding.webView.apply { clearHistory(); removeAllViews(); destroy() }
        super.onDestroy()
    }

    /**
     * Receives blob bytes from injected JS and hands them to DownloadService.
     * Writing the base64 to a cache file first avoids Intent size limits for large PDFs.
     */
    inner class BlobDownloadInterface {
        @android.webkit.JavascriptInterface
        fun receiveBlob(base64Data: String, mimeType: String, fileName: String, downloadId: Int) {
            if (base64Data.isEmpty()) {
                val rawMsg = if (fileName.startsWith("ERR:")) fileName.removePrefix("ERR:") else "No data received from blob URL"
                val report = ErrorReport(
                    fileName    = fileName.removePrefix("ERR:").ifBlank { "unknown file" },
                    url         = "[blob URL — in-page resource]",
                    error       = "JS blob fetch failed:\n$rawMsg\n\n" +
                                  "This usually means the blob URL expired before it could be read,\n" +
                                  "or a WebView security policy blocked cross-context blob access.",
                    isBlob      = true
                )
                runOnUiThread { showDownloadErrorDialog(report) }
                return
            }

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    // Decode and write to a temp cache file (avoids Binder/Intent size limits)
                    val bytes     = Base64.decode(base64Data, Base64.DEFAULT)
                    val cacheFile = File(cacheDir, "blob_$downloadId")
                    FileOutputStream(cacheFile).use { it.write(bytes) }

                    // Give the file a proper extension if the name lacks one
                    val safeName = if (fileName.contains('.')) fileName else {
                        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
                        "$fileName.$ext"
                    }

                    // Delegate saving + notification to DownloadService
                    ContextCompat.startForegroundService(this@MainActivity,
                        Intent(this@MainActivity, DownloadService::class.java).apply {
                            action = DownloadService.ACTION_START
                            putExtra(DownloadService.EXTRA_DOWNLOAD_ID, downloadId)
                            putExtra(DownloadService.EXTRA_URL,         cacheFile.absolutePath)
                            putExtra(DownloadService.EXTRA_FILE_NAME,   safeName)
                            putExtra(DownloadService.EXTRA_MIME_TYPE,   mimeType)
                            putExtra(DownloadService.EXTRA_IS_BLOB,     true)
                        })
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity,
                            "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}

package com.pwlive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.webkit.*
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.pwlive.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var cameraImageUri: Uri? = null
    private var insetsController: WindowInsetsControllerCompat? = null

    companion object {
        private const val HOME_URL = "https://www.pw.live/"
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
                // blob: URLs live only in WebView's JS sandbox — fetch via injected JS,
                // cache the bytes, then let DownloadService handle the rest.
                val safeFile = fileName.replace("'", "\\'")
                val safeMime = mimetype.replace("'", "\\'")
                val js = """
                    (function(){
                        fetch('$url')
                            .then(function(r){ return r.blob(); })
                            .then(function(blob){
                                var reader = new FileReader();
                                reader.onloadend = function(){
                                    var b64 = reader.result.split(',')[1];
                                    AndroidDownload.receiveBlob(b64, blob.type || '$safeMime', '$safeFile', $downloadId);
                                };
                                reader.readAsDataURL(blob);
                            })
                            .catch(function(e){
                                AndroidDownload.receiveBlob('','','ERR:'+e.message,$downloadId);
                            });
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
        binding.swipeRefresh.setOnRefreshListener { binding.webView.reload() }
        binding.swipeRefresh.setColorSchemeResources(
            android.R.color.holo_blue_bright,
            android.R.color.holo_orange_light
        )
        // Only allow pull-to-refresh when WebView is scrolled all the way to the top.
        // Without this, any downward swipe mid-page triggers a refresh instead of scrolling.
        // canScrollVertically(-1) returns true if there is content ABOVE the current viewport,
        // meaning the WebView can still scroll up → block the pull-to-refresh gesture.
        // This works correctly even when the page uses JS/CSS scrolling (scrollY is always 0 there).
        binding.swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            binding.webView.canScrollVertically(-1)
        }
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

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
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
    }

    override fun onPause() {
        super.onPause()
        binding.webView.onPause()
        CookieManager.getInstance().flush()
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
                val msg = if (fileName.startsWith("ERR:")) fileName.removePrefix("ERR:") else "No data received"
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Download failed: $msg", Toast.LENGTH_LONG).show()
                }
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

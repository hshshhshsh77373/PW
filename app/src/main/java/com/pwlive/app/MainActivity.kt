package com.pwlive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.Settings
import android.util.Base64
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.pwlive.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap

class MainActivity : AppCompatActivity() {

    private data class PendingBlobTransfer(
        val file: File,
        val output: FileOutputStream,
        val fileName: String,
        val mimeType: String
    )

    private lateinit var binding: ActivityMainBinding
    private val pendingBlobTransfers = ConcurrentHashMap<Int, PendingBlobTransfer>()
    private val jsHandledDownloadEvents = ConcurrentHashMap<String, Long>()
    private var mainWebViewStateToken = MainWebViewStateStore.newToken()
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var cameraImageUri: Uri? = null
    private var pendingCustomScriptImportDialog: AlertDialog? = null
    private var pendingCustomScriptImportManualOnly = false
    private var customScriptsRunTabSelected = false
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var pendingWebPermissionResources: Array<String> = emptyArray()
    private var pendingGeolocationOrigin: String? = null
    private var pendingGeolocationCallback: GeolocationPermissions.Callback? = null
    private var insetsController: WindowInsetsControllerCompat? = null

    // Vol Up + Vol Down combo → settings panel
    private var volUpMs  = 0L
    private var volDownMs = 0L

    // Four-finger tap → settings panel (kept independent of the volume shortcut).
    private var trackingFourFingerTap = false
    private var capturedFourFingerTap = false
    private var fourFingerTapStartMs = 0L

    // ── Floating panel ────────────────────────────────────────────────────────
    private var floatingPanel: FrameLayout? = null          // outer container in root
    private var panelCard: LinearLayout? = null             // the actual card
    private var panelContentArea: LinearLayout? = null      // rebuilt on each open
    private var panelScrollView: ScrollView? = null
    private var panelResizeHandle: View? = null
    private var miniPillView: View? = null
    private var isMinimized = false
    private var studyToolsPanel: StudyToolsPanel? = null
    private var siteDataPanel: SiteDataPanel? = null
    private var siteDataPageUrl: String? = null

    // Saved position/size across opens
    private var panelTransX      = Float.MIN_VALUE
    private var panelTransY      = Float.MIN_VALUE
    private var panelWidth       = 0      // 0 = use default
    private var panelScrollHeight = 0     // 0 = use default (55 % screen)

    // ── Floating calculator ────────────────────────────────────────────────────
    private var floatingCalculatorEnabled = false
    private var calculatorLauncher: ImageView? = null
    private var calculatorWindow: FloatingCalculatorView? = null
    private var calculatorMaximized = false
    private var calculatorRestoreWidth = 0
    private var calculatorRestoreX = 0f
    private var calculatorRestoreY = 0f
    private var calculatorRestoreScale = 1f

    // ── Filter chip state ─────────────────────────────────────────────────────
    private var activeFilterChip = "errors"
    private var activeErrorLogTab = "app"
    private var chipOrder = mutableListOf("all", "controls", "terminal", "errors", "display", "downloads", "tools", "sitedata", "ai", "videoplayer", "visualeffects")

    // ── Popup window (Google Sign-In etc.) ───────────────────────────────────
    private var popupDialog: android.app.Dialog? = null
    private val aiPopupDialogs = mutableMapOf<WebView, android.app.Dialog>()

    // ── Live feature flags ────────────────────────────────────────────────────
    private var volumeLocked         = false
    private var keepScreenOnEnabled  = true
    private var desktopSiteEnabled   = false
    private var showStatusBarEnabled    = false
    private var darkModeEnabled         = false
    private var webViewBelowStatusBar   = false  // WebView top-padded below status bar area
    private var statusBarHeight         = 0       // real px height captured from window insets
    private var mobileUserAgent         = ""
    private var forceInAppEnabled       = false   // Forces ALL http/https links to open inside WebView
    private data class PendingAddressSearch(
        val query: String,
        val requestedUrl: String,
        var activeUrl: String? = null
    )
    @Volatile private var pendingAddressSearch: PendingAddressSearch? = null
    @Volatile private var adBlockEnabled = true    // Enabled by default; request and page filtering
    @Volatile private var adBlockPageUrl = ""
    private var adBlockDocumentStartScriptHandler: ScriptHandler? = null
    private var blobDocumentStartScriptHandler: ScriptHandler? = null
    private val adBlockEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AdBlockEngine(applicationContext) {
            runOnUiThread {
                if (!isFinishing && ::binding.isInitialized && adBlockEnabled) {
                    val currentUrl = binding.webView.url
                    if (!currentUrl.isNullOrBlank()) injectAdBlockCosmetics(binding.webView, currentUrl)
                    if (floatingPanel?.isShown == true) refreshPanelContent()
                }
            }
        }
    }
    private val adBlockCosmeticScript by lazy(LazyThreadSafetyMode.NONE) {
        assets.open("adblock_cosmetics.js").bufferedReader().use { it.readText() }
    }
    private val adBlockEarlyCosmeticScript by lazy(LazyThreadSafetyMode.NONE) {
        assets.open("adblock_early_cosmetics.js").bufferedReader().use { it.readText() }
    }
    private val youtubeAdBlockerScript by lazy(LazyThreadSafetyMode.NONE) {
        assets.open("youtube_ad_blocker.js").bufferedReader().use { it.readText() }
    }
    private var lockZoomEnabled         = false   // Disables pinch-to-zoom
    private val activeVisualEffects     = mutableSetOf<String>()   // IDs of currently-on visual effects
    private val aiChatHistory           = mutableListOf<Pair<String,String>>() // (role, content)
    private val aiPendingRunLogs        = mutableListOf<String>()              // logs from last JS run
    private val activeAiFeatures        = mutableSetOf<String>()              // IDs of enabled AI features
    private val activeScripts           = mutableMapOf<String, String>()      // codeKey → cleanupJs (from "// To disable:" comment)

    // ── Custom Scripts Manager state ───────────────────────────────────────────
    /** All saved user scripts (maintained in display order). */
    private val customScriptsList   = mutableListOf<CustomScript>()
    /** IDs of scripts that are currently enabled. */
    private val activeCustomScripts = mutableSetOf<String>()

    // ── JS Console ────────────────────────────────────────────────────────────
    data class ConsoleEntry(val type: String, val msg: String, val timeMs: Long = System.currentTimeMillis())
    private data class ConsoleBadge(val total: Int, val errors: Int, val warns: Int)
    data class AiFeature(val id: String, val name: String, val icon: String,
                         val description: String, val enableJs: String, val disableJs: String)

    private data class AiProviderOption(
        val id: String,
        val name: String,
        val homeUrl: String,
        val faviconDomain: String,
        val accent: Int
    )

    /**
     * A user-saved JavaScript snippet that becomes a permanent ON/OFF toggle.
     *
     * @param id          Unique ID (UUID-like, never changes)
     * @param name        Display name
     * @param icon        Emoji or short text icon
     * @param script      The JavaScript to run
     * @param enabled     Whether the toggle is ON
     * @param category    Optional category label
     * @param runTiming   "page_start" (onPageStarted) or "page_end" (onPageFinished)
     * @param domains     Comma-separated allowed domains, "" = all sites
     * @param pinned      Whether this script should stay at the top of the list
     */
    data class CustomScript(
        val id: String,
        val name: String,
        val icon: String,
        val script: String,
        val enabled: Boolean,
        val category: String = "",
        val runTiming: String = "page_end",
        val domains: String = "",
        val pinned: Boolean = false,
        val manualOnly: Boolean = false
    )
    private val consoleLog           = mutableListOf<ConsoleEntry>()
    private val consoleLogQueueLock = Any()
    private val pendingConsoleLogs = ArrayDeque<ConsoleEntry>()
    private var consoleLogDrainPosted = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val consoleBadgeUpdatePosted = AtomicBoolean(false)
    @Volatile private var latestConsoleBadge = ConsoleBadge(0, 0, 0)
    private var isConsoleMode        = false
    private var isConsoleInPanelTab  = false
    private var devToolsController: WebViewDevToolsController? = null
    private var terminalBoundsSyncPosted = false
    private var lastTerminalBoundsCommand: String? = null
    private var chipBarWrapper       : LinearLayout? = null
    private var aiStickyContainer    : LinearLayout? = null   // AI chat input pinned below scroll
    private var aiBrowserToolbar     : LinearLayout? = null   // Native controls below the active AI WebView
    // consoleView removed — panel is never swapped during console mode
    private var aiWebView            : android.webkit.WebView? = null  // ChatGPT.com WebView in AI tab
    private var deepSeekWebView      : android.webkit.WebView? = null  // DeepSeek WebView in AI tab
    private val otherAiWebViews      = mutableMapOf<String, android.webkit.WebView>()
    private val aiProviderIconCache  = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    private val aiProviderIconExecutor by lazy { java.util.concurrent.Executors.newFixedThreadPool(3) }
    private val aiProviderIconLock = Any()
    private val aiProviderIconLoading = mutableSetOf<String>()
    private val aiProviderIconCallbacks = mutableMapOf<String, MutableList<(Bitmap?) -> Unit>>()
    private var activeAiProvider     = "chatgpt"
    private var startupAiProviderId = "chatgpt"
    private var startupAiDefaultPending = true
    private var aiProviderBtn        : FrameLayout? = null // header button showing the current AI provider
    private var aiProviderBtnIcon    : ImageView? = null
    private var aiProviderBtnFallback: TextView? = null
    private val aiProviderOptions = listOf(
        AiProviderOption("chatgpt", "ChatGPT", "https://chatgpt.com/", "chatgpt.com", Color.parseColor("#10A37F")),
        AiProviderOption("deepseek", "DeepSeek", "https://chat.deepseek.com/", "chat.deepseek.com", Color.parseColor("#4D9EFF")),
        AiProviderOption("claude", "Claude", "https://claude.ai/", "claude.ai", Color.parseColor("#D97757")),
        AiProviderOption("gemini", "Gemini", "https://gemini.google.com/app", "gemini.google.com", Color.parseColor("#8E75FF")),
        AiProviderOption("perplexity", "Perplexity", "https://www.perplexity.ai/", "perplexity.ai", Color.parseColor("#20B8CD")),
        AiProviderOption("copilot", "Copilot", "https://copilot.microsoft.com/", "copilot.microsoft.com", Color.parseColor("#4C8BF5")),
        AiProviderOption("notebooklm", "NotebookLM", "https://notebooklm.google.com/", "notebooklm.google.com", Color.parseColor("#8AB4F8")),
        AiProviderOption("poe", "Poe", "https://poe.com/", "poe.com", Color.parseColor("#8B72F8")),
        AiProviderOption("qwen", "Qwen", "https://chat.qwen.ai/", "chat.qwen.ai", Color.parseColor("#6A8BFF"))
    )

    // ── VideoPlayer panel state ───────────────────────────────────────────────
    private var videoPlayerLocked    = false
    private var dtSeekEnabled        = false
    private var videoPlaybackRate    = 1.0f
    // Prevent duplicate video-detection calls while the panel is being opened.
    private var videoDetectInFlight  = false
    private data class DetectedVideoBounds(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    )
    private var pipFeatureEnabled = false
    private var videoPlaybackActive = false
    private var detectedVideoBounds: DetectedVideoBounds? = null
    private var videoIntrinsicWidth = 0
    private var videoIntrinsicHeight = 0
    private var pipButton: ImageButton? = null
    private var inPictureInPictureMode = false
    private var pipWasPlayingAtEntry = false
    private var pipResumeRunnable: Runnable? = null
    // Native annotation overlay shared by WebView videos and fullscreen custom views.
    private var annotationOverlayController: AnnotationOverlayController? = null
    private var pendingGlobalAnnotationStart = false
    private var globalAnnotationEnabled = false
    private var pendingGlobalCalculatorStart = false
    // Closure (set once the chip-bar is built) that refreshes chip highlight colours.
    private var refreshChipStates: (() -> Unit)? = null
    private var rebuildChipViews: (() -> Unit)? = null
    private val errorLogChangeListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && floatingPanel != null && activeFilterChip == "errors") {
                refreshPanelContent()
            }
        }
    }

    companion object {
        private const val ACTION_PIP_TOGGLE = "com.pwlive.app.action.PIP_TOGGLE"
        private const val ACTION_PIP_SEEK_BACK = "com.pwlive.app.action.PIP_SEEK_BACK"
        private const val ACTION_PIP_SEEK_FORWARD = "com.pwlive.app.action.PIP_SEEK_FORWARD"
        const val ACTION_OPEN_FLOATING_TOOLS = "com.pwlive.app.action.OPEN_FLOATING_TOOLS"
        @Volatile private var activePipActivity: WeakReference<MainActivity>? = null

        internal fun dispatchPipAction(action: String?) {
            val activity = activePipActivity?.get() ?: return
            activity.runOnUiThread { activity.handlePipAction(action) }
        }

        private const val HOME_URL          = "https://www.pw.live/"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private val DOWNLOAD_FILE_EXTENSIONS = setOf(
            "7z", "aac", "apk", "avi", "bin", "bmp", "bz2", "c", "csv", "doc", "docx",
            "dmg", "epub", "exe", "flac", "gif", "gz", "heic", "ico", "iso",
            "java", "jpeg", "jpg", "js", "json", "m4a", "m4v", "md", "mkv", "mov",
            "mp3", "mp4", "mpeg", "mpg", "odf", "odg", "odp", "ods", "odt", "ogg",
            "otf", "pdf", "png", "ppt", "pptx", "psd", "py", "rar", "rtf",
            "sh", "svg", "tar", "tif", "tiff", "ts", "txt", "wav", "webm", "webp",
            "woff", "woff2", "xls", "xlsx", "xml", "xz", "yaml", "yml", "zip"
        )
        const val PREFS_NAME                = "pw_settings"
        const val PREF_PTR                  = "pull_to_refresh_enabled"
        const val PREF_DOWNLOAD_URI         = "download_folder_uri"
        const val PREF_VOL_LOCK             = "volume_locked"
        const val PREF_KEEP_SCREEN          = "keep_screen_on"
        const val PREF_TEXT_ZOOM            = "text_zoom"
        const val PREF_CHIP_ORDER           = "chip_order"
        const val PREF_ACTIVE_CHIP          = "active_chip_filter"
        const val PREF_DESKTOP_SITE         = "desktop_site"
        const val PREF_DEFAULT_PAGE_URL     = "default_page_url"
        const val PREF_SHOW_STATUS_BAR        = "show_status_bar"
        const val PREF_DARK_MODE              = "dark_mode_enabled"
        const val PREF_WEBVIEW_BELOW_STATUS   = "webview_below_status_bar"
        const val PREF_FORCE_IN_APP           = "force_in_app"
        const val PREF_VISUAL_EFFECTS         = "visual_effects"
        const val PREF_AD_BLOCK               = "ad_block_enabled"
        const val PREF_LOCK_ZOOM              = "lock_zoom_enabled"
        const val PREF_GROQ_API_KEY           = "groq_api_key"
        const val PREF_OPENROUTER_API_KEY     = "openrouter_api_key"
        const val PREF_AI_FEATURES            = "ai_permanent_features"
        const val PREF_AI_FEAT_ACTIVE         = "ai_feat_active"
        const val PREF_CHAT_TIMESTAMP         = "ai_chat_first_msg_ts"  // 24h auto-clear
        const val PREF_VIDEO_PLAYBACK_RATE    = "video_playback_rate"
        const val PREF_PIP_ENABLED             = "picture_in_picture_enabled"
        const val PREF_GLOBAL_ANNOTATION       = "global_annotation_enabled"
        const val PREF_FLOATING_CALCULATOR     = "floating_calculator_enabled"
        const val PREF_FLOATING_CALCULATOR_SCALE = "floating_calculator_scale"
        const val PREF_FLOATING_ICON_X         = "floating_icon_x"
        const val PREF_FLOATING_ICON_Y         = "floating_icon_y"
        const val PREF_FLOATING_CALCULATOR_X   = "floating_calculator_x"
        const val PREF_FLOATING_CALCULATOR_Y   = "floating_calculator_y"
        private const val STATE_MAIN_WEBVIEW_URL = "main_webview_url"
        private const val STATE_MAIN_WEBVIEW_SNAPSHOT_TOKEN = "main_webview_snapshot_token"
        private const val STATE_AI_STARTUP_PROVIDER = "ai_startup_provider"
        private const val STATE_CUSTOM_SCRIPTS_RUN_TAB = "custom_scripts_run_tab"
        private const val STATE_CUSTOM_SCRIPT_IMPORT_MANUAL_ONLY = "custom_script_import_manual_only"
        private const val STATE_AI_STARTUP_DEFAULT_PENDING = "ai_startup_default_pending"
        private const val MAX_SAVED_WEBVIEW_URL_LENGTH = 8 * 1024
        private const val MAX_CONSOLE_LOGS_PER_DRAIN = 256
        private const val AD_BLOCK_FILTER_LIST_COUNT = 5
        private val FALLBACK_AD_DOMAINS = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "googletagservices.com", "adservice.google.com", "adservice.google.co.in",
            "pagead2.googlesyndication.com", "tpc.googlesyndication.com",
            "partner.googleadservices.com", "ads.google.com",
            "amazon-adsystem.com", "adnxs.com", "appnexus.com",
            "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
            "pubmatic.com", "rubiconproject.com", "openx.net", "openx.com",
            "smartadserver.com", "adsafeprotected.com", "casalemedia.com",
            "adform.net", "sharethrough.com", "indexexchange.com", "3lift.com",
            "triplelift.com", "inmobi.com", "smaato.com", "smaato.net",
            "exoclick.com", "trafficfactory.biz", "adcash.com", "popads.net",
            "propellerads.com", "adsterra.com", "clickadu.com", "hilltopads.net",
            "mgid.com", "revcontent.com", "advertising.com",
            "media.net", "adsrvr.org", "bidswitch.net", "adtech.de",
            "33across.com", "moatads.com", "mathtag.com"
        )

        // ── Custom Scripts Manager ─────────────────────────────────────────────
        const val PREF_CUSTOM_SCRIPTS         = "custom_scripts_list"      // JSON array
        const val PREF_CS_ACTIVE              = "custom_scripts_active"    // comma-sep enabled IDs
        const val PREF_CS_ORDER               = "custom_scripts_order"     // comma-sep ordered IDs
        private const val PREF_CS_PW_BUNDLE_SEEDED = "custom_scripts_pw_bundle_seeded_v1"
        private const val PREF_CS_AAKASH_MANUAL_SEEDED = "custom_scripts_aakash_manual_seeded_v1"
        private const val CS_ID_PW_NEXT_LECTURE_V24 = "pw_next_lecture_v24"
        private const val CS_ID_PW_SUBJECT_NAV_V52 = "pw_subject_navigation_buttons_v52"

        // ── ChatGPT WebView persistence ────────────────────────────────────────
        const val PREF_CHATGPT_URL            = "chatgpt_last_url"         // last visited URL
        const val PREF_CHATGPT_HISTORY        = "chatgpt_url_history"      // JSON array of URLs (back stack)
        const val PREF_CHATGPT_DEFAULT_URL    = "chatgpt_default_url"      // legacy default, migrated to the AI tab default
        const val PREF_CHATGPT_DEFAULT_ENABLED = "chatgpt_default_enabled" // legacy enable flag
        const val PREF_AI_TAB_DEFAULT_URL     = "ai_tab_default_url"
        const val PREF_AI_TAB_DEFAULT_ENABLED = "ai_tab_default_enabled"

        // ── DeepSeek WebView persistence ───────────────────────────────────────
        const val PREF_DEEPSEEK_URL           = "deepseek_last_url"        // last visited URL
        const val PREF_DEEPSEEK_HISTORY       = "deepseek_url_history"     // JSON array of URLs (back stack)
        const val PREF_DEEPSEEK_DEFAULT_URL   = "deepseek_default_url"     // user-chosen default/home URL

        // ── Last-used AI provider ──────────────────────────────────────────────
        const val PREF_LAST_AI_PROVIDER       = "last_ai_provider"         // selected AI provider id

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
        private const val WEB_PERMISSION_REQUEST_CODE = 101
        private const val GEOLOCATION_PERMISSION_REQUEST_CODE = 102
        private const val FOUR_FINGER_MAX_DOWN_SPREAD_MS = 1500L
    }

    // ── File chooser launcher ─────────────────────────────────────────────────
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
            cameraImageUri = null
        }

    // ── SAF folder picker ─────────────────────────────────────────────────────
    private val folderPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(PREF_DOWNLOAD_URI, uri.toString()).apply()
                Toast.makeText(this, "Download folder updated ✓", Toast.LENGTH_SHORT).show()
                // Refresh panel content so the new folder name shows
                refreshPanelContent()
            }
        }

    // ── Custom script JSON picker ────────────────────────────────────────────
    private val customScriptJsonPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch {
                val raw = try {
                    withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() }
                            ?: throw IllegalStateException("Could not open the selected file")
                    }
                } catch (error: Exception) {
                    Toast.makeText(
                        this@MainActivity,
                        "Could not read JSON file: ${error.message?.take(80) ?: "unknown error"}",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                if (importCustomScriptsJson(raw, pendingCustomScriptImportManualOnly)) {
                    pendingCustomScriptImportDialog?.dismiss()
                    pendingCustomScriptImportDialog = null
                }
            }
        }

    // ── onCreate ──────────────────────────────────────────────────────────────
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        customScriptsRunTabSelected = savedInstanceState
            ?.getBoolean(STATE_CUSTOM_SCRIPTS_RUN_TAB, false)
            ?: false
        pendingCustomScriptImportManualOnly = savedInstanceState
            ?.getBoolean(STATE_CUSTOM_SCRIPT_IMPORT_MANUAL_ONLY, false)
            ?: false
        activePipActivity = WeakReference(this)
        AppErrorDiagnostics.addListener(errorLogChangeListener)

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        volumeLocked         = prefs.getBoolean(PREF_VOL_LOCK, false)
        keepScreenOnEnabled  = prefs.getBoolean(PREF_KEEP_SCREEN, true)
        desktopSiteEnabled   = prefs.getBoolean(PREF_DESKTOP_SITE, false)
        showStatusBarEnabled  = prefs.getBoolean(PREF_SHOW_STATUS_BAR, false)
        darkModeEnabled       = prefs.getBoolean(PREF_DARK_MODE, false)
        webViewBelowStatusBar = prefs.getBoolean(PREF_WEBVIEW_BELOW_STATUS, false)
        forceInAppEnabled     = prefs.getBoolean(PREF_FORCE_IN_APP, false)
        // Turn protection on for new installs while preserving an explicit saved choice.
        adBlockEnabled        = prefs.getBoolean(PREF_AD_BLOCK, true)
        lockZoomEnabled       = prefs.getBoolean(PREF_LOCK_ZOOM, false)
        val savedAiProvider = prefs.getString(PREF_LAST_AI_PROVIDER, "chatgpt") ?: "chatgpt"
        activeAiProvider = aiProviderOptions.firstOrNull { it.id == savedAiProvider }?.id ?: "chatgpt"
        startupAiProviderId = savedInstanceState
            ?.getString(STATE_AI_STARTUP_PROVIDER)
            ?: activeAiProvider
        startupAiDefaultPending = savedInstanceState
            ?.getBoolean(STATE_AI_STARTUP_DEFAULT_PENDING, true)
            ?: true
        videoPlaybackRate     = prefs.getFloat(PREF_VIDEO_PLAYBACK_RATE, 1.0f).coerceIn(0.25f, 5.0f)
        pipFeatureEnabled     = prefs.getBoolean(PREF_PIP_ENABLED, false)
        globalAnnotationEnabled = prefs.getBoolean(PREF_GLOBAL_ANNOTATION, false)
        floatingCalculatorEnabled = prefs.getBoolean(PREF_FLOATING_CALCULATOR, false)

        // Load chip order (merge with defaults so new sections always appear)
        val savedOrder = prefs.getString(PREF_CHIP_ORDER, null)
        if (savedOrder != null) {
            val defaults = listOf("all", "controls", "terminal", "errors", "display", "downloads", "tools", "sitedata", "ai", "videoplayer", "visualeffects", "customscripts")
            val parsed   = savedOrder.split(",").filter { it.isNotBlank() }
            val ordered  = parsed.filter { it in defaults }.toMutableList()
            defaults.filter { it !in ordered }.forEach { id ->
                if (id == "terminal") {
                    val controlsIndex = ordered.indexOf("controls")
                    ordered.add(if (controlsIndex >= 0) controlsIndex + 1 else 0, id)
                } else {
                    ordered.add(id)
                }
            }
            chipOrder = ordered
        } else {
            // First launch — Terminal follows Controls; Scripts remains included.
            chipOrder = mutableListOf("all", "controls", "terminal", "errors", "display", "downloads", "tools", "sitedata", "ai", "videoplayer", "visualeffects", "customscripts")
        }
        activeFilterChip = (prefs.getString(PREF_ACTIVE_CHIP, "errors") ?: "errors")
            .takeIf { it in chipOrder } ?: "errors"

        // Load saved visual effects
        prefs.getString(PREF_VISUAL_EFFECTS, "")
            ?.split(",")?.filter { it.isNotBlank() }
            ?.forEach { activeVisualEffects.add(it) }
        prefs.getString(PREF_AI_FEAT_ACTIVE, "")
            ?.split(",")?.filter { it.isNotBlank() }
            ?.forEach { activeAiFeatures.add(it) }

        // Load saved custom scripts
        loadCustomScriptsFromPrefs(prefs)
        seedBundledPwScriptsIfNeeded(prefs)
        seedAakashManualScriptsIfNeeded(prefs)

        // Keep screen on — honour saved preference
        if (keepScreenOnEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // Transparent bars BEFORE layout to avoid black-bar flash
        window.statusBarColor     = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.post {
            if (floatingCalculatorEnabled &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this))
            ) {
                startGlobalCalculatorOverlay(showToast = false)
            }
        }
        annotationOverlayController = AnnotationOverlayController(
            this,
            binding.root as FrameLayout,
            binding.webView
        )
        setupPipButton()

        makeFullScreen()
        requestAllPermissions()
        setupAdBlockServiceWorkerInterception()
        setupWebView()
        if (adBlockEnabled) adBlockEngine.refreshListsIfStale()
        setupSwipeRefresh()
        // Apply WebView below-status-bar padding after first layout pass
        binding.root.post { applyWebViewBelowStatusBar(webViewBelowStatusBar) }

        mainWebViewStateToken = savedInstanceState
            ?.getString(STATE_MAIN_WEBVIEW_SNAPSHOT_TOKEN)
            ?.takeIf { it.isNotBlank() }
            ?: MainWebViewStateStore.newToken()

        val savedWebViewUrl = savedInstanceState
            ?.getString(STATE_MAIN_WEBVIEW_URL)
            ?.takeIf { it.isNotBlank() && it.length <= MAX_SAVED_WEBVIEW_URL_LENGTH }
        val savedWebViewState = savedInstanceState
            ?.getString(STATE_MAIN_WEBVIEW_SNAPSHOT_TOKEN)
            ?.let { MainWebViewStateStore.restore(this, it) }
        val restoredWebView = savedWebViewState?.let { state ->
            runCatching { binding.webView.restoreState(state) }.getOrNull()
        }
        if (restoredWebView == null) {
            val defaultUrl = prefs.getString(PREF_DEFAULT_PAGE_URL, HOME_URL) ?: HOME_URL
            binding.webView.loadUrl(savedWebViewUrl ?: defaultUrl)
        }
        binding.root.post { handleFloatingToolsIntent(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleFloatingToolsIntent(intent)
    }

    private fun handleFloatingToolsIntent(intent: Intent?) {
        if (intent?.action != ACTION_OPEN_FLOATING_TOOLS) return
        activeFilterChip = "tools"
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putString(PREF_ACTIVE_CHIP, "tools").apply()
        binding.root.post {
            if (!isFinishing) openSettingsPanel("tools")
        }
    }

    private fun setFloatingCalculatorEnabled(enabled: Boolean) {
        if (enabled) {
            floatingCalculatorEnabled = startGlobalCalculatorOverlay()
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(PREF_FLOATING_CALCULATOR, floatingCalculatorEnabled).apply()
        } else {
            floatingCalculatorEnabled = false
            closeFloatingCalculator()
            calculatorLauncher?.let { (binding.root as FrameLayout).removeView(it) }
            calculatorLauncher = null
            stopGlobalCalculatorOverlay()
        }
        GlobalCalculatorTileService.requestRefresh(this)
    }

    private fun showCalculatorLauncher() {
        if (calculatorLauncher != null || !::binding.isInitialized) return
        val root = binding.root as FrameLayout
        val dp = resources.displayMetrics.density
        fun px(value: Int) = (value * dp + 0.5f).toInt()

        val launcher = ImageView(this).apply {
            setImageResource(R.drawable.calculator_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = null
            backgroundTintList = null
            contentDescription = "Open floating calculator"
            setPadding(0, 0, 0, 0)
            clipToOutline = false
            elevation = px(8).toFloat()
        }
        val params = FrameLayout.LayoutParams(px(82), px(82)).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = px(26)
            topMargin = px(180)
        }
        root.addView(launcher, params)
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false
        launcher.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = view.translationX
                    startY = view.translationY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!moved && dx * dx + dy * dy > px(6) * px(6)) moved = true
                    if (moved) {
                        val minX = -view.left.toFloat()
                        val maxX = (root.width - view.right).toFloat().coerceAtLeast(minX)
                        val minY = -view.top.toFloat()
                        val maxY = (root.height - view.bottom).toFloat().coerceAtLeast(minY)
                        view.translationX = (startX + dx).coerceIn(minX, maxX)
                        view.translationY = (startY + dy).coerceIn(minY, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        view.performClick()
                        openFloatingCalculator()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        launcher.bringToFront()
        calculatorLauncher = launcher
    }

    private fun openFloatingCalculator() {
        if (calculatorWindow != null || !::binding.isInitialized) return
        val root = binding.root as FrameLayout
        val dp = resources.displayMetrics.density
        fun px(value: Int) = (value * dp + 0.5f).toInt()
        val availableWidth = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val width = (availableWidth - px(24)).coerceAtLeast(px(320)).coerceAtMost(px(560))
        val calculator = FloatingCalculatorView(
            context = this,
            onClose = { closeFloatingCalculator() },
            onMinimize = { closeFloatingCalculator() },
            onMaximize = { toggleCalculatorMaximize() },
            onDrag = { dx, dy -> moveFloatingCalculator(dx, dy) },
            onResize = { dx, dy -> resizeFloatingCalculator(dx, dy) }
        )
        val params = FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = px(26)
        }
        root.addView(calculator, params)
        calculator.bringToFront()
        calculator.pivotX = 0f
        calculator.pivotY = 0f
        calculatorMaximized = false
        calculatorWindow = calculator
    }

    private fun moveFloatingCalculator(dx: Float, dy: Float) {
        val calculator = calculatorWindow ?: return
        calculator.translationX += dx
        calculator.translationY += dy
    }

    private fun resizeFloatingCalculator(dx: Float, dy: Float) {
        val calculator = calculatorWindow ?: return
        val root = binding.root as? FrameLayout ?: return
        if (calculator.width <= 0 || root.width <= 0) return
        calculator.pivotX = 0f
        calculator.pivotY = 0f
        val delta = ((dx + dy) / 2f) / calculator.width.toFloat()
        // Keep only a tiny positive floor so the resize handle never becomes
        // mathematically inverted, but do not impose a practical size limit.
        calculator.scaleX = (calculator.scaleX + delta).coerceAtLeast(0.05f)
        calculator.scaleY = calculator.scaleX
    }

    private fun toggleCalculatorMaximize() {
        val calculator = calculatorWindow ?: return
        val root = binding.root as? FrameLayout ?: return
        val dp = resources.displayMetrics.density
        fun px(value: Int) = (value * dp + 0.5f).toInt()

        if (!calculatorMaximized) {
            calculatorRestoreWidth = calculator.layoutParams.width
            calculatorRestoreX = calculator.translationX
            calculatorRestoreY = calculator.translationY
            calculatorRestoreScale = calculator.scaleX
            calculator.layoutParams = calculator.layoutParams.apply {
                width = (root.width - px(16)).coerceAtLeast(px(320))
            }
            calculator.translationX = 0f
            calculator.translationY = 0f
            calculator.scaleX = 1f
            calculator.scaleY = 1f
            calculator.requestLayout()
            calculatorMaximized = true
        } else {
            calculator.layoutParams = calculator.layoutParams.apply {
                width = calculatorRestoreWidth
            }
            calculator.translationX = calculatorRestoreX
            calculator.translationY = calculatorRestoreY
            calculator.scaleX = calculatorRestoreScale
            calculator.scaleY = calculatorRestoreScale
            calculator.requestLayout()
            calculatorMaximized = false
        }
    }

    private fun closeFloatingCalculator() {
        calculatorWindow?.let { (binding.root as FrameLayout).removeView(it) }
        calculatorWindow = null
        calculatorMaximized = false
        calculatorLauncher?.bringToFront()
    }

    private fun makeFullScreen() {
        if (showStatusBarEnabled) {
            applyShowStatusBar()
        } else {
            hideSystemUI()
        }
    }

    /** Hide both status bar + nav bar (original full-screen behaviour). */
    private fun hideSystemUI() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            insetsController = WindowInsetsControllerCompat(window, binding.root).also { ctrl ->
                ctrl.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                ctrl.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } catch (e: Exception) {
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

    /** Show status bar only; nav bar stays hidden. */
    private fun applyShowStatusBar() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            insetsController = WindowInsetsControllerCompat(window, binding.root).also { ctrl ->
                ctrl.show(WindowInsetsCompat.Type.statusBars())
                ctrl.hide(WindowInsetsCompat.Type.navigationBars())
                ctrl.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } catch (e: Exception) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
        syncStatusBarColor()
    }

    /**
     * Sample the page background colour via JS and apply it to the status bar.
     * Falls back to black (good default for most sites with dark headers).
     * Respects darkModeEnabled: if dark mode is on the bar stays black.
     */
    private fun syncStatusBarColor() {
        if (!showStatusBarEnabled) return
        if (darkModeEnabled) {
            window.statusBarColor = Color.BLACK
            insetsController?.isAppearanceLightStatusBars = false
            return
        }
        binding.webView.evaluateJavascript("""
            (function() {
                try {
                    var el = document.elementFromPoint(window.innerWidth/2, 1) || document.body;
                    var bg = window.getComputedStyle(el).backgroundColor;
                    return bg || 'rgb(0,0,0)';
                } catch(e) { return 'rgb(0,0,0)'; }
            })()
        """.trimIndent()) { raw ->
            // raw is a JS string like "\"rgb(18, 18, 18)\""
            val parsed = raw.trim().removeSurrounding("\"")
            val color  = parseRgbString(parsed) ?: Color.BLACK
            runOnUiThread {
                window.statusBarColor = color
                val brightness = (Color.red(color) * 299 + Color.green(color) * 587 +
                                  Color.blue(color) * 114) / 1000
                insetsController?.isAppearanceLightStatusBars = brightness > 128
            }
        }
    }

    /** Parse "rgb(r,g,b)" or "rgba(r,g,b,a)" from JS getComputedStyle. */
    private fun parseRgbString(s: String): Int? {
        return try {
            val nums = s.removePrefix("rgb(").removePrefix("rgba(").removeSuffix(")")
                .split(",").map { it.trim().toFloat() }
            if (nums.size < 3) null
            else Color.rgb(nums[0].toInt(), nums[1].toInt(), nums[2].toInt())
        } catch (e: Exception) { null }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // WebView Below Status Bar
    // ─────────────────────────────────────────────────────────────────────────

    /** Apply (or remove) a top padding on the SwipeRefreshLayout equal to the
     *  status-bar height so the WebView content starts below that area.
     *  The strip that shows above the WebView is coloured to match the page. */
    private fun applyWebViewBelowStatusBar(enable: Boolean) {
        webViewBelowStatusBar = enable
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putBoolean(PREF_WEBVIEW_BELOW_STATUS, enable).apply()

        val h = if (enable) {
            when {
                statusBarHeight > 0 -> statusBarHeight
                else -> {
                    // Resource fallback before insets arrive
                    val rid = resources.getIdentifier("status_bar_height", "dimen", "android")
                    if (rid > 0) resources.getDimensionPixelSize(rid)
                    else (24 * resources.displayMetrics.density + 0.5f).toInt()
                }
            }
        } else 0

        binding.swipeRefresh.setPadding(0, h, 0, 0)

        if (enable) syncWebViewStripColor()
        else runOnUiThread { binding.root.setBackgroundColor(android.graphics.Color.TRANSPARENT) }
    }

    /** Read the top-of-page background colour via JS and apply it to the root
     *  FrameLayout strip that shows above the WebView in below-status-bar mode. */
    private fun syncWebViewStripColor() {
        if (!webViewBelowStatusBar) return
        if (darkModeEnabled) {
            runOnUiThread { binding.root.setBackgroundColor(android.graphics.Color.BLACK) }
            return
        }
        binding.webView.evaluateJavascript("""
            (function() {
                try {
                    var el = document.elementFromPoint(window.innerWidth / 2, 1) || document.body;
                    var bg = window.getComputedStyle(el).backgroundColor;
                    return bg || 'rgb(255,255,255)';
                } catch (e) { return 'rgb(255,255,255)'; }
            })()
        """.trimIndent()) { raw ->
            val parsed = raw.trim().removeSurrounding("\"")
            val color  = parseRgbString(parsed) ?: android.graphics.Color.WHITE
            runOnUiThread { binding.root.setBackgroundColor(color) }
        }
    }

    /** Toggle dark-mode CSS inversion on the WebView. */
    private fun applyDarkMode(enable: Boolean) {
        darkModeEnabled = enable
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putBoolean(PREF_DARK_MODE, enable).apply()
        injectDarkModeCSS(binding.webView, enable)
        // Keep status bar and below-status strip in sync
        if (showStatusBarEnabled) syncStatusBarColor()
        if (webViewBelowStatusBar) syncWebViewStripColor()
    }

    private fun injectDarkModeCSS(view: WebView, enable: Boolean) {
        if (enable) {
            view.evaluateJavascript("""
                (function(){
                    if (document.getElementById('__dm_style')) return;
                    var s = document.createElement('style');
                    s.id = '__dm_style';
                    s.textContent =
                        'html { filter: invert(1) hue-rotate(180deg) !important; background:#000 !important; }' +
                        'img, video, canvas, iframe, svg image, picture, embed, object' +
                        '{ filter: invert(1) hue-rotate(180deg) !important; }';
                    (document.head || document.documentElement).appendChild(s);
                })();
            """.trimIndent(), null)
        } else {
            view.evaluateJavascript("""
                (function(){
                    var s = document.getElementById('__dm_style');
                    if (s) s.remove();
                })();
            """.trimIndent(), null)
        }
    }

    private fun injectYouTubeAdBlocker(view: WebView, pageUrl: String) {
        if (!adBlockEnabled) return
        val host = Uri.parse(pageUrl).host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return
        try {
            view.evaluateJavascript(youtubeAdBlockerScript, null)
        } catch (error: Exception) {
            android.util.Log.w("PWAdBlocker", "Could not inject YouTube ad filtering", error)
        }
    }

    private fun injectAdBlockCosmetics(view: WebView, pageUrl: String) {
        if (!adBlockEnabled) return
        val selectors = adBlockEngine.cosmeticSelectorsFor(pageUrl)
        if (selectors.isEmpty()) return
        try {
            val selectorJson = org.json.JSONArray(selectors).toString()
            view.evaluateJavascript(
                "$adBlockCosmeticScript\nwindow.__pwApplyAdFilters($selectorJson);",
                null
            )
        } catch (error: Exception) {
            android.util.Log.w("PWAdBlocker", "Could not inject cosmetic ad filters", error)
        }
    }

    /**
     * Hide common third-party ad frames at document start, before a page can
     * briefly paint them. Filter-list requests and site-specific cosmetics
     * continue to handle the broader cases.
     */
    private fun updateAdBlockDocumentStartScript(view: WebView) {
        if (!adBlockEnabled) {
            adBlockDocumentStartScriptHandler?.remove()
            adBlockDocumentStartScriptHandler = null
            return
        }
        if (adBlockDocumentStartScriptHandler != null) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return

        runCatching {
            adBlockDocumentStartScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                view,
                adBlockEarlyCosmeticScript + "\n" + youtubeAdBlockerScript,
                setOf("*")
            )
        }.onFailure { error ->
            android.util.Log.w("PWAdBlocker", "Could not enable early ad cosmetics", error)
        }
    }

    private fun setupAdBlockServiceWorkerInterception() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
        ) return

        val activityRef = WeakReference(this)
        runCatching {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(
                        request: WebResourceRequest
                    ): WebResourceResponse? = activityRef.get()?.adBlockResponseFor(request)
                }
            )
        }.onFailure { error ->
            android.util.Log.w("PWAdBlocker", "Could not enable service worker filtering", error)
        }
    }

    /**
     * Applies the same network rules to normal WebView loads and service-worker
     * fetches. Main-frame navigation is included so ad redirects are covered too.
     */
    private fun adBlockResponseFor(request: WebResourceRequest): WebResourceResponse? {
        if (!adBlockEnabled) return null

        val requestUri = request.url
        val host = requestUri.host.orEmpty()
        val referer = request.requestHeaders.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val firstPartyUrl = referer ?: if (request.isForMainFrame) {
            requestUri.toString()
        } else {
            adBlockPageUrl
        }
        val resourceType = if (request.isForMainFrame) {
            AdBlockEngine.ResourceType.DOCUMENT
        } else {
            resourceTypeForAdBlockRequest(request)
        }
        val communityDecision = adBlockEngine.evaluate(
            requestUri.toString(),
            host,
            firstPartyUrl,
            resourceType
        )
        val shouldBlock = communityDecision ?: isFallbackAdRequest(requestUri, host)
        if (!shouldBlock) return null

        return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            mapOf("Cache-Control" to "no-store"),
            java.io.ByteArrayInputStream(ByteArray(0))
        )
    }

    private fun resourceTypeForAdBlockRequest(request: WebResourceRequest): AdBlockEngine.ResourceType {
        val headers = request.requestHeaders
        val destination = headers.entries
            .firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        when (destination) {
            "document" -> return AdBlockEngine.ResourceType.DOCUMENT
            "iframe", "frame", "embed", "object" -> return AdBlockEngine.ResourceType.SUBDOCUMENT
            "script" -> return AdBlockEngine.ResourceType.SCRIPT
            "style" -> return AdBlockEngine.ResourceType.STYLESHEET
            "image" -> return AdBlockEngine.ResourceType.IMAGE
            "font" -> return AdBlockEngine.ResourceType.FONT
            "audio", "video" -> return AdBlockEngine.ResourceType.MEDIA
        }

        val accept = headers.entries
            .firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if ("text/html" in accept) return AdBlockEngine.ResourceType.SUBDOCUMENT
        if ("text/css" in accept) return AdBlockEngine.ResourceType.STYLESHEET
        if ("image/" in accept) return AdBlockEngine.ResourceType.IMAGE
        if ("font/" in accept || "application/font" in accept) return AdBlockEngine.ResourceType.FONT
        if ("audio/" in accept || "video/" in accept) return AdBlockEngine.ResourceType.MEDIA

        val extension = request.url.encodedPath.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
        return when (extension) {
            "js", "mjs" -> AdBlockEngine.ResourceType.SCRIPT
            "css" -> AdBlockEngine.ResourceType.STYLESHEET
            "png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico" ->
                AdBlockEngine.ResourceType.IMAGE
            "woff", "woff2", "ttf", "otf", "eot" -> AdBlockEngine.ResourceType.FONT
            "mp4", "m3u8", "mpd", "webm", "mp3", "m4a", "aac", "ogg" ->
                AdBlockEngine.ResourceType.MEDIA
            "html", "htm" -> AdBlockEngine.ResourceType.SUBDOCUMENT
            else -> AdBlockEngine.ResourceType.XMLHTTPREQUEST
        }
    }

    private fun isFallbackAdRequest(uri: Uri, host: String): Boolean {
        val normalizedHost = host.lowercase(Locale.ROOT).trimEnd('.')
        if (normalizedHost == "youtube.com" || normalizedHost.endsWith(".youtube.com")) {
            // YouTube ads may share googlevideo.com with ordinary playback.
            // Only block its dedicated ad endpoints; never block googlevideo.
            val path = uri.encodedPath.orEmpty().lowercase(Locale.ROOT)
            if (path == "/pagead" ||
                path.startsWith("/pagead/") ||
                path == "/api/stats/ads" ||
                path.startsWith("/api/stats/ads/")
            ) return true
        }

        var candidate = normalizedHost
        while (candidate.isNotEmpty()) {
            if (candidate in FALLBACK_AD_DOMAINS) return true
            val dot = candidate.indexOf('.')
            if (dot < 0) break
            candidate = candidate.substring(dot + 1)
        }
        return false
    }

    private fun navigateFromAddressInput(rawInput: String) {
        val input = rawInput.trim()
        if (input.isEmpty()) {
            pendingAddressSearch = null
            binding.webView.loadUrl("https://www.google.com/")
            return
        }

        val url = resolveAddressInput(input)
        if (url == null) {
            pendingAddressSearch = null
            binding.webView.loadUrl(googleSearchUrl(input))
            return
        }

        pendingAddressSearch = PendingAddressSearch(
            query = input,
            requestedUrl = url
        )
        binding.webView.loadUrl(url)
    }

    private fun resolveAddressInput(input: String): String? {
        if (input.any { it.isWhitespace() }) return null

        val hasHttpScheme = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(input)
        if (hasHttpScheme) {
            val uri = try { Uri.parse(input) } catch (_: Exception) { return null }
            return input.takeIf {
                (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
                    !uri.host.isNullOrBlank()
            }
        }

        val candidate = if (input.startsWith("//")) "https:$input" else "https://$input"
        val host = try {
            Uri.parse(candidate).host?.lowercase(Locale.ROOT)?.trim('[', ']')
        } catch (_: Exception) {
            null
        } ?: return null
        val looksLikeHost = host == "localhost" ||
            host.contains('.') ||
            host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))
        return candidate.takeIf { looksLikeHost }
    }

    private fun googleSearchUrl(query: String): String =
        Uri.Builder()
            .scheme("https")
            .authority("www.google.com")
            .appendPath("search")
            .appendQueryParameter("q", query)
            .build()
            .toString()

    private fun addressUrlsMatch(first: String, second: String): Boolean {
        if (first == second) return true
        return try {
            val left = Uri.parse(first)
            val right = Uri.parse(second)
            left.scheme.equals(right.scheme, ignoreCase = true) &&
                left.host.equals(right.host, ignoreCase = true) &&
                left.port == right.port &&
                left.encodedPath.orEmpty().trimEnd('/') == right.encodedPath.orEmpty().trimEnd('/') &&
                left.encodedQuery == right.encodedQuery
        } catch (_: Exception) {
            false
        }
    }

    private fun fallbackFailedAddressToSearch(view: WebView, failedUrl: String): Boolean {
        val pending = pendingAddressSearch ?: return false
        val matchesRequest = addressUrlsMatch(failedUrl, pending.requestedUrl) ||
            pending.activeUrl?.let { addressUrlsMatch(failedUrl, it) } == true
        if (!matchesRequest) return false

        pendingAddressSearch = null
        binding.progressBar.visibility = View.GONE
        binding.swipeRefresh.isRefreshing = false
        if (!isNetworkAvailable()) {
            showNoInternetPage(view)
        } else {
            view.post {
                if (!isFinishing && view === binding.webView) {
                    view.loadUrl(googleSearchUrl(pending.query))
                }
            }
        }
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.webView
        val prefs   = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        // Capture real status-bar height from window insets so applyWebViewBelowStatusBar
        // always has an accurate value, even before the first layout pass.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            if (top > 0) {
                statusBarHeight = top
                if (webViewBelowStatusBar) binding.swipeRefresh.setPadding(0, statusBarHeight, 0, 0)
            }
            insets
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled   = true
            allowFileAccess   = true
            allowContentAccess = true
            loadWithOverviewMode = true
            useWideViewPort   = true
            builtInZoomControls  = !lockZoomEnabled
            displayZoomControls  = false
            setSupportZoom(!lockZoomEnabled)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode        = WebSettings.LOAD_DEFAULT
            textZoom         = prefs.getInt(PREF_TEXT_ZOOM, 100)
            userAgentString  = userAgentString.replace("wv", "").replace("Version/4.0 ", "")
        }

        // Store mobile UA so desktop-toggle can restore it later
        mobileUserAgent = webView.settings.userAgentString
        // Apply saved desktop-site preference
        if (desktopSiteEnabled) {
            webView.settings.userAgentString = DESKTOP_USER_AGENT
        }

        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        updateAdBlockDocumentStartScript(webView)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                val hasUserGesture = Build.VERSION.SDK_INT < Build.VERSION_CODES.N || request.hasGesture()
                if (request.isForMainFrame && hasUserGesture && isDirectDownloadUrl(url)) {
                    startHttpDownload(
                        url = url,
                        userAgent = view.settings.userAgentString,
                        contentDisposition = null,
                        mimeType = mimeTypeForUrl(url),
                        referer = view.url.orEmpty()
                    )
                    return true
                }
                return shouldHandleUrl(view, url)
            }

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (isDirectDownloadUrl(url)) {
                    startHttpDownload(
                        url = url,
                        userAgent = view.settings.userAgentString,
                        contentDisposition = null,
                        mimeType = mimeTypeForUrl(url),
                        referer = view.url.orEmpty()
                    )
                    return true
                }
                return shouldHandleUrl(view, url)
            }

            private fun shouldHandleUrl(view: WebView, url: String): Boolean {
                return when {
                    url.startsWith("https://www.pw.live") ||
                    url.startsWith("https://pw.live") ||
                    url.startsWith("https://api.pw.live") ||
                    url.startsWith("https://cdn.pw.live") ||
                    url.startsWith("https://learn.pw.live") -> false

                    // Force-in-app: all http/https URLs load inside the WebView, no dialog, no browser
                    forceInAppEnabled &&
                    (url.startsWith("http://") || url.startsWith("https://")) -> false

                    // System-level schemes — open directly, no dialog needed
                    url.startsWith("mailto:") || url.startsWith("tel:") ||
                    url.startsWith("whatsapp:") || url.startsWith("intent:") -> {
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        catch (e: ActivityNotFoundException) { /* ignore */ }
                        true
                    }

                    // All other external URLs — ask user first
                    else -> {
                        showOpenChoiceDialog(view, url)
                        true
                    }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (desktopSiteEnabled) {
                    // Reassert the desktop identity for every main-WebView URL/history change,
                    // including same-domain SPA routes that do not finish a new document load.
                    view.settings.userAgentString = DESKTOP_USER_AGENT
                    view.post {
                        if (desktopSiteEnabled) applyDesktopViewportOverride(view)
                    }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return adBlockResponseFor(request) ?: super.shouldInterceptRequest(view, request)
            }

            private fun showOpenChoiceDialog(view: WebView, url: String) {
                // Build a short human-readable label from the URL
                val displayUrl = try {
                    val u = Uri.parse(url)
                    val host = u.host?.removePrefix("www.") ?: url
                    val path = u.path?.trimStart('/')?.take(48)?.let { if (it.isNotEmpty()) "/$it" else "" } ?: ""
                    "$host$path"
                } catch (_: Exception) { url.take(72) }

                // ── Outer container ───────────────────────────────────────────
                val ctx = this@MainActivity
                val root = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 0, 0, 0)
                }

                // ── Icon + title row ──────────────────────────────────────────
                val titleRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpToPx(24), dpToPx(24), dpToPx(24), dpToPx(4))
                }
                val iconView = TextView(ctx).apply {
                    text = "🔗"
                    textSize = 24f
                    setPadding(0, 0, dpToPx(12), 0)
                }
                val titleText = TextView(ctx).apply {
                    text = "Open Link"
                    textSize = 18f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                }
                titleRow.addView(iconView)
                titleRow.addView(titleText)
                root.addView(titleRow)

                // ── URL label ─────────────────────────────────────────────────
                val urlLabel = TextView(ctx).apply {
                    text = displayUrl
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dpToPx(24), dpToPx(4), dpToPx(24), dpToPx(20))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                root.addView(urlLabel)

                // ── Divider ───────────────────────────────────────────────────
                val div = View(ctx).apply {
                    setBackgroundColor(Color.parseColor("#1E293B"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(1))
                }
                root.addView(div)

                // ── Option: Open in App ───────────────────────────────────────
                val optInApp = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpToPx(24), dpToPx(18), dpToPx(24), dpToPx(18))
                    isClickable = true
                    isFocusable = true
                    background = android.util.TypedValue().also { ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId.let { ContextCompat.getDrawable(ctx, it) }
                }
                val inAppTexts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                TextView(ctx).apply {
                    text = "Open in App"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#7C3AED"))
                }.also { inAppTexts.addView(it) }
                TextView(ctx).apply {
                    text = "Load inside this app — stay signed in"
                    textSize = 12f
                    setTextColor(Color.parseColor("#64748B"))
                    setPadding(0, dpToPx(2), 0, 0)
                }.also { inAppTexts.addView(it) }
                val inAppIcon = TextView(ctx).apply {
                    text = "📱"
                    textSize = 22f
                    setPadding(0, 0, dpToPx(16), 0)
                }
                optInApp.addView(inAppIcon)
                optInApp.addView(inAppTexts)
                root.addView(optInApp)

                // ── Divider ───────────────────────────────────────────────────
                root.addView(View(ctx).apply {
                    setBackgroundColor(Color.parseColor("#0F172A"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(1))
                })

                // ── Option: Open in Browser ───────────────────────────────────
                val optBrowser = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpToPx(24), dpToPx(18), dpToPx(24), dpToPx(18))
                    isClickable = true
                    isFocusable = true
                    background = android.util.TypedValue().also { ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId.let { ContextCompat.getDrawable(ctx, it) }
                }
                val browserTexts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                TextView(ctx).apply {
                    text = "Open in Browser"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#2563EB"))
                }.also { browserTexts.addView(it) }
                TextView(ctx).apply {
                    text = "Use Chrome or default browser"
                    textSize = 12f
                    setTextColor(Color.parseColor("#64748B"))
                    setPadding(0, dpToPx(2), 0, 0)
                }.also { browserTexts.addView(it) }
                val browserIcon = TextView(ctx).apply {
                    text = "🌐"
                    textSize = 22f
                    setPadding(0, 0, dpToPx(16), 0)
                }
                optBrowser.addView(browserIcon)
                optBrowser.addView(browserTexts)
                root.addView(optBrowser)

                // ── Build dialog ──────────────────────────────────────────────
                val dialog = AlertDialog.Builder(ctx, R.style.OpenLinkDialogTheme)
                    .setView(root)
                    .create()

                dialog.window?.apply {
                    setBackgroundDrawable(GradientDrawable().apply {
                        setColor(Color.parseColor("#0F172A"))
                        cornerRadius = dpToPx(20).toFloat()
                    })
                }

                optInApp.setOnClickListener {
                    dialog.dismiss()
                    view.loadUrl(url)
                }
                optBrowser.setOnClickListener {
                    dialog.dismiss()
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    catch (e: Exception) { view.loadUrl(url) }
                }

                dialog.show()
            }

            private fun dpToPx(dp: Int): Int =
                (dp * this@MainActivity.resources.displayMetrics.density + 0.5f).toInt()

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                siteDataPageUrl = url
                adBlockPageUrl = url
                pendingAddressSearch?.activeUrl = url
                if (desktopSiteEnabled) view.settings.userAgentString = DESKTOP_USER_AGENT
                binding.progressBar.visibility = View.VISIBLE
                videoPlaybackActive = false
                detectedVideoBounds = null
                videoIntrinsicWidth = 0
                videoIntrinsicHeight = 0
                updatePipButtonPosition()
                annotationOverlayController?.setVideoDetected(false)
                studyToolsPanel?.onPageNavigationStarted()
                siteDataPanel?.onMainPageStarted(url)
                updateSiteDataChipAvailability(url)
                injectBlobHooks(view)
                injectConsoleHooks(view)
                injectPlaybackRate(view)
                // Inject "page_start" custom scripts
                injectCustomScriptsForTiming(view, url, "page_start")
            }

            override fun onPageFinished(view: WebView, url: String) {
                siteDataPageUrl = url
                siteDataPanel?.onMainPageFinished(
                    url,
                    activeFilterChip == "sitedata" && !isMinimized && floatingPanel?.isShown == true
                )
                updateSiteDataChipAvailability(url)
                injectWebErrorHooks(view)
                binding.progressBar.visibility = View.GONE
                binding.swipeRefresh.isRefreshing = false
                pendingAddressSearch?.let { pending ->
                    if (addressUrlsMatch(url, pending.requestedUrl) ||
                        pending.activeUrl?.let { addressUrlsMatch(url, it) } == true
                    ) {
                        pendingAddressSearch = null
                    }
                }

                // YouTube serves some ads using first-party player/video
                // requests, which cannot be safely blocked at the network layer.
                injectAdBlockCosmetics(view, url)
                injectYouTubeAdBlocker(view, url)

                // ── Dark mode: re-inject CSS on every new page ─────────────
                if (darkModeEnabled) injectDarkModeCSS(view, true)

                // ── Status bar colour sync after page paint ────────────────
                if (showStatusBarEnabled) {
                    view.postDelayed({ syncStatusBarColor() }, 300)
                }
                // ── WebView strip colour sync (below-status-bar mode) ──────
                if (webViewBelowStatusBar) {
                    view.postDelayed({ syncWebViewStripColor() }, 350)
                }

                // Reapply after every document load. The installed observer and
                // History API hooks keep the desktop viewport enforced if a site
                // changes it later or navigates within a single-page app.
                if (desktopSiteEnabled) applyDesktopViewportOverride(view)

                // ── Re-apply active visual effects on every new page ──────
                if (activeVisualEffects.isNotEmpty()) {
                    vfxAllEffects.filter { activeVisualEffects.contains(it.id) }
                        .forEach { fx -> view.evaluateJavascript(fx.enableJs, null) }
                }

                // ── Re-apply active AI permanent features ─────────────────
                if (activeAiFeatures.isNotEmpty()) {
                    val aiJson = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                        .getString(PREF_AI_FEATURES, "[]") ?: "[]"
                    try {
                        val arr = org.json.JSONArray(aiJson)
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            if (activeAiFeatures.contains(o.optString("id"))) {
                                val js = o.optString("enableJs")
                                if (js.isNotBlank()) view.evaluateJavascript(js, null)
                            }
                        }
                    } catch (_: Exception) {}
                }

                // ── App-banner suppression ─────────────────────────────────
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

                // ── Inject "page_end" custom scripts ──────────────────────
                injectCustomScriptsForTiming(view, url, "page_end")
                injectPlaybackRate(view)
                injectVideoDetection(view)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    runCatching {
                        AppErrorDiagnostics.record(
                            context = applicationContext,
                            category = "WEB_NAVIGATION_ERROR",
                            title = "Web page failed to load",
                            message = error.description?.toString() ?: "WebView error ${error.errorCode}",
                            details = "WebView error code: ${error.errorCode}",
                            source = request.url.toString()
                        )
                    }
                }
                if (request.isForMainFrame) {
                    if (fallbackFailedAddressToSearch(view, request.url.toString())) return
                    binding.progressBar.visibility = View.GONE
                    binding.swipeRefresh.isRefreshing = false
                    if (!isNetworkAvailable()) showNoInternetPage(view)
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                    runCatching {
                        AppErrorDiagnostics.record(
                            context = applicationContext,
                            category = "WEB_HTTP_ERROR",
                            title = "Web page returned an HTTP error",
                            message = "HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase.orEmpty()}".trim(),
                            details = errorResponse.responseHeaders
                                ?.entries
                                ?.take(20)
                                ?.joinToString("\n") { "${it.key}: ${it.value}" }
                                .orEmpty(),
                            source = request.url.toString()
                        )
                    }
                    fallbackFailedAddressToSearch(view, request.url.toString())
                }
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail
            ): Boolean {
                runCatching {
                    AppErrorDiagnostics.record(
                        context = applicationContext,
                        category = "WEBVIEW_RENDERER_CRASH",
                        title = if (detail.didCrash()) "WebView renderer crashed" else "WebView renderer was stopped",
                        message = "The page rendering process ended unexpectedly.",
                        details = "Renderer priority at exit: ${detail.rendererPriorityAtExit()}",
                        source = view.url.orEmpty()
                    )
                }
                // Delegate renderer termination to WebView's default policy after
                // recording the event. Android's process-exit history can add its
                // system trace on the next launch where the platform supports it.
                return false
            }
        }

        webView.webChromeClient = object : WebChromeClient() {

            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    runCatching {
                        AppErrorDiagnostics.record(
                            context = applicationContext,
                            category = "WEB_CONSOLE_ERROR",
                            title = "JavaScript console error",
                            message = consoleMessage.message(),
                            details = "Line: ${consoleMessage.lineNumber()}",
                            source = consoleMessage.sourceId()
                        )
                    }
                }
                return false
            }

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
                requestGeolocationPermission(origin, callback)
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                requestWebPermissions(request)
            }

            override fun onCreateWindow(
                view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message
            ): Boolean {
                // Use a silent sink WebView to capture the URL from window.open() /
                // target="_blank" clicks. We never display this WebView — once we know
                // the URL we route it to the main WebView (keeps ALL features: downloads,
                // floating panel, blob, etc.) or to the external browser, depending on
                // the Force In-App toggle.
                val sink = WebView(this@MainActivity)
                sink.settings.javaScriptEnabled = true

                sink.webViewClient = object : WebViewClient() {
                    private var handled = false

                    private fun route(url: String) {
                        if (handled || url.isEmpty() || url == "about:blank") return
                        handled = true
                        // Ensure we're on the main thread
                        view.post {
                            sink.stopLoading()
                            val isPwUrl =
                                url.startsWith("https://www.pw.live")    ||
                                url.startsWith("https://pw.live")         ||
                                url.startsWith("https://api.pw.live")     ||
                                url.startsWith("https://cdn.pw.live")     ||
                                url.startsWith("https://learn.pw.live")
                            when {
                                // Always load pw.live URLs in the main WebView
                                isPwUrl -> binding.webView.loadUrl(url)
                                // Toggle ON → load in main WebView (all features work)
                                forceInAppEnabled &&
                                (url.startsWith("http://") || url.startsWith("https://")) ->
                                    binding.webView.loadUrl(url)
                                // Toggle OFF → open in the device's default browser
                                url.startsWith("http://") || url.startsWith("https://") -> {
                                    try {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    } catch (_: Exception) {
                                        // No browser found — fall back to main WebView
                                        binding.webView.loadUrl(url)
                                    }
                                }
                                // Non-http schemes (mailto:, tel:, etc.)
                                else -> {
                                    try {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    } catch (_: Exception) { }
                                }
                            }
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView, request: WebResourceRequest
                    ): Boolean { route(request.url.toString()); return true }

                    @Suppress("DEPRECATION")
                    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                        route(url); return true
                    }

                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        route(url)
                    }
                }

                popupDialog?.dismiss()
                popupDialog = null

                (resultMsg.obj as WebView.WebViewTransport).webView = sink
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

            private var customView: View? = null
            private var customViewCallback: CustomViewCallback? = null

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                customView = view
                customViewCallback = callback
                binding.fullscreenContainer.addView(view)
                binding.fullscreenContainer.visibility = View.VISIBLE
                binding.webView.visibility = View.INVISIBLE
                updatePipButtonPosition()
                makeFullScreen()
            }

            override fun onHideCustomView() {
                binding.fullscreenContainer.removeView(customView)
                binding.fullscreenContainer.visibility = View.GONE
                binding.webView.visibility = View.VISIBLE
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                updatePipButtonPosition()
                makeFullScreen()
            }
        }

        webView.addJavascriptInterface(BlobDownloadInterface(), "AndroidDownload")
        webView.addJavascriptInterface(JsConsoleInterface(), "AndroidConsole")
        webView.addJavascriptInterface(ErrorReporterInterface("Main page"), "AndroidErrorReporter")
        installBlobDocumentStartHook(webView)

        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (consumeJsHandledDownloadEvent(url)) {
                return@setDownloadListener
            }

            val downloadMimeType = mimetype.orEmpty().ifBlank { mimeTypeForUrl(url) }
            val downloadUserAgent = userAgent.orEmpty()
            val fileName   = sanitizeDownloadFileName(
                URLUtil.guessFileName(url, contentDisposition, downloadMimeType)
            )

            if (url.startsWith("blob:")) {
                val downloadId = DownloadService.nextId()
                val safeFile = fileName.replace("'", "\\'")
                val safeMime = downloadMimeType.replace("'", "\\'")
                val js = """
                    (function(){
                        var dlId    = $downloadId;
                        var blobUrl = '$url';
                        var fname   = '$safeFile';
                        var mhint   = '$safeMime';

                        function err(msg){ AndroidDownload.failBlobDownload(dlId, fname, String(msg||'Blob download failed')); }

                        function processBlob(blob){
                            try {
                                if(window.__pwTransferBlob){
                                    window.__pwTransferBlob(blob, fname, blob.type||mhint, dlId);
                                } else {
                                    err('Blob transfer support is unavailable on this page');
                                }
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

                        var tries = 0;
                        function poll(){
                            var entry = window.__blobStore && window.__blobStore[blobUrl];
                            if(entry && entry.blob){
                                processBlob(entry.blob);
                                return;
                            }
                            if(++tries < 40){ setTimeout(poll, 50); }
                            else { tryFetchXhr(); }
                        }
                        poll();
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
                return@setDownloadListener
            }

            startHttpDownload(
                url,
                downloadUserAgent,
                contentDisposition,
                downloadMimeType,
                webView.url.orEmpty()
            )
        }

        webView.setOnLongClickListener { view ->
            val browser = view as? WebView ?: return@setOnLongClickListener false
            val hit = browser.hitTestResult
            val targetUrl = when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE,
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE,
                WebView.HitTestResult.IMAGE_TYPE -> hit.extra.orEmpty()
                else -> ""
            }
            if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
                AlertDialog.Builder(this)
                    .setTitle("Download this file?")
                    .setItems(arrayOf("Download link")) { dialog, _ ->
                        startHttpDownload(
                            url = targetUrl,
                            userAgent = browser.settings.userAgentString,
                            contentDisposition = null,
                            mimeType = mimeTypeForUrl(targetUrl),
                            referer = browser.url.orEmpty()
                        )
                        dialog.dismiss()
                    }
                    .show()
                true
            } else {
                false
            }
        }

        configureWebViewCookies(webView)
    }

    private fun configureWebViewCookies(webView: WebView) {
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    }

    private fun isDirectDownloadUrl(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme != "http" && uri.scheme != "https") return false
        val extension = uri.lastPathSegment
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        return extension in DOWNLOAD_FILE_EXTENSIONS
    }

    private fun mimeTypeForUrl(url: String): String {
        val extension = runCatching { Uri.parse(url).lastPathSegment?.substringAfterLast('.', "") }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }

    private fun startHttpDownload(
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String,
        referer: String,
        preferredFileName: String? = null
    ) {
        val isDataUrl = url.startsWith("data:", ignoreCase = true)
        val resolvedMimeType = if (isDataUrl) {
            DownloadService.dataUrlMimeType(url)
        } else {
            mimeType.ifBlank { "application/octet-stream" }
        }
        val fileName = if (isDataUrl) {
            val requestedName = preferredFileName
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.let(::sanitizeDownloadFileName)
                ?: "download"
            ensureDownloadExtension(requestedName, resolvedMimeType)
        } else {
            sanitizeDownloadFileName(URLUtil.guessFileName(url, contentDisposition, resolvedMimeType))
        }

        val downloadId = DownloadService.nextId()
        DownloadService.enqueueDownload(
            context = this,
            id = downloadId,
            url = url,
            fileName = fileName,
            mimeType = resolvedMimeType,
            userAgent = userAgent,
            referer = referer,
            isData = isDataUrl
        )
    }

    private fun markJsHandledDownloadEvent(url: String) {
        val now = System.currentTimeMillis()
        jsHandledDownloadEvents.entries.forEach { (key, timestamp) ->
            if (now - timestamp > 5_000L) {
                jsHandledDownloadEvents.remove(key, timestamp)
            }
        }
        jsHandledDownloadEvents[jsHandledDownloadEventKey(url)] = now
    }

    private fun consumeJsHandledDownloadEvent(url: String): Boolean {
        val timestamp = jsHandledDownloadEvents.remove(jsHandledDownloadEventKey(url)) ?: return false
        return System.currentTimeMillis() - timestamp <= 5_000L
    }

    private fun jsHandledDownloadEventKey(url: String): String =
        if (url.startsWith("data:", ignoreCase = true)) {
            "data:${url.length}:${url.hashCode()}"
        } else {
            url
        }

    private fun sanitizeDownloadFileName(name: String): String =
        name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "_")
            .trim()
            .take(240)
            .let { if (it.isBlank() || it == "." || it == "..") "download" else it }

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

    private fun showDownloadErrorDialog(report: ErrorReport) {
        if (isFinishing || isDestroyed) return
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        fun compactDiagnosticText(value: String, maxChars: Int, lineWidth: Int): String {
            val clipped = value.take(maxChars)
            val wrapped = clipped.split('\n')
                .flatMap { line -> if (line.isEmpty()) listOf("") else line.chunked(lineWidth) }
                .joinToString("\n")
            return if (value.length > maxChars) {
                "$wrapped\n… [${value.length - maxChars} characters omitted]"
            } else {
                wrapped
            }
        }

        val rawUrlPath = report.url.substringBefore('?').substringBefore('#')
        val schemeEnd = rawUrlPath.indexOf("://")
        val authorityEnd = if (schemeEnd >= 0) {
            rawUrlPath.indexOf('/', schemeEnd + 3).let { if (it < 0) rawUrlPath.length else it }
        } else {
            -1
        }
        val credentialAt = if (authorityEnd >= 0) rawUrlPath.lastIndexOf('@', authorityEnd) else -1
        val redactedUrlPath = if (credentialAt > schemeEnd + 3 && credentialAt < authorityEnd) {
            rawUrlPath.substring(0, schemeEnd + 3) + "[credentials]@" +
                rawUrlPath.substring(credentialAt + 1)
        } else {
            rawUrlPath
        }
        val displayUrl = compactDiagnosticText(redactedUrlPath, 800, 120) +
            if (report.url.contains('?')) "\n  [query parameters hidden]" else ""
        val displayError = compactDiagnosticText(report.error, 3000, 160)
        val displayFileName = report.fileName
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "_")
            .take(180)

        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val fullLog = buildString {
            appendLine("╔══════════ DOWNLOAD ERROR LOG ══════════╗")
            appendLine("  File    : $displayFileName")
            appendLine("  Time    : ${sdf.format(Date(report.timestampMs))}")
            val downloadType = when {
                report.isBlob -> "Blob URL (in-page resource)"
                report.isData -> "Data URL (embedded content)"
                else -> "HTTP URL"
            }
            appendLine("  Type    : $downloadType")
            if (!report.isBlob && !report.isData) appendLine("  URL     : $displayUrl")
            if (report.httpCode >= 400) appendLine("  HTTP    : ${report.httpCode}")
            appendLine("╠════════════════════════════════════════╣")
            appendLine("  Error   :")
            appendLine(displayError)
            appendLine("╠════════════════════════════════════════╣")
            appendLine("  Device  : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("  Android : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            append("╚════════════════════════════════════════╝")
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = null
        }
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

        val scroll = SafeScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 230.dp())
        }
        scroll.addView(TextView(this).apply {
            text = fullLog
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#B71C1C"))
            setBackgroundColor(Color.parseColor("#FFF5F5"))
            setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
            setTextIsSelectable(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE)
                setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE)
            }
        })
        root.addView(scroll)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F8F8F8"))
            setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
        }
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
        btnRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(8.dp(), 1)
        })
        root.addView(btnRow)

        val dialog = AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton("✕  Close", null)
            .setCancelable(true)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#757575"))
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ── Player Lock helper ────────────────────────────────────────────────────

    /**
     * Applies or removes the video player lock overlay, updates [videoPlayerLocked],
     * and shows a toast. Call this from BOTH the settings-panel toggle and the
     * volume-key shortcut so both paths produce identical behaviour.
     */
    private fun applyPlayerLock(locked: Boolean) {
        videoPlayerLocked = locked
        if (locked) {
            binding.webView.evaluateJavascript("""
                (function(){
                  var p=document.querySelector('.video-js')||document.getElementById('vjs_video_3')||document.querySelector('video')?.parentElement;
                  if(!p||document.getElementById('__vLock'))return;
                  p.style.position='relative';
                  var o=document.createElement('div');o.id='__vLock';
                  Object.assign(o.style,{position:'absolute',inset:'0',background:'transparent',zIndex:'999999',touchAction:'none'});
                  var ic=document.createElement('div');ic.innerHTML='&#x1F512;';
                  Object.assign(ic.style,{position:'absolute',left:'50%',top:'50%',transform:'translate(-50%,-50%)',width:'68px',height:'68px',borderRadius:'50%',background:'rgba(0,0,0,.76)',color:'#fff',fontSize:'28px',display:'none',alignItems:'center',justifyContent:'center',pointerEvents:'none'});
                  o.appendChild(ic);
                  var sl=document.createElement('div');
                  Object.assign(sl.style,{position:'absolute',top:'42%',transform:'translateY(-50%)',background:'rgba(0,0,0,.78)',color:'#fff',fontSize:'19px',fontWeight:'bold',borderRadius:'14px',padding:'7px 18px',display:'none',pointerEvents:'none',whiteSpace:'nowrap'});
                  o.appendChild(sl);
                  var SEEKS=[10,30,60,90];
                  var taps=0,tx=0,ty=0,tRight=false,tTimer,hTimer;
                  o.addEventListener('pointerdown',function(e){
                    e.preventDefault();e.stopPropagation();
                    var r=o.getBoundingClientRect();
                    tx=e.clientX-r.left; ty=e.clientY-r.top;
                    tRight=tx>r.width/2;
                    taps++;
                    clearTimeout(tTimer);
                    tTimer=setTimeout(function(){
                      var n=taps; taps=0; clearTimeout(hTimer);
                      if(n===1){
                        var dx=tx-r.width/2, dy=ty-r.height/2;
                        if(ic.style.display==='flex'&&Math.sqrt(dx*dx+dy*dy)<44){
                          o.remove();try{AndroidConsole.onVideoUnlocked();}catch(_){}return;
                        }
                        ic.style.display='flex'; sl.style.display='none';
                        hTimer=setTimeout(function(){ic.style.display='none';},950);
                        return;
                      }
                      var amt=SEEKS[Math.min(n-2,SEEKS.length-1)];
                      var dir=tRight?1:-1;
                      var v=document.querySelector('video');
                      if(!v)return;
                      v.currentTime=Math.max(0,Math.min(v.duration,v.currentTime+dir*amt));
                      sl.textContent=(dir>0?'\u25B6\u25B6 +':'\u25C4\u25C4 \u2212')+amt+'s';
                      sl.style.left=tRight?'55%':''; sl.style.right=tRight?'':'55%';
                      sl.style.display='block'; ic.style.display='none';
                      hTimer=setTimeout(function(){sl.style.display='none';},800);
                    },320);
                  },true);
                  p.appendChild(o);
                })();
            """.trimIndent(), null)
            Toast.makeText(this, "🔒 Player locked", Toast.LENGTH_SHORT).show()
        } else {
            binding.webView.evaluateJavascript(
                "document.getElementById('__vLock')?.remove();", null)
            Toast.makeText(this, "🔓 Player unlocked", Toast.LENGTH_SHORT).show()
        }
    }

    // ── Volume key handling ───────────────────────────────────────────────────

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (capturedFourFingerTap) {
            if (event.actionMasked == MotionEvent.ACTION_CANCEL ||
                event.actionMasked == MotionEvent.ACTION_UP
            ) {
                resetFourFingerTap()
            }
            // Once all four fingers are down, keep the rest of that gesture
            // away from the WebView and floating overlays.
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetFourFingerTap()
                if (::binding.isInitialized) {
                    trackingFourFingerTap = true
                    fourFingerTapStartMs = event.eventTime
                    if (event.pointerCount >= 4) {
                        triggerFourFingerTap(event)
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> {
                if (trackingFourFingerTap) {
                    val elapsedMs = event.eventTime - fourFingerTapStartMs
                    when {
                        event.pointerCount > 4 ->
                            rejectFourFingerTap()
                        elapsedMs > FOUR_FINGER_MAX_DOWN_SPREAD_MS ->
                            rejectFourFingerTap()
                        event.pointerCount >= 4 ->
                            triggerFourFingerTap(event)
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // Before all four fingers are down, lifting any finger ends
                // the candidate gesture.
                if (trackingFourFingerTap) {
                    rejectFourFingerTap()
                }
            }

            MotionEvent.ACTION_UP -> {
                if (trackingFourFingerTap) {
                    resetFourFingerTap()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (event.pointerCount >= 4) {
                    // Some WebView/parent combinations cancel the child stream
                    // while the fingers are still physically down. The log
                    // can therefore arrive as CANCEL with all four pointers
                    // instead of POINTER_DOWN for pointer 3 or 4.
                    if (!trackingFourFingerTap) {
                        trackingFourFingerTap = true
                        fourFingerTapStartMs = event.eventTime
                    }
                    triggerFourFingerTap(event, childStreamAlreadyCancelled = true)
                } else if (trackingFourFingerTap) {
                    // Do not discard the candidate yet. On affected devices a
                    // later CANCEL event contains the newer active pointer
                    // count, including 4.
                }
            }
        }

        if (capturedFourFingerTap) return true
        return super.dispatchTouchEvent(event)
    }

    private fun triggerFourFingerTap(
        event: MotionEvent,
        childStreamAlreadyCancelled: Boolean = false
    ) {
        if (capturedFourFingerTap) return

        capturedFourFingerTap = true
        trackingFourFingerTap = false

        // Cancel the one-, two-, or three-finger stream already delivered to
        // the WebView before the settings overlay is added.
        if (!childStreamAlreadyCancelled) {
            val cancelEvent = MotionEvent.obtain(event)
            cancelEvent.action = MotionEvent.ACTION_CANCEL
            try {
                super.dispatchTouchEvent(cancelEvent)
            } finally {
                cancelEvent.recycle()
            }
        }

        if (!isFinishing && !isDestroyed) {
            openSettingsPanel()
        }
    }

    private fun rejectFourFingerTap() {
        resetFourFingerTap()
    }

    private fun resetFourFingerTap() {
        trackingFourFingerTap = false
        capturedFourFingerTap = false
        fourFingerTapStartMs = 0L
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val now = System.currentTimeMillis()
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (now - volDownMs < 600L) {
                    // Vol Up + Vol Down combo → open settings regardless of lock
                    volUpMs = 0L; volDownMs = 0L
                    openSettingsPanel(); true
                } else {
                    volUpMs = now
                    if (volumeLocked && videoPlayerLocked) {
                        // Both locks on → volume keys toggle video play/pause
                        binding.webView.evaluateJavascript(
                            "(function(){var v=document.querySelector('video');if(v){if(v.paused)v.play();else v.pause();}})()", null)
                        true
                    } else if (volumeLocked) true   // consume → volume stays constant
                    else super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (now - volUpMs < 600L) {
                    volUpMs = 0L; volDownMs = 0L
                    openSettingsPanel(); true
                } else {
                    volDownMs = now
                    if (volumeLocked) {
                        // Volume Lock on → Volume Down toggles playback lock on/off.
                        // applyPlayerLock injects/removes the __vLock overlay AND shows a toast.
                        applyPlayerLock(!videoPlayerLocked)
                        true
                    } else super.onKeyDown(keyCode, event)
                }
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    // ── Floating Settings Panel ───────────────────────────────────────────────

    @SuppressLint("ClickableViewAccessibility")
    private fun openSettingsPanel(preferredChip: String? = null) {
        activeFilterChip = preferredChip ?: "errors"
        activeErrorLogTab = "app"
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putString(PREF_ACTIVE_CHIP, activeFilterChip).apply()
        refreshChipStates?.invoke()
        // ── Auto-detect video without blocking panel creation ──────────────────
        // The native panel must open even if the WebView is busy or its
        // evaluateJavascript callback is delayed. The callback only updates the
        // selected chip after the panel is already visible.
        if (!videoDetectInFlight) {
            videoDetectInFlight = true
            try {
                binding.webView.evaluateJavascript("!!document.querySelector('video')") { res ->
                    runOnUiThread {
                        if (preferredChip == null &&
                            res?.trim() == "true" &&
                            activeFilterChip != "videoplayer" &&
                            activeFilterChip != "terminal" &&
                            activeFilterChip != "errors") {
                            activeFilterChip = "videoplayer"
                            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                .edit().putString(PREF_ACTIVE_CHIP, "videoplayer").apply()
                        }
                        refreshChipStates?.invoke()
                        videoDetectInFlight = false
                    }
                }
            } catch (_: RuntimeException) {
                videoDetectInFlight = false
            }
        }

        val rootView = binding.root as FrameLayout
        val dm = resources.displayMetrics
        val dp = dm.density
        fun Int.dp() = (this * dp + 0.5f).toInt()
        fun Float.dp() = (this * dp + 0.5f).toInt()

        // Use the activity root's measured bounds when available. Display
        // metrics can include system-bar space, which made the panel too tall
        // and pushed its resize handle below the visible area on some devices.
        val availableW = rootView.width.takeIf { it > 0 } ?: dm.widthPixels
        val availableH = rootView.height.takeIf { it > 0 } ?: dm.heightPixels

        // ── If panel already exists, just show it and refresh content ──────────
        if (floatingPanel != null) {
            floatingPanel!!.visibility = View.VISIBLE
            isMinimized = false
            panelCard?.visibility = View.VISIBLE
            panelScrollView?.visibility = View.VISIBLE
            panelResizeHandle?.visibility = View.VISIBLE
            miniPillView?.visibility = View.GONE
            refreshChipStates?.invoke()   // sync chip-bar highlight after auto-chip switch
            refreshPanelContent()
            floatingPanel!!.bringToFront()
            updatePipButtonPosition()
            return
        }

        // ── Color palette ─────────────────────────────────────────────────────
        val C_BG       = Color.parseColor("#1A1836")   // deep dark navy-purple
        val C_HEADER   = Color.parseColor("#23204A")   // slightly lighter header
        val C_CARD_ROW = Color.parseColor("#211E45")   // row bg
        val C_ACCENT   = Color.parseColor("#7C6FF7")   // vivid purple
        val C_ACCENT2  = Color.parseColor("#A89CF8")   // lighter accent
        val C_TEXT     = Color.parseColor("#EDE9FF")   // near-white text
        val C_SUB      = Color.parseColor("#9892C8")   // muted subtitle
        val C_DIV      = Color.parseColor("#302D60")   // divider
        val C_DANGER   = Color.parseColor("#FF6B6B")
        val C_SUCCESS  = Color.parseColor("#4ADE80")
        val C_WARN     = Color.parseColor("#FBBF24")

        // ── Outer panel wrapper (transparent, full screen intercept disabled) ──
        val panelWrap = FrameLayout(this)

        val maxPanelW = (availableW - 24.dp()).coerceAtLeast(220.dp())
        val defaultW = minOf(320.dp(), maxPanelW)
        val currentW = (if (panelWidth > 0) panelWidth else defaultW)
            .coerceIn(220.dp(), maxPanelW)

        val wrapParams = FrameLayout.LayoutParams(currentW, FrameLayout.LayoutParams.WRAP_CONTENT)
        rootView.addView(panelWrap, wrapParams)

        // Default position: centered with enough space left for the complete
        // card, including the resize handle.
        val startX = if (panelTransX != Float.MIN_VALUE) panelTransX
                     else ((availableW - currentW) / 2f)
        val startY = if (panelTransY != Float.MIN_VALUE) panelTransY
                     else 64.dp().toFloat()
        panelWrap.translationX = startX
        panelWrap.translationY = startY

        floatingPanel = panelWrap

        // ── Card ──────────────────────────────────────────────────────────────
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(C_BG)
                cornerRadius = 22.dp().toFloat()
                setStroke(1.dp(), Color.parseColor("#4A4490"))
            }
            elevation = 28.dp().toFloat()
            clipToOutline = true
        }
        panelWrap.addView(card, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        panelCard = card

        // ── Header (drag handle) ──────────────────────────────────────────────
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(C_HEADER)
            setPadding(16.dp(), 4.dp(), 12.dp(), 4.dp())
            gravity = Gravity.CENTER_VERTICAL
        }

        // Drag icon + title
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleRow.addView(TextView(this).apply {
            text = "⚙"
            textSize = 18f
            setTextColor(C_ACCENT2)
            setPadding(0, 0, 8.dp(), 0)
        })
        titleRow.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "App Settings"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(C_TEXT)
            })
            addView(TextView(this@MainActivity).apply {
                text = "4 fingers or Vol ↑ + Vol ↓"
                textSize = 10f
                setTextColor(C_SUB)
                setPadding(0, 1.dp(), 0, 0)
            })
        })
        header.addView(titleRow)

        // Control buttons: minimize, close
        fun headerBtn(icon: String, color: Int = C_SUB, action: () -> Unit): TextView =
            TextView(this).apply {
                text = icon
                textSize = 17f
                setTextColor(color)
                gravity = Gravity.CENTER
                val size = 36.dp()
                layoutParams = LinearLayout.LayoutParams(size, size).apply { leftMargin = 4.dp() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#30FFFFFF"))
                    cornerRadius = 18.dp().toFloat()
                }
                setOnClickListener { action() }
            }

        val minimizeBtn = headerBtn("⊟", C_ACCENT2) {
            hideTerminalTabConsole()
            studyToolsPanel?.onPanelHidden()
            siteDataPanel?.onPanelHidden()
            isMinimized = true
            panelScrollView?.visibility = View.GONE
            panelResizeHandle?.visibility = View.GONE
            // Show mini pill, hide card
            panelCard?.visibility = View.GONE
            miniPillView?.visibility = View.VISIBLE
            updatePipButtonPosition()
        }
        val closeBtn = headerBtn("✕", C_DANGER) {
            hideTerminalTabConsole()
            studyToolsPanel?.onPanelHidden()
            siteDataPanel?.onPanelHidden()
            floatingPanel?.let { rootView.removeView(it) }
            floatingPanel = null
            panelCard = null
            panelContentArea = null
            panelScrollView = null
            panelResizeHandle = null
            miniPillView = null
            isMinimized = false
            rebuildChipViews = null
            updatePipButtonPosition()
        }

        // ── Pencil / URL-edit button ──────────────────────────────────────────
        val pencilBtn = TextView(this).apply {
            // Pencil SVG-style icon via Unicode
            text = "✎"
            textSize = 17f
            setTextColor(Color.parseColor("#A89CF8"))
            gravity = Gravity.CENTER
            val size = 36.dp()
            layoutParams = LinearLayout.LayoutParams(size, size).apply { leftMargin = 4.dp() }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#30FFFFFF"))
                cornerRadius = 18.dp().toFloat()
            }
            setOnClickListener {
                // Show current URL with editable input + paste button
                val currentUrl = binding.webView.url ?: ""
                val dialogLayout = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(20.dp(), 16.dp(), 20.dp(), 12.dp())
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1C1B3A"))
                        cornerRadius = 16.dp().toFloat()
                    }
                }
                dialogLayout.addView(TextView(this@MainActivity).apply {
                    text = "Open a website or search"
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#EDE9FF"))
                    setPadding(0, 0, 0, 10.dp())
                })
                val urlInput = android.widget.EditText(this@MainActivity).apply {
                    setText(currentUrl)
                    textSize = 12f
                    setTextColor(Color.parseColor("#EDE9FF"))
                    setHintTextColor(Color.parseColor("#9892C8"))
                    hint = "Enter a URL or search Google"
                    inputType = android.text.InputType.TYPE_CLASS_TEXT
                    setSingleLine(true)
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0F0D2B"))
                        cornerRadius = 10.dp().toFloat()
                        setStroke(1.dp(), Color.parseColor("#4A4490"))
                    }
                    setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                    selectAll()
                }
                dialogLayout.addView(urlInput)
                // Paste button row
                val pasteRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 6.dp() }
                }
                pasteRow.addView(TextView(this@MainActivity).apply {
                    text = "📋 Paste"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#A89CF8"))
                    setPadding(10.dp(), 6.dp(), 10.dp(), 6.dp())
                    background = GradientDrawable().apply {
                        setColor(Color.argb(50, 124, 111, 247))
                        cornerRadius = 8.dp().toFloat()
                        setStroke(1.dp(), Color.argb(100, 168, 156, 248))
                    }
                    setOnClickListener {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        val clip = cm.primaryClip
                        if (clip != null && clip.itemCount > 0) {
                            urlInput.setText(clip.getItemAt(0).coerceToText(this@MainActivity))
                            urlInput.setSelection(urlInput.text.length)
                        }
                    }
                })
                dialogLayout.addView(pasteRow)
                AlertDialog.Builder(this@MainActivity)
                    .setView(dialogLayout)
                    .setPositiveButton("Go / Search") { _, _ ->
                        navigateFromAddressInput(urlInput.text.toString())
                    }
                    .setNegativeButton("Cancel", null)
                    .create().also { dialog ->
                        dialog.show()
                        dialog.window?.setBackgroundDrawable(
                            GradientDrawable().apply {
                                setColor(Color.parseColor("#1C1B3A"))
                                cornerRadius = 16.dp().toFloat()
                            })
                        urlInput.setOnEditorActionListener { _, actionId, event ->
                            val goAction =
                                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                                    actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                                    (event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER &&
                                        event.action == android.view.KeyEvent.ACTION_DOWN)
                            if (goAction) {
                                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                                true
                            } else {
                                false
                            }
                        }
                    }
            }
        }

        // ── Refresh button ────────────────────────────────────────────────────
        val refreshBtn = TextView(this).apply {
            // Refresh SVG-style icon via Unicode
            text = "↻"
            textSize = 19f
            setTextColor(Color.parseColor("#4ADE80"))
            gravity = Gravity.CENTER
            val size = 36.dp()
            layoutParams = LinearLayout.LayoutParams(size, size).apply { leftMargin = 4.dp() }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#30FFFFFF"))
                cornerRadius = 18.dp().toFloat()
            }
            setOnClickListener {
                binding.webView.reload()
                Toast.makeText(this@MainActivity, "Refreshing…", Toast.LENGTH_SHORT).show()
            }
        }

        val goHomeHeaderBtn = headerBtn("🏠", C_ACCENT) {
            val goHomeUrl = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(PREF_DEFAULT_PAGE_URL, HOME_URL) ?: HOME_URL
            binding.webView.loadUrl(goHomeUrl)
        }

        // The header opens Chromium DevTools; the existing JS Console actions remain separate.
        val devToolsHeaderBtn = ImageButton(this).apply {
            contentDescription = "Open Chromium DevTools"
            setColorFilter(C_ACCENT2)
            setImageResource(R.drawable.ic_devtools)
            val size = 36.dp()
            layoutParams = LinearLayout.LayoutParams(size, size).apply { leftMargin = 4.dp() }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#30FFFFFF"))
                cornerRadius = 18.dp().toFloat()
            }
            setPadding(9.dp(), 9.dp(), 9.dp(), 9.dp())
            setOnClickListener { openChromiumDevTools() }
        }

        // ── AI provider switcher button (shown only when AI tab is active) ──────
        val aiSwitchFallback = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(C_ACCENT)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val aiSwitchIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(7.dp(), 7.dp(), 7.dp(), 7.dp())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val aiSwitchBtn = FrameLayout(this).apply {
            val size = 36.dp()
            layoutParams = LinearLayout.LayoutParams(size, size).apply { leftMargin = 4.dp() }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#30FFFFFF"))
                cornerRadius = 18.dp().toFloat()
            }
            isClickable = true
            isFocusable = true
            addView(aiSwitchFallback)
            addView(aiSwitchIcon)
            visibility = if (activeFilterChip == "ai") View.VISIBLE else View.GONE
        }
        aiProviderBtn = aiSwitchBtn
        aiProviderBtnIcon = aiSwitchIcon
        aiProviderBtnFallback = aiSwitchFallback
        updateAiProviderBtnAppearance()

        header.addView(aiSwitchBtn)
        header.addView(devToolsHeaderBtn)
        header.addView(pencilBtn)
        header.addView(refreshBtn)
        header.addView(goHomeHeaderBtn)
        header.addView(minimizeBtn)
        header.addView(closeBtn)
        card.addView(header)

        // ── Filter chip bar (below header) ────────────────────────────────────
        buildChipBar(card, C_BG, C_ACCENT, C_ACCENT2, C_TEXT, C_SUB, C_DIV)

        // ── Drag logic on header ──────────────────────────────────────────────
        var dX = 0f; var dY = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = panelWrap.translationX - ev.rawX
                    dY = panelWrap.translationY - ev.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    panelWrap.translationX = ev.rawX + dX
                    panelWrap.translationY = ev.rawY + dY
                    panelTransX = panelWrap.translationX
                    panelTransY = panelWrap.translationY
                    scheduleTerminalBoundsSync()
                }
            }
            true
        }

        // ── Scrollable content area ───────────────────────────────────────────
        val contentList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C_BG)
        }
        panelContentArea = contentList

        val scroll = SafeScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            val minScrollH = 240.dp()
            val maxScrollH = (availableH * 0.68f).toInt().coerceAtLeast(minScrollH)
            val defaultH = (availableH * 0.48f).toInt()
                .coerceIn(minScrollH, maxScrollH)
            val initH = (if (panelScrollHeight > 0) panelScrollHeight else defaultH)
                .coerceIn(minScrollH, maxScrollH)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, initH)
        }
        scroll.addView(contentList)
        card.addView(scroll)
        panelScrollView = scroll
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            scheduleTerminalBoundsSync()
        }

        // ── Mini pill (shown when minimized, freely draggable) ───────────────
        val pill = TextView(this).apply {
            // ⚙️ variation-selector makes Android render the full-color emoji gear
            text = "\u2699\uFE0F"
            textSize = 26f
            gravity = Gravity.CENTER
            // No explicit text color — let the emoji render its own color
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                // Deep indigo fill so the gear pops
                setColor(Color.parseColor("#1E1B3A"))
                setStroke(2.dp(), Color.parseColor("#7C6FF7"))
            }
            val sz = 54.dp()
            layoutParams = FrameLayout.LayoutParams(sz, sz)
            elevation = 28.dp().toFloat()
            visibility = View.GONE
        }

        // Drag the panelWrap via the pill; tap (< 12 dp move) expands again
        var pillDx = 0f; var pillDy = 0f
        var pillDownRawX = 0f; var pillDownRawY = 0f
        pill.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    pillDx        = panelWrap.translationX - ev.rawX
                    pillDy        = panelWrap.translationY - ev.rawY
                    pillDownRawX  = ev.rawX
                    pillDownRawY  = ev.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    panelWrap.translationX = ev.rawX + pillDx
                    panelWrap.translationY = ev.rawY + pillDy
                    panelTransX = panelWrap.translationX
                    panelTransY = panelWrap.translationY
                }
                MotionEvent.ACTION_UP -> {
                    val moved = Math.hypot(
                        (ev.rawX - pillDownRawX).toDouble(),
                        (ev.rawY - pillDownRawY).toDouble()
                    )
                    if (moved < 12 * dp) {
                        // Tap → expand back
                        isMinimized = false
                        v.visibility = View.GONE
                        panelCard?.visibility = View.VISIBLE
                        panelResizeHandle?.visibility = View.VISIBLE
                        panelScrollView?.visibility = View.VISIBLE
                        refreshPanelContent()
                        updatePipButtonPosition()
                    }
                }
            }
            true
        }

        panelWrap.addView(pill)
        miniPillView = pill

        // ── AI browser controls and resize handle share one bottom row ─────────
        val bottomControlRowHeight = 35.dp()
        val resizeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#191731"), Color.parseColor("#121126"))
            )
        }
        val aiToolbar = buildAiBrowserToolbar().apply {
            visibility = if (activeFilterChip == "ai") View.VISIBLE else View.GONE
        }
        aiBrowserToolbar = aiToolbar
        resizeContainer.addView(aiToolbar, LinearLayout.LayoutParams(
            0, bottomControlRowHeight, 1f))

        val resizeHandle = TextView(this).apply {
            text = "⤡"
            textSize = 18f
            setTextColor(C_ACCENT2)
            gravity = Gravity.CENTER
            contentDescription = "Resize panel"
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(35.dp(), 35.dp())
        }
        resizeContainer.addView(resizeHandle)
        card.addView(resizeContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, bottomControlRowHeight))
        panelResizeHandle = resizeContainer

        var rStartX = 0f; var rStartY = 0f; var rStartW = 0; var rStartScrollH = 0
        resizeHandle.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    rStartX       = ev.rawX
                    rStartY       = ev.rawY
                    rStartW       = panelWrap.width
                    rStartScrollH = panelScrollView?.height
                        ?: (availableH * 0.48f).toInt()
                }
                MotionEvent.ACTION_MOVE -> {
                    // ── Horizontal resize ──────────────────────────────────────
                    val newW = (rStartW + (ev.rawX - rStartX)).toInt()
                        .coerceIn(220.dp(), maxPanelW)
                    (panelWrap.layoutParams as FrameLayout.LayoutParams).width = newW
                    panelWidth = newW

                    // ── Vertical resize (ScrollView height OR AI WebView height) ──
                    val minScrollH = 120.dp()
                    val maxScrollH = (availableH * 0.68f).toInt().coerceAtLeast(minScrollH)
                    // Dampen sensitivity to ~45% so one finger-swipe doesn't over-resize
                    val newH = (rStartScrollH + ((ev.rawY - rStartY) * 0.45f).toInt())
                        .coerceIn(minScrollH, maxScrollH)
                    panelScrollView?.let { sv ->
                        (sv.layoutParams as? LinearLayout.LayoutParams)?.height = newH
                        sv.requestLayout()
                    }
                    // Resize whichever provider is visible in the AI tab.
                    activeAiWebViewOrNull()?.let { wv ->
                        if (wv.parent != null) {
                            (wv.layoutParams as? LinearLayout.LayoutParams)?.height = newH
                            wv.requestLayout()
                        }
                    }
                    panelScrollHeight = newH

                    panelWrap.requestLayout()
                    scheduleTerminalBoundsSync()
                }
            }
            true
        }

        // ── Populate content ──────────────────────────────────────────────────
        buildPanelContent(contentList, C_BG, C_CARD_ROW, C_ACCENT, C_ACCENT2,
            C_TEXT, C_SUB, C_DIV, C_DANGER, C_SUCCESS, C_WARN)

        // Content rebuilds can change which child is visible. Keep the handle
        // as the final, visible row of the card instead of letting it disappear
        // behind a rebuilt content view.
        panelResizeHandle?.visibility = View.VISIBLE
        panelResizeHandle?.bringToFront()
        panelWrap.bringToFront()
        updatePipButtonPosition()
    }

    // ── Filter chip bar ───────────────────────────────────────────────────────
    @SuppressLint("ClickableViewAccessibility")
    private fun buildChipBar(
        card: LinearLayout,
        cBg: Int, cAccent: Int, cAccent2: Int, cText: Int, cSub: Int, cDiv: Int
    ) {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        // Chip bar section — wrapped so console mode can hide it cleanly
        val chipSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chipBarWrapper = chipSection

        // thin divider above bar
        chipSection.addView(View(this).apply {
            setBackgroundColor(cDiv)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        val hsv = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.parseColor("#1E1B3E"))
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
        }
        hsv.addView(chipRow)
        chipSection.addView(hsv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))

        // thin divider below bar
        chipSection.addView(View(this).apply {
            setBackgroundColor(cDiv)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        card.addView(chipSection, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))

        val chipLabels = mapOf(
            "all"           to "All",
            "controls"      to "Controls",
            "terminal"      to "Terminal",
            "errors"        to "Error",
            "display"       to "Display",
            "downloads"     to "Downloads",
            "tools"         to "Tools",
            "sitedata"      to "Site Data",
            "ai"            to "AI",
            "videoplayer"   to "VideoPlayer",
            "visualeffects" to "✨ Effects",
            "customscripts" to "⚡ Scripts"
        )

        fun chipBg(active: Boolean): android.graphics.drawable.Drawable =
            GradientDrawable().apply {
                cornerRadius = 20.dp().toFloat()
                if (active) setColor(cAccent)
                else {
                    setColor(Color.argb(25, 255, 255, 255))
                    setStroke(1, Color.argb(80, 168, 156, 248))
                }
            }

        fun buildChipViews() {
            chipRow.removeAllViews()
            val hasWebsite = SiteDataPanel.originForUrl(siteDataPageUrl ?: binding.webView.url) != null
            if (!hasWebsite && activeFilterChip == "sitedata") {
                activeFilterChip = "tools"
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(PREF_ACTIVE_CHIP, activeFilterChip).apply()
                siteDataPanel?.onPanelHidden()
            }
            chipOrder.filter { it != "sitedata" || hasWebsite }.forEach { id ->
                val label = chipLabels[id] ?: id
                val isActive = id == activeFilterChip
                chipRow.addView(TextView(this).apply {
                    text = label
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (isActive) Color.WHITE else cSub)
                    gravity = Gravity.CENTER
                    background = chipBg(isActive)
                    val pH = 14.dp(); val pV = 5.dp()
                    setPadding(pH, pV, pH, pV)
                    tag = id
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = 8.dp() }
                })
            }
        }
        buildChipViews()

        fun refreshActiveStates() {
            for (i in 0 until chipRow.childCount) {
                val c = chipRow.getChildAt(i) as? TextView ?: continue
                val id = c.tag as? String ?: continue
                val active = id == activeFilterChip
                c.setTextColor(if (active) Color.WHITE else cSub)
                c.background = chipBg(active)
            }
        }
        // Expose to the outer class so openSettingsPanel() can update the highlight
        // after auto-switching the active chip via video detection.
        this@MainActivity.refreshChipStates = { refreshActiveStates() }
        this@MainActivity.rebuildChipViews = { buildChipViews() }

        // ── Touch: click + manual scroll + long-press drag ────────────────────
        var isDragging      = false
        var dragFromIdx     = -1
        var downChipIdx     = -1
        var touchStartRawX  = 0f
        var touchStartRawY  = 0f
        var hsvScrollAtDown = 0
        val handler         = android.os.Handler(mainLooper)
        var longPressJob: Runnable? = null
        var edgeScrollJob: Runnable? = null
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop

        fun stopEdge() { edgeScrollJob?.let { handler.removeCallbacks(it) }; edgeScrollJob = null }

        fun chipIdxAtRawX(rawX: Float): Int {
            val loc = IntArray(2); chipRow.getLocationOnScreen(loc)
            // getLocationOnScreen already accounts for HSV scroll — do NOT add hsv.scrollX again
            val lx = rawX - loc[0]
            for (i in 0 until chipRow.childCount) {
                val c = chipRow.getChildAt(i)
                if (lx >= c.left && lx < c.right) return i
            }
            val n = chipRow.childCount
            return when {
                n == 0   -> -1
                lx < chipRow.getChildAt(0).left -> 0
                lx >= chipRow.getChildAt(n - 1).right -> n - 1
                else     -> -1
            }
        }

        chipRow.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartRawX  = ev.rawX
                    touchStartRawY  = ev.rawY
                    hsvScrollAtDown = hsv.scrollX
                    downChipIdx     = chipIdxAtRawX(ev.rawX)
                    isDragging      = false

                    // *** KEY FIX: prevent HorizontalScrollView (and any ancestor)
                    // from ever intercepting this touch sequence — otherwise HSV
                    // steals the sequence before our 300 ms long-press fires. ***
                    hsv.requestDisallowInterceptTouchEvent(true)

                    longPressJob?.let { handler.removeCallbacks(it) }
                    if (downChipIdx >= 0) {
                        longPressJob = Runnable {
                            isDragging  = true
                            dragFromIdx = downChipIdx
                            // lift the chip visually
                            chipRow.getChildAt(dragFromIdx)
                                ?.animate()?.scaleX(1.20f)?.scaleY(1.20f)
                                ?.alpha(0.80f)?.setDuration(130)?.start()
                            stopEdge()
                        }
                        handler.postDelayed(longPressJob!!, 300)
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    val dxRaw = ev.rawX - touchStartRawX
                    val dyRaw = ev.rawY - touchStartRawY

                    if (!isDragging) {
                        // Only cancel long-press for a clear intentional scroll:
                        // horizontal movement must be > 2× slop AND dominate vertical.
                        // Tiny drift while holding should NOT cancel the long press.
                        val absDx = Math.abs(dxRaw)
                        val absDy = Math.abs(dyRaw)
                        val clearScroll = absDx > touchSlop * 2 && absDx > absDy * 1.5f
                        if (clearScroll) longPressJob?.let { handler.removeCallbacks(it) }

                        // Manual HSV scroll (works because we own the touch sequence)
                        val maxSc = (chipRow.width - hsv.width).coerceAtLeast(0)
                        hsv.scrollTo((hsvScrollAtDown - dxRaw.toInt()).coerceIn(0, maxSc), 0)
                    } else {
                        // ── swap chips ────────────────────────────────────────
                        val overIdx = chipIdxAtRawX(ev.rawX)
                        if (overIdx >= 0 && overIdx != dragFromIdx) {
                            val lo = minOf(dragFromIdx, overIdx)
                            val hi = maxOf(dragFromIdx, overIdx)
                            val loV = chipRow.getChildAt(lo)
                            val hiV = chipRow.getChildAt(hi)
                            // Remove higher index first so lower index stays valid
                            chipRow.removeViewAt(hi)
                            chipRow.removeViewAt(lo)
                            chipRow.addView(hiV, lo)
                            chipRow.addView(loV, hi)
                            // Re-apply lift to dragged chip (now at overIdx)
                            chipRow.getChildAt(overIdx)
                                ?.apply { scaleX = 1.20f; scaleY = 1.20f; alpha = 0.80f }
                            // Reset the displaced chip
                            chipRow.getChildAt(dragFromIdx)
                                ?.apply { scaleX = 1f; scaleY = 1f; alpha = 1f }
                            dragFromIdx = overIdx
                            // Sync instance-level chipOrder from current view order
                            val newOrd = mutableListOf<String>()
                            for (i in 0 until chipRow.childCount)
                                (chipRow.getChildAt(i).tag as? String)?.let { newOrd.add(it) }
                            var visibleIndex = 0
                            chipOrder = chipOrder.map { id ->
                                if (id in newOrd) newOrd[visibleIndex++] else id
                            }.toMutableList()
                        }

                        // ── edge scroll while dragging ────────────────────────
                        stopEdge()
                        val loc = IntArray(2); hsv.getLocationOnScreen(loc)
                        val lx     = ev.rawX - loc[0]
                        val edge   = 52.dp()
                        val maxSc2 = (chipRow.width - hsv.width).coerceAtLeast(0)
                        when {
                            lx < edge && hsv.scrollX > 0 -> {
                                val spd = (((edge - lx) / edge) * 10).toInt().coerceAtLeast(2)
                                edgeScrollJob = object : Runnable {
                                    override fun run() {
                                        hsv.scrollBy(-spd, 0)
                                        if (isDragging && hsv.scrollX > 0)
                                            handler.postDelayed(this, 16)
                                    }
                                }
                                handler.post(edgeScrollJob!!)
                            }
                            lx > hsv.width - edge && hsv.scrollX < maxSc2 -> {
                                val spd = (((lx - (hsv.width - edge)) / edge) * 10)
                                    .toInt().coerceAtLeast(2)
                                edgeScrollJob = object : Runnable {
                                    override fun run() {
                                        hsv.scrollBy(spd, 0)
                                        if (isDragging && hsv.scrollX < maxSc2)
                                            handler.postDelayed(this, 16)
                                    }
                                }
                                handler.post(edgeScrollJob!!)
                            }
                        }
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressJob?.let { handler.removeCallbacks(it) }
                    stopEdge()
                    // Restore intercept permission
                    hsv.requestDisallowInterceptTouchEvent(false)

                    if (isDragging) {
                        // Drop: settle animation
                        chipRow.getChildAt(dragFromIdx)
                            ?.animate()?.scaleX(1f)?.scaleY(1f)?.alpha(1f)
                            ?.setDuration(110)?.start()
                        isDragging  = false
                        dragFromIdx = -1
                        // Persist new chip order
                        prefs.edit().putString(PREF_CHIP_ORDER, chipOrder.joinToString(",")).apply()
                        // Also reflect new order in section content (only if "All" is active,
                        // sections always show in chip-bar order when All is selected)
                        if (activeFilterChip == "all") refreshPanelContent()
                    } else if (ev.action == MotionEvent.ACTION_UP) {
                        // Treat as tap if finger barely moved
                        val dx = Math.abs(ev.rawX - touchStartRawX)
                        if (dx < touchSlop * 2 && downChipIdx >= 0) {
                            val id = (chipRow.getChildAt(downChipIdx) as? TextView)
                                ?.tag as? String
                            if (id != null) {
                                if (id != "tools") studyToolsPanel?.onPanelHidden()
                                if (id != "sitedata") siteDataPanel?.onPanelHidden()
                                activeFilterChip = id
                                prefs.edit().putString(PREF_ACTIVE_CHIP, id).apply()
                                refreshActiveStates()
                                updateAiProviderBtnAppearance()
                                refreshPanelContent()
                            }
                        }
                    }
                }
            }
            true   // chipRow always consumes; we implement scrolling manually above
        }
    }

    // Data class for a single visual effect entry
    private data class VfxEffect(
        val id: String, val emoji: String, val name: String, val desc: String,
        val colorHex: String, val conflictGroup: String,  // "filter" | "transform" | "none"
        val enableJs: String, val disableJs: String
    )

    private val vfxAllEffects: List<VfxEffect> by lazy {
        listOf(
            VfxEffect("pixel","🎮","Pixel Mode",
                "8-bit pixelated game aesthetic. Pixelates all rendering and cranks up contrast for a retro game look.",
                "#FF6B35","filter",
                "(function(){document.body.style.imageRendering='pixelated';document.body.style.filter='contrast(1.8) saturate(0.6)';var s=document.getElementById('__pwfx_style_pixel');if(!s){s=document.createElement('style');s.id='__pwfx_style_pixel';s.textContent='*{image-rendering:pixelated!important}img,video,canvas{image-rendering:pixelated!important}';document.head.appendChild(s);}})();",
                "(function(){document.body.style.imageRendering='';document.body.style.filter='';var s=document.getElementById('__pwfx_style_pixel');if(s)s.remove();})();"),
            VfxEffect("sepia","🟫","Sepia Mode",
                "Classic vintage photo effect. Warm brown tone like old photographs.",
                "#C0882A","filter",
                "document.body.style.filter='sepia(0.9)';",
                "document.body.style.filter='';"),
            VfxEffect("grayscale","🌫","Grayscale Mode",
                "Black and white mode. Removes all colour from the page.",
                "#8A8A9A","filter",
                "document.body.style.filter='grayscale(1)';",
                "document.body.style.filter='';"),
            VfxEffect("blur","💫","Blur Mode",
                "Applies a soft blur across the entire page — great for a dreamy, focus-free look.",
                "#7ECFFF","filter",
                "document.body.style.filter='blur(3px)';",
                "document.body.style.filter='';"),
            VfxEffect("brightness","🔆","Brightness Boost",
                "Turns up the brightness significantly. Makes everything look bright and washed.",
                "#FFD93D","filter",
                "document.body.style.filter='brightness(1.6)';",
                "document.body.style.filter='';"),
            VfxEffect("contrast","🎯","High Contrast",
                "Doubles the contrast. Everything looks sharp and punchy — great for readability.",
                "#FF4D4D","filter",
                "document.body.style.filter='contrast(2)';",
                "document.body.style.filter='';"),
            VfxEffect("invert","🎨","Invert Colors",
                "Flips every colour to its negative. White becomes black, blue becomes orange, etc.",
                "#C87FFF","filter",
                "document.body.style.filter='invert(1)';",
                "document.body.style.filter='';"),
            VfxEffect("hueshift","🌈","Hue Shift",
                "Continuously rotates the hue of the entire page — creates a slow rainbow cycling effect.",
                "#FF61D2","filter",
                "clearInterval(window.__pwfx_int_hueshift);var _h=0;window.__pwfx_int_hueshift=setInterval(function(){_h=(_h+2)%360;document.body.style.filter='hue-rotate('+_h+'deg) saturate(1.4)';},40);",
                "clearInterval(window.__pwfx_int_hueshift);document.body.style.filter='';"),
            VfxEffect("glow","✨","Glow Mode",
                "Adds a white glow to all text and elements. Ethereal floating look.",
                "#FFFDE7","none",
                "(function(){var s=document.getElementById('__pwfx_style_glow');if(!s){s=document.createElement('style');s.id='__pwfx_style_glow';s.textContent='*{text-shadow:0 0 20px rgba(255,255,255,0.5)!important;box-shadow:0 0 30px rgba(255,255,255,0.2)!important}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_glow');if(s)s.remove();})();"),
            VfxEffect("neon","💜","Neon Mode",
                "Cyberpunk neon glow. Text turns electric green with purple links — full blade-runner aesthetic.",
                "#00FF88","none",
                "(function(){var s=document.getElementById('__pwfx_style_neon');if(!s){s=document.createElement('style');s.id='__pwfx_style_neon';s.textContent='*{color:#00ff88!important;text-shadow:0 0 10px #00ff88,0 0 20px #00ff88,0 0 40px #00ff88!important}a{color:#ff00ff!important;text-shadow:0 0 10px #ff00ff,0 0 20px #ff00ff!important}button{background:#000!important;border:2px solid #00ff88!important;color:#00ff88!important}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_neon');if(s)s.remove();})();"),
            VfxEffect("vhs","📼","VHS Glitch",
                "Overlays a retro VHS tape glitch effect — cyan and magenta scan lines that flicker over the page.",
                "#FF6EFF","none",
                "(function(){var c=document.getElementById('__pwfx_canvas_vhs');if(c)c.remove();c=document.createElement('canvas');c.id='__pwfx_canvas_vhs';c.style.cssText='position:fixed;top:0;left:0;width:100%;height:100%;pointer-events:none;z-index:999999;mix-blend-mode:overlay;';document.body.appendChild(c);var x=c.getContext('2d'),w,h;function rz(){w=c.width=window.innerWidth;h=c.height=window.innerHeight;}rz();window.addEventListener('resize',rz);function gl(){if(!document.getElementById('__pwfx_canvas_vhs'))return;x.fillStyle='rgba(0,0,0,0.05)';x.fillRect(0,0,w,h);x.fillStyle='rgba(0,255,255,'+(Math.random()*0.1)+')';x.fillRect(Math.random()*w,Math.random()*h,Math.random()*100+50,2);x.fillStyle='rgba(255,0,255,'+(Math.random()*0.1)+')';x.fillRect(Math.random()*w,Math.random()*h,Math.random()*100+50,2);requestAnimationFrame(gl);}gl();})();",
                "(function(){var c=document.getElementById('__pwfx_canvas_vhs');if(c)c.remove();})();"),
            VfxEffect("nightvision","🌙","Night Vision",
                "Military-style green night vision filter. High contrast with teal hue shift and boosted saturation.",
                "#39D353","filter",
                "document.body.style.filter='brightness(1.2) contrast(1.4) hue-rotate(90deg) saturate(2)';",
                "document.body.style.filter='';"),
            VfxEffect("thermal","🔥","Thermal Vision",
                "Simulates thermal imaging — hue-rotated colours give a heat-sensor infrared look.",
                "#FF4500","filter",
                "document.body.style.filter='hue-rotate(180deg) saturate(3) contrast(1.5) brightness(1.2)';",
                "document.body.style.filter='';"),
            VfxEffect("xray","🩻","X-Ray Mode",
                "Near-negative with high brightness. Mimics the washed-out look of an X-ray image.",
                "#B0E0FF","filter",
                "document.body.style.filter='invert(0.8) brightness(1.5) contrast(1.3)';",
                "document.body.style.filter='';"),
            VfxEffect("mirror","🪞","Mirror Mode",
                "Flips the entire page horizontally — everything is mirrored left-to-right.",
                "#80DEEA","transform",
                "document.body.style.transform='scaleX(-1)';document.body.style.transformOrigin='center center';",
                "document.body.style.transform='';document.body.style.transformOrigin='';"),
            VfxEffect("upsidedown","🔄","Upside Down",
                "Rotates the entire page 180°. Use for pranks or to see if you can read upside-down.",
                "#FFB347","transform",
                "document.body.style.transform='rotate(180deg)';document.body.style.transformOrigin='center center';",
                "document.body.style.transform='';document.body.style.transformOrigin='';"),
            VfxEffect("sketch","✏️","Sketch Mode",
                "Pencil-sketch effect via CSS filters. Converts images and text into a high-contrast greyscale drawing.",
                "#E0D7C8","none",
                "(function(){var s=document.getElementById('__pwfx_style_sketch');if(!s){s=document.createElement('style');s.id='__pwfx_style_sketch';s.textContent='*{filter:grayscale(1) contrast(1.5) brightness(1.1)!important}img,video{filter:grayscale(1) contrast(2) brightness(1.2)!important}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_sketch');if(s)s.remove();})();"),
            VfxEffect("vintage","📷","Vintage Photo",
                "Old photograph look — warm sepia body filter with desaturated, slightly darkened images.",
                "#C8A96E","none",
                "(function(){var s=document.getElementById('__pwfx_style_vintage');if(!s){s=document.createElement('style');s.id='__pwfx_style_vintage';s.textContent='body{filter:sepia(0.6) contrast(0.9) brightness(0.9) saturate(0.7);background:#8b7355!important}img,video{filter:sepia(0.8) contrast(1.1) brightness(0.8)!important}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_vintage');if(s)s.remove();})();"),
            VfxEffect("cartoon","🎨","Cartoon Mode",
                "Bold oversaturated colours, no border-radius, Comic Sans font — full cartoon comic style.",
                "#FFD700","none",
                "(function(){var s=document.getElementById('__pwfx_style_cartoon');if(!s){s=document.createElement('style');s.id='__pwfx_style_cartoon';s.textContent='*{filter:saturate(2) contrast(1.3) brightness(1.1);border-radius:0!important;font-family:cursive!important}img,video{filter:saturate(2.5) contrast(1.5) brightness(1.2)!important}button,a{border:3px solid #000!important;background:#ffdd00!important;color:#000!important}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_cartoon');if(s)s.remove();})();"),
            VfxEffect("matrix","💚","Matrix Mode",
                "Green on black with falling Matrix rain characters overlaid on the page. Enter the simulation.",
                "#00FF41","none",
                "(function(){var s=document.getElementById('__pwfx_style_matrix');if(!s){s=document.createElement('style');s.id='__pwfx_style_matrix';s.textContent='*{color:#0f0!important;text-shadow:0 0 10px #0f0!important}body{background:#000!important}';document.head.appendChild(s);}var cv=document.getElementById('__pwfx_canvas_matrix');if(cv)cv.remove();cv=document.createElement('canvas');cv.id='__pwfx_canvas_matrix';cv.style.cssText='position:fixed;top:0;left:0;width:100%;height:100%;pointer-events:none;z-index:999999;opacity:0.3;';document.body.appendChild(cv);var x=cv.getContext('2d'),w,h;function rz(){w=cv.width=window.innerWidth;h=cv.height=window.innerHeight;}rz();window.addEventListener('resize',rz);var cols=Math.floor(w/16),drops=Array(cols).fill(1),chs='0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ';function mt(){if(!document.getElementById('__pwfx_canvas_matrix'))return;x.fillStyle='rgba(0,0,0,0.04)';x.fillRect(0,0,w,h);x.fillStyle='#0f0';x.font='16px monospace';for(var i=0;i<drops.length;i++){x.fillText(chs[Math.floor(Math.random()*chs.length)],i*16,drops[i]*16);if(drops[i]*16>h&&Math.random()>0.975)drops[i]=0;drops[i]++;}requestAnimationFrame(mt);}mt();})();",
                "(function(){var s=document.getElementById('__pwfx_style_matrix');if(s)s.remove();var c=document.getElementById('__pwfx_canvas_matrix');if(c)c.remove();})();"),
            VfxEffect("pastel","🌸","Pastel Mode",
                "Soft desaturated colours — lower contrast, slightly brightened. Calm and gentle aesthetic.",
                "#FFB5E8","filter",
                "document.body.style.filter='saturate(0.6) brightness(1.2) contrast(0.8)';",
                "document.body.style.filter='';"),
            VfxEffect("noir","🖤","Noir Mode",
                "Dark film-noir — heavy greyscale, high contrast, very dark with off-white text. Cinematic.",
                "#9E9E9E","filter",
                "(function(){document.body.style.filter='grayscale(1) contrast(1.8) brightness(0.6)';var s=document.getElementById('__pwfx_style_noir');if(!s){s=document.createElement('style');s.id='__pwfx_style_noir';s.textContent='body{background:#111!important}*{color:#ddd!important}';document.head.appendChild(s);}})();",
                "(function(){document.body.style.filter='';var s=document.getElementById('__pwfx_style_noir');if(s)s.remove();})();"),
            VfxEffect("rainbowborder","🌈","Rainbow Border",
                "Animated rainbow-coloured borders on every element. Adds a border cycling through the full spectrum.",
                "#FF0099","none",
                "(function(){var s=document.getElementById('__pwfx_style_rainbowborder');if(!s){s=document.createElement('style');s.id='__pwfx_style_rainbowborder';s.textContent='*{animation:__pwfxRB 2s linear infinite!important;border-width:2px!important;border-style:solid!important}@keyframes __pwfxRB{0%{border-color:#ff0000}17%{border-color:#ff8800}33%{border-color:#ffff00}50%{border-color:#00ff00}67%{border-color:#0088ff}83%{border-color:#8800ff}100%{border-color:#ff0000}}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_rainbowborder');if(s)s.remove();})();"),
            VfxEffect("solarize","☀️","Solarize",
                "Extreme overexposure. Very bright, high contrast, half-desaturated — blown-out photo effect.",
                "#FFF176","filter",
                "document.body.style.filter='brightness(1.8) contrast(2) saturate(0.5)';",
                "document.body.style.filter='';"),
            VfxEffect("doublevision","👻","Double Vision",
                "Ghosting effect — each element appears twice with a red/cyan offset creating a chromatic aberration look.",
                "#FF6B9D","none",
                "(function(){var s=document.getElementById('__pwfx_style_doublevision');if(!s){s=document.createElement('style');s.id='__pwfx_style_doublevision';s.textContent='*{text-shadow:4px 0 rgba(255,0,0,0.3),-4px 0 rgba(0,255,255,0.3)!important;filter:blur(0.5px)}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_doublevision');if(s)s.remove();})();"),
            VfxEffect("anaglyph","🔴","3D Anaglyph",
                "Classic red-blue 3D effect. Put on your red-cyan 3D glasses for the full experience!",
                "#FF3333","none",
                "(function(){var s=document.getElementById('__pwfx_style_anaglyph');if(!s){s=document.createElement('style');s.id='__pwfx_style_anaglyph';s.textContent='*{text-shadow:2px 0 rgba(255,0,0,0.5),-2px 0 rgba(0,0,255,0.5)!important;filter:blur(0.3px)}img{filter:grayscale(1)!important}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_anaglyph');if(s)s.remove();})();"),
            VfxEffect("motionblur","💨","Motion Blur",
                "Every element oscillates slightly with blur — the whole page looks like it's constantly moving.",
                "#78C8FF","none",
                "(function(){var s=document.getElementById('__pwfx_style_motionblur');if(!s){s=document.createElement('style');s.id='__pwfx_style_motionblur';s.textContent='*{animation:__pwfxMB 0.3s ease-in-out infinite alternate!important}@keyframes __pwfxMB{0%{filter:blur(0px);transform:translateX(-2px)}100%{filter:blur(2px);transform:translateX(2px)}}';document.head.appendChild(s);}})();",
                "(function(){var s=document.getElementById('__pwfx_style_motionblur');if(s)s.remove();})();"),
            VfxEffect("galaxy","🌌","Galaxy Mode",
                "Deep space look — purple hue shift, dark radial gradient background, lavender glowing text.",
                "#C8A0FF","filter",
                "(function(){document.body.style.filter='hue-rotate(240deg) saturate(2) brightness(0.8)';var s=document.getElementById('__pwfx_style_galaxy');if(!s){s=document.createElement('style');s.id='__pwfx_style_galaxy';s.textContent='body{background:radial-gradient(ellipse at center,#1a0033,#000011)!important}*{color:#c8a0ff!important;text-shadow:0 0 20px rgba(200,160,255,0.3)!important}';document.head.appendChild(s);}})();",
                "(function(){document.body.style.filter='';var s=document.getElementById('__pwfx_style_galaxy');if(s)s.remove();})();"),
            VfxEffect("candy","🍭","Candy Mode",
                "Hyper-saturated candy colours — hot pink text, rainbow buttons, Comic Sans. Sweet visual overload.",
                "#FF69B4","filter",
                "(function(){document.body.style.filter='saturate(3) brightness(1.2) contrast(1.3)';var s=document.getElementById('__pwfx_style_candy');if(!s){s=document.createElement('style');s.id='__pwfx_style_candy';s.textContent='*{color:#ff69b4!important;text-shadow:0 0 20px rgba(255,105,180,0.5)!important;font-family:cursive!important}a{color:#ffdd00!important}button{background:linear-gradient(45deg,#ff69b4,#ffdd00,#00ff88)!important;border:3px solid #ff69b4!important}';document.head.appendChild(s);}})();",
                "(function(){document.body.style.filter='';var s=document.getElementById('__pwfx_style_candy');if(s)s.remove();})();"),
            VfxEffect("disco","🪩","Disco Mode",
                "Flashing background colour cycling through the full spectrum at disco speed. Seizure warning.",
                "#FF9EFF","none",
                "clearInterval(window.__pwfx_int_disco);var _dh=0;window.__pwfx_int_disco=setInterval(function(){_dh=(_dh+5)%360;document.body.style.background='hsl('+_dh+',100%,50%)';document.body.style.transition='background 0.1s';},150);",
                "clearInterval(window.__pwfx_int_disco);document.body.style.background='';document.body.style.transition='';")
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPanelContent(
        container: LinearLayout,
        cBg: Int, cRow: Int, cAccent: Int, cAccent2: Int,
        cText: Int, cSub: Int, cDiv: Int, cDanger: Int, cSuccess: Int, cWarn: Int
    ) {
        container.removeAllViews()
        container.setPadding(0, 0, 0, 0)
        if (activeFilterChip != "tools") studyToolsPanel?.onPanelHidden()
        if (activeFilterChip != "sitedata") siteDataPanel?.onPanelHidden()
        if (activeFilterChip != "terminal") hideTerminalTabConsole()
        container.setBackgroundColor(if (activeFilterChip == "terminal") Color.TRANSPARENT else cBg)
        // Remove any sticky AI input that was pinned below the scroll on the previous build
        aiStickyContainer?.let { panelCard?.removeView(it) }
        aiStickyContainer = null
        // Restore scroll view and remove ChatGPT/DeepSeek WebView when switching away from AI tab
        if (activeFilterChip != "ai") { hideAiWebView() }
        // Always sync the header AI provider switcher button visibility
        updateAiProviderBtnAppearance()

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        // ── 24-hour chat auto-clear ────────────────────────────────────────────
        val chatTs = prefs.getLong(PREF_CHAT_TIMESTAMP, 0L)
        if (chatTs > 0L && System.currentTimeMillis() - chatTs > 24L * 60 * 60 * 1000) {
            aiChatHistory.clear()
            prefs.edit().putLong(PREF_CHAT_TIMESTAMP, 0L).apply()
        }
        val dp    = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        // ── Helpers ───────────────────────────────────────────────────────────
        fun div() = View(this).apply {
            setBackgroundColor(cDiv)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1)
        }

        @SuppressLint("ClickableViewAccessibility")
        fun toggleRow(
            icon: String, title: String, sub: String,
            iconColor: Int = cAccent2, checked: Boolean,
            onChange: (Boolean) -> Unit
        ): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(cRow)
            setPadding(16.dp(), 13.dp(), 16.dp(), 13.dp())
            gravity = Gravity.CENTER_VERTICAL

            // Icon circle
            addView(TextView(this@MainActivity).apply {
                text = icon
                textSize = 17f
                setTextColor(iconColor)
                gravity = Gravity.CENTER
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, Color.red(iconColor), Color.green(iconColor), Color.blue(iconColor)))
                    cornerRadius = 19.dp().toFloat()
                }
            })

            // Labels
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(cText)
                })
                addView(TextView(this@MainActivity).apply {
                    text = sub
                    textSize = 11f
                    setTextColor(cSub)
                    setPadding(0, 2.dp(), 0, 0)
                })
            })

            // Toggle switch
            val switch = android.widget.Switch(this@MainActivity).apply {
                isChecked = checked
                thumbTintList = android.content.res.ColorStateList.valueOf(
                    if (checked) cAccent else Color.parseColor("#6B6B8F"))
                trackTintList = android.content.res.ColorStateList.valueOf(
                    if (checked) Color.argb(100, Color.red(cAccent), Color.green(cAccent), Color.blue(cAccent))
                    else Color.parseColor("#30FFFFFF"))
                setOnCheckedChangeListener { _, isOn ->
                    thumbTintList = android.content.res.ColorStateList.valueOf(
                        if (isOn) cAccent else Color.parseColor("#6B6B8F"))
                    trackTintList = android.content.res.ColorStateList.valueOf(
                        if (isOn) Color.argb(100, Color.red(cAccent), Color.green(cAccent), Color.blue(cAccent))
                        else Color.parseColor("#30FFFFFF"))
                    onChange(isOn)
                }
            }
            addView(switch)
        }

        fun actionRow(
            icon: String, title: String, sub: String,
            iconColor: Int = cAccent2, btnLabel: String, btnColor: Int = cAccent,
            btnTextColor: Int = Color.WHITE, action: () -> Unit
        ): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(cRow)
            setPadding(16.dp(), 13.dp(), 16.dp(), 13.dp())
            gravity = Gravity.CENTER_VERTICAL

            addView(TextView(this@MainActivity).apply {
                text = icon
                textSize = 17f
                setTextColor(iconColor)
                gravity = Gravity.CENTER
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, Color.red(iconColor), Color.green(iconColor), Color.blue(iconColor)))
                    cornerRadius = 19.dp().toFloat()
                }
            })

            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = title; textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD; setTextColor(cText)
                })
                addView(TextView(this@MainActivity).apply {
                    text = sub; textSize = 11f; setTextColor(cSub)
                    setPadding(0, 2.dp(), 0, 0)
                })
            })

            addView(TextView(this@MainActivity).apply {
                text = btnLabel
                textSize = 11.5f
                setTextColor(btnTextColor)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(12.dp(), 7.dp(), 12.dp(), 7.dp())
                background = GradientDrawable().apply {
                    setColor(btnColor)
                    cornerRadius = 20.dp().toFloat()
                }
                setOnClickListener { action() }
            })
        }

        // ── Section label ─────────────────────────────────────────────────────
        fun sectionLabel(text: String) = TextView(this).apply {
            this.text = text
            textSize = 10f
            setTextColor(cSub)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(16.dp(), 14.dp(), 16.dp(), 6.dp())
            setBackgroundColor(cBg)
            letterSpacing = 0.08f
        }

        val showAll = activeFilterChip == "all"
        fun showSec(sec: String) = showAll || activeFilterChip == sec

        // The Terminal chip displays the existing WebView console UI directly.
        // It is intentionally separate from "All" and does not create another console.
        if (activeFilterChip == "terminal") {
            panelScrollView?.setBackgroundColor(Color.TRANSPARENT)
            showTerminalTabConsole()
            return
        }
        if (activeFilterChip == "errors") {
            panelScrollView?.setBackgroundColor(cBg)
            buildErrorTabContent(container, cRow, cAccent, cAccent2, cText, cSub, cDiv, cDanger)
            return
        }
        if (activeFilterChip == "sitedata") {
            panelScrollView?.setBackgroundColor(cBg)
            val dataPanel = siteDataPanel ?: SiteDataPanel(
                context = this,
                webView = binding.webView,
                onRefreshPanel = {
                    binding.root.post {
                        if (!isFinishing && !isDestroyed &&
                            activeFilterChip == "sitedata" && floatingPanel?.isShown == true
                        ) {
                            refreshPanelContent()
                        }
                    }
                }
            ).also { siteDataPanel = it }
            container.addView(
                dataPanel.buildView(
                    accent = cAccent,
                    accent2 = cAccent2,
                    textColor = cText,
                    subColor = cSub,
                    rowColor = cRow,
                    dividerColor = cDiv,
                    dangerColor = cDanger
                )
            )
            return
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: Controls
        // ═══════════════════════════════════════════════════════════════════════
        if (showSec("controls")) {
            container.addView(sectionLabel("CONTROLS"))

            // 1. Volume Lock
            container.addView(toggleRow(
                icon = "🔒", title = "Volume Lock",
                sub  = if (volumeLocked) "Volume is locked — keys disabled" else "Vol keys change volume freely",
                iconColor = cWarn,
                checked = volumeLocked
            ) { isOn ->
                volumeLocked = isOn
                prefs.edit().putBoolean(PREF_VOL_LOCK, isOn).apply()
                Toast.makeText(this,
                    if (isOn) "🔒 Volume locked" else "🔓 Volume unlocked",
                    Toast.LENGTH_SHORT).show()
            })
            container.addView(div())

            // 2. Keep Screen On
            container.addView(toggleRow(
                icon = "💡", title = "Keep Screen On",
                sub  = if (keepScreenOnEnabled) "Screen stays awake" else "Screen dims normally",
                iconColor = cAccent2,
                checked = keepScreenOnEnabled
            ) { isOn ->
                keepScreenOnEnabled = isOn
                prefs.edit().putBoolean(PREF_KEEP_SCREEN, isOn).apply()
                if (isOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else       window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            })
            container.addView(div())

            // 3. Pull to Refresh
            val ptrOn = prefs.getBoolean(PREF_PTR, false)
            container.addView(toggleRow(
                icon = "🔄", title = "Pull to Refresh",
                sub  = "Swipe down to reload page",
                iconColor = cAccent2, checked = ptrOn
            ) { isOn ->
                prefs.edit().putBoolean(PREF_PTR, isOn).apply()
                binding.swipeRefresh.isEnabled = isOn
            })
            container.addView(div())

            // 4. Lock Zoom
            container.addView(toggleRow(
                icon = "🔍", title = "Lock Zoom",
                sub  = if (lockZoomEnabled) "Pinch-to-zoom is disabled" else "Pinch-to-zoom is enabled",
                iconColor = cAccent2,
                checked = lockZoomEnabled
            ) { isOn ->
                lockZoomEnabled = isOn
                prefs.edit().putBoolean(PREF_LOCK_ZOOM, isOn).apply()
                binding.webView.settings.apply {
                    setSupportZoom(!isOn)
                    builtInZoomControls = !isOn
                }
                Toast.makeText(this,
                    if (isOn) "🔍 Zoom locked" else "🔍 Zoom unlocked",
                    Toast.LENGTH_SHORT).show()
                binding.root.post { refreshPanelContent() }
            })
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: Display
        // ═══════════════════════════════════════════════════════════════════════
        if (showSec("display")) {
            container.addView(sectionLabel("DISPLAY"))

            // ── Show Status Bar toggle ───────────────────────────────────
            container.addView(toggleRow(
                icon      = "📶",
                title     = "Show Status Bar",
                sub       = if (showStatusBarEnabled) "Status bar visible, colour matches site" else "Full-screen immersive mode",
                iconColor = cAccent,
                checked   = showStatusBarEnabled
            ) { isOn ->
                showStatusBarEnabled = isOn
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putBoolean(PREF_SHOW_STATUS_BAR, isOn).apply()
                if (isOn) applyShowStatusBar() else hideSystemUI()
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // ── Start WebView Below Status Bar toggle ────────────────────
            container.addView(toggleRow(
                icon      = "📐",
                title     = "Start Below Status Bar",
                sub       = if (webViewBelowStatusBar) "WebView starts after the status bar area" else "WebView extends edge-to-edge (full screen)",
                iconColor = cAccent,
                checked   = webViewBelowStatusBar
            ) { isOn ->
                applyWebViewBelowStatusBar(isOn)
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // ── Dark Mode toggle ─────────────────────────────────────────
            container.addView(toggleRow(
                icon      = "🌙",
                title     = "Dark Mode",
                sub       = if (darkModeEnabled) "Colours inverted — dark background" else "Using website's original colours",
                iconColor = cAccent2,
                checked   = darkModeEnabled
            ) { isOn ->
                applyDarkMode(isOn)
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // 4. Text Zoom
            val savedZoom = prefs.getInt(PREF_TEXT_ZOOM, 100)
            val zoomRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cRow)
                setPadding(16.dp(), 12.dp(), 16.dp(), 12.dp())
            }
            val zoomTopRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            zoomTopRow.addView(TextView(this).apply {
                text = "🔤"
                textSize = 17f
                setTextColor(cAccent2)
                gravity = Gravity.CENTER
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, Color.red(cAccent2), Color.green(cAccent2), Color.blue(cAccent2)))
                    cornerRadius = 19.dp().toFloat()
                }
            })
            val zoomLabel = TextView(this).apply {
                text = "Text Zoom  $savedZoom%"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            zoomTopRow.addView(zoomLabel)
            zoomTopRow.addView(TextView(this).apply {
                text = "Reset"
                textSize = 11f
                setTextColor(cAccent2)
                setPadding(10.dp(), 5.dp(), 10.dp(), 5.dp())
                background = GradientDrawable().apply {
                    setColor(Color.argb(40, Color.red(cAccent), Color.green(cAccent), Color.blue(cAccent)))
                    cornerRadius = 14.dp().toFloat()
                }
                setOnClickListener {
                    binding.webView.settings.textZoom = 100
                    prefs.edit().putInt(PREF_TEXT_ZOOM, 100).apply()
                    zoomLabel.text = "Text Zoom  100%"
                }
            })
            zoomRow.addView(zoomTopRow)

            // Progress 0..75 maps to zoom 75..150 (works on all API levels without .min)
            val seekBar = SeekBar(this).apply {
                max = 75
                progress = (savedZoom - 75).coerceIn(0, 75)
                progressTintList = android.content.res.ColorStateList.valueOf(cAccent)
                thumbTintList    = android.content.res.ColorStateList.valueOf(cAccent)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 8.dp() }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                        val zoom = progress + 75
                        zoomLabel.text = "Text Zoom  $zoom%"
                        binding.webView.settings.textZoom = zoom
                        prefs.edit().putInt(PREF_TEXT_ZOOM, zoom).apply()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            }
            zoomRow.addView(seekBar)
            container.addView(zoomRow)
            container.addView(div())

            // ── Desktop Site toggle ──────────────────────────────────────────
            val desktopIcon = if (desktopSiteEnabled) "🖥" else "📱"
            val desktopSub  = if (desktopSiteEnabled) "Viewing as desktop browser" else "Viewing as mobile browser"
            container.addView(toggleRow(
                icon      = desktopIcon,
                title     = "Desktop Site",
                sub       = desktopSub,
                iconColor = cAccent2,
                checked   = desktopSiteEnabled
            ) { isOn ->
                applyDesktopSite(isOn)
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // ── Default Startup Page card ────────────────────────────────────
            val savedDefaultUrl = prefs.getString(PREF_DEFAULT_PAGE_URL, HOME_URL) ?: HOME_URL
            val currentUrl      = binding.webView.url?.trimEnd('/') ?: HOME_URL
            val isCurrentDefault = currentUrl == savedDefaultUrl.trimEnd('/')

            // Friendly short label helper
            fun shortLabel(url: String): String {
                val path = url.removePrefix("https://").removePrefix("http://")
                    .removePrefix("www.").trimEnd('/')
                return if (path.length > 40) path.take(38) + "…" else path
            }

            val defaultPageCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cRow)
                setPadding(16.dp(), 13.dp(), 16.dp(), 13.dp())
            }

            // Top row: icon + labels + checkbox
            val dpTopRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            dpTopRow.addView(TextView(this).apply {
                text = "🏠"
                textSize = 17f
                setTextColor(cAccent2)
                gravity = Gravity.CENTER
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, Color.red(cAccent2), Color.green(cAccent2), Color.blue(cAccent2)))
                    cornerRadius = 19.dp().toFloat()
                }
            })

            val dpLabelCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            dpLabelCol.addView(TextView(this).apply {
                text = "Default Startup Page"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
            })
            dpLabelCol.addView(TextView(this).apply {
                text = "Opens: ${shortLabel(savedDefaultUrl)}"
                textSize = 11f
                setTextColor(cSub)
                setPadding(0, 2.dp(), 0, 0)
            })
            dpTopRow.addView(dpLabelCol)

            // Checkbox — checked = current page IS the default
            val cbDefault = android.widget.CheckBox(this).apply {
                isChecked  = isCurrentDefault
                buttonTintList = android.content.res.ColorStateList.valueOf(cAccent)
            }
            dpTopRow.addView(cbDefault)
            defaultPageCard.addView(dpTopRow)

            // Current-page indicator line
            val cpColor = if (isCurrentDefault) cSuccess else cSub
            val cpPrefix = if (isCurrentDefault) "✔ Default: " else "📍 Current: "
            defaultPageCard.addView(TextView(this).apply {
                text = "$cpPrefix${shortLabel(currentUrl)}"
                textSize = 10.5f
                setTextColor(cpColor)
                setPadding(50.dp(), 6.dp(), 0, 0)
            })

            cbDefault.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    val url = binding.webView.url ?: HOME_URL
                    prefs.edit().putString(PREF_DEFAULT_PAGE_URL, url).apply()
                    Toast.makeText(this, "✓ Default page saved!", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putString(PREF_DEFAULT_PAGE_URL, HOME_URL).apply()
                    Toast.makeText(this, "Reset to pw.live home", Toast.LENGTH_SHORT).show()
                }
                binding.root.post { refreshPanelContent() }
            }

            container.addView(defaultPageCard)

            // ── AI tab default URL: any page open in the active provider WebView ──
            val savedAiDefaultUrl = getAiTabDefaultUrl(prefs) ?: "https://chatgpt.com"
            val currentAiUrl = currentAiTabUrl() ?: activeAiProviderOption().homeUrl
            val isAiDefaultEnabled = isAiTabDefaultEnabled(prefs)

            val aiDefaultCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cRow)
                setPadding(16.dp(), 13.dp(), 16.dp(), 13.dp())
            }

            val aiTopRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            aiTopRow.addView(TextView(this).apply {
                text = "🤖"
                textSize = 17f
                setTextColor(cAccent)
                gravity = Gravity.CENTER
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, Color.red(cAccent), Color.green(cAccent), Color.blue(cAccent)))
                    cornerRadius = 19.dp().toFloat()
                }
            })
            val aiLabelCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            aiLabelCol.addView(TextView(this).apply {
                text = "AI Tab — Default URL"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
            })
            aiLabelCol.addView(TextView(this).apply {
                text = if (isAiDefaultEnabled) {
                    "Opens: ${shortLabel(savedAiDefaultUrl)}"
                } else {
                    "Default off · saved: ${shortLabel(savedAiDefaultUrl)}"
                }
                textSize = 11f
                setTextColor(cSub)
                setPadding(0, 2.dp(), 0, 0)
            })
            aiTopRow.addView(aiLabelCol)

            val cbAiDefault = android.widget.CheckBox(this).apply {
                isChecked = isAiDefaultEnabled
                buttonTintList = android.content.res.ColorStateList.valueOf(cAccent)
            }
            aiTopRow.addView(cbAiDefault)
            aiDefaultCard.addView(aiTopRow)

            // Always show the active AI-tab URL, including ordinary websites.
            aiDefaultCard.addView(TextView(this).apply {
                text = "📍 Current AI tab: ${shortLabel(currentAiUrl)}"
                textSize = 10.5f
                setTextColor(cSub)
                setPadding(50.dp(), 6.dp(), 0, 0)
            })

            cbAiDefault.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    val url = currentAiTabUrl() ?: activeAiProviderOption().homeUrl
                    prefs.edit()
                        .putString(PREF_AI_TAB_DEFAULT_URL, url)
                        .putBoolean(PREF_AI_TAB_DEFAULT_ENABLED, true)
                        .apply()
                    Toast.makeText(this, "✓ AI tab startup URL saved!", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit()
                        .putBoolean(PREF_AI_TAB_DEFAULT_ENABLED, false)
                        .apply()
                    Toast.makeText(this, "AI tab startup URL turned off", Toast.LENGTH_SHORT).show()
                }
                binding.root.post { refreshPanelContent() }
            }

            container.addView(aiDefaultCard)
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: Downloads
        // ═══════════════════════════════════════════════════════════════════════
        if (showSec("downloads")) {
            container.addView(sectionLabel("DOWNLOADS"))

            // 5. Download Location
            val savedUri = prefs.getString(PREF_DOWNLOAD_URI, null)
            val folderName = if (savedUri != null) friendlyFolderName(Uri.parse(savedUri))
                             else "Downloads (default)"
            container.addView(actionRow(
                icon = "📁", title = "Download Folder",
                sub  = folderName,
                iconColor = cAccent2,
                btnLabel = "Change", btnColor = cAccent
            ) {
                folderPickerLauncher.launch(null)
            })
            container.addView(div())

            // 6. Reset download folder (only if custom folder is set)
            if (savedUri != null) {
                container.addView(actionRow(
                    icon = "↩", title = "Reset Download Folder",
                    sub  = "Back to default Downloads",
                    iconColor = cDanger,
                    btnLabel = "Reset", btnColor = Color.argb(40, 255, 107, 107),
                    btnTextColor = cDanger
                ) {
                    prefs.edit().remove(PREF_DOWNLOAD_URI).apply()
                    Toast.makeText(this, "Reset to default Downloads", Toast.LENGTH_SHORT).show()
                    refreshPanelContent()
                })
                container.addView(div())
            }
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: Tools
        // ═══════════════════════════════════════════════════════════════════════
        if (showSec("tools")) {
            container.addView(sectionLabel("TOOLS"))

            // These page and learning tools are intentionally available only
            // while the dedicated Tools chip is selected, never from the All chip.
            if (activeFilterChip == "tools") {
                val studyPanel = studyToolsPanel ?: StudyToolsPanel(
                    context = this,
                    webView = binding.webView,
                    preferences = prefs,
                    onRefreshPanel = { binding.root.post { refreshPanelContent() } },
                    onOpenUrl = { url -> binding.webView.loadUrl(url) }
                ).also { studyToolsPanel = it }
                container.addView(studyPanel.buildView(
                    rowColor = cRow,
                    accentColor = cAccent,
                    accent2Color = cAccent2,
                    textColor = cText,
                    subColor = cSub,
                    dividerColor = cDiv,
                    dangerColor = cDanger
                ))
                container.addView(div())
            }

            // Floating calculator launcher
            container.addView(toggleRow(
                icon = "▦",
                title = "Floating Calculator",
                sub = if (floatingCalculatorEnabled) {
                    "Show the transparent floating calculator icon"
                } else {
                    "Show a floating calculator icon over this app"
                },
                iconColor = if (floatingCalculatorEnabled) cSuccess else cAccent2,
                checked = floatingCalculatorEnabled
            ) { isOn ->
                setFloatingCalculatorEnabled(isOn)
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // 7. Go Home
            val goHomeUrl = prefs.getString(PREF_DEFAULT_PAGE_URL, HOME_URL) ?: HOME_URL
            val goHomeSub = "Go to: " + goHomeUrl.removePrefix("https://").removePrefix("http://")
                .removePrefix("www.").trimEnd('/').let { if (it.length > 34) it.take(32) + "…" else it }
            container.addView(actionRow(
                icon = "🏠", title = "Go Home",
                sub  = goHomeSub,
                iconColor = cSuccess,
                btnLabel = "→ Go", btnColor = Color.argb(60, 74, 222, 128),
                btnTextColor = cSuccess
            ) {
                binding.webView.loadUrl(goHomeUrl)
            })
            container.addView(div())

            // 8. Clear Cache
            container.addView(actionRow(
                icon = "🗑", title = "Clear Cache",
                sub  = "Free up storage, reload fresh",
                iconColor = cWarn,
                btnLabel = "Clear", btnColor = Color.argb(50, 251, 191, 36),
                btnTextColor = cWarn
            ) {
                AlertDialog.Builder(this)
                    .setTitle("Clear Cache?")
                    .setMessage("This will clear the WebView cache. The page will reload fresh.")
                    .setPositiveButton("Clear") { _, _ ->
                        binding.webView.clearCache(true)
                        WebStorage.getInstance().deleteAllData()
                        CookieManager.getInstance().removeAllCookies(null)
                        Toast.makeText(this, "Cache cleared ✓", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            container.addView(div())

            // 9. Reload Page
            container.addView(actionRow(
                icon = "⟳", title = "Reload Page",
                sub  = "Hard refresh current page",
                iconColor = cAccent2,
                btnLabel = "Reload", btnColor = Color.argb(50, Color.red(cAccent), Color.green(cAccent), Color.blue(cAccent)),
                btnTextColor = cAccent2
            ) {
                binding.webView.reload()
            })
            container.addView(div())

            // Force Open In-App
            container.addView(toggleRow(
                icon = "🔗", title = "Force Open In-App",
                sub  = if (forceInAppEnabled) "All links open inside this app · nothing leaves"
                       else "External links may open in browser or show dialog",
                iconColor = if (forceInAppEnabled) cSuccess else cAccent2,
                checked = forceInAppEnabled
            ) { isOn ->
                forceInAppEnabled = isOn
                prefs.edit().putBoolean(PREF_FORCE_IN_APP, isOn).apply()
                Toast.makeText(this,
                    if (isOn) "🔗 All links will open in-app" else "🔗 In-app lock off",
                    Toast.LENGTH_SHORT).show()
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // Ad Blocker
            container.addView(toggleRow(
                icon = "🛡", title = "Ad Blocker",
                sub  = if (adBlockEnabled) {
                    val count = adBlockEngine.ruleCount
                    if (count > 0) {
                        "All-site community filters · $count rules loaded · YouTube best effort"
                    } else {
                        "Loading all-site filters from $AD_BLOCK_FILTER_LIST_COUNT lists · YouTube best effort"
                    }
                }
                       else "Ads & trackers allowed (toggle to block)",
                iconColor = if (adBlockEnabled) cSuccess else cAccent2,
                checked = adBlockEnabled
            ) { isOn ->
                adBlockEnabled = isOn
                prefs.edit().putBoolean(PREF_AD_BLOCK, isOn).apply()
                updateAdBlockDocumentStartScript(binding.webView)
                if (isOn) adBlockEngine.refreshListsIfStale()
                Toast.makeText(this,
                    if (isOn) "🛡 Ad blocker ON — reloading page" else "🛡 Ad blocker OFF — reloading page",
                    Toast.LENGTH_SHORT).show()
                binding.webView.reload()
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // Video Annotation visibility mode
            container.addView(toggleRow(
                icon = "✎", title = "Always Show Video Annotation",
                sub = "Show the same floating stylus tools even without a detected video",
                iconColor = Color.parseColor("#FF8490"),
                checked = annotationOverlayController?.isAnnotationAlwaysVisible ?: false
            ) { isOn ->
                annotationOverlayController?.setAnnotationAlwaysVisible(isOn)
                binding.root.post { refreshPanelContent() }
            })
            container.addView(toggleRow(
                icon = "✎",
                title = "Global Annotation Overlay",
                sub = if (globalAnnotationEnabled) {
                    "Floating annotation icon is available over other apps"
                } else {
                    "Show the same floating annotation icon over other apps"
                },
                iconColor = Color.parseColor("#63E6BE"),
                checked = globalAnnotationEnabled
            ) { isOn ->
                if (isOn) {
                    globalAnnotationEnabled = startGlobalAnnotationOverlay()
                    prefs.edit().putBoolean(PREF_GLOBAL_ANNOTATION, globalAnnotationEnabled).apply()
                } else {
                    stopGlobalAnnotationOverlay()
                    globalAnnotationEnabled = false
                    prefs.edit().putBoolean(PREF_GLOBAL_ANNOTATION, false).apply()
                }
                GlobalAnnotationTileService.requestRefresh(this)
                binding.root.post { refreshPanelContent() }
            })
            container.addView(div())

            // JS Console
            val errCnt = consoleLog.count { it.type == "error" }
            val conSub = buildString {
                append("Live debugger · ${consoleLog.size} msg")
                if (errCnt > 0) append("  ·  $errCnt error${if (errCnt > 1) "s" else ""}")
            }
            container.addView(actionRow(
                icon = "⌨", title = "JS Console",
                sub  = conSub,
                iconColor = Color.parseColor("#3FB950"),
                btnLabel = "Open ▶", btnColor = Color.argb(60, 63, 185, 80),
                btnTextColor = Color.parseColor("#3FB950")
            ) {
                openConsoleMode()
            })
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: VideoPlayer
        // ═══════════════════════════════════════════════════════════════════════
        if (showSec("videoplayer")) {
            container.addView(sectionLabel("VIDEO PLAYER"))

            val pipToggle = toggleRow(
                icon = "▣", title = "Picture-in-Picture",
                sub = if (isPictureInPictureSupported()) {
                    "Show a PiP button on playing videos and continue when you leave"
                } else {
                    "Picture-in-Picture requires Android 8.0 or newer"
                },
                iconColor = Color.parseColor("#39D6C8"),
                checked = pipFeatureEnabled
            ) { isOn ->
                pipFeatureEnabled = isOn
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putBoolean(PREF_PIP_ENABLED, isOn).apply()
                if (isOn) {
                    injectVideoDetection(binding.webView)
                } else {
                    updatePipButtonPosition()
                }
            }
            if (!isPictureInPictureSupported()) {
                (pipToggle.getChildAt(2) as? android.widget.Switch)?.isEnabled = false
            }
            container.addView(pipToggle)
            container.addView(div())

            container.addView(toggleRow(
                icon = "✎", title = "Video Annotation",
                sub = "Show floating stylus tools over detected videos",
                iconColor = Color.parseColor("#FF8490"),
                checked = annotationOverlayController?.isAnnotationFeatureEnabled ?: true
            ) { isOn ->
                annotationOverlayController?.setAnnotationFeatureEnabled(isOn)
            })
            container.addView(div())

            // ── 1. Video Status Card ──────────────────────────────────────────
            val statusCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cRow)
                setPadding(16.dp(), 12.dp(), 16.dp(), 12.dp())
            }
            val statusHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            statusHeader.addView(TextView(this).apply {
                text = "🎬"
                textSize = 17f
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, 168, 156, 248))
                    cornerRadius = 19.dp().toFloat()
                }
            })
            val statusLabelBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val statusTitle = TextView(this).apply {
                text = "Video Status"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
            }
            val statusSub = TextView(this).apply {
                text = "Tap ↻ to detect video"
                textSize = 11f
                setTextColor(cSub)
                setPadding(0, 2.dp(), 0, 0)
            }
            statusLabelBox.addView(statusTitle)
            statusLabelBox.addView(statusSub)
            statusHeader.addView(statusLabelBox)
            val refreshBtn = TextView(this).apply {
                text = "↻"
                textSize = 16f
                setTextColor(cAccent2)
                gravity = Gravity.CENTER
                setPadding(12.dp(), 7.dp(), 12.dp(), 7.dp())
                background = GradientDrawable().apply {
                    setColor(Color.argb(40, 124, 111, 247))
                    cornerRadius = 20.dp().toFloat()
                }
            }
            statusHeader.addView(refreshBtn)
            statusCard.addView(statusHeader)
            val statusDetail = TextView(this).apply {
                textSize = 11f
                setTextColor(Color.parseColor("#A89CF8"))
                setPadding(50.dp(), 6.dp(), 0, 0)
                visibility = View.GONE
            }
            statusCard.addView(statusDetail)

            // Play / Pause quick-action button (shown once video is detected)
            val playPauseBtn = TextView(this).apply {
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, 9.dp(), 0, 9.dp())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 9.dp(); leftMargin = 50.dp() }
                visibility = View.GONE
            }
            statusCard.addView(playPauseBtn)

            fun refreshVideoStatus() {
                binding.webView.evaluateJavascript("""
                    (function(){
                      const v=document.querySelector('video');
                      if(!v)return JSON.stringify({found:false});
                      const fmt=function(s){if(isNaN(s)||!isFinite(s))return'0:00:00';var h=Math.floor(s/3600),m=Math.floor((s%3600)/60),ss=Math.floor(s%60);return h+':'+(m<10?'0':'')+m+':'+(ss<10?'0':'')+ss;};
                      const buf=v.buffered.length>0?Math.round(v.buffered.end(v.buffered.length-1)/v.duration*100):0;
                      return JSON.stringify({found:true,paused:v.paused,rate:v.playbackRate,current:fmt(v.currentTime),duration:fmt(v.duration),buffered:buf});
                    })()
                """.trimIndent()) { result ->
                    runOnUiThread {
                        try {
                            val clean = result?.trim()
                                ?.removePrefix("\"")?.removeSuffix("\"")
                                ?.replace("\\\"", "\"") ?: return@runOnUiThread
                            val obj = org.json.JSONObject(clean)
                            if (!obj.getBoolean("found")) {
                                statusSub.text = "No video detected on this page"
                                statusDetail.visibility = View.GONE
                                playPauseBtn.visibility = View.GONE
                            } else {
                                val paused = obj.getBoolean("paused")
                                val rate   = obj.getDouble("rate")
                                statusSub.text = "${if (paused) "⏸ Paused" else "▶ Playing"}  ·  ${rate}× speed"
                                statusDetail.text = "⏱ ${obj.getString("current")} / ${obj.getString("duration")}   ·   📦 Buffered ${obj.getInt("buffered")}%"
                                statusDetail.visibility = View.VISIBLE
                                // Update play/pause button
                                val btnColor = if (paused) cSuccess else cWarn
                                playPauseBtn.text = if (paused) "▶  Resume" else "⏸  Pause"
                                playPauseBtn.setTextColor(btnColor)
                                playPauseBtn.background = GradientDrawable().apply {
                                    setColor(Color.argb(30, Color.red(btnColor), Color.green(btnColor), Color.blue(btnColor)))
                                    cornerRadius = 10.dp().toFloat()
                                    setStroke(1, Color.argb(60, Color.red(btnColor), Color.green(btnColor), Color.blue(btnColor)))
                                }
                                playPauseBtn.visibility = View.VISIBLE
                            }
                        } catch (_: Exception) {
                            statusSub.text = "Could not read video"
                        }
                    }
                }
            }
            playPauseBtn.setOnClickListener {
                binding.webView.evaluateJavascript(
                    "(function(){const v=document.querySelector('video');if(v){if(v.paused)v.play();else v.pause();}})();", null)
                android.os.Handler(mainLooper).postDelayed({ refreshVideoStatus() }, 250)
            }
            refreshBtn.setOnClickListener { refreshVideoStatus() }
            refreshVideoStatus()
            container.addView(statusCard)
            container.addView(div())

            // ── 2. Playback Speed ─────────────────────────────────────────────
            val speedCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cRow)
                setPadding(16.dp(), 14.dp(), 16.dp(), 12.dp())
            }

            // Header row
            val speedHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            speedHeader.addView(TextView(this).apply {
                text = "🎚"
                textSize = 17f
                val sz = 38.dp()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 12.dp() }
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(40, 124, 111, 247))
                    cornerRadius = 19.dp().toFloat()
                }
            })
            val speedLabelCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val speedTitleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            speedTitleRow.addView(TextView(this@MainActivity).apply {
                text = "Playback Speed"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
            })
            // ✏ pencil button for manual entry
            speedTitleRow.addView(TextView(this@MainActivity).apply {
                text = "  ✏"
                textSize = 13f
                setTextColor(cAccent2)
                setOnClickListener {
                    val input = android.widget.EditText(this@MainActivity).apply {
                        hint = "e.g. 1.75"
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                        setText(videoPlaybackRate.toBigDecimal().stripTrailingZeros().toPlainString())
                        selectAll()
                        setTextColor(cText)
                        setHintTextColor(cSub)
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#211E45"))
                            cornerRadius = 8.dp().toFloat()
                            setStroke(1, Color.argb(80, 168, 156, 248))
                        }
                        setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                    }
                    val wrap = android.widget.FrameLayout(this@MainActivity).apply {
                        setPadding(20.dp(), 8.dp(), 20.dp(), 0)
                        addView(input)
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Set Playback Speed")
                        .setMessage("Enter a value between 0.25 and 5.0")
                        .setView(wrap)
                        .setPositiveButton("Apply") { _, _ ->
                            val v = input.text.toString().toFloatOrNull()
                            if (v != null && v in 0.25f..5f) {
                                videoPlaybackRate = v
                                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                    .edit().putFloat(PREF_VIDEO_PLAYBACK_RATE, v).apply()
                                injectPlaybackRate(binding.webView)
                                Toast.makeText(this@MainActivity, "Speed → ${v}×", Toast.LENGTH_SHORT).show()
                                refreshPanelContent()
                            } else {
                                Toast.makeText(this@MainActivity, "Use 0.25 – 5.0", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            })
            speedLabelCol.addView(speedTitleRow)
            speedLabelCol.addView(TextView(this@MainActivity).apply {
                text = "Slide or ✏ to enter precisely"
                textSize = 11f
                setTextColor(cSub)
                setPadding(0, 2.dp(), 0, 0)
            })
            speedHeader.addView(speedLabelCol)

            // Current speed badge
            val fmtRate: (Float) -> String = { r ->
                if (r == r.toLong().toFloat()) "${r.toLong()}.0×" else "${r}×"
            }
            val speedBadge = TextView(this).apply {
                text = fmtRate(videoPlaybackRate)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minWidth = 52.dp()
                setPadding(10.dp(), 6.dp(), 10.dp(), 6.dp())
                background = GradientDrawable().apply {
                    setColor(cAccent)
                    cornerRadius = 16.dp().toFloat()
                }
            }
            speedHeader.addView(speedBadge)
            speedCard.addView(speedHeader)

            // SeekBar  (0–20 → 0.0–5.0 in 0.25 steps)
            val seekBar = android.widget.SeekBar(this).apply {
                // 0.25× is the minimum accepted by the native and page
                // controllers; never expose a misleading 0× position.
                max = 19
                progress = ((videoPlaybackRate - 0.25f) / 0.25f).toInt().coerceIn(0, 19)
                progressTintList = android.content.res.ColorStateList.valueOf(cAccent)
                thumbTintList    = android.content.res.ColorStateList.valueOf(cAccent)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 14.dp(); bottomMargin = 2.dp() }
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, prog: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val rate = 0.25f + prog * 0.25f
                        videoPlaybackRate = rate
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                            .edit().putFloat(PREF_VIDEO_PLAYBACK_RATE, rate).apply()
                        speedBadge.text = fmtRate(rate)
                        injectPlaybackRate(binding.webView)
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
                })
            }
            speedCard.addView(seekBar)

            // Tick labels row: bold at whole numbers, dim at halves
            val tickRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = 4.dp(); rightMargin = 4.dp(); topMargin = 2.dp() }
            }
            // 21 positions (0..20), bold ticks every 4 steps (0,4,8,12,16,20 = 0×,1×,2×,3×,4×,5×)
            val tickLabels = listOf("0×","¼","½","¾","1×","","","","2×","","","","3×","","","","4×","","","","5×")
            tickLabels.forEachIndexed { i, label ->
                tickRow.addView(TextView(this).apply {
                    text = label
                    textSize = if (i % 4 == 0) 10f else 8f
                    typeface = if (i % 4 == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(if (i % 4 == 0) cAccent2 else Color.argb(80, 168, 156, 248))
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            speedCard.addView(tickRow)
            container.addView(speedCard)
            container.addView(div())

            // ── 3. Player Lock (multi-tap seek built-in) ──────────────────────
            // • 1 tap  → show 🔒 briefly (tap the icon itself to unlock)
            // • 2 taps → ±10 s   3 taps → ±30 s   4 taps → ±60 s   5+ → ±90 s
            // Direction = which half of the video was tapped (left/right)
            container.addView(toggleRow(
                icon = "🔒", title = "Player Lock",
                sub  = if (videoPlayerLocked)
                           "1-tap shows 🔒 (tap it to unlock)  ·  2/3/4-tap seeks 10/30/60 s"
                       else "Lock video — swipes blocked · multi-tap seeks",
                iconColor = cWarn,
                checked = videoPlayerLocked
            ) { isOn ->
                applyPlayerLock(isOn)
            })
            container.addView(div())

            // ── 4. Mute / Unmute ──────────────────────────────────────────────
            container.addView(actionRow(
                icon = "🔇", title = "Mute Video",
                sub  = "Toggle mute on the current video",
                iconColor = Color.parseColor("#F472B6"),
                btnLabel = "Mute / Unmute", btnColor = Color.argb(60, 244, 114, 182),
                btnTextColor = Color.parseColor("#F472B6")
            ) {
                binding.webView.evaluateJavascript("""
                    (function(){
                      var v = document.querySelector('video');
                      if (!v) { try { AndroidConsole.log('warn','No video found'); } catch(_){} return; }
                      v.muted = !v.muted;
                      var state = v.muted ? '🔇 Muted' : '🔊 Unmuted';
                      try { AndroidConsole.log('log', state); } catch(_) {}
                    })();
                """.trimIndent(), null)
                Toast.makeText(this, "Mute toggled", Toast.LENGTH_SHORT).show()
            })
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: Visual Effects — only shown in the dedicated tab, NEVER in "All"
        // ═══════════════════════════════════════════════════════════════════════
        if (activeFilterChip == "visualeffects") {
            container.addView(sectionLabel("VISUAL EFFECTS ✨"))

            // ── Active effects count badge row ────────────────────────────────
            val activeCount = activeVisualEffects.size
            if (activeCount > 0) {
                val badgeRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setBackgroundColor(Color.argb(30, 124, 111, 247))
                    setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
                    gravity = Gravity.CENTER_VERTICAL
                }
                badgeRow.addView(TextView(this).apply {
                    text = "✨  $activeCount effect${if (activeCount > 1) "s" else ""} active"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#A89CF8"))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                badgeRow.addView(TextView(this).apply {
                    text = "Clear all"
                    textSize = 11f
                    setTextColor(Color.parseColor("#FF6B6B"))
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(10.dp(), 5.dp(), 10.dp(), 5.dp())
                    background = GradientDrawable().apply {
                        setColor(Color.argb(40, 255, 107, 107))
                        cornerRadius = 14.dp().toFloat()
                    }
                    setOnClickListener {
                        vfxAllEffects.filter { activeVisualEffects.contains(it.id) }.forEach { fx ->
                            binding.webView.evaluateJavascript(fx.disableJs, null)
                        }
                        activeVisualEffects.clear()
                        prefs.edit().putString(PREF_VISUAL_EFFECTS, "").apply()
                        binding.root.post { refreshPanelContent() }
                    }
                })
                container.addView(badgeRow)
            }
            container.addView(div())

            // ── Search bar ────────────────────────────────────────────────────
            val searchWrapper = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(cBg)
                setPadding(12.dp(), 8.dp(), 12.dp(), 6.dp())
                gravity = Gravity.CENTER_VERTICAL
            }
            val searchField = android.widget.EditText(this).apply {
                hint = "🔍  Search effects…"
                textSize = 13f
                setTextColor(cText)
                setHintTextColor(Color.parseColor("#6060A0"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#211E45"))
                    cornerRadius = 20.dp().toFloat()
                    setStroke(1, Color.parseColor("#302D60"))
                }
                setPadding(14.dp(), 9.dp(), 14.dp(), 9.dp())
                setSingleLine(true)
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            searchWrapper.addView(searchField)
            container.addView(searchWrapper)

            // ── Effect cards container ────────────────────────────────────────
            val effectsContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cBg)
                setPadding(10.dp(), 4.dp(), 10.dp(), 4.dp())
            }
            container.addView(effectsContainer)

            // ── Build cards for a filtered query ─────────────────────────────
            fun buildEffectCards(query: String) {
                effectsContainer.removeAllViews()
                val q = query.trim()
                val filtered = if (q.isBlank()) vfxAllEffects
                               else vfxAllEffects.filter {
                                   it.name.contains(q, ignoreCase = true) ||
                                   it.desc.contains(q, ignoreCase = true)
                               }
                if (filtered.isEmpty()) {
                    effectsContainer.addView(TextView(this@MainActivity).apply {
                        text = "No effects match \"$q\""
                        textSize = 12f
                        setTextColor(cSub)
                        gravity = Gravity.CENTER
                        setPadding(16.dp(), 24.dp(), 16.dp(), 24.dp())
                    })
                    return
                }
                for (vfx in filtered) {
                    val fxColor = Color.parseColor(vfx.colorHex)
                    val isOn = activeVisualEffects.contains(vfx.id)

                    // Card background + border
                    val cardBgColor = if (isOn)
                        Color.argb(28, Color.red(fxColor), Color.green(fxColor), Color.blue(fxColor))
                    else Color.parseColor("#1D1A3D")

                    val cardView = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = GradientDrawable().apply {
                            setColor(cardBgColor)
                            cornerRadius = 14.dp().toFloat()
                            setStroke(
                                if (isOn) 1.dp() else 1,
                                if (isOn) Color.argb(140, Color.red(fxColor), Color.green(fxColor), Color.blue(fxColor))
                                else Color.parseColor("#2A2755")
                            )
                        }
                        elevation = if (isOn) 4.dp().toFloat() else 0f
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 5.dp(), 0, 5.dp()) }
                        layoutParams = lp
                    }

                    // Left accent bar
                    cardView.addView(View(this@MainActivity).apply {
                        background = GradientDrawable().apply {
                            setColor(if (isOn) fxColor else Color.TRANSPARENT)
                            val r = 14f * resources.displayMetrics.density
                            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                        }
                        layoutParams = LinearLayout.LayoutParams(4.dp(), LinearLayout.LayoutParams.MATCH_PARENT)
                    })

                    // Emoji icon circle
                    cardView.addView(TextView(this@MainActivity).apply {
                        text = vfx.emoji
                        textSize = 20f
                        gravity = Gravity.CENTER
                        val sz = 44.dp()
                        layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                            leftMargin = 10.dp(); rightMargin = 4.dp()
                        }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.argb(if (isOn) 50 else 30,
                                Color.red(fxColor), Color.green(fxColor), Color.blue(fxColor)))
                            if (isOn) setStroke(1.dp(),
                                Color.argb(120, Color.red(fxColor), Color.green(fxColor), Color.blue(fxColor)))
                        }
                    })

                    // Labels column
                    val labelsCol = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setPadding(2.dp(), 12.dp(), 0, 12.dp())
                    }
                    labelsCol.addView(TextView(this@MainActivity).apply {
                        text = vfx.name
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isOn) fxColor else cText)
                    })
                    labelsCol.addView(TextView(this@MainActivity).apply {
                        // Short one-line desc (truncate at first full stop)
                        val shortDesc = vfx.desc.substringBefore('.').trimEnd()
                        text = shortDesc
                        textSize = 10.5f
                        setTextColor(if (isOn) Color.argb(200, Color.red(fxColor), Color.green(fxColor), Color.blue(fxColor))
                                     else cSub)
                        setPadding(0, 2.dp(), 0, 0)
                    })
                    cardView.addView(labelsCol)

                    // ⓘ info button
                    cardView.addView(TextView(this@MainActivity).apply {
                        text = "ⓘ"
                        textSize = 15f
                        setTextColor(cAccent2)
                        gravity = Gravity.CENTER
                        val sz = 30.dp()
                        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = 4.dp() }
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("${vfx.emoji}  ${vfx.name}")
                                .setMessage(vfx.desc +
                                    (if (vfx.conflictGroup == "filter") "\n\n⚠ Only one filter-based effect can be active at a time."
                                     else if (vfx.conflictGroup == "transform") "\n\n⚠ Only one transform effect can be active at a time."
                                     else ""))
                                .setPositiveButton("Got it", null)
                                .show()
                        }
                    })

                    // Toggle switch
                    val sw = android.widget.Switch(this@MainActivity).apply {
                        isChecked = isOn
                        thumbTintList = android.content.res.ColorStateList.valueOf(
                            if (isOn) fxColor else Color.parseColor("#6B6B8F"))
                        trackTintList = android.content.res.ColorStateList.valueOf(
                            if (isOn) Color.argb(100, Color.red(fxColor), Color.green(fxColor), Color.blue(fxColor))
                            else Color.parseColor("#30FFFFFF"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { rightMargin = 10.dp() }
                        setOnCheckedChangeListener { _, wantOn ->
                            if (wantOn) {
                                // Conflict: disable all other effects in same group
                                if (vfx.conflictGroup != "none") {
                                    vfxAllEffects
                                        .filter { it.conflictGroup == vfx.conflictGroup && it.id != vfx.id && activeVisualEffects.contains(it.id) }
                                        .forEach { conflict ->
                                            activeVisualEffects.remove(conflict.id)
                                            binding.webView.evaluateJavascript(conflict.disableJs, null)
                                        }
                                }
                                activeVisualEffects.add(vfx.id)
                                binding.webView.evaluateJavascript(vfx.enableJs, null)
                            } else {
                                activeVisualEffects.remove(vfx.id)
                                binding.webView.evaluateJavascript(vfx.disableJs, null)
                            }
                            prefs.edit().putString(PREF_VISUAL_EFFECTS, activeVisualEffects.joinToString(",")).apply()
                            binding.root.post { buildEffectCards(searchField.text?.toString() ?: "") }
                        }
                    }
                    cardView.addView(sw)

                    effectsContainer.addView(cardView)
                }
            }

            // Initial render + search listener
            buildEffectCards("")
            searchField.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    buildEffectCards(s?.toString() ?: "")
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: AI Features — shown in "All" AND the dedicated "AI" tab
        // (AI Chat is NEVER shown in "All" — only in the "AI" tab)
        // ═══════════════════════════════════════════════════════════════════════
        if (showAll || activeFilterChip == "ai") {
            val aiFeatsJson = prefs.getString(PREF_AI_FEATURES, "[]") ?: "[]"
            val aiFeatureListAll = mutableListOf<AiFeature>()
            try {
                val arr = org.json.JSONArray(aiFeatsJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    aiFeatureListAll.add(AiFeature(o.optString("id","feat_$i"), o.optString("name","Feature ${i+1}"), o.optString("icon","🤖"), o.optString("description",""), o.optString("enableJs",""), o.optString("disableJs","")))
                }
            } catch (_: Exception) {}
            if (aiFeatureListAll.isNotEmpty()) {
                container.addView(sectionLabel("AI FEATURES"))
                aiFeatureListAll.forEach { feat ->
                    val isOn = activeAiFeatures.contains(feat.id)

                    // ── Row wrapper: toggle + individual ✕ delete button ──────
                    val rowWrapper = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    }
                    val toggleView = toggleRow(
                        icon = feat.icon, title = feat.name,
                        sub = feat.description.take(60),
                        iconColor = if (isOn) cSuccess else cAccent2,
                        checked = isOn
                    ) { wantOn ->
                        if (wantOn) {
                            activeAiFeatures.add(feat.id)
                            if (feat.enableJs.isNotBlank()) binding.webView.evaluateJavascript(feat.enableJs, null)
                        } else {
                            activeAiFeatures.remove(feat.id)
                            if (feat.disableJs.isNotBlank()) binding.webView.evaluateJavascript(feat.disableJs, null)
                        }
                        prefs.edit().putString(PREF_AI_FEAT_ACTIVE, activeAiFeatures.joinToString(",")).apply()
                        binding.root.post { refreshPanelContent() }
                    }
                    toggleView.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    rowWrapper.addView(toggleView)

                    // Individual delete button
                    val deleteFeatId = feat.id
                    rowWrapper.addView(TextView(this).apply {
                        text = "✕"
                        textSize = 13f
                        setTextColor(Color.argb(160, 255, 100, 100))
                        gravity = Gravity.CENTER
                        setPadding(14.dp(), 0, 14.dp(), 0)
                        setBackgroundColor(cRow)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.MATCH_PARENT
                        )
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Remove Toggle?")
                                .setMessage("Remove \"${feat.name}\" permanently?")
                                .setPositiveButton("Remove") { _, _ ->
                                    // Disable it first if on
                                    if (activeAiFeatures.contains(deleteFeatId) && feat.disableJs.isNotBlank()) {
                                        binding.webView.evaluateJavascript(feat.disableJs, null)
                                    }
                                    activeAiFeatures.remove(deleteFeatId)
                                    // Remove from saved list
                                    val existing = try {
                                        org.json.JSONArray(prefs.getString(PREF_AI_FEATURES, "[]") ?: "[]")
                                    } catch (_: Exception) { org.json.JSONArray() }
                                    val updated = org.json.JSONArray()
                                    for (k in 0 until existing.length()) {
                                        if (existing.getJSONObject(k).optString("id") != deleteFeatId) {
                                            updated.put(existing.getJSONObject(k))
                                        }
                                    }
                                    prefs.edit()
                                        .putString(PREF_AI_FEATURES, updated.toString())
                                        .putString(PREF_AI_FEAT_ACTIVE, activeAiFeatures.joinToString(","))
                                        .apply()
                                    Toast.makeText(this@MainActivity, "Removed \"${feat.name}\"", Toast.LENGTH_SHORT).show()
                                    binding.root.post { refreshPanelContent() }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    })

                    container.addView(rowWrapper)
                    container.addView(div())
                }
                container.addView(actionRow(icon = "🗑", title = "Clear AI Features", sub = "${aiFeatureListAll.size} feature${if (aiFeatureListAll.size != 1) "s" else ""} stored", iconColor = cDanger, btnLabel = "Clear", btnColor = Color.argb(50,255,107,107), btnTextColor = cDanger) {
                    AlertDialog.Builder(this).setTitle("Clear All AI Features?").setMessage("Removes all AI-created permanent features.").setPositiveButton("Clear") { _,_ ->
                        activeAiFeatures.clear()
                        prefs.edit().putString(PREF_AI_FEAT_ACTIVE,"").putString(PREF_AI_FEATURES,"[]").apply()
                        Toast.makeText(this,"AI features cleared",Toast.LENGTH_SHORT).show()
                        binding.root.post { refreshPanelContent() }
                    }.setNegativeButton("Cancel",null).show()
                })
                container.addView(div())
            }
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: AI Chat — ONLY in the dedicated "AI" tab, NEVER in "All"
        // ═══════════════════════════════════════════════════════════════════════
        if (activeFilterChip == "ai") {
            // ── ChatGPT.com opens as a full WebView in the AI tab ──────────────
            showAiWebView()
            return

            // ▼▼▼ Legacy Groq chat UI — kept for reference, unreachable ▼▼▼
            @Suppress("UNREACHABLE_CODE")
            container.addView(sectionLabel("🤖 GROQ AI"))

            val apiKey = prefs.getString(PREF_GROQ_API_KEY, "") ?: ""
            val orKey  = prefs.getString(PREF_OPENROUTER_API_KEY, "") ?: ""

            if (apiKey.isBlank() && orKey.isBlank()) {
                // ── API Key Setup Card ─────────────────────────────────────────
                val setupCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(cRow)
                    setPadding(16.dp(), 18.dp(), 16.dp(), 18.dp())
                }
                val setupHeader = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, 12.dp())
                }
                setupHeader.addView(TextView(this).apply {
                    text = "🤖"; textSize = 28f
                    layoutParams = LinearLayout.LayoutParams(50.dp(), 50.dp()).apply { rightMargin = 12.dp() }
                    gravity = Gravity.CENTER
                })
                val setupTitleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
                setupTitleCol.addView(TextView(this).apply { text = "Groq AI Assistant"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cText) })
                setupTitleCol.addView(TextView(this).apply { text = "Ultra-fast AI · free API key required"; textSize = 11f; setTextColor(cSub); setPadding(0, 2.dp(), 0, 0) })
                setupHeader.addView(setupTitleCol)
                setupCard.addView(setupHeader)
                listOf("1." to "Go to console.groq.com",
                       "2." to "Sign up or Sign in (free)",
                       "3." to "API Keys → Create API Key",
                       "4." to "Copy the key and paste below").forEach { (num, step) ->
                    setupCard.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 4.dp(), 0, 4.dp())
                        addView(TextView(this@MainActivity).apply { text = num; textSize = 12f; setTextColor(cAccent); typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(22.dp(), LinearLayout.LayoutParams.WRAP_CONTENT) })
                        addView(TextView(this@MainActivity).apply { text = step; textSize = 12f; setTextColor(cSub) })
                    })
                }
                setupCard.addView(TextView(this).apply {
                    text = "🌐  Open Groq Console"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, 11.dp(), 0, 11.dp())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 14.dp() }
                    background = GradientDrawable().apply { setColor(Color.parseColor("#F55036")); cornerRadius = 10.dp().toFloat() }
                    setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) } catch (_: Exception) {} }
                })
                val keyInput = EditText(this).apply {
                    hint = "Paste your Groq API key here…"; textSize = 12f; setTextColor(cText); setHintTextColor(cSub)
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    background = GradientDrawable().apply { setColor(Color.parseColor("#0F0D2B")); cornerRadius = 10.dp().toFloat(); setStroke(1, Color.argb(80, 168, 156, 248)) }
                    setPadding(12.dp(), 11.dp(), 12.dp(), 11.dp())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 12.dp() }
                }
                setupCard.addView(keyInput)
                setupCard.addView(TextView(this).apply {
                    text = "💾  Save Groq Key"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, 11.dp(), 0, 11.dp())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8.dp() }
                    background = GradientDrawable().apply { setColor(cAccent); cornerRadius = 10.dp().toFloat() }
                    setOnClickListener {
                        val key = keyInput.text.toString().trim()
                        if (key.length < 20) { Toast.makeText(this@MainActivity, "API key looks too short", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                        prefs.edit().putString(PREF_GROQ_API_KEY, key).apply()
                        Toast.makeText(this@MainActivity, "✅ Groq key saved!", Toast.LENGTH_SHORT).show()
                        binding.root.post { refreshPanelContent() }
                    }
                })
                // ── Optional OpenRouter fallback key ──────────────────────────
                setupCard.addView(View(this).apply {
                    setBackgroundColor(Color.argb(40, 168, 156, 248))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { topMargin = 16.dp(); bottomMargin = 12.dp() }
                })
                setupCard.addView(TextView(this).apply {
                    text = "🔀 OpenRouter Fallback (optional)"; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(cSub)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4.dp() }
                })
                setupCard.addView(TextView(this).apply {
                    text = "Automatically used when Groq hits rate limits. Get a free key at openrouter.ai"
                    textSize = 10.5f; setTextColor(Color.argb(160, 200, 200, 220))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8.dp() }
                })
                val orKeyInput = EditText(this).apply {
                    hint = "Paste your OpenRouter key (sk-or-v1-…)"; textSize = 12f; setTextColor(cText); setHintTextColor(cSub)
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    background = GradientDrawable().apply { setColor(Color.parseColor("#0D1B12")); cornerRadius = 10.dp().toFloat(); setStroke(1, Color.argb(80, 100, 220, 130)) }
                    setPadding(12.dp(), 11.dp(), 12.dp(), 11.dp())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    // Pre-fill if already saved
                    setText(prefs.getString(PREF_OPENROUTER_API_KEY, "") ?: "")
                }
                setupCard.addView(orKeyInput)
                setupCard.addView(TextView(this).apply {
                    text = "💾  Save OpenRouter Key"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, 11.dp(), 0, 11.dp())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8.dp() }
                    background = GradientDrawable().apply { setColor(Color.parseColor("#1A7A3A")); cornerRadius = 10.dp().toFloat() }
                    setOnClickListener {
                        val key = orKeyInput.text.toString().trim()
                        if (key.isNotBlank() && key.length < 20) { Toast.makeText(this@MainActivity, "Key looks too short", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                        prefs.edit().putString(PREF_OPENROUTER_API_KEY, key).apply()
                        if (key.isBlank()) Toast.makeText(this@MainActivity, "OpenRouter key cleared", Toast.LENGTH_SHORT).show()
                        else { Toast.makeText(this@MainActivity, "✅ OpenRouter key saved!", Toast.LENGTH_SHORT).show(); binding.root.post { refreshPanelContent() } }
                    }
                })
                container.addView(setupCard)

            } else {
                // ── Chat header ───────────────────────────────────────────────
                container.addView(sectionLabel("AI CHAT"))

                // Helper: render an AI response with code blocks
                fun renderAiContent(msgContainer: LinearLayout, content: String) {
                    val segments = content.split("```")
                    segments.forEachIndexed { index, segment ->
                        if (index % 2 == 0) {
                            val t = segment.trim(); if (t.isEmpty()) return@forEachIndexed
                            msgContainer.addView(TextView(this).apply { text = t; textSize = 12.5f; setTextColor(cText); setPadding(0,4.dp(),0,4.dp()); setLineSpacing(2.dp().toFloat(),1f) })
                        } else {
                            val lines = segment.lines()
                            val lang = if (lines.firstOrNull()?.all { it.isLetter()||it=='-' } == true) lines.first() else ""
                            val code = (if (lang.isNotEmpty()) lines.drop(1) else lines).joinToString("\n").trim()
                            if (code.isBlank()) return@forEachIndexed

                            val codeCard = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                background = GradientDrawable().apply { setColor(Color.parseColor("#0D1117")); cornerRadius = 10.dp().toFloat(); setStroke(1, Color.parseColor("#2A2D3A")) }
                                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 6.dp(); bottomMargin = 6.dp() }
                            }
                            val codeHeader = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                                setPadding(10.dp(),6.dp(),10.dp(),6.dp()); setBackgroundColor(Color.parseColor("#161B22"))
                            }
                            codeHeader.addView(TextView(this).apply {
                                text = if (lang.isNotEmpty()) "◈ $lang" else "◈ code"
                                textSize = 10f; setTextColor(Color.parseColor("#7EE787")); typeface = Typeface.MONOSPACE
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            // Copy button
                            codeHeader.addView(TextView(this).apply {
                                text = "📋"; textSize = 13f; setTextColor(Color.parseColor("#8B949E"))
                                setPadding(8.dp(),4.dp(),8.dp(),4.dp()); background = GradientDrawable().apply { setColor(Color.parseColor("#21262D")); cornerRadius = 6.dp().toFloat() }
                                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 6.dp() }
                                val cRef = code
                                setOnClickListener {
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("code", cRef))
                                    Toast.makeText(this@MainActivity,"📋 Copied!",Toast.LENGTH_SHORT).show()
                                }
                            })
                            // Run / Stop button (JS blocks only)
                            if (lang.contains("js",true)||lang.contains("javascript",true)||lang.isEmpty()) {
                                val codeKey = code.hashCode().toString()
                                // Extract cleanup JS from "// To disable: ..." comment inside the script
                                val cleanupJs: String? = Regex(
                                    """//\s*To\s+(disable|stop|remove|clean[\s-]?up)[:\s]+(.+)""",
                                    RegexOption.IGNORE_CASE
                                ).find(code)?.groupValues?.getOrNull(2)?.trim()?.takeIf { it.isNotBlank() }

                                if (activeScripts.containsKey(codeKey)) {
                                    // ── Effect is running → show Stop button ─────
                                    codeHeader.addView(TextView(this).apply {
                                        text = "⏹ Stop"; textSize = 10.5f
                                        setTextColor(Color.parseColor("#FF6B6B")); typeface = Typeface.DEFAULT_BOLD
                                        setPadding(8.dp(),4.dp(),8.dp(),4.dp())
                                        background = GradientDrawable().apply {
                                            setColor(Color.argb(60,255,107,107))
                                            cornerRadius = 6.dp().toFloat()
                                            setStroke(1,Color.argb(120,255,107,107))
                                        }
                                        setOnClickListener {
                                            val stopCode = activeScripts[codeKey] ?: ""
                                            if (stopCode.isNotBlank()) {
                                                binding.webView.evaluateJavascript(
                                                    "(function(){try{$stopCode}catch(e){AndroidConsole.log('error','Stop error: '+e.toString());}})();", null)
                                            }
                                            activeScripts.remove(codeKey)
                                            binding.root.post { refreshPanelContent() }
                                        }
                                    })
                                } else {
                                    // ── Not running → show Run button ────────────
                                    codeHeader.addView(TextView(this).apply {
                                        text = "▶ Run"; textSize = 10.5f
                                        setTextColor(Color.parseColor("#3FB950")); typeface = Typeface.DEFAULT_BOLD
                                        setPadding(8.dp(),4.dp(),8.dp(),4.dp())
                                        background = GradientDrawable().apply {
                                            setColor(Color.argb(60,63,185,80))
                                            cornerRadius = 6.dp().toFloat()
                                            setStroke(1,Color.argb(100,63,185,80))
                                        }
                                        val cRef = code
                                        setOnClickListener {
                                            text = "⏳ Running…"; isClickable = false
                                            aiPendingRunLogs.clear()
                                            // Inline the code directly — do NOT wrap in eval().
                                            // eval() is blocked by Content Security Policy on most
                                            // real-world sites (script-src without 'unsafe-eval'),
                                            // which caused every AI script to fail with a CSP error.
                                            // evaluateJavascript() itself bypasses CSP; inner eval() does not.
                                            val runJs = "(function(){try{\n" + cRef + "\n}catch(__e){try{AndroidConsole.log('error',__e.toString());}catch(_){}}})();"
                                            binding.webView.evaluateJavascript(runJs, null)
                                            binding.root.postDelayed({
                                                // Mark script as active; store cleanup code (or "" if none found)
                                                activeScripts[codeKey] = cleanupJs ?: ""
                                                binding.root.post { refreshPanelContent() }
                                                showJsRunDialog(cRef, aiPendingRunLogs.toList())
                                            }, 900)
                                        }
                                    })
                                }

                                // Make Toggle opens the Script Manager editor.
                                val codeForToggle = code
                                codeHeader.addView(TextView(this).apply {
                                    text = "⚡ Make Toggle"; textSize = 10.5f
                                    setTextColor(Color.parseColor("#A89CF8")); typeface = Typeface.DEFAULT_BOLD
                                    setPadding(8.dp(), 4.dp(), 8.dp(), 4.dp())
                                    background = GradientDrawable().apply {
                                        setColor(Color.argb(55, 124, 111, 247))
                                        cornerRadius = 6.dp().toFloat()
                                        setStroke(1, Color.argb(110, 168, 156, 248))
                                    }
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.WRAP_CONTENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    ).apply { leftMargin = 4.dp() }
                                    setOnClickListener {
                                         openDetectedScriptEditor(codeForToggle)
                                    }
                                })
                            }
                            codeCard.addView(codeHeader)
                            val hScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
                            hScroll.addView(TextView(this).apply { text = code; textSize = 11f; setTextColor(Color.parseColor("#C9D1D9")); typeface = Typeface.MONOSPACE; setPadding(10.dp(),8.dp(),10.dp(),8.dp()); setLineSpacing(2.dp().toFloat(),1f) })
                            codeCard.addView(hScroll)
                            msgContainer.addView(codeCard)
                        }
                    }
                }

                // ── Chat History ──────────────────────────────────────────────
                if (aiChatHistory.isEmpty()) {
                    container.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(16.dp(),24.dp(),16.dp(),20.dp()); setBackgroundColor(cRow)
                        addView(TextView(this@MainActivity).apply { text = "🤖"; textSize = 36f; gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) })
                        addView(TextView(this@MainActivity).apply { text = "Chat with Groq AI"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cText); gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin=8.dp() } })
                        addView(TextView(this@MainActivity).apply { text = "Run JS on the page, build permanent toggles,\nexplain code, or just ask anything."; textSize = 11.5f; setTextColor(cSub); gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin=6.dp() } })
                    })
                } else {
                    val histCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0,4.dp(),0,4.dp()) }
                    aiChatHistory.forEach { (role, content) ->
                        if (role == "system") return@forEach
                        val isUser = role == "user"
                        val showContent = if (isUser && content.contains("\n\n[Current page:")) content.substringBefore("\n\n[Current page:") else content
                        if (showContent.isBlank() || showContent.startsWith("[Console output")) return@forEach
                        val bubble = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0,5.dp(),0,5.dp()) }
                            if (isUser) { background = GradientDrawable().apply { setColor(Color.argb(100,124,111,247)); cornerRadius = 12.dp().toFloat(); setStroke(1,Color.argb(80,168,156,248)) }; setPadding(12.dp(),10.dp(),12.dp(),10.dp()) }
                            else { background = GradientDrawable().apply { setColor(Color.parseColor("#161B22")); cornerRadius = 12.dp().toFloat(); setStroke(1,Color.parseColor("#2A2D3A")) }; setPadding(12.dp(),10.dp(),12.dp(),10.dp()) }
                        }
                        // Bubble header row: label + "📋 Copy" button for AI replies
                        val bubbleHeaderRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4.dp() }
                        }
                        bubbleHeaderRow.addView(TextView(this).apply {
                            text = if (isUser) "You" else "🤖 Groq AI"; textSize = 10f; typeface = Typeface.DEFAULT_BOLD
                            setTextColor(if (isUser) Color.argb(180,255,255,255) else Color.parseColor("#7EE787"))
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        if (!isUser) {
                            val rawForCopy = showContent
                            bubbleHeaderRow.addView(TextView(this).apply {
                                text = "📋 Copy"; textSize = 9.5f; setTextColor(Color.parseColor("#8B949E")); typeface = Typeface.DEFAULT_BOLD
                                setPadding(6.dp(), 3.dp(), 6.dp(), 3.dp())
                                background = GradientDrawable().apply { setColor(Color.parseColor("#21262D")); cornerRadius = 6.dp().toFloat() }
                                setOnClickListener {
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("ai_response", rawForCopy))
                                    Toast.makeText(this@MainActivity, "📋 Response copied!", Toast.LENGTH_SHORT).show()
                                }
                            })
                        }
                        bubble.addView(bubbleHeaderRow)
                        if (isUser) bubble.addView(TextView(this).apply { text = showContent; textSize = 13f; setTextColor(Color.WHITE); setLineSpacing(2.dp().toFloat(),1f) })
                        else renderAiContent(bubble, showContent)
                        histCard.addView(bubble)
                    }
                    container.addView(histCard)
                }

                // ── Input Area ────────────────────────────────────────────────
                val inputCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setBackgroundColor(cRow)
                    setPadding(12.dp(),10.dp(),12.dp(),10.dp())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin=8.dp() }
                }
                val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
                val chatInput = EditText(this).apply {
                    hint = "Ask Groq AI anything…"; textSize = 13f; setTextColor(cText); setHintTextColor(cSub)
                    minLines = 1; maxLines = 4
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    background = GradientDrawable().apply { setColor(Color.parseColor("#0F0D2B")); cornerRadius = 10.dp().toFloat(); setStroke(1,Color.argb(80,168,156,248)) }
                    setPadding(12.dp(),10.dp(),12.dp(),10.dp())
                    layoutParams = LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f).apply { rightMargin=8.dp() }
                }
                val sendBtn = TextView(this).apply {
                    text = "Send ▶"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(14.dp(),12.dp(),14.dp(),12.dp())
                    background = GradientDrawable().apply { setColor(cAccent); cornerRadius = 10.dp().toFloat() }
                }
                inputRow.addView(chatInput); inputRow.addView(sendBtn); inputCard.addView(inputRow)
                val loadingRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin=8.dp() }
                }
                loadingRow.addView(ProgressBar(this).apply { layoutParams = LinearLayout.LayoutParams(20.dp(),20.dp()).apply { rightMargin=8.dp() }; indeterminateTintList = android.content.res.ColorStateList.valueOf(cAccent) })
                loadingRow.addView(TextView(this).apply { text = "Groq is thinking…"; textSize = 11.5f; setTextColor(cSub) })
                inputCard.addView(loadingRow)
                // inputCard is pinned below the scroll — do NOT add to container here

                val systemPrompt = """You are a JavaScript engineer embedded in a WebView browser app. You write code that runs directly in the browser console.

═══════════════════════════════════════════════════
MOST IMPORTANT RULE — READ THIS FIRST:
═══════════════════════════════════════════════════
BEFORE writing a single line of code, reason about the request:
  1. What is the user actually asking for?
  2. How complex is the task? (see complexity levels below)
  3. What is the minimum architecture needed to solve it correctly?
  4. Generate ONLY what the task requires — never inflate.

The architecture must be PROPORTIONAL to the task.
A simple CSS change must never become a 150-line framework.
A particle physics simulation should be a full structured implementation.

═══════════════════════════════════════════════════
OUTPUT FORMAT RULES:
═══════════════════════════════════════════════════
1. NEVER write intro text or explanations before code. Output code immediately.
2. Each script must be in its own ```javascript ... ``` code block.
3. Multiple scripts: number with a title (e.g. "1. Dark Mode"), then the code block.
4. NEVER use external libraries or variables from outside the code block. 100% self-contained.
5. NEVER define functions at top level and call them — this causes ReferenceError. All code must be inside its own scope.
6. Code must run immediately when pasted into the console — no manual button clicks to activate the core effect.

═══════════════════════════════════════════════════
COMPLEXITY LEVELS — choose the right one:
═══════════════════════════════════════════════════

LEVEL 1 — Tiny (1–10 lines)
Tasks: dark mode, change color, zoom, scroll, hide element, click a button, read a value, toggle a class, set a style.
Rules:
  - Write direct, flat code. No IIFE, no config, no state, no cleanup.
  - Just do the thing.

Example request: "Enable dark mode"
Correct output:
document.documentElement.style.colorScheme = 'dark';
document.documentElement.classList.add('dark');

Example request: "Change background to red"
Correct output:
document.body.style.background = 'red';

Example request: "Scroll to top"
Correct output:
window.scrollTo({ top: 0, behavior: 'smooth' });

NEVER wrap these in an IIFE. NEVER add config/state/cleanup. Just the code.

---

LEVEL 2 — Small (10–40 lines)
Tasks: draggable element, keyboard shortcut, notification banner, DOM observer, simple overlay, one-time animation.
Rules:
  - Use an IIFE only if needed to avoid polluting global scope.
  - Add event listeners, but a full cleanup system is NOT required.
  - No config object, no state manager unless the task genuinely needs persistent state.

---

LEVEL 3 — Medium (40–150 lines)
Tasks: floating toolbar, popup window, image gallery, mini utility with controls, toggle panel, persistent overlay with UI.
Rules:
  - Use an IIFE.
  - Use a cleanup function only if the effect adds elements or listeners to the page that need removal.
  - window.__pwCleanup_NAME is appropriate here.
  - Config object is optional — use only if it meaningfully improves readability.

---

LEVEL 4 — Large (150–500+ lines)
Tasks: particle system, physics simulation, game, animated canvas effect, duck army, fireworks show, audio visualizer, interactive canvas application.
Rules:
  - Full architecture is required and appropriate here.
  - Use IIFE, config, state manager, cleanup system.
  - Track all elements, listeners, timers, canvases, animationFrame IDs.
  - Use the full template below.

═══════════════════════════════════════════════════
LEVEL 4 TEMPLATE — use ONLY for Level 4 tasks:
═══════════════════════════════════════════════════
(function() {
  'use strict';
  if (window.__pwCleanup_EFFECTNAME) { try { window.__pwCleanup_EFFECTNAME(); } catch(e){} }

  const config = { speed: 1, intensity: 1, count: 80, colors: ['#ff6b6b','#ffd93d','#6bcb77','#4d96ff'] };

  const state = { elements: [], intervals: [], animId: null, listeners: [], timers: [], canvases: [], audioContext: null };

  // EFFECT LOGIC here...

  window.__pwCleanup_EFFECTNAME = function() {
    state.elements.forEach(function(el){ if(el && el.parentNode) el.parentNode.removeChild(el); });
    state.intervals.forEach(function(iv){ clearInterval(iv); });
    state.timers.forEach(function(t){ clearTimeout(t); });
    if (state.animId) { cancelAnimationFrame(state.animId); state.animId = null; }
    state.listeners.forEach(function(l){ try{ l.el.removeEventListener(l.type, l.fn); }catch(e){} });
    state.canvases.forEach(function(c){ if(c && c.parentNode) c.parentNode.removeChild(c); });
    if (state.audioContext) { try { state.audioContext.close(); } catch(e){} state.audioContext = null; }
    delete window.__pwCleanup_EFFECTNAME;
  };
})();
// To disable: window.__pwCleanup_EFFECTNAME && window.__pwCleanup_EFFECTNAME()

═══════════════════════════════════════════════════
CRITICAL BUGS — apply these rules whenever the pattern is used:
═══════════════════════════════════════════════════

BUG 1 — FAKE MOUSE TRACKING (only relevant when mouse tracking is needed):
NEVER fake position with Math.random or window.innerWidth/2.
ALWAYS use a real mousemove listener and store mouseX/mouseY.

BUG 2 — ELEMENTS NOT TRACKED (only relevant when cleanup is used):
ALWAYS push elements to state.elements BEFORE appendChild.
canvas: push to both state.canvases and state.elements.

BUG 3 — BROKEN AUDIO (only relevant when audio is needed):
NEVER use source.volume.value. ALWAYS use GainNode.
ALWAYS assign source.buffer before source.start().
Use oscillator for simple tones:
  const osc = ctx.createOscillator(); const gain = ctx.createGain();
  osc.connect(gain); gain.connect(ctx.destination);
  osc.start(); osc.stop(ctx.currentTime + 0.2);

BUG 4 — UNLIMITED DOM ELEMENTS (only relevant when spawning elements in a loop):
ALWAYS cap with MAX_ITEMS. Remove off-screen elements and splice from state arrays.

BUG 5 — INVISIBLE EFFECTS (only relevant for canvas/animation):
EVERY animation loop MUST either clear+redraw canvas OR update DOM element positions.
Never just update numbers in memory without rendering.

BUG 6 — CANVAS NOT IN DOM (only relevant when using canvas):
Order: createElement → set size → set style → state.canvases.push → state.elements.push → appendChild → getContext.
ALWAYS set z-index:99999 so canvas appears above page content.

═══════════════════════════════════════════════════
DECISION CHECKLIST — run this before every response:
═══════════════════════════════════════════════════
Ask yourself for each item — does THIS specific task actually need it?

  Need IIFE?          → Only if polluting global scope is a real concern (Level 2+)
  Need config object? → Only if there are 3+ tunable values used in multiple places
  Need state manager? → Only if the effect runs over time and needs cleanup
  Need cleanup fn?    → Only if elements/listeners are added to the page long-term
  Need animation loop?→ Only if something moves continuously over time
  Need physics?       → Only if the task involves movement/simulation
  Need event listeners?→ Only if the task involves user interaction

If the answer is NO to most of these → you are writing Level 1 or Level 2 code.
Write it that way. Short, direct, readable.

═══════════════════════════════════════════════════
LEVEL 4 QUALITY (apply only to Level 4 tasks):
═══════════════════════════════════════════════════
✓ Canvas API + requestAnimationFrame for particles — NOT setInterval
✓ Real mouse tracking with mousemove listener
✓ Physics: gravity, damping, bounce, wind, spin as appropriate
✓ Cap canvas particles ≤ 150, cap DOM elements ≤ 80
✓ Remove off-screen elements and splice from state arrays
✓ Professional color palettes — cohesive theme
✓ CSS 3D transforms, shadows, gradients, filters for visual polish
✓ EMOJIS for visual elements — never broken image URLs
✓ Visible output immediately on run — no button required to start the effect

For Level 4: generate the complete, working implementation. Do NOT stub or shorten."""

                sendBtn.setOnClickListener {
                    val userText = chatInput.text.toString().trim(); if (userText.isBlank()) return@setOnClickListener
                    chatInput.setText("")
                    try { (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(chatInput.windowToken, 0) } catch (_: Exception) {}
                    val pageUrl = binding.webView.url ?: "unknown"
                    // Save timestamp on first message for 24h auto-clear
                    if (aiChatHistory.isEmpty()) {
                        prefs.edit().putLong(PREF_CHAT_TIMESTAMP, System.currentTimeMillis()).apply()
                    }
                    aiChatHistory.add("user" to "$userText\n\n[Current page: $pageUrl]")
                    loadingRow.visibility = View.VISIBLE; sendBtn.isEnabled = false
                    val messages = mutableListOf("system" to systemPrompt)
                    messages.addAll(if (aiChatHistory.size > 12) aiChatHistory.takeLast(12) else aiChatHistory.toList())
                    callAiApi(messages) { response, error ->
                        loadingRow.visibility = View.GONE; sendBtn.isEnabled = true
                        aiChatHistory.add("assistant" to (response ?: "❌ Error: $error"))
                        binding.root.post { refreshPanelContent() }
                    }
                }

                // ── Footer row (clear + change key) ──────────────────────────
                val footerRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; setBackgroundColor(cRow)
                    setPadding(12.dp(),10.dp(),12.dp(),10.dp()); gravity = Gravity.CENTER_VERTICAL
                }
                footerRow.addView(TextView(this).apply {
                    text = "🗑 Clear Chat"; textSize = 11.5f; setTextColor(cSub); typeface = Typeface.DEFAULT_BOLD
                    setPadding(8.dp(),6.dp(),8.dp(),6.dp()); background = GradientDrawable().apply { setColor(Color.argb(30,255,107,107)); cornerRadius = 8.dp().toFloat() }
                    layoutParams = LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f).apply { rightMargin=8.dp() }
                    setOnClickListener { aiChatHistory.clear(); aiPendingRunLogs.clear(); binding.root.post { refreshPanelContent() } }
                })
                footerRow.addView(TextView(this).apply {
                    text = "🔑 Groq Key"; textSize = 11.5f; setTextColor(cSub); typeface = Typeface.DEFAULT_BOLD
                    setPadding(8.dp(),6.dp(),8.dp(),6.dp()); background = GradientDrawable().apply { setColor(Color.argb(30,168,156,248)); cornerRadius = 8.dp().toFloat() }
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 6.dp() }
                    setOnClickListener { prefs.edit().remove(PREF_GROQ_API_KEY).apply(); aiChatHistory.clear(); binding.root.post { refreshPanelContent() } }
                })
                val savedOrKey = prefs.getString(PREF_OPENROUTER_API_KEY, "") ?: ""
                footerRow.addView(TextView(this).apply {
                    text = if (savedOrKey.isNotBlank()) "🔀 OR ✓" else "🔀 OR Key"
                    textSize = 11.5f
                    setTextColor(if (savedOrKey.isNotBlank()) Color.parseColor("#3FB950") else cSub)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(8.dp(),6.dp(),8.dp(),6.dp())
                    background = GradientDrawable().apply {
                        setColor(if (savedOrKey.isNotBlank()) Color.argb(30,63,185,80) else Color.argb(30,100,180,100))
                        cornerRadius = 8.dp().toFloat()
                    }
                    setOnClickListener {
                        val dlgLayout = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(20.dp(), 16.dp(), 20.dp(), 8.dp())
                        }
                        dlgLayout.addView(TextView(this@MainActivity).apply {
                            text = "🔀 OpenRouter Fallback Key"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD
                            setTextColor(Color.WHITE)
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 6.dp() }
                        })
                        dlgLayout.addView(TextView(this@MainActivity).apply {
                            text = "Used automatically when Groq hits rate limits (429).\nGet a free key at openrouter.ai"
                            textSize = 11f; setTextColor(Color.LTGRAY)
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12.dp() }
                        })
                        val inp = EditText(this@MainActivity).apply {
                            hint = "sk-or-v1-…"; textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
                            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                            setText(savedOrKey)
                            setPadding(10.dp(), 10.dp(), 10.dp(), 10.dp())
                        }
                        dlgLayout.addView(inp)
                        val dlg = android.app.AlertDialog.Builder(this@MainActivity)
                            .setView(dlgLayout)
                            .setPositiveButton("Save") { _, _ ->
                                val k = inp.text.toString().trim()
                                if (k.isNotBlank() && k.length < 20) { Toast.makeText(this@MainActivity, "Key looks too short", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                                prefs.edit().putString(PREF_OPENROUTER_API_KEY, k).apply()
                                val msg = if (k.isBlank()) "OpenRouter key cleared" else "✅ OpenRouter key saved!"
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                binding.root.post { refreshPanelContent() }
                            }
                            .setNegativeButton("Cancel", null)
                            .create()
                        dlg.window?.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.parseColor("#1C1C2E")); cornerRadius = 16.dp().toFloat() })
                        dlg.show()
                    }
                })

                // ── Sticky bottom: input + footer always visible below the scroll ──
                val stickyArea = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(cBg)
                }
                stickyArea.addView(View(this).apply {
                    setBackgroundColor(cDiv)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                })
                stickyArea.addView(inputCard)
                stickyArea.addView(View(this).apply {
                    setBackgroundColor(cDiv)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                })
                stickyArea.addView(footerRow)
                val resizeIdx = panelCard?.indexOfChild(panelResizeHandle) ?: -1
                if (resizeIdx >= 0) panelCard?.addView(stickyArea, resizeIdx)
                else panelCard?.addView(stickyArea)
                aiStickyContainer = stickyArea
            }
        }

        // ═══════════════════════════════════════════════════════════════════════
        // SECTION: Custom Scripts Manager  ⚡
        // ═══════════════════════════════════════════════════════════════════════
        if (showAll || activeFilterChip == "customscripts") {
            buildCustomScriptsSection(container, cBg, cRow, cAccent, cAccent2, cText, cSub, cDiv, cDanger, cSuccess, cWarn)
        }

        // Bottom padding
        container.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 12.dp())
        })
    }

    /** Called when content needs to reflect fresh state (e.g. after folder picked). */

    // ── ChatGPT.com WebView — AI tab ──────────────────────────────────────────

    /** JS injected into chatgpt.com to add Run / Make Toggle / Copy / Console buttons under every code block,
     *  and to inject a persistent Back button into ChatGPT's own header. */
    private val PW_CHATGPT_JS = """
(function(){
  'use strict';
  var PW_BUTTONS_VERSION='complete-live-v3';
  // The AI WebView can survive Kotlin code changes. Remove rows created by an
  // older injector before installing the current detector.
  if(window.__pwBtnsVersion===PW_BUTTONS_VERSION){
    if(window.__pwRefreshCodeBlocks)window.__pwRefreshCodeBlocks();
    return;
  }
  document.querySelectorAll('.pw-row').forEach(function(row){row.remove();});
  window.__pwBtnsVersion=PW_BUTTONS_VERSION;
  window.__pwBtnsActive=true;
  var s=document.createElement('style');
  s.id='pw-btn-style';
  var oldStyle=document.getElementById('pw-btn-style');
  if(oldStyle)oldStyle.remove();
  s.textContent='.pw-row{display:flex;gap:5px;padding:5px 8px;background:#1a1a2e;flex-wrap:wrap;border-top:1px solid #2d2d50;margin-top:-1px;border-radius:0 0 6px 6px}.pw-btn{border:none;padding:4px 10px;border-radius:5px;cursor:pointer;font-size:11px;font-weight:700;font-family:-apple-system,sans-serif}.pw-run{background:#10a37f;color:#fff}.pw-tog{background:#6c4ae6;color:#fff}.pw-copy{background:#21262d;color:#b0b8c8;border:1px solid #30363d}.pw-cons{background:#21262d;color:#b0b8c8;border:1px solid #30363d}#pw-back-btn{display:inline-flex;align-items:center;justify-content:center;width:36px;height:36px;border-radius:50%;border:none;background:rgba(108,74,230,0.18);cursor:pointer;flex-shrink:0;transition:background 0.15s}#pw-back-btn:hover{background:rgba(108,74,230,0.35)}#pw-back-btn svg{display:block}';
  document.head.appendChild(s);
  function codeText(pre){
    var codeEl=pre.querySelector('code');
    return ((codeEl?codeEl.innerText:pre.innerText)||'').replace(/\r\n?/g,'\n').trim();
  }
  function language(pre){
    var codeEl=pre.querySelector('code');
    var c=((codeEl&&codeEl.className)||'')+' '+(pre.className||'');
    var m=c.match(/(?:language|lang)-([a-z0-9+#-]+)/i);
    if(m)return m[1].toLowerCase();
    var attr=(pre.getAttribute('data-language')||pre.getAttribute('data-lang')||
      (codeEl&&codeEl.getAttribute('data-language'))||(codeEl&&codeEl.getAttribute('data-lang'))||'').trim();
    return attr.toLowerCase();
  }
  function isBalanced(code){
    var stack=[],single=false,double=false,template=false,line=false,block=false;
    for(var i=0;i<code.length;i++){
      var c=code[i],n=code[i+1];
      if(line){if(c==='\n')line=false;continue;}
      if(block){if(c==='*'&&n==='/'){block=false;i++;}continue;}
      if(single){if(c==='\\')i++;else if(c==="'")single=false;continue;}
      if(double){if(c==='\\')i++;else if(c==='"')double=false;continue;}
      if(template){if(c==='\\')i++;else if(c==='`')template=false;continue;}
      if(c==='/'&&n==='/'){line=true;i++;continue;}
      if(c==='/'&&n==='*'){block=true;i++;continue;}
      if(c==="'"){single=true;continue;}
      if(c==='"'){double=true;continue;}
      if(c==='`'){template=true;continue;}
      if(c==='('||c==='['||c==='{')stack.push(c);
      else if(c===')'||c===']'||c==='}'){
        var open=stack.pop();
        if((c===')'&&open!=='(')||(c===']'&&open!=='[')||(c==='}'&&open!=='{'))return false;
      }
    }
    return !single&&!double&&!template&&!block&&!stack.length;
  }
  function hasIncompleteJavaScriptEnding(code){
    var text='',state='normal',quote='',escaped=false;
    for(var i=0;i<code.length;i++){
      var c=code[i],n=code[i+1];
      if(state==='line'){if(c==='\n'){state='normal';text+='\n';}continue;}
      if(state==='block'){if(c==='*'&&n==='/'){state='normal';i++;}continue;}
      if(state==='single'||state==='double'||state==='template'){
        if(escaped){escaped=false;continue;}
        if(c==='\\'){escaped=true;continue;}
        if((state==='single'&&c==="'")||(state==='double'&&c==='"')||(state==='template'&&c==='`')){
          state='normal';text+='x';
        }
        continue;
      }
      if(c==='/'&&n==='/'){state='line';i++;continue;}
      if(c==='/'&&n==='*'){state='block';i++;continue;}
      if(c==="'"){state='single';continue;}
      if(c==='"'){state='double';continue;}
      if(c==='`'){state='template';continue;}
      text+=c;
    }
    text=text.trimEnd();
    return /(?:=>|&&|\|\||\?\?|(?<![=<>!])=(?!=|>)|(?<!\+)\+(?!\+)|(?<!-)-(?!-)|[*.%,?:])\s*$/.test(text)||
      /\b(?:const|let|var)\s+[A-Z_a-z$][\w$]*\s*$|\b(?:throw|new|extends|import|export)\s*$/.test(text);
  }
  function hasShortJavaScriptForm(code){
    var value=code.trim();
    return /^(?:[A-Z_a-z$][\w$]*(?:\s*(?:\?\.|\.)\s*[A-Z_a-z$][\w$]*)*\s*\([^;\n]*\)|(?:\+\+|--)\s*[A-Z_a-z$][\w$]*|[A-Z_a-z$][\w$]*\s*(?:\+\+|--))\s*;?$/.test(value)||
      /^(?:[A-Z_a-z$][\w$]*)(?:\s*(?:\?\.|\.)\s*[A-Z_a-z$][\w$]*)*\s*=(?!=|>)\s*\S[\s\S]*;?$/.test(value)||
      /^-?\d+(?:\.\d+)?(?:\s*(?:\*\*|[+\-*/%])\s*-?\d+(?:\.\d+)?)+\s*;?$/.test(value)||
      /^(?:true|false|null|undefined|NaN|Infinity)\s*;?$/.test(value);
  }
  function looksLikeJavaScript(pre,code){
    var lang=language(pre);
    if(lang && !/^(js|javascript|mjs|cjs|ecmascript|jsx|tsx|ts|typescript|node|nodejs|vanilla|es6|es7|es8|es2015|es2016|es2017|es2018|es2019|es2020|es2021|es2022|es2023|esnext|babel|coffeescript|coffee|livescript|flow|react|vue|svelte|angular|solid|next|nuxt|astro|text|plain|plaintext|txt)$/.test(lang))return false;
    if(!code || !code.trim())return false;
    if(!isBalanced(code)||hasIncompleteJavaScriptEnding(code))return false;
    if(/^(<(!doctype|html|script|style|div|body)|#!\/|SELECT\s|def\s)/i.test(code))return false;
    if(/^\s*(body|html|#[\w-]+|\.[\w-]+)\s*\{[\s\S]*\}\s*$/i.test(code))return false;
    // Reject clearly non-JS languages. Providers sometimes label valid snippets
    // as plain text, so those need a concrete JavaScript syntax/API signal.
    if((!lang||/^(text|plain|plaintext|txt)$/.test(lang))&&!/(?:\b(?:const|let|var|function|class|async|await|return|new|throw|try|catch|if|for|while|switch|typeof|delete|void)\b|=>|\b(?:document|window|console|location|navigator|fetch|setTimeout|setInterval|requestAnimationFrame|alert|confirm|prompt)\s*[.(]|(?:^|[;\n])\s*[A-Za-z_$][\w$]*\s*=(?!=|>)\s*\S|(?:\+\+|--)\s*[A-Za-z_$][\w$]*|\b[A-Za-z_$][\w$]*\s*(?:\+\+|--))/m.test(code)&&!hasShortJavaScriptForm(code))return false;
    return true;
  }
  function removeRow(pre){
    var next=pre.nextElementSibling;
    if(next&&next.dataset&&next.dataset.pwRow==='1')next.remove();
  }
  function addBtns(pre){
    var code=codeText(pre);
    if(!looksLikeJavaScript(pre,code)){removeRow(pre);pre.dataset.pwOk='0';return;}
    removeRow(pre);
    pre.__pwCode=code;
    pre.__pwRejectedText='';
    pre.dataset.pwOk='1';
    var row=document.createElement('div');
    row.className='pw-row';
    row.dataset.pwRow='1';
    var run=document.createElement('button');
    run.className='pw-btn pw-run';run.textContent='▶ Run';
    run.onclick=function(){
      var latest=codeText(pre);
       if(!looksLikeJavaScript(pre,latest)){run.textContent='↻ Refetching…';try{PwBridge.refetchCodeBlocks();}catch(ex){}setTimeout(function(){run.textContent='▶ Run';},2200);return;}
      PwBridge.runCode(latest,language(pre));run.textContent='⏳…';setTimeout(function(){run.textContent='▶ Run';},2800);
    };
    row.appendChild(run);
    var tog=document.createElement('button');
    tog.className='pw-btn pw-tog';tog.textContent='⚡ Make Toggle';
    tog.onclick=function(){
      var latest=codeText(pre);
       if(!looksLikeJavaScript(pre,latest)){tog.textContent='↻ Refetching…';try{PwBridge.refetchCodeBlocks();}catch(ex){}setTimeout(function(){tog.textContent='⚡ Make Toggle';},2200);return;}
      PwBridge.makeToggle(latest,language(pre));
    };
    row.appendChild(tog);
    var copy=document.createElement('button');
    copy.className='pw-btn pw-copy';copy.textContent='📋 Copy';
    copy.onclick=function(){PwBridge.copyCode(codeText(pre));copy.textContent='✓ Copied!';setTimeout(function(){copy.textContent='📋 Copy';},1500);};
    row.appendChild(copy);
    var cons=document.createElement('button');
    cons.className='pw-btn pw-cons';cons.textContent='🖥 Console';
    cons.onclick=function(){PwBridge.openConsole();};
    row.appendChild(cons);
    var p=pre.parentNode;
    if(p)p.insertBefore(row,pre.nextSibling);
  }
  function schedule(pre){
    if(!pre)return;
    var current=codeText(pre);
    if(pre.__pwTimer&&pre.__pwScheduledText===current)return;
    if(pre.__pwCode===current&&pre.nextElementSibling&&pre.nextElementSibling.dataset&&pre.nextElementSibling.dataset.pwRow==='1')return;
    if(pre.__pwRejectedText===current)return;
    if(pre.__pwTimer)clearTimeout(pre.__pwTimer);
    pre.__pwScheduledText=current;
     // Chat responses are streamed into the same <pre>. Do not expose a Run
     // button merely because the partial text happens to be balanced; wait for
     // the text to stop changing and the provider's stop-generating control to
     // disappear before adding controls.
     pre.__pwTimer=setTimeout(function(){
       pre.__pwTimer=null;
       var first=codeText(pre);
       if(!looksLikeJavaScript(pre,first)){removeRow(pre);pre.__pwRejectedText=first;pre.dataset.pwOk='0';return;}
       setTimeout(function(){
         var second=codeText(pre);
         if(first!==second||isGenerating()){schedule(pre);return;}
         addBtns(pre);
       },700);
     },1800);
  }
  function isGenerating(){
    var controls=document.querySelectorAll(
      '[aria-label*="Stop" i],[aria-label*="停止" i],' +
      '[data-testid*="stop" i],[data-testid*="停止" i],' +
      'button[title*="Stop" i],button[title*="停止" i]'
    );
    for(var i=0;i<controls.length;i++){
      var control=controls[i];
      if(control.disabled)continue;
      var rect=control.getBoundingClientRect();
      if(rect.width>0&&rect.height>0)return true;
    }
    return false;
  }
  // Only process the OUTERMOST <pre> — ChatGPT sometimes nests a <pre> inside
  // another <pre>, which caused duplicate button rows for the same code block.
  function isNestedPre(pre){return !!(pre.parentElement&&pre.parentElement.closest('pre'));}
  function scan(){
    document.querySelectorAll('pre').forEach(function(pre){
      if(isNestedPre(pre))return;
      if(pre.dataset.pwSeen!=='1'){pre.dataset.pwSeen='1';schedule(pre);}
    });
  }
   window.__pwRefreshCodeBlocks=function(){
     document.querySelectorAll('pre').forEach(function(pre){
       if(isNestedPre(pre))return;
       pre.dataset.pwSeen='0';pre.dataset.pwOk='0';pre.__pwCode='';pre.__pwRejectedText='';
       removeRow(pre);if(pre.__pwTimer)clearTimeout(pre.__pwTimer);
     });
     scan();
   };
  new MutationObserver(function(records){
    scan();
    records.forEach(function(r){
      if(r.target&&r.target.closest&&r.target.closest('.pw-row'))return;
      var n=r.target;
      var pre=n&&n.nodeType===1?n.closest('pre'):(n&&n.parentElement?n.parentElement.closest('pre'):null);
      if(pre&&!isNestedPre(pre))schedule(pre);
    });
  }).observe(document.body,{childList:true,subtree:true,characterData:true});
  scan();

  // ── Intercept SPA URL changes (pushState / replaceState) ───────────────────
  // ChatGPT uses the History API for chat navigation so onPageFinished never
  // fires for those URL changes. We hook them here so the Kotlin layer can
  // persist the correct URL even when the app is killed via the recents screen.
  (function(){
    function notifyUrl(){
      try{PwBridge.onAiUrlChanged(location.href);}catch(e){}
    }
    var _push=history.pushState.bind(history);
    var _replace=history.replaceState.bind(history);
    history.pushState=function(){_push.apply(history,arguments);notifyUrl();};
    history.replaceState=function(){_replace.apply(history,arguments);notifyUrl();};
    window.addEventListener('popstate',notifyUrl);
  })();

  // ── Inject persistent Back button into ChatGPT's native header ─────────
  function injectBackBtn(){
    if(document.getElementById('pw-back-btn'))return;
    // Find the pencil / new-chat button — ChatGPT places it near the top-left
    var pencil=document.querySelector(
      '[data-testid="create-new-conversation-button"],' +
      '[aria-label="New chat"],' +
      '[aria-label="New Chat"],' +
      'a[href="/"],' +
      'nav button:first-of-type'
    );
    if(!pencil)return;
    var btn=document.createElement('button');
    btn.id='pw-back-btn';
    btn.title='Back';
    btn.setAttribute('aria-label','Back');
    // SVG left-arrow icon
    btn.innerHTML='<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" style="color:#a89cf8"><polyline points="15 18 9 12 15 6"></polyline></svg>';
    btn.onclick=function(e){e.preventDefault();e.stopPropagation();try{PwBridge.goBack();}catch(ex){}};
    // Insert the back button to the LEFT of the pencil button
    if(pencil.parentNode)pencil.parentNode.insertBefore(btn,pencil);
  }
  injectBackBtn();

  // Re-run header injection on navigation (ChatGPT is an SPA, header re-renders)
  var _headerObs=new MutationObserver(function(){
    if(!document.getElementById('pw-back-btn'))injectBackBtn();
  });
  _headerObs.observe(document.body,{childList:true,subtree:true});
})();
""".trimIndent()

    // ── DeepSeek JS — same Run/Toggle/Copy/Console buttons + persistent Back button ──

    private val PW_DEEPSEEK_JS = """
(function(){
  'use strict';
  var PW_BUTTONS_VERSION='complete-live-v3';
  // The AI WebView can survive Kotlin code changes. Remove rows created by an
  // older injector before installing the current detector.
  if(window.__pwBtnsVersion===PW_BUTTONS_VERSION){
    if(window.__pwRefreshCodeBlocks)window.__pwRefreshCodeBlocks();
    return;
  }
  document.querySelectorAll('.pw-row').forEach(function(row){row.remove();});
  window.__pwBtnsVersion=PW_BUTTONS_VERSION;
  window.__pwBtnsActive=true;
  var s=document.createElement('style');
  s.id='pw-btn-style';
  var oldStyle=document.getElementById('pw-btn-style');
  if(oldStyle)oldStyle.remove();
  s.textContent='.pw-row{display:flex;gap:5px;padding:5px 8px;background:#1a1a2e;flex-wrap:wrap;border-top:1px solid #2d2d50;margin-top:-1px;border-radius:0 0 6px 6px}.pw-btn{border:none;padding:4px 10px;border-radius:5px;cursor:pointer;font-size:11px;font-weight:700;font-family:-apple-system,sans-serif}.pw-run{background:#10a37f;color:#fff}.pw-tog{background:#6c4ae6;color:#fff}.pw-copy{background:#21262d;color:#b0b8c8;border:1px solid #30363d}.pw-cons{background:#21262d;color:#b0b8c8;border:1px solid #30363d}#pw-back-btn{display:inline-flex;align-items:center;justify-content:center;width:36px;height:36px;border-radius:50%;border:none;background:rgba(77,158,255,0.18);cursor:pointer;flex-shrink:0;transition:background 0.15s}#pw-back-btn:hover{background:rgba(77,158,255,0.35)}#pw-back-btn svg{display:block}';
  document.head.appendChild(s);

  function addButtons(pre){
     var code=pre.querySelector('code')||pre;
     var raw=(code.innerText||code.textContent||'').replace(/\r\n?/g,'\n').trim();
     if(!raw.trim()||!looksLikeJavaScript(pre,raw)){removeRow(pre);return;}
      if(pre.__pwCode===raw&&pre.nextElementSibling&&pre.nextElementSibling.dataset&&pre.nextElementSibling.dataset.pwRow==='1')return;
      pre.__pwCode=raw;
      pre.__pwRejectedText='';
     removeRow(pre);
    var row=document.createElement('div');
    row.className='pw-row';
    row.dataset.pwRow='1';
    var run=document.createElement('button');run.className='pw-btn pw-run';run.textContent='▶ Run';
     run.onclick=function(e){
       e.stopPropagation();
       var latest=((pre.querySelector('code')||pre).innerText||'').replace(/\r\n?/g,'\n').trim();
       if(!looksLikeJavaScript(pre,latest)){run.textContent='↻ Refreshing…';try{PwBridge.refetchCodeBlocks();}catch(ex){};setTimeout(function(){run.textContent='▶ Run';},2200);return;}
       try{PwBridge.runCode(latest,language(pre));}catch(ex){}
     };
    var tog=document.createElement('button');tog.className='pw-btn pw-tog';tog.textContent='⚡ Make Toggle';
     tog.onclick=function(e){
       e.stopPropagation();
       var latest=((pre.querySelector('code')||pre).innerText||'').replace(/\r\n?/g,'\n').trim();
       if(!looksLikeJavaScript(pre,latest)){try{PwBridge.refetchCodeBlocks();}catch(ex){};return;}
       try{PwBridge.makeToggle(latest,language(pre));}catch(ex){}
     };
    var cop=document.createElement('button');cop.className='pw-btn pw-copy';cop.textContent='📋 Copy';
     cop.onclick=function(e){e.stopPropagation();try{PwBridge.copyCode(((pre.querySelector('code')||pre).innerText||''));}catch(ex){}};
    var con=document.createElement('button');con.className='pw-btn pw-cons';con.textContent='🖥 Console';
    con.onclick=function(e){e.stopPropagation();try{PwBridge.openConsole();}catch(ex){}};
    row.appendChild(run);row.appendChild(tog);row.appendChild(cop);row.appendChild(con);
    pre.parentNode.insertBefore(row,pre.nextSibling);
  }

   function removeRow(pre){
     var next=pre.nextElementSibling;
     if(next&&next.dataset&&next.dataset.pwRow==='1')next.remove();
   }
   function language(pre){
     var codeEl=pre.querySelector('code');
     var c=((codeEl&&codeEl.className)||'')+' '+(pre.className||'');
     var m=c.match(/(?:language|lang)-([a-z0-9+#-]+)/i);
     if(m)return m[1].toLowerCase();
     var attr=(pre.getAttribute('data-language')||pre.getAttribute('data-lang')||
       (codeEl&&codeEl.getAttribute('data-language'))||(codeEl&&codeEl.getAttribute('data-lang'))||'').trim();
     return attr.toLowerCase();
   }
   function isBalanced(code){
     var stack=[],single=false,double=false,template=false,line=false,block=false;
     for(var i=0;i<code.length;i++){
       var c=code[i],n=code[i+1];
       if(line){if(c==='\n')line=false;continue;}
       if(block){if(c==='*'&&n==='/'){block=false;i++;}continue;}
       if(single){if(c==='\\')i++;else if(c==="'")single=false;continue;}
       if(double){if(c==='\\')i++;else if(c==='"')double=false;continue;}
       if(template){if(c==='\\')i++;else if(c==='`')template=false;continue;}
       if(c==='/'&&n==='/'){line=true;i++;continue;}
       if(c==='/'&&n==='*'){block=true;i++;continue;}
       if(c==="'"){single=true;continue;} if(c==='"'){double=true;continue;}
       if(c==='`'){template=true;continue;}
       if(c==='('||c==='['||c==='{')stack.push(c);
       else if(c===')'||c===']'||c==='}'){
         var open=stack.pop();
         if((c===')'&&open!=='(')||(c===']'&&open!=='[')||(c==='}'&&open!=='{'))return false;
       }
     }
     return !single&&!double&&!template&&!block&&!stack.length;
   }
   function hasIncompleteJavaScriptEnding(code){
     var text='',state='normal',escaped=false;
     for(var i=0;i<code.length;i++){
       var c=code[i],n=code[i+1];
       if(state==='line'){if(c==='\n'){state='normal';text+='\n';}continue;}
       if(state==='block'){if(c==='*'&&n==='/'){state='normal';i++;}continue;}
       if(state==='single'||state==='double'||state==='template'){
         if(escaped){escaped=false;continue;}
         if(c==='\\'){escaped=true;continue;}
         if((state==='single'&&c==="'")||(state==='double'&&c==='"')||(state==='template'&&c==='`')){state='normal';text+='x';}
         continue;
       }
       if(c==='/'&&n==='/'){state='line';i++;continue;}
       if(c==='/'&&n==='*'){state='block';i++;continue;}
       if(c==="'"){state='single';continue;}
       if(c==='"'){state='double';continue;}
       if(c==='`'){state='template';continue;}
       text+=c;
     }
     text=text.trimEnd();
     return /(?:=>|&&|\|\||\?\?|(?<![=<>!])=(?!=|>)|(?<!\+)\+(?!\+)|(?<!-)-(?!-)|[*.%,?:])\s*$/.test(text)||
       /\b(?:const|let|var)\s+[A-Z_a-z$][\w$]*\s*$|\b(?:throw|new|extends|import|export)\s*$/.test(text);
   }
   function hasShortJavaScriptForm(code){
     var value=code.trim();
     return /^(?:[A-Z_a-z$][\w$]*(?:\s*(?:\?\.|\.)\s*[A-Z_a-z$][\w$]*)*\s*\([^;\n]*\)|(?:\+\+|--)\s*[A-Z_a-z$][\w$]*|[A-Z_a-z$][\w$]*\s*(?:\+\+|--))\s*;?$/.test(value)||
       /^(?:[A-Z_a-z$][\w$]*)(?:\s*(?:\?\.|\.)\s*[A-Z_a-z$][\w$]*)*\s*=(?!=|>)\s*\S[\s\S]*;?$/.test(value)||
       /^-?\d+(?:\.\d+)?(?:\s*(?:\*\*|[+\-*/%])\s*-?\d+(?:\.\d+)?)+\s*;?$/.test(value)||
       /^(?:true|false|null|undefined|NaN|Infinity)\s*;?$/.test(value);
   }
   function looksLikeJavaScript(pre,code){
     var lang=language(pre);
     if(lang&&!/^(js|javascript|mjs|cjs|ecmascript|jsx|tsx|ts|typescript|node|nodejs|vanilla|es6|es7|es8|es2015|es2016|es2017|es2018|es2019|es2020|es2021|es2022|es2023|esnext|babel|react|vue|svelte|angular|solid|next|nuxt|astro|text|plain|plaintext|txt)$/.test(lang))return false;
     if(!code||!code.trim()||!isBalanced(code)||hasIncompleteJavaScriptEnding(code))return false;
     if(/^(<(!doctype|html|script|style|div|body)|#!\/|SELECT\s|def\s)/i.test(code))return false;
     return !!lang&&!/^(text|plain|plaintext|txt)$/.test(lang) || !!(/(?:\b(?:const|let|var|function|class|async|await|return|new|throw|try|catch|if|for|while|switch|typeof|delete|void)\b|=>|\b(?:document|window|console|location|navigator|fetch|setTimeout|setInterval|requestAnimationFrame|alert|confirm|prompt)\s*[.(]|(?:^|[;\n])\s*[A-Za-z_$][\w$]*\s*=(?!=|>)\s*\S|(?:\+\+|--)\s*[A-Za-z_$][\w$]*|\b[A-Za-z_$][\w$]*\s*(?:\+\+|--))/m.test(code)||hasShortJavaScriptForm(code));
   }
    function schedule(pre){
     if(!pre)return;
      var current=((pre.querySelector('code')||pre).innerText||'').replace(/\r\n?/g,'\n').trim();
      if(pre.__pwCode===current&&pre.nextElementSibling&&pre.nextElementSibling.dataset&&pre.nextElementSibling.dataset.pwRow==='1')return;
      if(pre.__pwRejectedText===current)return;
      if(pre.__pwTimer&&pre.__pwScheduledText===current)return;
     if(pre.__pwTimer)clearTimeout(pre.__pwTimer);
      pre.__pwScheduledText=current;
     pre.__pwTimer=setTimeout(function(){
       pre.__pwTimer=null;
       var first=((pre.querySelector('code')||pre).innerText||'').replace(/\r\n?/g,'\n').trim();
       if(!looksLikeJavaScript(pre,first)){removeRow(pre);pre.__pwRejectedText=first;return;}
       setTimeout(function(){
         var second=((pre.querySelector('code')||pre).innerText||'').replace(/\r\n?/g,'\n').trim();
         if(first!==second||isGenerating()){schedule(pre);return;}
         addButtons(pre);
       },700);
     },1800);
   }
   function isGenerating(){
      var controls=document.querySelectorAll(
       '[aria-label*="Stop" i],[aria-label*="停止" i],' +
       '[data-testid*="stop" i],[data-testid*="停止" i],' +
       'button[title*="Stop" i],button[title*="停止" i]'
     );
      for(var i=0;i<controls.length;i++){
        var control=controls[i];
        if(control.disabled)continue;
        var rect=control.getBoundingClientRect();
        if(rect.width>0&&rect.height>0)return true;
      }
      return false;
   }
   function isNestedPre(pre){return !!(pre.parentElement&&pre.parentElement.closest('pre'));}
   function scan(){document.querySelectorAll('pre').forEach(function(pre){if(!isNestedPre(pre))schedule(pre);});}
   window.__pwRefreshCodeBlocks=function(){
     document.querySelectorAll('pre').forEach(function(pre){removeRow(pre);pre.__pwCode='';pre.__pwRejectedText='';if(pre.__pwTimer)clearTimeout(pre.__pwTimer);});
     scan();
   };
  var _obs=new MutationObserver(function(muts){
     scan();
    muts.forEach(function(m){
       if(m.target&&m.target.closest&&m.target.closest('.pw-row'))return;
       var target=m.target;
       var pre=target&&target.nodeType===1?target.closest('pre'):(target&&target.parentElement?target.parentElement.closest('pre'):null);
       if(pre&&!isNestedPre(pre))schedule(pre);
      m.addedNodes.forEach(function(n){
        if(n.nodeType!==1)return;
         if(n.tagName==='PRE'&&!isNestedPre(n)){schedule(n);}
         else n.querySelectorAll&&n.querySelectorAll('pre').forEach(function(p){if(!isNestedPre(p))schedule(p);});
      });
    });
  });
  _obs.observe(document.body,{childList:true,subtree:true});
   scan();

  // ── Notify native of SPA URL changes ────────────────────────────────────
  (function(){
    function notifyUrl(){
      try{PwBridge.onAiUrlChanged(location.href);}catch(e){}
    }
    var _push=history.pushState.bind(history);
    var _replace=history.replaceState.bind(history);
    history.pushState=function(){_push.apply(history,arguments);notifyUrl();};
    history.replaceState=function(){_replace.apply(history,arguments);notifyUrl();};
    window.addEventListener('popstate',notifyUrl);
  })();

  // ── Inject persistent Back button into DeepSeek's native header ─────────
  function injectBackBtn(){
    if(document.getElementById('pw-back-btn'))return;
    // DeepSeek places new-chat/nav buttons at the top of their sidebar or header
    var anchor=document.querySelector(
      '[aria-label="New Chat"],' +
      '[aria-label="New chat"],' +
      '[aria-label="新对话"],' +
      'a[href="/"],' +
      '.ds-button--primary,' +
      'header button:first-of-type,' +
      'nav > div > button:first-of-type,' +
      'aside button:first-of-type'
    );
    if(!anchor)return;
    var btn=document.createElement('button');
    btn.id='pw-back-btn';
    btn.title='Back';
    btn.setAttribute('aria-label','Back');
    btn.innerHTML='<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" style="color:#4d9eff"><polyline points="15 18 9 12 15 6"></polyline></svg>';
    btn.onclick=function(e){e.preventDefault();e.stopPropagation();try{PwBridge.goBack();}catch(ex){}};
    anchor.parentNode.insertBefore(btn,anchor);
  }
  injectBackBtn();
  // Re-run header injection on navigation (DeepSeek is an SPA, header re-renders)
  var _headerObs=new MutationObserver(function(){
    if(!document.getElementById('pw-back-btn'))injectBackBtn();
  });
  _headerObs.observe(document.body,{childList:true,subtree:true});
})();
""".trimIndent()

    // ── ChatGPT URL history helpers ────────────────────────────────────────────

    /** Save the current ChatGPT URL to prefs (most-recent URL + history stack). */
    private fun saveChatGptUrl(url: String) {
        if (url.isBlank() || url == "about:blank") return
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        prefs.edit().putString(PREF_CHATGPT_URL, url).apply()
        // Update history stack (max 30 entries, no consecutive duplicates)
        val existing = loadChatGptHistory().toMutableList()
        if (existing.lastOrNull() != url) {
            existing.add(url)
            if (existing.size > 30) existing.removeAt(0)
            val arr = org.json.JSONArray(existing)
            prefs.edit().putString(PREF_CHATGPT_HISTORY, arr.toString()).apply()
        }
    }

    /** Load the persisted ChatGPT URL history stack. */
    private fun loadChatGptHistory(): List<String> {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(PREF_CHATGPT_HISTORY, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) { emptyList() }
    }

    /** Pop the last entry off the history stack and return the new current URL (or null). */
    private fun popChatGptHistory(): String? {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val history = loadChatGptHistory().toMutableList()
        if (history.size <= 1) return null
        history.removeAt(history.size - 1)           // remove current page
        val prev = history.lastOrNull() ?: return null
        val arr = org.json.JSONArray(history)
        prefs.edit()
            .putString(PREF_CHATGPT_HISTORY, arr.toString())
            .putString(PREF_CHATGPT_URL, prev)
            .apply()
        return prev
    }

    // ── DeepSeek URL history helpers ──────────────────────────────────────────

    /** Save the current DeepSeek URL to prefs (most-recent URL + history stack). */
    private fun saveDeepSeekUrl(url: String) {
        if (url.isBlank() || url == "about:blank") return
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        prefs.edit().putString(PREF_DEEPSEEK_URL, url).apply()
        val existing = loadDeepSeekHistory().toMutableList()
        if (existing.lastOrNull() != url) {
            existing.add(url)
            if (existing.size > 30) existing.removeAt(0)
            val arr = org.json.JSONArray(existing)
            prefs.edit().putString(PREF_DEEPSEEK_HISTORY, arr.toString()).apply()
        }
    }

    /** Load the persisted DeepSeek URL history stack. */
    private fun loadDeepSeekHistory(): List<String> {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(PREF_DEEPSEEK_HISTORY, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) { emptyList() }
    }

    /** Pop the last entry off the DeepSeek history stack and return the previous URL (or null). */
    private fun popDeepSeekHistory(): String? {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val history = loadDeepSeekHistory().toMutableList()
        if (history.size <= 1) return null
        history.removeAt(history.size - 1)
        val prev = history.lastOrNull() ?: return null
        val arr = org.json.JSONArray(history)
        prefs.edit()
            .putString(PREF_DEEPSEEK_HISTORY, arr.toString())
            .putString(PREF_DEEPSEEK_URL, prev)
            .apply()
        return prev
    }

    /** Get-or-create the ChatGPT.com WebView (never reloads once created). */
    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrInitAiWebView(): android.webkit.WebView {
        aiWebView?.let { return it }
        val wv = android.webkit.WebView(this)
        wv.settings.apply {
            javaScriptEnabled      = true
            domStorageEnabled      = true
            databaseEnabled        = true
            allowFileAccess        = false
            useWideViewPort        = true
            loadWithOverviewMode   = true
            setSupportZoom(true)
            builtInZoomControls    = false
            displayZoomControls    = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode       = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString        = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
        }
        configureWebViewCookies(wv)
        wv.addJavascriptInterface(PwBridge("chatgpt"), "PwBridge")
        wv.addJavascriptInterface(ErrorReporterInterface("AI page"), "AndroidErrorReporter")
        wv.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: android.webkit.WebView, url: String) {
                injectWebErrorHooks(view)
                view.evaluateJavascript(PW_CHATGPT_JS, null)
                // Persist the current URL so we always return here on next open
                if (url.isNotBlank() && url != "about:blank") {
                    saveChatGptUrl(url)
                }
            }
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
                return shouldOverrideAiNavigation(request.url.toString())
            }
            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, url: String): Boolean =
                shouldOverrideAiNavigation(url)
        }
        wv.webChromeClient = createAiWebChromeClient()
        // The optional shared AI-tab default overrides this provider's last page.
        val resumeUrl = resolveAiProviderStartupUrl("chatgpt", "https://chatgpt.com")
        wv.loadUrl(resumeUrl)
        aiWebView = wv
        return wv
    }

    /** Get-or-create the DeepSeek WebView (never reloads once created). */
    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrInitDeepSeekWebView(): android.webkit.WebView {
        deepSeekWebView?.let { return it }
        val wv = android.webkit.WebView(this)
        wv.settings.apply {
            javaScriptEnabled      = true
            domStorageEnabled      = true
            databaseEnabled        = true
            allowFileAccess        = false
            useWideViewPort        = true
            loadWithOverviewMode   = true
            setSupportZoom(true)
            builtInZoomControls    = false
            displayZoomControls    = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode       = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString        = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
        }
        configureWebViewCookies(wv)
        wv.addJavascriptInterface(PwBridge("deepseek"), "PwBridge")
        wv.addJavascriptInterface(ErrorReporterInterface("AI page"), "AndroidErrorReporter")
        wv.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: android.webkit.WebView, url: String) {
                injectWebErrorHooks(view)
                view.evaluateJavascript(PW_DEEPSEEK_JS, null)
                if (url.isNotBlank() && url != "about:blank") {
                    saveDeepSeekUrl(url)
                }
            }
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
                return shouldOverrideAiNavigation(request.url.toString())
            }
            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, url: String): Boolean =
                shouldOverrideAiNavigation(url)
        }
        wv.webChromeClient = createAiWebChromeClient()
        // The optional shared AI-tab default overrides this provider's last page.
        val resumeUrl = resolveAiProviderStartupUrl("deepseek", "https://chat.deepseek.com")
        wv.loadUrl(resumeUrl)
        deepSeekWebView = wv
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrInitOtherAiWebView(provider: AiProviderOption): android.webkit.WebView {
        otherAiWebViews[provider.id]?.let { return it }
        val wv = android.webkit.WebView(this)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
        }
        configureWebViewCookies(wv)
        wv.addJavascriptInterface(PwBridge(provider.id), "PwBridge")
        wv.addJavascriptInterface(ErrorReporterInterface("AI page"), "AndroidErrorReporter")
        wv.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: android.webkit.WebView, url: String) {
                injectWebErrorHooks(view)
                loadAsset("pw_ai_code_detector.js")?.let {
                    view.evaluateJavascript(it, null)
                }
                if (url.isNotBlank() && url != "about:blank") saveOtherAiUrl(provider.id, url)
            }

            override fun shouldOverrideUrlLoading(
                view: android.webkit.WebView,
                request: android.webkit.WebResourceRequest
            ): Boolean = shouldOverrideAiNavigation(request.url.toString())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, url: String): Boolean =
                shouldOverrideAiNavigation(url)
        }
        wv.webChromeClient = createAiWebChromeClient()
        otherAiWebViews[provider.id] = wv
        wv.loadUrl(resolveAiProviderStartupUrl(provider.id, provider.homeUrl))
        return wv
    }

    /**
     * Let normal web navigations (including cross-origin auth frames and redirects)
     * continue in WebView. Only hand off non-web schemes to Android.
     */
    private fun shouldOverrideAiNavigation(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme == null || scheme in setOf("http", "https", "about", "data", "blob", "javascript")) {
            return false
        }

        try {
            val intent = if (scheme == "intent") {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            startActivity(intent)
        } catch (_: Exception) {
            // Consume unsupported app schemes rather than replacing the current page.
        }
        return true
    }

    private fun otherAiUrlPreference(providerId: String) = "ai_${providerId}_last_url"

    private fun saveOtherAiUrl(providerId: String, url: String) {
        if (url.isBlank() || url == "about:blank") return
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putString(otherAiUrlPreference(providerId), url).apply()
    }

    private fun usableAiTabUrl(url: String?): String? =
        url?.takeIf { it.isNotBlank() && it != "about:blank" }

    private fun getAiTabDefaultUrl(prefs: android.content.SharedPreferences): String? =
        usableAiTabUrl(prefs.getString(PREF_AI_TAB_DEFAULT_URL, null))
            ?: usableAiTabUrl(prefs.getString(PREF_CHATGPT_DEFAULT_URL, "https://chatgpt.com"))

    private fun isAiTabDefaultEnabled(prefs: android.content.SharedPreferences): Boolean {
        val legacyDefaultUrl = prefs.getString(
            PREF_CHATGPT_DEFAULT_URL,
            "https://chatgpt.com"
        ) ?: "https://chatgpt.com"
        val legacyDefaultEnabled = prefs.getBoolean(
            PREF_CHATGPT_DEFAULT_ENABLED,
            legacyDefaultUrl.trimEnd('/') != "https://chatgpt.com"
        )
        return prefs.getBoolean(PREF_AI_TAB_DEFAULT_ENABLED, legacyDefaultEnabled)
    }

    private fun savedAiProviderUrl(
        prefs: android.content.SharedPreferences,
        providerId: String
    ): String? {
        val saved = when (providerId) {
            "chatgpt" -> prefs.getString(PREF_CHATGPT_URL, null)
                ?: prefs.getString(PREF_CHATGPT_DEFAULT_URL, null)
            "deepseek" -> prefs.getString(PREF_DEEPSEEK_URL, null)
                ?: prefs.getString(PREF_DEEPSEEK_DEFAULT_URL, null)
            else -> prefs.getString(otherAiUrlPreference(providerId), null)
        }
        return usableAiTabUrl(saved)
    }

    /** The current active provider URL, including ordinary non-AI websites. */
    private fun currentAiTabUrl(): String? {
        usableAiTabUrl(activeAiWebViewOrNull()?.url)?.let { return it }
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val savedOrDefault = savedAiProviderUrl(prefs, activeAiProvider)
            ?: (if (isAiTabDefaultEnabled(prefs)) getAiTabDefaultUrl(prefs) else null)
        return savedOrDefault ?: activeAiProviderOption().homeUrl
    }

    private fun resolveAiProviderStartupUrl(providerId: String, homeUrl: String): String {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (startupAiDefaultPending && providerId == startupAiProviderId) {
            startupAiDefaultPending = false
            if (isAiTabDefaultEnabled(prefs)) {
                getAiTabDefaultUrl(prefs)?.let { return it }
            }
        }
        return savedAiProviderUrl(prefs, providerId) ?: homeUrl
    }

    private fun activeAiWebViewOrNull(): android.webkit.WebView? = when (activeAiProvider) {
        "chatgpt" -> aiWebView
        "deepseek" -> deepSeekWebView
        else -> otherAiWebViews[activeAiProvider]
    }

    private fun allAiWebViews(): List<android.webkit.WebView> =
        listOfNotNull(aiWebView, deepSeekWebView) + otherAiWebViews.values.toList()

    private fun persistAiWebViewUrl(webView: android.webkit.WebView) {
        val url = usableAiTabUrl(webView.url) ?: return
        when {
            webView === aiWebView -> saveChatGptUrl(url)
            webView === deepSeekWebView -> saveDeepSeekUrl(url)
            else -> otherAiWebViews.entries
                .firstOrNull { it.value === webView }
                ?.key
                ?.let { saveOtherAiUrl(it, url) }
        }
    }

    private fun releaseDetachedAiWebViews() {
        allAiWebViews().filter { it.parent == null }.forEach { webView ->
            persistAiWebViewUrl(webView)
            webView.stopLoading()
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
            if (aiWebView === webView) aiWebView = null
            if (deepSeekWebView === webView) deepSeekWebView = null
            otherAiWebViews.entries.removeAll { it.value === webView }
        }
    }

    private fun activeAiProviderOption(): AiProviderOption =
        aiProviderOptions.firstOrNull { it.id == activeAiProvider } ?: aiProviderOptions.first()

    /** Show the active provider WebView — the AI tab uses the native toolbar below it. */
    private fun showAiWebView() {
        val card = panelCard ?: return
        aiBrowserToolbar?.visibility = View.VISIBLE
        // Remove any old sticky AI input
        aiStickyContainer?.let { card.removeView(it) }; aiStickyContainer = null
        // Hide scroll view
        panelScrollView?.visibility = View.GONE
        listOfNotNull(aiWebView, deepSeekWebView).plus(otherAiWebViews.values)
            .forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        val wv = when (activeAiProvider) {
            "chatgpt" -> getOrInitAiWebView()
            "deepseek" -> getOrInitDeepSeekWebView()
            else -> getOrInitOtherAiWebView(activeAiProviderOption())
        }
        if (wv.parent != null) return   // already attached
        // Use same height as the scroll view would occupy
        val h = if (panelScrollHeight > 0) panelScrollHeight
                else (resources.displayMetrics.heightPixels * 0.60f).toInt()
        wv.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h)
        // Insert right after the scroll view's position (index 2 = after header + chipbar)
        val insertIdx = (panelScrollView?.let { card.indexOfChild(it) } ?: -1)
            .let { if (it >= 0) it else card.childCount }
        card.addView(wv, insertIdx)
        wv.onResume()
    }

    /** Remove provider pages from the panel and restore the normal scroll area. */
    private fun hideAiWebView() {
        allAiWebViews().forEach {
            it.onPause()
            (it.parent as? android.view.ViewGroup)?.removeView(it)
        }
        aiBrowserToolbar?.visibility = View.GONE
        panelScrollView?.visibility = View.VISIBLE
    }

    // ── AI provider switching ─────────────────────────────────────────────────

    private fun persistActiveAiUrl() {
        val url = activeAiWebViewOrNull()?.url?.takeIf { it.isNotBlank() && it != "about:blank" }
            ?: return
        when (activeAiProvider) {
            "chatgpt" -> saveChatGptUrl(url)
            "deepseek" -> saveDeepSeekUrl(url)
            else -> saveOtherAiUrl(activeAiProvider, url)
        }
    }

    /**
     * Switch the active AI provider and persist the choice. If the AI tab is
     * currently visible, immediately swap the WebView.
     */
    private fun switchAiProvider(provider: String) {
        if (provider == activeAiProvider) return
        persistActiveAiUrl()
        activeAiProvider = provider
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putString(PREF_LAST_AI_PROVIDER, provider).apply()
        updateAiProviderBtnAppearance()
        if (activeFilterChip == "ai") {
            hideAiWebView()
            showAiWebView()
        }
    }

    /** Tap cycles providers; the icon identifies the provider currently open. */
    private fun updateAiProviderBtnAppearance() {
        val btn = aiProviderBtn ?: return
        btn.visibility = if (activeFilterChip == "ai") View.VISIBLE else View.GONE
        val cycle = listOf("chatgpt", "deepseek", "claude")
        val currentIndex = cycle.indexOf(activeAiProvider).takeIf { it >= 0 } ?: -1
        val nextProvider = aiProviderOptions.first { it.id == cycle[(currentIndex + 1) % cycle.size] }
        val currentProvider = activeAiProviderOption()
        val icon = aiProviderBtnIcon
        val fallback = aiProviderBtnFallback
        fallback?.apply {
            text = currentProvider.name.take(1)
            setTextColor(currentProvider.accent)
        }
        icon?.setImageBitmap(aiProviderIconCache[currentProvider.id])
        fallback?.visibility =
            if (aiProviderIconCache.containsKey(currentProvider.id)) View.GONE else View.VISIBLE
        btn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(
                32,
                Color.red(currentProvider.accent),
                Color.green(currentProvider.accent),
                Color.blue(currentProvider.accent)
            ))
            setStroke(aiDp(1), Color.argb(
                145,
                Color.red(currentProvider.accent),
                Color.green(currentProvider.accent),
                Color.blue(currentProvider.accent)
            ))
        }
        btn.contentDescription =
            "Current AI: ${currentProvider.name}. Tap to switch to ${nextProvider.name}; long-press to choose an AI"
        btn.setOnClickListener { switchAiProvider(nextProvider.id) }
        btn.setOnLongClickListener {
            showAiProviderPicker()
            true
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            btn.tooltipText = "Tap: switch to ${nextProvider.name} • Long-press: all AI tools"
        }
        requestAiProviderFavicon(currentProvider) { bitmap ->
            if (bitmap != null && activeAiProvider == currentProvider.id) {
                icon?.setImageBitmap(bitmap)
                fallback?.visibility = View.GONE
            }
        }
    }

    private fun aiDp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    /** Native controls stay outside provider pages and remain available on every AI-tab URL. */
    private fun buildAiBrowserToolbar(): LinearLayout {
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(aiDp(8), 0, aiDp(8), 0)
            setBackgroundColor(Color.parseColor("#18162F"))
        }

        fun addIcon(glyph: String, description: String, tint: Int, action: () -> Unit) {
            val button = TextView(this).apply {
                text = glyph
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(tint)
                contentDescription = description
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, aiDp(35), 1f).apply {
                    leftMargin = aiDp(3)
                    rightMargin = aiDp(3)
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    tooltipText = description
                }
                val red = Color.red(tint)
                val green = Color.green(tint)
                val blue = Color.blue(tint)
                val base = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(30, red, green, blue),
                        Color.argb(12, red, green, blue)
                    )
                ).apply {
                    cornerRadius = aiDp(12).toFloat()
                    setStroke(aiDp(1), Color.argb(78, red, green, blue))
                }
                val mask = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = aiDp(12).toFloat()
                }
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Color.argb(65, red, green, blue)),
                    base,
                    mask
                )
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> view.animate()
                            .scaleX(0.94f).scaleY(0.94f).alpha(0.86f)
                            .setDuration(85L).start()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate()
                            .scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(135L).start()
                    }
                    false
                }
                setOnClickListener { action() }
            }
            toolbar.addView(button)
        }

        addIcon("‹", "Back", Color.parseColor("#C8C3F3")) { navigateAiWebViewBack() }
        addIcon("⌂", "Home", Color.parseColor("#A89CF8")) {
            activeAiWebViewOrNull()?.loadUrl(activeAiProviderOption().homeUrl)
        }
        addIcon("✎", "Open URL or search", Color.parseColor("#A89CF8")) {
            showAiAddressDialog()
        }
        addIcon("↻", "Refresh", Color.parseColor("#4ADE80")) {
            activeAiWebViewOrNull()?.reload()
        }
        return toolbar
    }

    private fun navigateAiWebViewBack() {
        val webView = activeAiWebViewOrNull() ?: return
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        val fallback = when (activeAiProvider) {
            "chatgpt" -> popChatGptHistory()
            "deepseek" -> popDeepSeekHistory()
            else -> null
        }
        if (fallback != null) webView.loadUrl(fallback)
        else Toast.makeText(this, "No previous page", Toast.LENGTH_SHORT).show()
    }

    /** The AI-tab address dialog mirrors the app-header URL editor, including clipboard paste. */
    private fun showAiAddressDialog() {
        val webView = activeAiWebViewOrNull() ?: return
        val dialogLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(aiDp(20), aiDp(16), aiDp(20), aiDp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1B3A"))
                cornerRadius = aiDp(16).toFloat()
            }
        }
        dialogLayout.addView(TextView(this).apply {
            text = "Open a website or search"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#EDE9FF"))
            setPadding(0, 0, 0, aiDp(10))
        })
        val urlInput = EditText(this).apply {
            setText(webView.url.orEmpty())
            textSize = 12f
            setTextColor(Color.parseColor("#EDE9FF"))
            setHintTextColor(Color.parseColor("#9892C8"))
            hint = "Enter a URL or search Google"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F0D2B"))
                cornerRadius = aiDp(10).toFloat()
                setStroke(aiDp(1), Color.parseColor("#4A4490"))
            }
            setPadding(aiDp(12), aiDp(10), aiDp(12), aiDp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            selectAll()
        }
        dialogLayout.addView(urlInput)

        val pasteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = aiDp(6) }
        }
        pasteRow.addView(TextView(this).apply {
            text = "📋 Paste"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#A89CF8"))
            setPadding(aiDp(10), aiDp(6), aiDp(10), aiDp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(50, 124, 111, 247))
                cornerRadius = aiDp(8).toFloat()
                setStroke(aiDp(1), Color.argb(100, 168, 156, 248))
            }
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.let { clip ->
                    urlInput.setText(clip.getItemAt(0).coerceToText(this@MainActivity))
                    urlInput.setSelection(urlInput.text.length)
                }
            }
        })
        dialogLayout.addView(pasteRow)

        val dialog = AlertDialog.Builder(this)
            .setView(dialogLayout)
            .setPositiveButton("Go / Search") { _, _ ->
                val input = urlInput.text.toString().trim()
                if (input.isBlank()) {
                    webView.loadUrl("https://www.google.com/")
                } else {
                    webView.loadUrl(resolveAddressInput(input) ?: googleSearchUrl(input))
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            )
            urlInput.setOnEditorActionListener { _, actionId, event ->
                val goAction =
                    actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                        actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                        (event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER &&
                            event.action == android.view.KeyEvent.ACTION_DOWN)
                if (goAction) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    true
                } else false
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        )
    }

    private fun showAiProviderPicker() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(aiDp(16), aiDp(15), aiDp(16), aiDp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#17152C"))
                cornerRadius = aiDp(22).toFloat()
                setStroke(aiDp(1), Color.parseColor("#514A90"))
            }
        }
        content.addView(TextView(this).apply {
            text = "Choose an AI"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F3F0FF"))
        })
        content.addView(TextView(this).apply {
            text = "Study, research, and coding assistants"
            textSize = 12f
            setTextColor(Color.parseColor("#A7A1CC"))
            setPadding(0, aiDp(3), 0, aiDp(12))
        })

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        aiProviderOptions.chunked(3).forEach { rowOptions ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            rowOptions.forEach { provider ->
                val selected = provider.id == activeAiProvider
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(aiDp(4), aiDp(9), aiDp(4), aiDp(8))
                    background = GradientDrawable().apply {
                        setColor(if (selected) Color.argb(42, 124, 111, 247) else Color.parseColor("#211F3C"))
                        cornerRadius = aiDp(14).toFloat()
                        setStroke(
                            aiDp(if (selected) 1 else 1),
                            if (selected) Color.parseColor("#8B7DFF") else Color.parseColor("#363253")
                        )
                    }
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, aiDp(99), 1f).apply {
                        leftMargin = aiDp(4)
                        rightMargin = aiDp(4)
                        bottomMargin = aiDp(8)
                    }
                }
                val iconFrame = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#302D4F"))
                    }
                    layoutParams = LinearLayout.LayoutParams(aiDp(42), aiDp(42)).apply {
                        bottomMargin = aiDp(5)
                    }
                }
                val iconFallback = TextView(this).apply {
                    text = provider.name.take(1)
                    textSize = 18f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(provider.accent)
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                val icon = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    tag = provider.id
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                iconFrame.addView(iconFallback)
                iconFrame.addView(icon)
                tile.addView(iconFrame)
                tile.addView(TextView(this).apply {
                    text = provider.name
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(Color.parseColor("#EEEAFE"))
                })
                tile.tag = provider.id
                row.addView(tile)
                loadAiProviderFavicon(provider, icon, iconFallback)
            }
            repeat(3 - rowOptions.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, aiDp(99), 1f).apply {
                    leftMargin = aiDp(4)
                    rightMargin = aiDp(4)
                })
            }
            grid.addView(row)
        }
        content.addView(grid)
        val apiKeysButton = TextView(this).apply {
            text = "🔑  App AI keys"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#D8D2FF"))
            setPadding(aiDp(12), aiDp(12), aiDp(12), aiDp(12))
            contentDescription = "Configure the app's Groq and OpenRouter API keys"
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#252141"))
                cornerRadius = aiDp(12).toFloat()
                setStroke(aiDp(1), Color.parseColor("#46406F"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = aiDp(4) }
        }
        content.addView(apiKeysButton)
        val dialog = AlertDialog.Builder(this).setView(content).create()
        apiKeysButton.setOnClickListener {
            dialog.dismiss()
            showAiApiKeyDialog()
        }
        // Resolve the picker dialog through a click listener after it has been created.
        for (rowIndex in 0 until grid.childCount) {
            val row = grid.getChildAt(rowIndex) as? ViewGroup ?: continue
            for (tileIndex in 0 until row.childCount) {
                val tile = row.getChildAt(tileIndex)
                val providerId = tile.tag as? String ?: continue
                tile.setOnClickListener {
                    switchAiProvider(providerId)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        )
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
    }

    private fun showAiApiKeyDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(aiDp(20), aiDp(18), aiDp(20), aiDp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#17152C"))
                cornerRadius = aiDp(18).toFloat()
            }
        }
        content.addView(TextView(this).apply {
            text = "App AI keys"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F3F0FF"))
        })
        content.addView(TextView(this).apply {
            text = "Used for PW's AI-assisted tools. Leave a field blank to clear that key."
            textSize = 12f
            setTextColor(Color.parseColor("#A7A1CC"))
            setPadding(0, aiDp(4), 0, aiDp(12))
        })

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        fun keyInput(label: String, preference: String): EditText =
            EditText(this).apply {
                hint = "$label API key"
                contentDescription = "$label API key"
                textSize = 13f
                setTextColor(Color.parseColor("#EEEAFE"))
                setHintTextColor(Color.parseColor("#9892C8"))
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                setSingleLine(true)
                setText(prefs.getString(preference, "").orEmpty())
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0F0D2B"))
                    cornerRadius = aiDp(10).toFloat()
                    setStroke(aiDp(1), Color.parseColor("#4A4490"))
                }
                setPadding(aiDp(12), aiDp(11), aiDp(12), aiDp(11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = aiDp(10) }
            }

        val groqKeyInput = keyInput("Groq", PREF_GROQ_API_KEY)
        val openRouterKeyInput = keyInput("OpenRouter", PREF_OPENROUTER_API_KEY).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        content.addView(groqKeyInput)
        content.addView(openRouterKeyInput)

        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .setPositiveButton("Save keys", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            )
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val groqKey = groqKeyInput.text.toString().trim()
                val openRouterKey = openRouterKeyInput.text.toString().trim()
                val tooShortKey = when {
                    groqKey.isNotBlank() && groqKey.length < 20 -> "Groq"
                    openRouterKey.isNotBlank() && openRouterKey.length < 20 -> "OpenRouter"
                    else -> null
                }
                if (tooShortKey != null) {
                    Toast.makeText(
                        this,
                        "$tooShortKey key looks too short",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                prefs.edit().apply {
                    if (groqKey.isBlank()) remove(PREF_GROQ_API_KEY)
                    else putString(PREF_GROQ_API_KEY, groqKey)
                    if (openRouterKey.isBlank()) remove(PREF_OPENROUTER_API_KEY)
                    else putString(PREF_OPENROUTER_API_KEY, openRouterKey)
                }.apply()
                Toast.makeText(this, "App AI keys saved", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        )
    }

    private fun loadAiProviderFavicon(
        provider: AiProviderOption,
        imageView: ImageView,
        fallbackView: TextView
    ) {
        requestAiProviderFavicon(provider) { bitmap ->
            if (!isFinishing && !isDestroyed && imageView.tag == provider.id && bitmap != null) {
                imageView.setImageBitmap(bitmap)
                fallbackView.visibility = View.GONE
            }
        }
    }

    private fun requestAiProviderFavicon(
        provider: AiProviderOption,
        onLoaded: (Bitmap?) -> Unit
    ) {
        var cached: Bitmap? = null
        var shouldLoad = false
        synchronized(aiProviderIconLock) {
            cached = aiProviderIconCache[provider.id]
            if (cached == null) {
                aiProviderIconCallbacks.getOrPut(provider.id) { mutableListOf() }.add(onLoaded)
                shouldLoad = aiProviderIconLoading.add(provider.id)
            }
        }
        if (cached != null) {
            onLoaded(cached)
            return
        }
        if (!shouldLoad) return

        aiProviderIconExecutor.execute {
            val bitmap = try {
                val faviconUrl = Uri.parse("https://www.google.com/s2/favicons")
                    .buildUpon()
                    .appendQueryParameter("domain", provider.faviconDomain)
                    .appendQueryParameter("sz", "128")
                    .build()
                    .toString()
                val connection = java.net.URL(faviconUrl).openConnection() as java.net.HttpURLConnection
                try {
                    connection.connectTimeout = 4500
                    connection.readTimeout = 4500
                    connection.setRequestProperty("User-Agent", "Mozilla/5.0")
                    connection.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }
                } finally {
                    connection.disconnect()
                }
            } catch (_: Exception) {
                null
            }
            val callbacks = synchronized(aiProviderIconLock) {
                if (bitmap != null) aiProviderIconCache[provider.id] = bitmap
                aiProviderIconLoading.remove(provider.id)
                aiProviderIconCallbacks.remove(provider.id).orEmpty()
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) callbacks.forEach { it(bitmap) }
            }
        }
    }

    /** Sends a message into the chatgpt.com textarea and submits it. */
    fun sendMessageToChatGpt(text: String) {
        val wv = aiWebView ?: return
        val escaped = text
            .replace("\\", "\\\\")
            .replace("`", "\\`")
            .replace("\$", "\\\$")
        wv.evaluateJavascript("""
            (function(){
                var el = document.querySelector('#prompt-textarea,textarea[data-id="root"],.ProseMirror');
                if(!el) return;
                if(el.tagName==='TEXTAREA'){
                    var setter=Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,'value').set;
                    setter.call(el,'${escaped.replace("'", "\\'")}');
                    el.dispatchEvent(new Event('input',{bubbles:true}));
                } else {
                    el.innerHTML='${escaped.replace("'", "\\'")}';
                    el.dispatchEvent(new InputEvent('input',{bubbles:true}));
                }
                el.focus();
                setTimeout(function(){
                    var btn=document.querySelector('[data-testid="send-button"],button[aria-label*="Send"]');
                    if(btn&&!btn.disabled)btn.click();
                },300);
            })();
        """.trimIndent(), null)
    }

    /** JavaScript bridge for code-block controls across all provider chats. */
    inner class PwBridge(private val providerId: String) {
        @android.webkit.JavascriptInterface
        fun runCode(code: String, languageHint: String) {
            runOnUiThread {
                val safeCode = normalizeDetectedJavaScript(code, languageHint)
                if (safeCode == null) {
                    refetchActiveAiCodeBlocks()
                    return@runOnUiThread
                }
                aiPendingRunLogs.clear()
                val runJs = "(function(){try{\n$safeCode\n}catch(__e){try{AndroidConsole.log('error',__e.toString());}catch(_){}}})();"
                binding.webView.evaluateJavascript(runJs, null)
                binding.root.postDelayed({
                    showJsRunDialog(safeCode, aiPendingRunLogs.toList())
                }, 900)
            }
        }

        @android.webkit.JavascriptInterface
        fun makeToggle(code: String, languageHint: String) {
            runOnUiThread {
                if (normalizeDetectedJavaScript(code, languageHint) == null) {
                    refetchActiveAiCodeBlocks()
                } else {
                    openDetectedScriptEditor(code, languageHint)
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun refetchCodeBlocks() {
            runOnUiThread { refetchActiveAiCodeBlocks() }
        }

        @android.webkit.JavascriptInterface
        fun copyCode(code: String) {
            runOnUiThread {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("code", code))
                Toast.makeText(this@MainActivity, "📋 Copied!", Toast.LENGTH_SHORT).show()
            }
        }

        @android.webkit.JavascriptInterface
        fun openConsole() {
            runOnUiThread { openConsoleMode() }
        }

        /** Called by the injected JS whenever this provider's SPA changes URL via pushState/replaceState.
         *  Persists the URL to the correct provider's prefs so it survives app removal from recents. */
        @android.webkit.JavascriptInterface
        fun onAiUrlChanged(url: String) {
            if (url.isBlank() || url == "about:blank") return
            when (providerId) {
                "deepseek" -> saveDeepSeekUrl(url)
                "chatgpt" -> saveChatGptUrl(url)
            }
        }

        /** Navigate this bridge's provider WebView back using its history. */
        @android.webkit.JavascriptInterface
        fun goBack() {
            runOnUiThread {
                val webView = when (providerId) {
                    "deepseek" -> deepSeekWebView
                    "chatgpt" -> aiWebView
                    else -> null
                } ?: return@runOnUiThread
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    val previousUrl = when (providerId) {
                        "deepseek" -> popDeepSeekHistory()
                        "chatgpt" -> popChatGptHistory()
                        else -> null
                    }
                    if (previousUrl != null) webView.loadUrl(previousUrl)
                    else Toast.makeText(
                        this@MainActivity,
                        "No previous page",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    // ── AI Provider Router — Groq primary, OpenRouter automatic fallback ──────
    private fun callAiApi(messages: List<Pair<String,String>>, onResult: (String?,String?) -> Unit) {
        lifecycleScope.launch(Dispatchers.IO) {
            val p = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            val groqKey = p.getString(PREF_GROQ_API_KEY, "") ?: ""
            val orKey   = p.getString(PREF_OPENROUTER_API_KEY, "") ?: ""

            // 1. Try Groq first
            if (groqKey.isNotBlank()) {
                val (content, err) = callGroqDirect(groqKey, messages)
                if (content != null) {
                    android.util.Log.d("AI_ROUTER", "✅ Groq responded OK")
                    withContext(Dispatchers.Main) { onResult(content, null) }
                    return@launch
                }
                val isRecoverable = err != null && (err.contains("429") || err.contains("503") ||
                    err.contains("502") || err.contains("500") ||
                    err.contains("timeout", ignoreCase = true) ||
                    err.contains("connect", ignoreCase = true) ||
                    err.contains("network", ignoreCase = true))
                android.util.Log.w("AI_ROUTER", "⚠️ Groq failed (recoverable=$isRecoverable): $err")
                if (!isRecoverable) {
                    withContext(Dispatchers.Main) { onResult(null, err) }
                    return@launch
                }
                // Recoverable — fall through to OpenRouter
            }

            // 2. Try OpenRouter fallback
            if (orKey.isNotBlank()) {
                android.util.Log.i("AI_ROUTER", "🔀 Switching to OpenRouter fallback")
                val (content, err) = callOpenRouterDirect(orKey, messages)
                if (content != null) {
                    android.util.Log.d("AI_ROUTER", "✅ OpenRouter fallback responded OK")
                    withContext(Dispatchers.Main) { onResult(content, null) }
                } else {
                    android.util.Log.e("AI_ROUTER", "❌ OpenRouter also failed: $err")
                    withContext(Dispatchers.Main) { onResult(null, err) }
                }
                return@launch
            }

            // 3. No working provider
            val msg = when {
                groqKey.isBlank() && orKey.isBlank() -> "No API key set. Add a Groq or OpenRouter key in the AI tab."
                orKey.isBlank() -> "❌ Rate limit reached. Tap 🔀 OR Key in the footer to add an OpenRouter fallback key."
                else -> "All AI providers failed. Check your keys and network."
            }
            withContext(Dispatchers.Main) { onResult(null, msg) }
        }
    }

    /** Raw Groq HTTP call — returns (responseText, errorMessage). */
    private fun callGroqDirect(apiKey: String, messages: List<Pair<String,String>>): Pair<String?,String?> {
        return try {
            val url  = java.net.URL("https://api.groq.com/openai/v1/chat/completions")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.doOutput = true; conn.connectTimeout = 15000; conn.readTimeout = 60000
            val arr = org.json.JSONArray()
            messages.forEach { (r,c) -> arr.put(org.json.JSONObject().put("role",r).put("content",c)) }
            val body = org.json.JSONObject()
                .put("model", "llama-3.3-70b-versatile")
                .put("messages", arr).put("max_tokens", 4096).put("temperature", 0.7).toString()
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val resp = if (code == 200) conn.inputStream.bufferedReader().readText()
                       else conn.errorStream?.bufferedReader()?.readText() ?: "HTTP $code"
            if (code == 200)
                Pair(org.json.JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"), null)
            else
                Pair(null, "API error $code: ${resp.take(300)}")
        } catch (e: Exception) { Pair(null, e.message ?: "Network error") }
    }

    /** Raw OpenRouter HTTP call — returns (responseText, errorMessage). */
    private fun callOpenRouterDirect(apiKey: String, messages: List<Pair<String,String>>): Pair<String?,String?> {
        return try {
            val url  = java.net.URL("https://openrouter.ai/api/v1/chat/completions")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("HTTP-Referer", "https://pw.live")
            conn.setRequestProperty("X-Title", "PW Browser")
            conn.doOutput = true; conn.connectTimeout = 15000; conn.readTimeout = 60000
            val arr = org.json.JSONArray()
            messages.forEach { (r,c) -> arr.put(org.json.JSONObject().put("role",r).put("content",c)) }
            val body = org.json.JSONObject()
                .put("model", "openai/gpt-4o-mini")   // fast + cheap fallback model
                .put("messages", arr).put("max_tokens", 4096).put("temperature", 0.7).toString()
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val resp = if (code == 200) conn.inputStream.bufferedReader().readText()
                       else conn.errorStream?.bufferedReader()?.readText() ?: "HTTP $code"
            if (code == 200)
                Pair(org.json.JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"), null)
            else
                Pair(null, "OpenRouter error $code: ${resp.take(300)}")
        } catch (e: Exception) { Pair(null, e.message ?: "OpenRouter network error") }
    }

    // ── Groq AI: JS run output dialog ────────────────────────────────────────
    @SuppressLint("SetTextI18n")
    private fun showJsRunDialog(code: String, logs: List<String>) {
        val dm = resources.displayMetrics; val dp = dm.density
        fun Int.dpI() = (this * dp + 0.5f).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
        }
        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(16.dpI(),14.dpI(),16.dpI(),14.dpI())
            setBackgroundColor(Color.parseColor("#161B22"))
        }
        header.addView(TextView(this).apply {
            text = "▶ Run Output"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#3FB950"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        // Copy all button
        header.addView(TextView(this).apply {
            text = "📋 Copy All"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(8.dpI(),5.dpI(),8.dpI(),5.dpI())
            background = GradientDrawable().apply { setColor(Color.parseColor("#21262D")); cornerRadius = 6.dpI().toFloat() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8.dpI() }
            setOnClickListener {
                val allText = if (logs.isEmpty()) "(no output)" else logs.joinToString("\n")
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("logs", allText))
                Toast.makeText(this@MainActivity,"📋 Copied!",Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(header)

        // Log entries
        val logScroll = SafeScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (250 * dm.density).toInt())
            setBackgroundColor(Color.parseColor("#0D1117"))
        }
        val logContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0,4.dpI(),0,4.dpI()) }
        if (logs.isEmpty()) {
            logContainer.addView(TextView(this).apply {
                text = "  (no console output)"; textSize = 12f
                setTextColor(Color.parseColor("#3FB950")); typeface = Typeface.MONOSPACE
                setPadding(12.dpI(),8.dpI(),12.dpI(),8.dpI())
            })
        } else {
            logs.forEachIndexed { i, msg ->
                val isError = msg.startsWith("[error]") || msg.startsWith("error:", true)
                val isWarn  = msg.startsWith("[warn]")
                logContainer.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
                    setPadding(8.dpI(),3.dpI(),8.dpI(),3.dpI())
                    setBackgroundColor(if (i % 2 == 0) Color.TRANSPARENT else Color.argb(20,255,255,255))
                    addView(TextView(this@MainActivity).apply {
                        text = "${i+1}"; textSize = 10f
                        setTextColor(Color.parseColor("#555A73")); typeface = Typeface.MONOSPACE
                        layoutParams = LinearLayout.LayoutParams(28.dpI(), LinearLayout.LayoutParams.WRAP_CONTENT)
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = msg; textSize = 11.5f; typeface = Typeface.MONOSPACE
                        setTextColor(when { isError -> Color.parseColor("#F85149"); isWarn -> Color.parseColor("#E3B341"); else -> Color.parseColor("#3FB950") })
                        setLineSpacing(1.dpI().toFloat(),1f)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                })
            }
        }
        logScroll.addView(logContainer); root.addView(logScroll)

        // Action row
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(12.dpI(),10.dpI(),12.dpI(),10.dpI())
            setBackgroundColor(Color.parseColor("#161B22")); gravity = Gravity.CENTER_VERTICAL
        }
        // Open Full Console button
        actionRow.addView(TextView(this).apply {
            text = "⌨ Full Console"; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#3FB950"))
            setPadding(10.dpI(),7.dpI(),10.dpI(),7.dpI())
            background = GradientDrawable().apply { setColor(Color.argb(40,63,185,80)); cornerRadius = 8.dpI().toFloat(); setStroke(1,Color.argb(80,63,185,80)) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8.dpI() }
            setOnClickListener { openConsoleMode() }
        })
        // Send to AI button
        actionRow.addView(TextView(this).apply {
            text = "🤖 Send to AI"; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#A89CF8"))
            setPadding(10.dpI(),7.dpI(),10.dpI(),7.dpI())
            background = GradientDrawable().apply { setColor(Color.argb(40,124,111,247)); cornerRadius = 8.dpI().toFloat(); setStroke(1,Color.argb(80,168,156,248)) }
            layoutParams = LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f)
            setOnClickListener {
                val logText = if (logs.isEmpty()) "(no output)" else logs.joinToString("\n")
                val hadErrors = logs.any { it.startsWith("[error]") || it.startsWith("error:",true) }
                val msg = if (hadErrors) "I ran this JS and got errors:\n\n```javascript\n$code\n```\n\nErrors:\n$logText\n\nPlease fix it."
                          else           "I ran this JS and got this output:\n\n```javascript\n$code\n```\n\nOutput:\n$logText\n\nPlease review and improve if needed."
                activeFilterChip = "ai"
                binding.root.post {
                    refreshPanelContent()                  // opens ChatGPT WebView
                    binding.root.postDelayed({ sendMessageToChatGpt(msg) }, 600)
                }
            }
        })
        root.addView(actionRow)

        AlertDialog.Builder(this).setView(root).setPositiveButton("Close", null).show()
    }

    private fun refreshPanelContent() {
        val ca = panelContentArea ?: return
        val dm = resources.displayMetrics
        val dp = dm.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        val C_BG       = Color.parseColor("#1A1836")
        val C_CARD_ROW = Color.parseColor("#211E45")
        val C_ACCENT   = Color.parseColor("#7C6FF7")
        val C_ACCENT2  = Color.parseColor("#A89CF8")
        val C_TEXT     = Color.parseColor("#EDE9FF")
        val C_SUB      = Color.parseColor("#9892C8")
        val C_DIV      = Color.parseColor("#302D60")
        val C_DANGER   = Color.parseColor("#FF6B6B")
        val C_SUCCESS  = Color.parseColor("#4ADE80")
        val C_WARN     = Color.parseColor("#FBBF24")

        buildPanelContent(ca, C_BG, C_CARD_ROW, C_ACCENT, C_ACCENT2,
            C_TEXT, C_SUB, C_DIV, C_DANGER, C_SUCCESS, C_WARN)
    }

    private fun updateSiteDataChipAvailability(url: String) {
        siteDataPageUrl = url
        val hasWebsite = SiteDataPanel.originForUrl(url) != null
        val wasSiteDataActive = activeFilterChip == "sitedata"
        if (!hasWebsite && wasSiteDataActive) {
            activeFilterChip = "tools"
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putString(PREF_ACTIVE_CHIP, activeFilterChip).apply()
            siteDataPanel?.onPanelHidden()
        }

        if (floatingPanel != null) {
            rebuildChipViews?.invoke()
            refreshChipStates?.invoke()
            val siteDataStillSelected = activeFilterChip == "sitedata"
            if (floatingPanel?.isShown == true && !isMinimized &&
                (wasSiteDataActive || siteDataStillSelected)
            ) {
                refreshPanelContent()
            }
        }
    }

    private fun buildErrorTabContent(
        container: LinearLayout,
        cRow: Int,
        cAccent: Int,
        cAccent2: Int,
        cText: Int,
        cSub: Int,
        cDiv: Int,
        cDanger: Int
    ) {
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()
        val isWebConsoleTab = activeErrorLogTab == "web"
        val records = AppErrorDiagnostics.load(applicationContext).filter {
            AppErrorDiagnostics.isWebConsoleCategory(it.category) == isWebConsoleTab
        }
        val anrCount = records.count { it.category == "ANR" }
        val crashCount = records.count {
            it.category.contains("CRASH") || it.category == "NATIVE_CRASH"
        }

        container.setPadding(10.dp(), 8.dp(), 10.dp(), 12.dp())

        val errorModeSwitch = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(3.dp(), 3.dp(), 3.dp(), 3.dp())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#191735"))
                cornerRadius = 12.dp().toFloat()
                setStroke(1.dp(), cDiv)
            }
        }
        fun addErrorMode(label: String, tabId: String) {
            val selected = activeErrorLogTab == tabId
            errorModeSwitch.addView(TextView(this).apply {
                text = label
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (selected) Color.WHITE else cSub)
                setPadding(8.dp(), 0, 8.dp(), 0)
                background = GradientDrawable().apply {
                    setColor(if (selected) cAccent else Color.TRANSPARENT)
                    cornerRadius = 9.dp().toFloat()
                }
                contentDescription = label
                isSelected = selected
                layoutParams = LinearLayout.LayoutParams(0, 30.dp(), 1f).apply {
                    if (tabId == "web") leftMargin = 3.dp()
                }
                setOnClickListener {
                    if (activeErrorLogTab != tabId) {
                        activeErrorLogTab = tabId
                        refreshPanelContent()
                    }
                }
            })
        }
        addErrorMode("App errors", "app")
        addErrorMode("Web console", "web")
        container.addView(errorModeSwitch, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8.dp() })

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp(), 15.dp(), 16.dp(), 15.dp())
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#292452"), Color.parseColor("#1D1A3C"))
            ).apply {
                cornerRadius = 18.dp().toFloat()
                setStroke(1.dp(), Color.parseColor("#514995"))
            }
        }
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(TextView(this).apply {
            text = "⚠"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FFB86B"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(40, 255, 184, 107))
            }
            layoutParams = LinearLayout.LayoutParams(46.dp(), 46.dp()).apply {
                rightMargin = 12.dp()
            }
        })
        heroTop.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@MainActivity).apply {
                text = if (isWebConsoleTab) "Web console history" else "App error history"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
            })
            addView(TextView(this@MainActivity).apply {
                text = "${records.size} saved ${if (records.size == 1) "event" else "events"} · stored on this device"
                textSize = 11f
                setTextColor(cSub)
                setPadding(0, 3.dp(), 0, 0)
            })
        })
        hero.addView(heroTop)

        val metrics = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 14.dp(), 0, 0)
        }
        fun metric(label: String, value: Int, color: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
                cornerRadius = 12.dp().toFloat()
            }
            setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = 6.dp()
            }
            addView(TextView(this@MainActivity).apply {
                text = value.toString()
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(color)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 9f
                setTextColor(cSub)
                gravity = Gravity.CENTER
            })
        }
        if (isWebConsoleTab) {
            metrics.addView(metric("WEB ERRORS", records.size, cAccent2))
        } else {
            metrics.addView(metric("TOTAL", records.size, cAccent2))
            metrics.addView(metric("ANR", anrCount, Color.parseColor("#FFB86B")))
            metrics.addView(metric("CRASHES", crashCount, cDanger))
        }
        hero.addView(metrics)
        hero.addView(TextView(this).apply {
            text = if (isWebConsoleTab) {
                "WebView JavaScript, console, page-load and HTTP errors are kept separate from app crashes and ANRs."
            } else {
                "Main PW crash and ANR diagnostics are kept separate from WebView console and page errors."
            }
            textSize = 10f
            setTextColor(cSub)
            setLineSpacing(1.dp().toFloat(), 1f)
            setPadding(0, 12.dp(), 0, 0)
        })
        container.addView(hero, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 12.dp() })

        if (records.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(20.dp(), 26.dp(), 20.dp(), 26.dp())
                background = GradientDrawable().apply {
                    setColor(cRow)
                    cornerRadius = 16.dp().toFloat()
                    setStroke(1.dp(), cDiv)
                }
            }
            empty.addView(TextView(this).apply {
                text = "✓"
                textSize = 30f
                setTextColor(Color.parseColor("#4ADE80"))
                gravity = Gravity.CENTER
            })
            empty.addView(TextView(this).apply {
                text = if (isWebConsoleTab) "No web console errors" else "No app errors recorded"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
                gravity = Gravity.CENTER
                setPadding(0, 8.dp(), 0, 0)
            })
            empty.addView(TextView(this).apply {
                text = if (isWebConsoleTab) {
                    "JavaScript console, script, and page-load errors will be saved here."
                } else {
                    "Detected app crashes and ANR snapshots will be saved here. Android may limit details for force-stops and abrupt system kills."
                }
                textSize = 11f
                setTextColor(cSub)
                gravity = Gravity.CENTER
                setPadding(8.dp(), 5.dp(), 8.dp(), 0)
            })
            container.addView(empty)
            return
        }

        val clearAll = TextView(this).apply {
            text = "Clear all"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(cDanger)
            setPadding(12.dp(), 8.dp(), 12.dp(), 8.dp())
            background = GradientDrawable().apply {
                setColor(Color.argb(35, Color.red(cDanger), Color.green(cDanger), Color.blue(cDanger)))
                cornerRadius = 14.dp().toFloat()
                setStroke(1.dp(), Color.argb(90, Color.red(cDanger), Color.green(cDanger), Color.blue(cDanger)))
            }
            contentDescription = if (isWebConsoleTab) {
                "Delete all saved WebView errors"
            } else {
                "Delete all saved app crashes and ANRs"
            }
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (isWebConsoleTab) "Clear web console history?" else "Clear app error history?")
                    .setMessage(
                        if (isWebConsoleTab) {
                            "This permanently deletes all saved WebView error cards from this device."
                        } else {
                            "This permanently deletes all saved app crash and ANR cards from this device."
                        }
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        if (!AppErrorDiagnostics.clear(applicationContext, isWebConsoleTab)) {
                            Toast.makeText(this@MainActivity, "Could not clear error history", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .show()
            }
        }
        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(), 2.dp(), 2.dp(), 8.dp())
            addView(TextView(this@MainActivity).apply {
                text = if (isWebConsoleTab) "SAVED WEB ERRORS" else "SAVED APP ERRORS"
                textSize = 10f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cSub)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(clearAll)
        }
        container.addView(listHeader)

        records.forEach { record ->
            val severityColor = when {
                record.category == "ANR" -> Color.parseColor("#FFB86B")
                record.category.contains("CRASH") || record.category.contains("FATAL") ->
                    cDanger
                record.category.contains("ERROR") -> Color.parseColor("#FF8A80")
                else -> cAccent2
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(9.dp(), 7.dp(), 9.dp(), 7.dp())
                background = GradientDrawable().apply {
                    setColor(cRow)
                    cornerRadius = 12.dp().toFloat()
                    setStroke(1.dp(), Color.argb(
                        90,
                        Color.red(severityColor),
                        Color.green(severityColor),
                        Color.blue(severityColor)
                    ))
                }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = record.category.replace('_', ' ')
                textSize = 8.5f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.05f
                setTextColor(severityColor)
                setPadding(6.dp(), 3.dp(), 6.dp(), 3.dp())
                background = GradientDrawable().apply {
                    setColor(Color.argb(
                        35,
                        Color.red(severityColor),
                        Color.green(severityColor),
                        Color.blue(severityColor)
                    ))
                    cornerRadius = 8.dp().toFloat()
                }
            })
            top.addView(TextView(this).apply {
                text = java.text.SimpleDateFormat("MMM d · HH:mm:ss", Locale.getDefault())
                    .format(Date(record.timestampMs))
                textSize = 8.5f
                setTextColor(cSub)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            card.addView(top)

            card.addView(TextView(this).apply {
                text = record.title
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cText)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, 5.dp(), 0, 2.dp())
            })

            fun addExpandableLog(text: String, textSize: Float, monospace: Boolean, inset: Boolean) {
                if (text.isBlank()) return
                val isLong = text.length > 280 || text.count { it == '\n' } > 4
                var expanded = false
                val logView = TextView(this).apply {
                    this.text = text
                    this.textSize = textSize
                    typeface = if (monospace) Typeface.MONOSPACE else Typeface.DEFAULT
                    setTextColor(
                        if (monospace) Color.parseColor("#C9C5E0")
                        else Color.parseColor("#D8D4ED")
                    )
                    setTextIsSelectable(true)
                    setPadding(
                        if (inset) 8.dp() else 0,
                        if (inset) 6.dp() else 0,
                        if (inset) 8.dp() else 0,
                        if (inset) 5.dp() else 4.dp()
                    )
                    if (inset) {
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#17152E"))
                            cornerRadius = 8.dp().toFloat()
                        }
                    }
                    if (isLong) {
                        maxLines = if (monospace) 3 else 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                }
                card.addView(logView)
                if (isLong) {
                    val toggle = TextView(this).apply {
                        this.text = "Show full log"
                        this.textSize = 10f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(cAccent2)
                        setPadding(2.dp(), 3.dp(), 2.dp(), 4.dp())
                    }
                    toggle.setOnClickListener {
                        expanded = !expanded
                        logView.maxLines = if (expanded) {
                            Int.MAX_VALUE
                        } else if (monospace) {
                            3
                        } else {
                            2
                        }
                        logView.ellipsize = if (expanded) {
                            null
                        } else {
                            android.text.TextUtils.TruncateAt.END
                        }
                        toggle.text = if (expanded) "Collapse log" else "Show full log"
                    }
                    card.addView(toggle)
                }
            }

            addExpandableLog(record.message, 11f, monospace = false, inset = false)

            if (record.source.isNotBlank()) {
                card.addView(TextView(this).apply {
                    text = "Source  ${record.source}"
                    textSize = 8.5f
                    setTextColor(cSub)
                    setTextIsSelectable(true)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, 0, 0, 4.dp())
                })
            }

            addExpandableLog(record.details, 9.5f, monospace = true, inset = true)

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setPadding(0, 5.dp(), 0, 0)
            }
            fun cardAction(label: String, color: Int, action: () -> Unit) = TextView(this).apply {
                text = label
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(color)
                setPadding(9.dp(), 5.dp(), 9.dp(), 5.dp())
                background = GradientDrawable().apply {
                    setColor(Color.argb(34, Color.red(color), Color.green(color), Color.blue(color)))
                    cornerRadius = 10.dp().toFloat()
                    setStroke(1.dp(), Color.argb(85, Color.red(color), Color.green(color), Color.blue(color)))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener { action() }
            }
            actions.addView(cardAction("Copy", cAccent2) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("PW error", record.copyText()))
                Toast.makeText(this@MainActivity, "Error details copied", Toast.LENGTH_SHORT).show()
            })
            actions.addView(cardAction("Delete", cDanger) {
                if (!AppErrorDiagnostics.delete(applicationContext, record.id)) {
                    Toast.makeText(this@MainActivity, "Could not delete this error", Toast.LENGTH_SHORT).show()
                }
            }.apply {
                contentDescription = "Delete ${record.title}"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = 6.dp() }
            })
            card.addView(actions)

            container.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6.dp() })
        }
    }

    // Badge refresh is throttled — at most once per second — to avoid
    // hammering the UI thread on high-frequency log bursts.
    private var lastBadgeRefreshMs = 0L

    /**
     * Called from [JsConsoleInterface.updateBadge] on the UI thread.
     * Updates the floating-panel JS Console row subtitle with live counts
     * reported by the in-page overlay (pw_console.js).
     */
    private fun refreshConsoleBadge(total: Int, errors: Int, warns: Int) {
        val now = System.currentTimeMillis()
        if (now - lastBadgeRefreshMs < 1000L) return   // throttle to 1 Hz
        lastBadgeRefreshMs = now

        // Keep the local list size in sync so the panel renders correct counts
        // when it is rebuilt (we don't re-add duplicates — just ensure the size
        // matches what the JS overlay actually has).
        val queuedNativeEntries = synchronized(consoleLogQueueLock) {
            pendingConsoleLogs.size
        }
        val knownEntryCount = consoleLog.size + queuedNativeEntries
        if (knownEntryCount < total) {
            repeat(total - knownEntryCount) {
                consoleLog.add(ConsoleEntry("log", ""))
            }
        }

        if (floatingPanel?.isShown == true) {
            refreshPanelContent()
        }
    }

    private fun queueConsoleLog(entry: ConsoleEntry) {
        val shouldPostDrain = synchronized(consoleLogQueueLock) {
            pendingConsoleLogs.addLast(entry)
            if (consoleLogDrainPosted) {
                false
            } else {
                consoleLogDrainPosted = true
                true
            }
        }
        if (shouldPostDrain) mainHandler.post { drainConsoleLogQueue() }
    }

    private fun drainConsoleLogQueue() {
        val batch = ArrayList<ConsoleEntry>(MAX_CONSOLE_LOGS_PER_DRAIN)
        val hasMore = synchronized(consoleLogQueueLock) {
            while (batch.size < MAX_CONSOLE_LOGS_PER_DRAIN && pendingConsoleLogs.isNotEmpty()) {
                batch.add(pendingConsoleLogs.removeFirst())
            }
            if (pendingConsoleLogs.isEmpty()) {
                consoleLogDrainPosted = false
                false
            } else {
                true
            }
        }

        batch.forEach { entry ->
            consoleLog.add(entry)
            if (entry.msg.isNotBlank()) {
                aiPendingRunLogs.add("[${entry.type}] ${entry.msg}")
            }
        }
        if (hasMore) mainHandler.post { drainConsoleLogQueue() }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun applyDesktopViewportOverride(view: WebView) {
        view.evaluateJavascript(
            """
            (function(){
                var key = '__pwDesktopViewportController';
                var controller = window[key];

                function isViewportMeta(meta) {
                    return meta && meta.tagName === 'META' &&
                        (meta.getAttribute('name') || '').toLowerCase() === 'viewport';
                }

                function applyViewport() {
                    var root = document.head || document.documentElement;
                    if (!root) return;

                    var screenWidth = window.screen && window.screen.width
                        ? window.screen.width : 1280;
                    var content = 'width=1280, initial-scale=' + (screenWidth / 1280);
                    var metas = document.getElementsByTagName('meta');
                    var found = false;
                    for (var i = 0; i < metas.length; i++) {
                        if (!isViewportMeta(metas[i])) continue;
                        found = true;
                        if (metas[i].getAttribute('content') !== content) {
                            metas[i].setAttribute('content', content);
                        }
                    }

                    if (!found) {
                        var meta = document.createElement('meta');
                        meta.name = 'viewport';
                        meta.content = content;
                        root.appendChild(meta);
                    }
                }

                if (!controller) {
                    controller = { apply: applyViewport, observer: null };
                    window[key] = controller;

                    var head = document.head || document.documentElement;
                    if (head && window.MutationObserver) {
                        controller.observer = new MutationObserver(function(records) {
                            var relevant = records.some(function(record) {
                                if (record.type === 'attributes') {
                                    return record.target.tagName === 'META' &&
                                        (record.attributeName === 'name' ||
                                         (record.attributeName === 'content' &&
                                          isViewportMeta(record.target)));
                                }

                                var nodes = Array.prototype.slice.call(record.addedNodes)
                                    .concat(Array.prototype.slice.call(record.removedNodes));
                                return nodes.some(function(node) {
                                    if (isViewportMeta(node)) return true;
                                    if (!node || node.nodeType !== 1 ||
                                        !node.getElementsByTagName) return false;
                                    var nestedMetas = node.getElementsByTagName('meta');
                                    for (var i = 0; i < nestedMetas.length; i++) {
                                        if (isViewportMeta(nestedMetas[i])) return true;
                                    }
                                    return false;
                                });
                            });
                            if (relevant) controller.apply();
                        });
                        controller.observer.observe(head, {
                            childList: true,
                            subtree: true,
                            attributes: true,
                            attributeFilter: ['name', 'content']
                        });
                    }

                    ['pushState', 'replaceState'].forEach(function(method) {
                        var original = history[method];
                        if (typeof original !== 'function') return;
                        history[method] = function() {
                            var result = original.apply(this, arguments);
                            setTimeout(function() { controller.apply(); }, 0);
                            return result;
                        };
                    });
                    window.addEventListener('popstate', function() {
                        controller.apply();
                    });
                    window.addEventListener('hashchange', function() {
                        controller.apply();
                    });
                } else {
                    controller.apply = applyViewport;
                }

                controller.apply();
            })();
            """.trimIndent(),
            null
        )
    }

    /** Switches between mobile and desktop user-agent, then reloads. */
    private fun applyDesktopSite(enable: Boolean) {
        desktopSiteEnabled = enable
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit().putBoolean(PREF_DESKTOP_SITE, enable).apply()
        binding.webView.settings.userAgentString = if (enable)
            DESKTOP_USER_AGENT
        else
            mobileUserAgent
        binding.webView.reload()
    }

    private fun setTerminalTabPanelSurface(transparent: Boolean) {
        (panelCard?.background as? GradientDrawable)?.setColor(
            if (transparent) Color.TRANSPARENT else Color.parseColor("#1A1836")
        )
        panelContentArea?.setBackgroundColor(
            if (transparent) Color.TRANSPARENT else Color.parseColor("#1A1836")
        )
        panelScrollView?.setBackgroundColor(Color.TRANSPARENT)
        panelScrollView?.visibility = if (transparent) View.INVISIBLE else View.VISIBLE
    }

    private fun terminalPanelBoundsCommand(): String? {
        val scroll = panelScrollView ?: return null
        val webView = binding.webView
        if (panelCard?.isShown != true || scroll.width <= 0 || scroll.height <= 0 ||
            webView.width <= 0 || webView.height <= 0) return null

        val scrollLocation = IntArray(2)
        val webViewLocation = IntArray(2)
        scroll.getLocationOnScreen(scrollLocation)
        webView.getLocationOnScreen(webViewLocation)
        val left = scrollLocation[0] - webViewLocation[0]
        val top = scrollLocation[1] - webViewLocation[1]
        return "window.__pwConsole&&window.__pwConsole.setPanelBounds(" +
            "$left,$top,${scroll.width},${scroll.height},${webView.width},${webView.height})"
    }

    private fun scheduleTerminalBoundsSync() {
        if (!isConsoleInPanelTab || terminalBoundsSyncPosted) return
        terminalBoundsSyncPosted = true
        binding.root.postOnAnimation {
            terminalBoundsSyncPosted = false
            if (!isConsoleInPanelTab) return@postOnAnimation
            val command = terminalPanelBoundsCommand() ?: return@postOnAnimation
            if (command == lastTerminalBoundsCommand) return@postOnAnimation
            lastTerminalBoundsCommand = command
            binding.webView.evaluateJavascript(command, null)
        }
    }

    private fun positionAndShowTerminalTabConsole() {
        val scroll = panelScrollView ?: return
        scroll.post {
            if (!isConsoleInPanelTab || activeFilterChip != "terminal" ||
                panelCard?.isShown != true) {
                return@post
            }
            val boundsCommand = terminalPanelBoundsCommand() ?: return@post
            lastTerminalBoundsCommand = boundsCommand
            binding.webView.evaluateJavascript(
                "$boundsCommand;window.__pwConsole&&window.__pwConsole.show()",
                null
            )
        }
    }

    private fun showTerminalTabConsole() {
        if (activeFilterChip != "terminal" || devToolsController?.isShowing == true) return
        setTerminalTabPanelSurface(transparent = true)
        if (isConsoleInPanelTab) return

        // Reuse the live console instance, including its history and log entries.
        isConsoleMode = false
        lastTerminalBoundsCommand = null
        isConsoleInPanelTab = true
        binding.webView.evaluateJavascript("!!window.__pwConsole") { hasConsole ->
            if (isConsoleInPanelTab && activeFilterChip == "terminal") {
                if (hasConsole == "true") {
                    positionAndShowTerminalTabConsole()
                } else {
                    val consoleScript = loadAsset("pw_console.js")
                    if (consoleScript == null) {
                        isConsoleInPanelTab = false
                        setTerminalTabPanelSurface(transparent = false)
                        Toast.makeText(this, "Terminal could not be loaded", Toast.LENGTH_SHORT).show()
                    } else {
                        binding.webView.evaluateJavascript(consoleScript) {
                            if (isConsoleInPanelTab && activeFilterChip == "terminal") {
                                positionAndShowTerminalTabConsole()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun hideTerminalTabConsole() {
        if (!isConsoleInPanelTab) return
        isConsoleInPanelTab = false
        lastTerminalBoundsCommand = null
        setTerminalTabPanelSurface(transparent = false)
        binding.webView.evaluateJavascript(
            "window.__pwConsole&&window.__pwConsole.clearPanelBounds();" +
                "window.__pwConsole&&window.__pwConsole.hide()",
            null
        )
    }

    // ── JS Console mode ───────────────────────────────────────────────────────

    private fun openConsoleMode() {
        if (devToolsController?.isShowing == true) return
        if (isConsoleInPanelTab) {
            isConsoleInPanelTab = false
            lastTerminalBoundsCommand = null
            setTerminalTabPanelSurface(transparent = false)
            binding.webView.evaluateJavascript(
                "window.__pwConsole&&window.__pwConsole.clearPanelBounds()",
                null
            )
        }

        // Always force-reset isConsoleMode before re-entering so that repeated
        // taps after an accidental app close/restart work reliably.
        // The pw_console.js guard (window.__pwConsole) handles duplicate injection
        // safely — re-injecting just calls show() on the existing overlay.
        isConsoleMode = false

        isConsoleMode = true

        val webView = binding.webView
        webView.evaluateJavascript("!!window.__pwConsole") { installed ->
            if (!isConsoleMode || isFinishing) return@evaluateJavascript
            if (installed == "true") {
                webView.evaluateJavascript("window.__pwConsole.show()", null)
                return@evaluateJavascript
            }

            val js = loadAsset("pw_console.js") ?: return@evaluateJavascript
            webView.evaluateJavascript(js) {
                if (isConsoleMode && !isFinishing) {
                    webView.evaluateJavascript(
                        "window.__pwConsole&&window.__pwConsole.show()",
                        null
                    )
                }
            }
        }

        // Collapse the Settings panel to the mini-pill so the WebView console
        // overlay is fully visible.  Panel content is NEVER modified — tapping
        // the pill restores the exact same settings view.
        isMinimized = true
        panelCard?.visibility = View.GONE
        miniPillView?.visibility = View.VISIBLE
    }

    private fun closeConsoleMode() {
        if (isConsoleInPanelTab) {
            isConsoleInPanelTab = false
            setTerminalTabPanelSurface(transparent = false)
            binding.webView.evaluateJavascript(
                "window.__pwConsole&&window.__pwConsole.clearPanelBounds()",
                null
            )
            return
        }
        if (!isConsoleMode) return         // guard against re-entrant calls
        isConsoleMode = false
        binding.webView.evaluateJavascript("window.__pwConsole&&window.__pwConsole.hide()", null)
        // Automatically restore the Settings panel from mini-pill.
        isMinimized = false
        miniPillView?.visibility = View.GONE
        panelCard?.visibility = View.VISIBLE
    }

    private fun openChromiumDevTools() {
        if (devToolsController?.isShowing == true) {
            devToolsController?.close()
            return
        }

        if (isConsoleMode) closeConsoleMode()
        val restoreTerminalConsole =
            activeFilterChip == "terminal" && isConsoleInPanelTab && panelCard?.isShown == true
        if (isConsoleInPanelTab) hideTerminalTabConsole()
        setPageConsoleInstrumentationEnabled(false)

        val controller = WebViewDevToolsController(
            activity = this,
            rootContainer = binding.root as FrameLayout,
            pageContainer = binding.swipeRefresh,
            inspectedWebView = binding.webView,
            onClosed = {
                devToolsController = null
                setPageConsoleInstrumentationEnabled(true)
                if (restoreTerminalConsole && activeFilterChip == "terminal" &&
                    panelCard?.isShown == true && !isFinishing && !isDestroyed
                ) {
                    showTerminalTabConsole()
                }
            }
        )
        devToolsController = controller
        try {
            controller.show()
        } catch (exception: Exception) {
            if (devToolsController === controller) devToolsController = null
            setPageConsoleInstrumentationEnabled(true)
            if (restoreTerminalConsole && activeFilterChip == "terminal" &&
                panelCard?.isShown == true && !isFinishing && !isDestroyed
            ) {
                showTerminalTabConsole()
            }
            Toast.makeText(
                this,
                "Could not open Chromium DevTools: ${exception.localizedMessage ?: "startup failed"}",
                Toast.LENGTH_LONG
            ).show()
        }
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
     * WebView permissions are separate from Android runtime permissions. Sites such
     * as ChatGPT and DeepSeek ask through WebChromeClient, so the request must be
     * held while Android displays its permission dialog and granted afterwards.
     */
    private fun requestWebPermissions(request: PermissionRequest) {
        val allowed = request.resources.filter {
            it == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
        }.toTypedArray()
        if (allowed.isEmpty()) {
            request.deny()
            return
        }

        val required = mutableListOf<String>()
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in allowed &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.RECORD_AUDIO)
        }
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in allowed &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.CAMERA)
        }

        if (required.isEmpty()) {
            request.grant(allowed)
        } else {
            pendingWebPermissionRequest?.deny()
            pendingWebPermissionRequest = request
            pendingWebPermissionResources = allowed
            ActivityCompat.requestPermissions(
                this,
                required.distinct().toTypedArray(),
                WEB_PERMISSION_REQUEST_CODE
            )
        }
    }

    private fun requestGeolocationPermission(
        origin: String,
        callback: GeolocationPermissions.Callback
    ) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            callback.invoke(origin, true, true)
            return
        }
        pendingGeolocationOrigin = origin
        pendingGeolocationCallback = callback
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            GEOLOCATION_PERMISSION_REQUEST_CODE
        )
    }

    /**
     * AI login pages often open a separate window and rely on window.opener to
     * return the authentication result. Keep that child WebView alive and visible
     * inside PW instead of replacing its URL in the parent.
     */
    private fun createAiWebViewPopup(opener: WebView, resultMsg: Message): Boolean {
        if (isFinishing || isDestroyed) return false
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        val popup = WebView(this)
        popup.settings.apply {
            javaScriptEnabled = opener.settings.javaScriptEnabled
            domStorageEnabled = opener.settings.domStorageEnabled
            databaseEnabled = opener.settings.databaseEnabled
            allowFileAccess = false
            allowContentAccess = opener.settings.allowContentAccess
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            useWideViewPort = opener.settings.useWideViewPort
            loadWithOverviewMode = opener.settings.loadWithOverviewMode
            mixedContentMode = opener.settings.mixedContentMode
            userAgentString = opener.settings.userAgentString
            mediaPlaybackRequiresUserGesture = opener.settings.mediaPlaybackRequiresUserGesture
            setSupportZoom(true)
            builtInZoomControls = false
            displayZoomControls = false
        }
        configureWebViewCookies(popup)
        popup.addJavascriptInterface(ErrorReporterInterface("AI sign-in page"), "AndroidErrorReporter")
        popup.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                injectWebErrorHooks(view)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = shouldOverrideAiNavigation(request.url.toString())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                shouldOverrideAiNavigation(url)
        }
        popup.webChromeClient = createAiWebChromeClient()

        val dialog = android.app.Dialog(this)
        dialog.setContentView(popup)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        aiPopupDialogs[popup] = dialog
        dialog.setOnDismissListener {
            aiPopupDialogs.remove(popup)
            popup.stopLoading()
            (popup.parent as? ViewGroup)?.removeView(popup)
            popup.destroy()
        }

        return try {
            dialog.show()
            dialog.window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.WHITE))
                setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            transport.webView = popup
            resultMsg.sendToTarget()
            true
        } catch (_: Exception) {
            if (dialog.isShowing) {
                dialog.dismiss()
            } else {
                aiPopupDialogs.remove(popup)
                (popup.parent as? ViewGroup)?.removeView(popup)
                popup.destroy()
            }
            false
        }
    }

    private fun createAiWebChromeClient(): WebChromeClient =
        object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    runCatching {
                        AppErrorDiagnostics.record(
                            context = applicationContext,
                            category = "WEB_CONSOLE_ERROR",
                            title = "AI WebView JavaScript console error",
                            message = consoleMessage.message(),
                            details = "Line: ${consoleMessage.lineNumber()}",
                            source = consoleMessage.sourceId()
                        )
                    }
                }
                return false
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message
            ): Boolean = createAiWebViewPopup(view, resultMsg)

            override fun onCloseWindow(window: WebView) {
                aiPopupDialogs[window]?.dismiss()
            }

            override fun onJsAlert(
                view: WebView,
                url: String,
                message: String,
                result: JsResult
            ): Boolean {
                result.confirm()
                return true
            }

            override fun onJsConfirm(
                view: WebView,
                url: String,
                message: String,
                result: JsResult
            ): Boolean {
                result.confirm()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                cameraImageUri = null

                val chooserIntent = try {
                    fileChooserParams.createIntent().apply {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                } catch (_: Exception) {
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        type = "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                }

                // Add camera capture when the page accepts images. The chooser
                // still keeps the Android Storage Access Framework as the default.
                if (fileChooserParams.acceptTypes.any { it.isBlank() || it.startsWith("image/") }) {
                    createTempImageFile()?.let { file ->
                        cameraImageUri = androidx.core.content.FileProvider.getUriForFile(
                            this@MainActivity, "${packageName}.fileprovider", file
                        )
                        val cameraIntent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
                            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, cameraImageUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        }
                        chooserIntent.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
                    }
                }

                return try {
                    fileChooserLauncher.launch(Intent.createChooser(chooserIntent, "Choose attachment"))
                    true
                } catch (_: ActivityNotFoundException) {
                    fileChooserCallback = null
                    cameraImageUri = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                requestWebPermissions(request)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                requestGeolocationPermission(origin, callback)
            }
        }

    /**
     * Re-run the active AI page from scratch when a provider exposed a button
     * before its streamed code block was complete. A reload is deliberate here:
     * it clears the provider's partially-rendered DOM instead of reusing stale
     * text and lets the detector observe the complete response again.
     */
    private fun refetchActiveAiCodeBlocks() {
        val active = activeAiWebViewOrNull()
        if (active == null) {
            Toast.makeText(this, "AI page is not ready yet", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Refreshing the complete response…", Toast.LENGTH_SHORT).show()
        active.stopLoading()
        active.reload()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            WEB_PERMISSION_REQUEST_CODE -> {
                val request = pendingWebPermissionRequest
                val resources = pendingWebPermissionResources
                pendingWebPermissionRequest = null
                pendingWebPermissionResources = emptyArray()
                if (request != null) {
                    val audioOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    val cameraOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    val granted = resources.filter {
                        (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && audioOk) ||
                            (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && cameraOk)
                    }.toTypedArray()
                    if (granted.isNotEmpty()) request.grant(granted) else request.deny()
                }
            }
            GEOLOCATION_PERMISSION_REQUEST_CODE -> {
                val origin = pendingGeolocationOrigin
                val callback = pendingGeolocationCallback
                pendingGeolocationOrigin = null
                pendingGeolocationCallback = null
                if (origin != null && callback != null) {
                    callback.invoke(
                        origin,
                        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                            PackageManager.PERMISSION_GRANTED,
                        true
                    )
                }
            }
        }
    }

    /** Load a text asset from app/src/main/assets/ */
    private fun loadAsset(name: String): String? = try {
        assets.open(name).bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        android.util.Log.e("MainActivity", "loadAsset($name) failed: ${e.message}")
        null
    }

    private fun injectWebErrorHooks(view: WebView) {
        view.evaluateJavascript(
            """
            (function(){
              if(window.__pwErrorHooksV1 || !window.AndroidErrorReporter) return;
              window.__pwErrorHooksV1 = true;
              function report(kind, message, details, source) {
                try {
                  window.AndroidErrorReporter.report(
                    String(kind || 'Web page error'),
                    String(message || 'Unspecified page error'),
                    String(details || ''),
                    String(source || location.href || '')
                  );
                } catch (_) {}
              }
              window.addEventListener('error', function(event) {
                var target = event && event.target;
                if(target && target !== window) {
                  var resource = target.src || target.href;
                  if(resource) report(
                    'Web resource failure',
                    'Failed to load ' + (target.tagName || 'resource'),
                    '',
                    resource
                  );
                  return;
                }
                var error = event && event.error;
                var message = event && event.message || (error && error.toString()) || 'JavaScript exception';
                var source = event && event.filename || location.href;
                if(event && event.lineno) source += ':' + event.lineno;
                report('JavaScript exception', message, error && error.stack || '', source);
              }, true);
              window.addEventListener('unhandledrejection', function(event) {
                var reason = event && event.reason;
                var message = reason && reason.message ? reason.message : String(reason || 'Unhandled promise rejection');
                report('Unhandled promise rejection', message, reason && reason.stack || '', location.href);
              });
            })();
            """.trimIndent(),
            null
        )
    }

    inner class ErrorReporterInterface(private val surface: String) {
        @JavascriptInterface
        fun report(kind: String, message: String, details: String, source: String) {
            runCatching {
                val title = "$surface · ${kind.take(100)}"
                val category = when {
                    kind.contains("resource", ignoreCase = true) -> "WEB_RESOURCE_ERROR"
                    kind.contains("rejection", ignoreCase = true) -> "WEB_PROMISE_REJECTION"
                    else -> "WEB_JS_ERROR"
                }
                AppErrorDiagnostics.record(
                    context = applicationContext,
                    category = category,
                    title = title,
                    message = message,
                    details = details,
                    source = source
                )
            }
        }
    }

    private fun injectConsoleHooks(view: WebView) {
        if (view === binding.webView) lastTerminalBoundsCommand = null
        val js = loadAsset("pw_console.js")
        if (js != null) {
            view.evaluateJavascript(js) {
                if (view === binding.webView && devToolsController?.isShowing == true) {
                    setPageConsoleInstrumentationEnabled(false)
                }
            }
        } else {
            // Fallback: lightweight bridge-only hooks if asset is missing
            view.evaluateJavascript("""
                (function(){
                    if(window.__pwConsoleHooked) return;
                    window.__pwConsoleHooked = true;
                    var names = ['log','warn','error','info','debug'];
                    var originals = {};
                    var nativeMethods = {};
                    var wrappers = {};
                    var enabled = false;
                    function errorListener(e){
                        try{ AndroidConsole.log('error', (e.message||'Script error')+(e.filename?' @ '+e.filename+(e.lineno?':'+e.lineno:''):'')); }catch(ex){}
                    }
                    function rejectionListener(e){
                        try{
                            var msg = e.reason instanceof Error ? e.reason.toString() : 'Unhandled Promise: '+String(e.reason||'Unknown');
                            AndroidConsole.log('error', msg);
                        }catch(ex){}
                    }
                    function enable(){
                      if(enabled) return;
                      names.forEach(function(m){
                        nativeMethods[m] = console[m];
                        originals[m] = console[m] ? console[m].bind(console) : function(){};
                        wrappers[m] = function(){
                            var args = Array.prototype.slice.call(arguments);
                            var msg = args.map(function(a){
                                try {
                                    if(a instanceof Error) return a.toString();
                                    if(typeof a==='object'&&a!==null){ try{return JSON.stringify(a,null,2);}catch(e){return String(a);} }
                                    return String(a);
                                } catch(e){ return '[Unserializable]'; }
                            }).join(' ');
                            try{ AndroidConsole.log(m, msg); }catch(ex){}
                            originals[m].apply(console, arguments);
                        };
                        console[m] = wrappers[m];
                      });
                      window.addEventListener('error', errorListener);
                      window.addEventListener('unhandledrejection', rejectionListener);
                      enabled = true;
                    }
                    function disable(){
                      if(!enabled) return;
                      names.forEach(function(m){
                        try{ if(console[m]===wrappers[m]) console[m]=nativeMethods[m]; }catch(e){}
                      });
                      window.removeEventListener('error', errorListener);
                      window.removeEventListener('unhandledrejection', rejectionListener);
                      enabled = false;
                    }
                    window.__pwConsoleHookControl = {
                      setEnabled:function(value){ if(value) enable(); else disable(); }
                    };
                    enable();
                })();
            """.trimIndent()) {
                if (view === binding.webView && devToolsController?.isShowing == true) {
                    setPageConsoleInstrumentationEnabled(false)
                }
            }
        }
    }

    private fun setPageConsoleInstrumentationEnabled(enabled: Boolean) {
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        binding.webView.evaluateJavascript(
            "(function(){var c=window.__pwConsole;" +
                "if(c&&typeof c.setInstrumentationEnabled==='function')" +
                "c.setInstrumentationEnabled($enabled);" +
                "var f=window.__pwConsoleHookControl;" +
                "if(f&&typeof f.setEnabled==='function')f.setEnabled($enabled);})();",
            null
        )
    }

    /**
     * Installs one page-local playback controller. It watches for videos added
     * by SPA players, reapplies the saved rate on metadata/play, and exposes a
     * setter used by the slider so changes take effect immediately.
     */
    private fun injectPlaybackRate(view: WebView) {
        val rate = videoPlaybackRate.coerceIn(0.25f, 5.0f)
        view.evaluateJavascript(
            """
            (function(r){
              'use strict';
              window.__pwPlaybackRate = r;
              if(window.__pwSetPlaybackRate){
                window.__pwSetPlaybackRate(r);
                return;
              }
              function apply(v){
                try {
                  if(!v || !isFinite(r) || r <= 0) return;
                  if(Math.abs(v.playbackRate-r) > 0.001) v.playbackRate = r;
                } catch(_){}
              }
              function applyAll(){
                try { document.querySelectorAll('video').forEach(apply); } catch(_){}
                try {
                  document.querySelectorAll('.video-js').forEach(function(el){
                    if(window.videojs){
                      try { videojs(el).playbackRate(r); } catch(_){}
                    }
                  });
                } catch(_){}
              }
              window.__pwSetPlaybackRate = function(next){
                r = Math.max(0.25, Math.min(5, Number(next)||1));
                window.__pwPlaybackRate = r;
                applyAll();
              };
              if(window.__pwPlaybackRateControllerInstalled){ applyAll(); return; }
              window.__pwPlaybackRateControllerInstalled = true;
              var seen = new WeakSet();
              function watch(v){
                if(!v || seen.has(v)) return;
                seen.add(v);
                apply(v);
                ['loadedmetadata','durationchange','canplay','play','playing','emptied'].forEach(function(name){
                  v.addEventListener(name,function(){ apply(v); }, true);
                });
              }
              function scan(){
                try { document.querySelectorAll('video').forEach(watch); } catch(_){}
                applyAll();
              }
              scan();
              new MutationObserver(scan).observe(document.documentElement || document.body,{
                childList:true, subtree:true
              });
              setInterval(scan, 1200);
            })($rate);
            """.trimIndent(),
            null
        )
    }

    /**
     * Watches the page and SPA-created subtrees for native video elements.
     * The floating annotation control is owned by Android so it remains above
     * both normal WebView playback and HTML fullscreen video.
     */
    private fun injectVideoDetection(view: WebView) {
        view.evaluateJavascript(
            """
            (function(){
              function videos(){
                try { return Array.prototype.slice.call(document.querySelectorAll('video')); }
                catch(_) { return []; }
              }
              function displayedArea(v){
                try {
                  var r=v.getBoundingClientRect();
                  if(r.width>0&&r.height>0) return r.width*r.height;
                } catch(_){}
                return 0;
              }
              function activeVideo(all){
                all=all||videos();
                var playing=all.filter(function(v){return !v.paused&&!v.ended;});
                playing.sort(function(a,b){return displayedArea(b)-displayedArea(a);});
                if(playing.length) return playing[0];
                all.sort(function(a,b){return displayedArea(b)-displayedArea(a);});
                return all[0]||null;
              }
              function isYoutubeHost(){
                var host=(window.location.hostname||'').toLowerCase();
                return host==='youtube.com'||/\.youtube\.com$/.test(host)||
                  host==='youtube-nocookie.com'||/\.youtube-nocookie\.com$/.test(host);
              }
              function setYoutubePipKeepPlaying(enabled){
                if(!isYoutubeHost()) return;
                window.__pwPipKeepPlaying=!!enabled;
                var saved=window.__pwPipVisibilityDescriptors;
                if(enabled){
                  if(!saved){
                    saved={
                      hiddenDescriptor:Object.getOwnPropertyDescriptor(document,'hidden'),
                      visibilityDescriptor:Object.getOwnPropertyDescriptor(document,'visibilityState'),
                      hiddenValue:document.hidden,
                      visibilityValue:document.visibilityState
                    };
                    window.__pwPipVisibilityDescriptors=saved;
                  }
                  try {
                    Object.defineProperty(document,'hidden',{
                      configurable:true,
                      get:function(){
                        if(window.__pwPipKeepPlaying) return false;
                        return saved.hiddenDescriptor&&saved.hiddenDescriptor.get
                          ? saved.hiddenDescriptor.get.call(document) : saved.hiddenValue;
                      }
                    });
                  } catch(_){}
                  try {
                    Object.defineProperty(document,'visibilityState',{
                      configurable:true,
                      get:function(){
                        if(window.__pwPipKeepPlaying) return 'visible';
                        return saved.visibilityDescriptor&&saved.visibilityDescriptor.get
                          ? saved.visibilityDescriptor.get.call(document) : saved.visibilityValue;
                      }
                    });
                  } catch(_){}
                } else if(saved){
                  try {
                    if(saved.hiddenDescriptor) Object.defineProperty(document,'hidden',saved.hiddenDescriptor);
                    else delete document.hidden;
                  } catch(_){}
                  try {
                    if(saved.visibilityDescriptor) {
                      Object.defineProperty(document,'visibilityState',saved.visibilityDescriptor);
                    } else {
                      delete document.visibilityState;
                    }
                  } catch(_){}
                  window.__pwPipVisibilityDescriptors=null;
                }
              }
              if(!window.__pwPipVisibilityGuardInstalled){
                window.__pwPipVisibilityGuardInstalled=true;
                window.addEventListener('visibilitychange',function(event){
                  if(window.__pwPipKeepPlaying&&event&&event.stopImmediatePropagation){
                    event.stopImmediatePropagation();
                  }
                },true);
              }
              function restorePipPresentation(){
                var saved=window.__pwPipPresentationState;
                if(!saved) return true;
                setYoutubePipKeepPlaying(false);
                try {
                  if(saved.style&&saved.style.parentNode) saved.style.parentNode.removeChild(saved.style);
                  saved.nodes.forEach(function(item){
                    if(!item.el) return;
                    if(item.style===null) item.el.removeAttribute('style');
                    else item.el.setAttribute('style',item.style);
                    if(item.className===null) item.el.removeAttribute('class');
                    else item.el.setAttribute('class',item.className);
                  });
                } catch(_){}
                window.__pwPipPresentationState=null;
                return true;
              }
              window.__pwSetPipPresentation=function(enabled){
                if(!enabled){
                  setYoutubePipKeepPlaying(false);
                  return restorePipPresentation();
                }
                if(window.__pwPipPresentationState) return true;
                var v=activeVideo();
                if(!v||!document.body||!document.documentElement) return false;
                setYoutubePipKeepPlaying(!v.paused&&!v.ended);

                var nodes=[];
                var seen=[];
                var el=v;
                while(el&&el.nodeType===1&&nodes.length<64&&seen.indexOf(el)<0){
                  seen.push(el);
                  nodes.push({el:el,style:el.getAttribute('style'),className:el.getAttribute('class')});
                  el.classList.add('__pw_pip_path');
                  if(el!==v){
                    ['overflow','transform','filter','perspective','contain','clip-path','mask','will-change']
                      .forEach(function(name){
                        var value=name==='overflow'?'visible':
                          (name==='will-change'?'auto':'none');
                        el.style.setProperty(name,value,'important');
                      });
                  }
                  if(el===document.documentElement) break;
                  var root=el.getRootNode?el.getRootNode():null;
                  el=el.parentElement||(root&&root.host)||null;
                }
                if(seen.indexOf(document.body)<0){
                  nodes.push({el:document.body,style:document.body.getAttribute('style'),
                    className:document.body.getAttribute('class')});
                  document.body.classList.add('__pw_pip_path');
                }
                if(seen.indexOf(document.documentElement)<0){
                  nodes.push({el:document.documentElement,
                    style:document.documentElement.getAttribute('style'),
                    className:document.documentElement.getAttribute('class')});
                  document.documentElement.classList.add('__pw_pip_path');
                }
                v.classList.add('__pw_pip_video');

                var style=document.createElement('style');
                style.setAttribute('data-pw-pip-presentation','true');
                style.textContent=
                  'html,body{width:100vw!important;height:100vh!important;margin:0!important;' +
                  'padding:0!important;overflow:hidden!important;background:#000!important}' +
                  'body *{visibility:hidden!important}' +
                  '.__pw_pip_path,.__pw_pip_video{visibility:visible!important}' +
                  'video.__pw_pip_video{display:block!important;position:fixed!important;' +
                  'inset:0!important;width:100vw!important;height:100vh!important;' +
                  'min-width:0!important;min-height:0!important;max-width:none!important;' +
                  'max-height:none!important;margin:0!important;padding:0!important;' +
                  'object-fit:contain!important;background:#000!important;' +
                  'z-index:2147483647!important}';
                (document.head||document.documentElement).appendChild(style);
                window.__pwPipPresentationState={style:style,nodes:nodes};
                return true;
              };
              window.__pwControlPipVideo=function(command){
                var v=activeVideo();
                if(!v) return false;
                try {
                  if(command==='toggle'){
                    if(v.paused||v.ended){
                      setYoutubePipKeepPlaying(true);
                      if(v.ended) v.currentTime=0;
                      var result=v.play();
                      if(result&&result.catch) result.catch(function(){});
                    } else {
                      setYoutubePipKeepPlaying(false);
                      v.pause();
                    }
                    return true;
                  }
                  if(command==='resume'){
                    setYoutubePipKeepPlaying(true);
                    if(v.paused&&!v.ended){
                      var resumeResult=v.play();
                      if(resumeResult&&resumeResult.catch) resumeResult.catch(function(){});
                    }
                    return true;
                  }
                  var delta=command==='back'?-10:(command==='forward'?10:0);
                  if(delta===0) return false;
                  var lower=0;
                  var upper=isFinite(v.duration)?v.duration:Infinity;
                  try {
                    if(v.seekable&&v.seekable.length){
                      lower=v.seekable.start(0);
                      upper=v.seekable.end(v.seekable.length-1);
                    }
                  } catch(_){}
                  v.currentTime=Math.max(lower,Math.min(upper,v.currentTime+delta));
                  return true;
                } catch(_){
                  return false;
                }
              };
              var lastPlaybackState=null;
              var lastBoundsKey=null;
              function reportBounds(v){
                if(arguments.length===0) v=activeVideo();
                if(!v) {
                  if(lastBoundsKey==='none') return;
                  lastBoundsKey='none';
                  try { AndroidConsole.onVideoBounds(0,0,0,0,false,0,0); } catch(_){}
                  return;
                }
                var r=v.getBoundingClientRect();
                var playing=!v.paused&&!v.ended;
                var key=[
                  Math.round(r.left),Math.round(r.top),
                  Math.round(r.width),Math.round(r.height),
                  playing?1:0,Number(v.videoWidth)||0,Number(v.videoHeight)||0
                ].join(':');
                if(key===lastBoundsKey) return;
                lastBoundsKey=key;
                try {
                  AndroidConsole.onVideoBounds(
                    Number(r.left)||0, Number(r.top)||0,
                    Number(r.width)||0, Number(r.height)||0,
                    playing,
                    Number(v.videoWidth)||0, Number(v.videoHeight)||0
                  );
                } catch(_){}
              }
              function reportPlayback(v){
                if(arguments.length===0) v=activeVideo();
                var playing=!!v&&!v.paused&&!v.ended;
                if(playing===lastPlaybackState) return;
                lastPlaybackState=playing;
                try { AndroidConsole.onVideoPlaybackState(playing); } catch(_){}
              }
              function watch(v){
                if(!v || v.__pwAnnotationPlaybackWatched) return;
                try {
                  Object.defineProperty(v,'__pwAnnotationPlaybackWatched',{value:true});
                } catch(_) { return; }
                ['play','playing','pause','ended','emptied','loadedmetadata'].forEach(function(name){
                  v.addEventListener(name,function(){
                    var current=activeVideo();
                    reportPlayback(current);
                    reportBounds(current);
                  },true);
                });
              }
              if(window.__pwVideoDetectionInstalled) {
                var existing=videos();
                existing.forEach(watch);
                try { AndroidConsole.onVideoDetected(existing.length>0); } catch(_){}
                reportPlayback(activeVideo(existing));
                reportBounds(activeVideo(existing));
                return;
              }
              window.__pwVideoDetectionInstalled = true;
              var last = null;
              function report(){
                var all=videos();
                all.forEach(watch);
                var found=all.length>0;
                var current=activeVideo(all);
                if(found === last) {
                  reportPlayback(current);
                  reportBounds(current);
                  return;
                }
                last = found;
                try { AndroidConsole.onVideoDetected(found); } catch(_){}
                reportPlayback(current);
                reportBounds(current);
              }
              var reportTimer=0;
              function scheduleReport(){
                if(reportTimer) return;
                reportTimer=setTimeout(function(){
                  reportTimer=0;
                  report();
                },250);
              }
              report();
              try {
                new MutationObserver(scheduleReport).observe(
                  document.documentElement || document.body,
                  {childList:true, subtree:true}
                );
              } catch(_){}
              try { document.addEventListener('scroll', scheduleReport, true); } catch(_){}
              try { window.addEventListener('resize', scheduleReport, true); } catch(_){}
              setInterval(function(){
                if(!document.hidden) report();
              },1500);
            })();
            """.trimIndent(),
            null
        )
    }

    private fun isPictureInPictureSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun setupPipButton() {
        val root = binding.root as? FrameLayout ?: return
        val size = (48f * resources.displayMetrics.density + 0.5f).toInt()
        pipButton = ImageButton(this).apply {
            contentDescription = "Play video in Picture-in-Picture"
            setImageResource(R.drawable.ic_picture_in_picture)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(size / 4, size / 4, size / 4, size / 4)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E61B2340"))
                setStroke(
                    (1.5f * resources.displayMetrics.density + 0.5f).toInt(),
                    Color.parseColor("#57E6D6")
                )
            }
            elevation = 64f * resources.displayMetrics.density
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener { enterVideoPictureInPicture(showMessage = true) }
        }
        root.addView(
            pipButton,
            FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.LEFT)
        )
    }

    /**
     * Clips the current video to the app window, then anchors the PiP button
     * inside its upper-right corner. The final button position is clamped to
     * the app's visible bounds so it cannot end up beyond an edge.
     */
    private fun updatePipButtonPosition() {
        if (!::binding.isInitialized) return

        val root = binding.root as? FrameLayout ?: return
        val button = pipButton ?: return
        val params = button.layoutParams as? FrameLayout.LayoutParams
        val density = resources.displayMetrics.density
        val buttonSize = (48f * density + 0.5f).toInt()
        val edgeInset = (8f * density + 0.5f).toInt()

        val videoRect = videoRectInRoot()
        val shouldShow = pipFeatureEnabled &&
            isPictureInPictureSupported() &&
            videoPlaybackActive &&
            !inPictureInPictureMode &&
            videoRect != null &&
            root.width >= buttonSize &&
            root.height >= buttonSize

        if (shouldShow && videoRect != null && params != null) {
            val left = (videoRect.right - buttonSize - edgeInset)
                .coerceAtLeast(videoRect.left)
                .coerceAtMost((root.width - buttonSize).coerceAtLeast(0))
            val top = (videoRect.top + edgeInset)
                .coerceAtMost((root.height - buttonSize).coerceAtLeast(0))
                .coerceAtLeast(0)
            if (params.leftMargin != left || params.topMargin != top ||
                params.width != buttonSize || params.height != buttonSize
            ) {
                params.width = buttonSize
                params.height = buttonSize
                params.leftMargin = left
                params.topMargin = top
                button.layoutParams = params
            }
            button.visibility = View.VISIBLE
            button.bringToFront()
        } else {
            button.visibility = View.GONE
        }

        updatePictureInPictureParams(videoRect)
    }

    /** Video bounds in root-local pixels, clipped to the currently visible content. */
    private fun videoRectInRoot(): Rect? {
        if (!::binding.isInitialized) return null
        val root = binding.root as? FrameLayout ?: return null
        if (root.width <= 0 || root.height <= 0) return null

        if (binding.fullscreenContainer.visibility == View.VISIBLE) {
            return Rect(0, 0, root.width, root.height)
        }

        val bounds = detectedVideoBounds ?: return null
        val webView = binding.webView
        val webLocation = IntArray(2)
        val rootLocation = IntArray(2)
        webView.getLocationInWindow(webLocation)
        root.getLocationInWindow(rootLocation)
        val scale = webView.scale.takeIf { it > 0f } ?: 1f
        val left = webLocation[0] - rootLocation[0] + bounds.left * scale
        val top = webLocation[1] - rootLocation[1] + bounds.top * scale
        val right = left + bounds.width * scale
        val bottom = top + bounds.height * scale
        val rect = Rect(
            kotlin.math.floor(left.toDouble()).toInt(),
            kotlin.math.floor(top.toDouble()).toInt(),
            kotlin.math.ceil(right.toDouble()).toInt(),
            kotlin.math.ceil(bottom.toDouble()).toInt()
        )
        return rect.takeIf { it.intersect(0, 0, root.width, root.height) }
    }

    private fun updatePictureInPictureParams(
        videoRect: Rect?,
        allowUpdateWhileInPictureInPicture: Boolean = false
    ) {
        if (!isPictureInPictureSupported() ||
            (inPictureInPictureMode && !allowUpdateWhileInPictureInPicture)
        ) return
        try {
            val builder = android.app.PictureInPictureParams.Builder()
            if (!inPictureInPictureMode &&
                videoRect != null && videoRect.width() > 0 && videoRect.height() > 0
            ) {
                val rootLocation = IntArray(2)
                binding.root.getLocationOnScreen(rootLocation)
                val screenRect = Rect(videoRect).apply {
                    offset(rootLocation[0], rootLocation[1])
                }
                builder.setSourceRectHint(screenRect)
            }

            val aspectWidth = videoIntrinsicWidth.takeIf { it > 0 }
                ?: videoRect?.width()?.takeIf { it > 0 }
            val aspectHeight = videoIntrinsicHeight.takeIf { it > 0 }
                ?: videoRect?.height()?.takeIf { it > 0 }
            if (aspectWidth != null && aspectHeight != null) {
                val ratio = aspectWidth.toFloat() / aspectHeight.toFloat()
                if (ratio in 0.42f..2.39f) {
                    builder.setAspectRatio(Rational(aspectWidth, aspectHeight))
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setActions(createPipActions())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(pipFeatureEnabled && videoPlaybackActive)
            }
            setPictureInPictureParams(builder.build())
        } catch (_: IllegalArgumentException) {
            // Keep PiP available even if a page briefly reports unusable bounds.
        } catch (_: RuntimeException) {
            // Device firmware can reject PiP parameter updates while transitioning.
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun createPipActions(): List<RemoteAction> {
        fun action(
            action: String,
            requestCode: Int,
            title: String,
            iconResource: Int
        ): RemoteAction {
            val intent = Intent(this, PipActionReceiver::class.java)
                .setAction(action)
                .setPackage(packageName)
            val mutabilityFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else {
                0
            }
            val pendingIntent = PendingIntent.getBroadcast(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutabilityFlag
            )
            return RemoteAction(
                Icon.createWithResource(this, iconResource),
                title,
                title,
                pendingIntent
            ).apply { isEnabled = true }
        }

        return listOf(
            action(
                ACTION_PIP_SEEK_BACK,
                3101,
                "Seek back 10 seconds",
                R.drawable.ic_pip_rewind_10
            ),
            action(
                ACTION_PIP_TOGGLE,
                3102,
                if (videoPlaybackActive) "Pause video" else "Play video",
                if (videoPlaybackActive) R.drawable.ic_pip_pause else R.drawable.ic_pip_play
            ),
            action(
                ACTION_PIP_SEEK_FORWARD,
                3103,
                "Seek forward 10 seconds",
                R.drawable.ic_pip_forward_10
            )
        )
    }

    private fun handlePipAction(action: String?) {
        if (!::binding.isInitialized || !inPictureInPictureMode || isFinishing || isDestroyed) return
        val command = when (action) {
            ACTION_PIP_TOGGLE -> "toggle"
            ACTION_PIP_SEEK_BACK -> "back"
            ACTION_PIP_SEEK_FORWARD -> "forward"
            else -> return
        }

        if (command == "toggle") {
            val shouldPlay = !videoPlaybackActive
            pipResumeRunnable?.let { binding.webView.removeCallbacks(it) }
            pipResumeRunnable = null
            pipWasPlayingAtEntry = shouldPlay
            if (shouldPlay && isYouTubePage()) {
                scheduleYouTubePipKeepAlive(delayMs = 300L)
            }
        }
        runPipVideoCommand(command)
    }

    private fun runPipVideoCommand(command: String) {
        if (!::binding.isInitialized) return
        val safeCommand = when (command) {
            "toggle", "resume", "back", "forward" -> command
            else -> return
        }
        binding.webView.evaluateJavascript(
            "(function(){try{return !!(window.__pwControlPipVideo && " +
                "window.__pwControlPipVideo('$safeCommand'));}catch(_){return false;}})();",
            null
        )
    }

    private fun schedulePipResumeAfterEntry() {
        if (!pipWasPlayingAtEntry) return
        if (isYouTubePage()) {
            scheduleYouTubePipKeepAlive(delayMs = 400L)
            return
        }
        pipResumeRunnable?.let { binding.webView.removeCallbacks(it) }
        val resume = Runnable {
            pipResumeRunnable = null
            if (inPictureInPictureMode && pipWasPlayingAtEntry) {
                runPipVideoCommand("resume")
            }
        }
        pipResumeRunnable = resume
        binding.webView.postDelayed(resume, 400L)
    }

    private fun scheduleYouTubePipKeepAlive(delayMs: Long) {
        pipResumeRunnable?.let { binding.webView.removeCallbacks(it) }
        val retry = Runnable {
            pipResumeRunnable = null
            if (!inPictureInPictureMode || !pipWasPlayingAtEntry || !isYouTubePage()) return@Runnable
            runPipVideoCommand("resume")
            scheduleYouTubePipKeepAlive(delayMs = 900L)
        }
        pipResumeRunnable = retry
        binding.webView.postDelayed(retry, delayMs)
    }

    private fun isYouTubePage(): Boolean {
        if (!::binding.isInitialized) return false
        val host = runCatching { Uri.parse(binding.webView.url).host?.lowercase(Locale.US) }
            .getOrNull()
            ?: return false
        return host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    private fun enterVideoPictureInPicture(showMessage: Boolean) {
        if (!isPictureInPictureSupported()) {
            if (showMessage) {
                Toast.makeText(this, "Picture-in-Picture is not supported on this device", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (!videoPlaybackActive) {
            if (showMessage) {
                Toast.makeText(this, "Start playing a video first", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val videoRect = videoRectInRoot()
        try {
            pipWasPlayingAtEntry = videoPlaybackActive
            updatePictureInPictureParams(videoRect)
            @Suppress("DEPRECATION")
            val entered = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                enterPictureInPictureMode()
                true
            } else {
                false
            }
            if (!entered && showMessage) {
                Toast.makeText(this, "Could not start Picture-in-Picture", Toast.LENGTH_SHORT).show()
            }
        } catch (_: RuntimeException) {
            if (showMessage) {
                Toast.makeText(this, "Could not start Picture-in-Picture", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setPipVideoOnlyPresentation(enabled: Boolean) {
        if (!::binding.isInitialized) return
        val enabledLiteral = if (enabled) "true" else "false"
        binding.webView.evaluateJavascript(
            "(function(){try{return !!(window.__pwSetPipPresentation && " +
                "window.__pwSetPipPresentation($enabledLiteral));}catch(_){return false;}})();",
            null
        )
    }

    private fun installBlobDocumentStartHook(view: WebView) {
        if (blobDocumentStartScriptHandler != null ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return

        runCatching {
            blobDocumentStartScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                view,
                blobHooksScript(),
                setOf("*")
            )
        }.onFailure { error ->
            android.util.Log.w("PWDownload", "Could not install early blob download hooks", error)
        }
    }

    private fun injectBlobHooks(view: WebView) {
        view.evaluateJavascript(blobHooksScript(), null)
    }

    private fun blobHooksScript(): String = """
            (function(){
                if(window.__pwBlobHookInstalled) return;
                window.__pwBlobHookInstalled = true;

                function transferError(id, name, message){
                    try { AndroidDownload.failBlobDownload(id, name, String(message||'Blob transfer failed')); }
                    catch(_) {}
                }

                window.__pwTransferBlob = function(blob, name, type, id){
                    try {
                        if(!AndroidDownload.beginBlobDownload(id, name, type||'')){
                            transferError(id, name, 'Could not create a temporary download file');
                            return;
                        }
                        var offset = 0;
                        var chunkSize = 262144;
                        function next(){
                            if(offset >= blob.size){
                                if(!AndroidDownload.finishBlobDownload(id))
                                    transferError(id, name, 'Could not finish writing the blob file');
                                return;
                            }
                            var part = blob.slice(offset, Math.min(offset + chunkSize, blob.size));
                            var reader = new FileReader();
                            reader.onload = function(){
                                var encoded = reader.result ? reader.result.split(',')[1] : '';
                                if(!encoded){
                                    transferError(id, name, 'Could not read a blob file segment');
                                    return;
                                }
                                if(!AndroidDownload.appendBlobChunk(id, encoded)){
                                    transferError(id, name, 'Could not save a blob file segment');
                                    return;
                                }
                                offset += part.size;
                                next();
                            };
                            reader.onerror = function(){
                                transferError(id, name, 'FileReader error while reading a blob segment');
                            };
                            reader.readAsDataURL(part);
                        }
                        next();
                    } catch(error) {
                        transferError(id, name, error && error.message || error);
                    }
                };

                var _create = URL.createObjectURL.bind(URL);
                var store   = {};
                window.__blobStore = store;

                function rememberBlob(url, blob, type){
                    if(!url || !blob) return;
                    var entry = { blob: blob, type: type||blob.type||'', ready: true };
                    store[url] = entry;
                    entry.cleanupTimer = setTimeout(function(){
                        if(store[url] === entry) delete store[url];
                    }, 120000);
                    var urls = Object.keys(store);
                    while(urls.length > 32){
                        var oldest = urls.shift();
                        if(oldest !== url) delete store[oldest];
                    }
                }

                function deferBlobRelease(url){
                    var entry = store[url];
                    if(!entry) return;
                    clearTimeout(entry.cleanupTimer);
                    entry.cleanupTimer = setTimeout(function(){
                        if(store[url] === entry) delete store[url];
                    }, 120000);
                }

                function relayBlobMessage(message){
                    try {
                        if(window.top && window.top !== window)
                            window.top.postMessage(message, '*');
                    } catch(_) {}
                }

                window.addEventListener('message', function(event){
                    var message = event.data;
                    if(!message || message.__pwDownloadBlob !== true ||
                       typeof message.url !== 'string' || !message.url.startsWith('blob:')) return;
                    if(message.action === 'created' && message.blob instanceof Blob){
                        rememberBlob(message.url, message.blob, message.type||'');
                    } else if(message.action === 'revoked'){
                        deferBlobRelease(message.url);
                    }
                }, false);

                URL.createObjectURL = function(obj){
                    var url = _create(obj);
                    if(obj instanceof Blob){
                        rememberBlob(url, obj, obj.type);
                        relayBlobMessage({
                            __pwDownloadBlob: true,
                            action: 'created',
                            url: url,
                            blob: obj,
                            type: obj.type||''
                        });
                    }
                    return url;
                };
                var _revoke = URL.revokeObjectURL.bind(URL);
                URL.revokeObjectURL = function(url){
                    deferBlobRelease(url);
                    relayBlobMessage({
                        __pwDownloadBlob: true,
                        action: 'revoked',
                        url: url
                    });
                    return _revoke(url);
                };

                function handleDownloadAnchor(a){
                    if(!a) return false;
                    var href = a.getAttribute('href') || '';
                    if(href.slice(0,5).toLowerCase() === 'data:'){
                        if(!a.hasAttribute('download')) return false;
                        var dataName = (a.getAttribute('download') || '').trim() || 'download';
                        AndroidDownload.receiveDataUrl(href, dataName, a.type || '');
                        return true;
                    }
                    if(!href.startsWith('blob:')) return false;
                    if(!a.hasAttribute('download') && a.target !== '_blank') return false;

                    try { AndroidDownload.markBlobDownloadHandled(href); } catch(_) {}
                    var fname = (a.getAttribute('download') || '').trim() || href.split('/').pop() || 'download';
                    var mhint = a.type || '';
                    var dlId  = AndroidDownload.newBlobDownloadId();

                    function send(blob, type){
                        window.__pwTransferBlob(blob, fname, type||mhint, dlId);
                    }
                    function sendErr(msg){
                        transferError(dlId, fname, msg);
                    }

                    var entry = store[href];
                    if(entry && entry.blob){
                        send(entry.blob, entry.type);
                        return;
                    }

                    fetch(href)
                        .then(function(r){
                            if(!r.ok) throw new Error('HTTP '+r.status);
                            return r.blob();
                        })
                        .then(function(blob){ send(blob, blob.type); })
                        .catch(function(){
                            entry = store[href];
                            if(entry && entry.blob){
                                send(entry.blob, entry.type);
                                return;
                            }
                            sendErr('fetch failed and blob store empty');
                        });
                    return true;
                }

                document.addEventListener('click', function(e){
                    var a = e.target;
                    while(a && a.nodeName !== 'A') a = a.parentElement;
                    if(!handleDownloadAnchor(a)) return;
                    e.preventDefault();
                    e.stopImmediatePropagation();
                }, true);

                var nativeAnchorClick = HTMLAnchorElement.prototype.click;
                HTMLAnchorElement.prototype.click = function(){
                    if(handleDownloadAnchor(this)) return;
                    return nativeAnchorClick.apply(this, arguments);
                };
            })();
        """.trimIndent()

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onBackPressed() {
        when {
            devToolsController?.isShowing == true -> devToolsController?.close()
            binding.fullscreenContainer.visibility == View.VISIBLE -> { /* onHideCustomView handles it */ }
            binding.webView.canGoBack() -> binding.webView.goBack()
            else -> super.onBackPressed()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        devToolsController?.onConfigurationChanged()
    }

    private fun startGlobalAnnotationOverlay(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            pendingGlobalAnnotationStart = true
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            Toast.makeText(
                this,
                "Allow Display over other apps, then return to PW",
                Toast.LENGTH_LONG
            ).show()
            return false
        }
        pendingGlobalAnnotationStart = false
        ContextCompat.startForegroundService(
            this,
            Intent(this, AnnotationOverlayService::class.java).apply {
                action = AnnotationOverlayService.ACTION_START
            }
        )
        Toast.makeText(this, "Global annotation enabled", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun stopGlobalAnnotationOverlay() {
        pendingGlobalAnnotationStart = false
        stopService(Intent(this, AnnotationOverlayService::class.java))
        Toast.makeText(this, "Global annotation disabled", Toast.LENGTH_SHORT).show()
    }

    private fun startGlobalCalculatorOverlay(showToast: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            pendingGlobalCalculatorStart = true
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            if (showToast) {
                Toast.makeText(
                    this,
                    "Allow Display over other apps, then return to PW",
                    Toast.LENGTH_LONG
                ).show()
            }
            return false
        }
        pendingGlobalCalculatorStart = false
        ContextCompat.startForegroundService(
            this,
            Intent(this, CalculatorOverlayService::class.java).apply {
                action = CalculatorOverlayService.ACTION_START
            }
        )
        if (showToast) {
            Toast.makeText(this, "Global calculator enabled", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun stopGlobalCalculatorOverlay() {
        pendingGlobalCalculatorStart = false
        stopService(
            Intent(this, CalculatorOverlayService::class.java).apply {
                action = CalculatorOverlayService.ACTION_STOP
            }
        )
        Toast.makeText(this, "Global calculator disabled", Toast.LENGTH_SHORT).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CUSTOM_SCRIPTS_RUN_TAB, customScriptsRunTabSelected)
        outState.putBoolean(
            STATE_CUSTOM_SCRIPT_IMPORT_MANUAL_ONLY,
            pendingCustomScriptImportManualOnly
        )
        outState.putString(STATE_AI_STARTUP_PROVIDER, startupAiProviderId)
        outState.putBoolean(
            STATE_AI_STARTUP_DEFAULT_PENDING,
            startupAiDefaultPending
        )
        binding.webView.url
            ?.takeIf { it.isNotBlank() && it.length <= MAX_SAVED_WEBVIEW_URL_LENGTH }
            ?.let { outState.putString(STATE_MAIN_WEBVIEW_URL, it) }

        val webViewState = Bundle()
        val hasRestorableState = runCatching {
            binding.webView.saveState(webViewState) != null
        }.getOrDefault(false)
        if (hasRestorableState) {
            outState.putString(STATE_MAIN_WEBVIEW_SNAPSHOT_TOKEN, mainWebViewStateToken)
            MainWebViewStateStore.save(this, mainWebViewStateToken, webViewState)
        }
    }

    override fun onResume() {
        super.onResume()
        binding.webView.onResume()
        if (activeFilterChip == "ai") {
            activeAiWebViewOrNull()?.takeIf { it.parent != null }?.onResume()
        }
        makeFullScreen()
        DownloadService.errorCallback = { report -> showDownloadErrorDialog(report) }
        globalAnnotationEnabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(PREF_GLOBAL_ANNOTATION, false)
        if (pendingGlobalAnnotationStart &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this))
        ) {
            globalAnnotationEnabled = startGlobalAnnotationOverlay()
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(PREF_GLOBAL_ANNOTATION, globalAnnotationEnabled).apply()
            GlobalAnnotationTileService.requestRefresh(this)
            binding.root.post { refreshPanelContent() }
        }
        floatingCalculatorEnabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(PREF_FLOATING_CALCULATOR, false)
        if (pendingGlobalCalculatorStart &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this))
        ) {
            floatingCalculatorEnabled = startGlobalCalculatorOverlay()
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(PREF_FLOATING_CALCULATOR, floatingCalculatorEnabled).apply()
            GlobalCalculatorTileService.requestRefresh(this)
            binding.root.post { refreshPanelContent() }
        }
    }

    override fun onPause() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            isInPictureInPictureMode && videoPlaybackActive
        ) {
            pipWasPlayingAtEntry = true
        }
        super.onPause()
        allAiWebViews().forEach { it.onPause() }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isInPictureInPictureMode) {
            binding.webView.onPause()
        }
        CookieManager.getInstance().flush()
        DownloadService.errorCallback = null
        // Persist the current AI-tab URLs so they survive app removal from recents.
        // Both are SPAs — pushState doesn't fire onPageFinished, snapshot here too.
        aiWebView?.url?.takeIf { it.isNotBlank() && it != "about:blank" }?.let { url ->
            saveChatGptUrl(url)
        }
        deepSeekWebView?.url?.takeIf { it.isNotBlank() && it != "about:blank" }?.let { url ->
            saveDeepSeekUrl(url)
        }
        otherAiWebViews.forEach { (providerId, webView) ->
            webView.url?.takeIf { it.isNotBlank() && it != "about:blank" }
                ?.let { saveOtherAiUrl(providerId, it) }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            releaseDetachedAiWebViews()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            pipFeatureEnabled && videoPlaybackActive && isPictureInPictureSupported()
        ) {
            enterVideoPictureInPicture(showMessage = false)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        this.inPictureInPictureMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            studyToolsPanel?.onPanelHidden()
            siteDataPanel?.onPanelHidden()
            pipButton?.visibility = View.GONE
            floatingPanel?.visibility = View.GONE
            if (binding.fullscreenContainer.visibility != View.VISIBLE) {
                setPipVideoOnlyPresentation(enabled = true)
            }
            schedulePipResumeAfterEntry()
        } else {
            pipResumeRunnable?.let { binding.webView.removeCallbacks(it) }
            pipResumeRunnable = null
            pipWasPlayingAtEntry = false
            setPipVideoOnlyPresentation(enabled = false)
            floatingPanel?.visibility = View.VISIBLE
            updatePipButtonPosition()
        }
    }

    override fun onDestroy() {
        devToolsController?.dispose()
        devToolsController = null
        studyToolsPanel?.dispose()
        studyToolsPanel = null
        siteDataPanel?.dispose()
        siteDataPanel = null
        rebuildChipViews = null
        AppErrorDiagnostics.removeListener(errorLogChangeListener)
        pendingBlobTransfers.values.forEach { transfer ->
            synchronized(transfer) {
                runCatching { transfer.output.close() }
                transfer.file.delete()
            }
        }
        pendingBlobTransfers.clear()
        pipResumeRunnable?.let { binding.webView.removeCallbacks(it) }
        pipResumeRunnable = null
        aiPopupDialogs.values.toList().forEach { it.dismiss() }
        aiPopupDialogs.clear()
        if (activePipActivity?.get() === this) activePipActivity = null
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        pendingWebPermissionResources = emptyArray()
        pendingGeolocationCallback?.invoke(pendingGeolocationOrigin ?: "", false, false)
        pendingGeolocationOrigin = null
        pendingGeolocationCallback = null
        annotationOverlayController?.dispose()
        annotationOverlayController = null
        adBlockDocumentStartScriptHandler?.remove()
        adBlockDocumentStartScriptHandler = null
        blobDocumentStartScriptHandler?.remove()
        blobDocumentStartScriptHandler = null
        calculatorWindow?.let { (binding.root as? FrameLayout)?.removeView(it) }
        calculatorWindow = null
        calculatorLauncher?.let { (binding.root as? FrameLayout)?.removeView(it) }
        calculatorLauncher = null
        // Remove floating panel before destroying
        floatingPanel?.let { (binding.root as? FrameLayout)?.removeView(it) }
        floatingPanel = null
        binding.webView.apply { clearHistory(); removeAllViews(); destroy() }
        aiWebView?.apply { clearHistory(); removeAllViews(); destroy() }
        aiWebView = null
        deepSeekWebView?.apply { clearHistory(); removeAllViews(); destroy() }
        deepSeekWebView = null
        otherAiWebViews.values.forEach { webView ->
            webView.apply { clearHistory(); removeAllViews(); destroy() }
        }
        otherAiWebViews.clear()
        aiProviderIconExecutor.shutdownNow()
        super.onDestroy()
    }

    // ── JS Console interface ──────────────────────────────────────────────────

    inner class JsConsoleInterface {
        /** Called by pw_console.js for every console.* call — drives the badge counter. */
        @android.webkit.JavascriptInterface
        fun log(type: String, message: String) {
            val entry = ConsoleEntry(type, message)
            queueConsoleLog(entry)
        }

        /** Called by pw_console.js with running totals so the floating-panel badge stays current. */
        @android.webkit.JavascriptInterface
        fun updateBadge(total: Int, errors: Int, warns: Int) {
            latestConsoleBadge = ConsoleBadge(total, errors, warns)
            if (consoleBadgeUpdatePosted.compareAndSet(false, true)) {
                mainHandler.post {
                    consoleBadgeUpdatePosted.set(false)
                    val badge = latestConsoleBadge
                    // Sync only the newest total after a burst of JS console messages.
                    refreshConsoleBadge(badge.total, badge.errors, badge.warns)
                }
            }
        }

        /**
         * Called by pw_console.js hide() — triggered when the user taps ✕ inside the
         * overlay. Syncs the Android floating-panel state so it exits console mode exactly
         * as if the user had tapped "Close console" in the settings panel.
         */
        @android.webkit.JavascriptInterface
        fun onHide() {
            runOnUiThread { closeConsoleMode() }
        }

        /**
         * Reads the primary clip from Android ClipboardManager and returns it as a String.
         * Called synchronously from JavaScript (runs on JS background thread).
         * Uses a CountDownLatch to hop to the UI thread and back safely — no deadlock risk
         * because the JS thread is separate from the Android main thread.
         */
        /**
         * Called by the video lock overlay when the user taps the 🔒 icon directly on the
         * video to unlock it — syncs the Kotlin-side flag so the settings panel reflects
         * the correct state next time it is opened.
         */
        @android.webkit.JavascriptInterface
        fun onVideoUnlocked() {
            runOnUiThread {
                videoPlayerLocked = false
                Toast.makeText(this@MainActivity, "🔓 Player unlocked", Toast.LENGTH_SHORT).show()
            }
        }

        /** Receives page-local video presence updates for the native annotation layer. */
        @android.webkit.JavascriptInterface
        fun onVideoDetected(found: Boolean) {
            runOnUiThread {
                if (!found) {
                    videoPlaybackActive = false
                    detectedVideoBounds = null
                    videoIntrinsicWidth = 0
                    videoIntrinsicHeight = 0
                    updatePipButtonPosition()
                }
                annotationOverlayController?.setVideoDetected(found)
            }
        }

        /** Receives page-local HTMLMediaElement play/pause updates. */
        @android.webkit.JavascriptInterface
        fun onVideoPlaybackState(playing: Boolean) {
            runOnUiThread {
                val playbackChanged = videoPlaybackActive != playing
                videoPlaybackActive = playing
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isInPictureInPictureMode) {
                    pipWasPlayingAtEntry = playing
                }
                if (inPictureInPictureMode) {
                    if (playbackChanged) {
                        updatePictureInPictureParams(
                            videoRectInRoot(),
                            allowUpdateWhileInPictureInPicture = true
                        )
                    }
                } else {
                    updatePipButtonPosition()
                }
                annotationOverlayController?.setPlaybackState(playing)
            }
        }

        /** Reports the active page video's viewport box so its PiP affordance can be anchored. */
        @android.webkit.JavascriptInterface
        fun onVideoBounds(
            left: Double,
            top: Double,
            width: Double,
            height: Double,
            playing: Boolean,
            intrinsicWidth: Double,
            intrinsicHeight: Double
        ) {
            runOnUiThread {
                val playbackChanged = videoPlaybackActive != playing
                val nextIntrinsicWidth =
                    if (intrinsicWidth.isFinite() && intrinsicWidth > 0.0) {
                        intrinsicWidth.toInt().coerceIn(1, 16384)
                    } else {
                        0
                    }
                val nextIntrinsicHeight =
                    if (intrinsicHeight.isFinite() && intrinsicHeight > 0.0) {
                        intrinsicHeight.toInt().coerceIn(1, 16384)
                    } else {
                        0
                    }
                val aspectChanged = videoIntrinsicWidth != nextIntrinsicWidth ||
                    videoIntrinsicHeight != nextIntrinsicHeight
                videoPlaybackActive = playing
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isInPictureInPictureMode) {
                    pipWasPlayingAtEntry = playing
                }
                detectedVideoBounds = if (
                    left.isFinite() && top.isFinite() && width.isFinite() && height.isFinite() &&
                    width > 0.0 && height > 0.0
                ) {
                    DetectedVideoBounds(left.toFloat(), top.toFloat(), width.toFloat(), height.toFloat())
                } else {
                    null
                }
                videoIntrinsicWidth = nextIntrinsicWidth
                videoIntrinsicHeight = nextIntrinsicHeight
                if (inPictureInPictureMode) {
                    if (playbackChanged || aspectChanged) {
                        updatePictureInPictureParams(
                            videoRectInRoot(),
                            allowUpdateWhileInPictureInPicture = true
                        )
                    }
                } else {
                    updatePipButtonPosition()
                }
                annotationOverlayController?.setPlaybackState(playing)
            }
        }

        @android.webkit.JavascriptInterface
        fun getClipboard(): String {
            var result = ""
            val latch = java.util.concurrent.CountDownLatch(1)
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                    val clip = cm.primaryClip
                    if (clip != null && clip.itemCount > 0) {
                        result = clip.getItemAt(0)
                                .coerceToText(this@MainActivity)
                                .toString()
                    }
                } catch (_: Exception) {
                } finally {
                    latch.countDown()
                }
            }
            latch.await(800, java.util.concurrent.TimeUnit.MILLISECONDS)
            return result
        }
    }

    // ── Blob download interface ───────────────────────────────────────────────

    inner class BlobDownloadInterface {
        @android.webkit.JavascriptInterface
        fun newBlobDownloadId(): Int = DownloadService.nextId()

        @android.webkit.JavascriptInterface
        fun markBlobDownloadHandled(blobUrl: String) {
            if (blobUrl.startsWith("blob:")) {
                markJsHandledDownloadEvent(blobUrl)
            }
        }

        @android.webkit.JavascriptInterface
        fun receiveDataUrl(dataUrl: String, fileName: String, mimeType: String) {
            if (!dataUrl.startsWith("data:", ignoreCase = true)) return
            markJsHandledDownloadEvent(dataUrl)
            val safeName = sanitizeDownloadFileName(fileName).ifBlank { "download" }
            try {
                startHttpDownload(
                    url = dataUrl,
                    userAgent = "",
                    contentDisposition = null,
                    mimeType = mimeType,
                    referer = "",
                    preferredFileName = safeName
                )
            } catch (error: Exception) {
                val report = ErrorReport(
                    fileName = safeName.take(180),
                    url = "[data URL — embedded content]",
                    error = "Could not start the embedded-file download (${error.javaClass.simpleName})",
                    isData = true
                )
                runOnUiThread { showDownloadErrorDialog(report) }
            }
        }

        @android.webkit.JavascriptInterface
        fun beginBlobDownload(downloadId: Int, fileName: String, mimeType: String): Boolean {
            return try {
                val safeName = blobDownloadFileName(fileName, mimeType)
                val cacheFile = File(cacheDir, "blob_$downloadId")
                pendingBlobTransfers.remove(downloadId)?.let { previous ->
                    synchronized(previous) {
                        runCatching { previous.output.close() }
                        previous.file.delete()
                    }
                }
                cacheFile.parentFile?.mkdirs()
                val transfer = PendingBlobTransfer(
                    file = cacheFile,
                    output = FileOutputStream(cacheFile, false),
                    fileName = safeName,
                    mimeType = mimeType.ifBlank { "application/octet-stream" }
                )
                pendingBlobTransfers.put(downloadId, transfer)?.let { previous ->
                    synchronized(previous) {
                        runCatching { previous.output.close() }
                        previous.file.delete()
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        @android.webkit.JavascriptInterface
        fun appendBlobChunk(downloadId: Int, base64Data: String): Boolean {
            val transfer = pendingBlobTransfers[downloadId] ?: return false
            return try {
                val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                synchronized(transfer) { transfer.output.write(bytes) }
                true
            } catch (_: Exception) {
                false
            }
        }

        @android.webkit.JavascriptInterface
        fun finishBlobDownload(downloadId: Int): Boolean {
            val transfer = pendingBlobTransfers.remove(downloadId) ?: return false
            return try {
                synchronized(transfer) {
                    transfer.output.flush()
                    transfer.output.close()
                }
                enqueueBlobFile(
                    transfer.file,
                    transfer.fileName,
                    transfer.mimeType,
                    downloadId
                )
                true
            } catch (_: Exception) {
                runCatching { transfer.output.close() }
                transfer.file.delete()
                false
            }
        }

        @android.webkit.JavascriptInterface
        fun failBlobDownload(downloadId: Int, fileName: String, error: String) {
            val transfer = pendingBlobTransfers.remove(downloadId)
            transfer?.let {
                synchronized(it) {
                    runCatching { it.output.close() }
                    it.file.delete()
                }
            }
            reportBlobTransferError(
                transfer?.fileName ?: blobDownloadFileName(fileName, ""),
                error.ifBlank { "Blob transfer failed" }
            )
        }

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
                    val bytes     = Base64.decode(base64Data, Base64.DEFAULT)
                    val cacheFile = File(cacheDir, "blob_$downloadId")
                    FileOutputStream(cacheFile).use { it.write(bytes) }

                    enqueueBlobFile(cacheFile, blobDownloadFileName(fileName, mimeType), mimeType, downloadId)
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity,
                            "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun blobDownloadFileName(fileName: String, mimeType: String): String =
        ensureDownloadExtension(fileName, mimeType)

    private fun ensureDownloadExtension(fileName: String, mimeType: String): String {
        val safeName = sanitizeDownloadFileName(fileName)
        if (safeName.contains('.')) return safeName
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        return if (extension.isNullOrBlank()) safeName else "$safeName.$extension"
    }

    private fun enqueueBlobFile(file: File, fileName: String, mimeType: String, downloadId: Int) {
        DownloadService.enqueueDownload(
            context = this,
            id = downloadId,
            url = file.absolutePath,
            fileName = sanitizeDownloadFileName(fileName),
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            isBlob = true
        )
    }

    private fun reportBlobTransferError(fileName: String, message: String) {
        val report = ErrorReport(
            fileName = sanitizeDownloadFileName(fileName),
            url = "[blob URL — in-page resource]",
            error = "Blob download failed:\n$message",
            isBlob = true
        )
        runOnUiThread { showDownloadErrorDialog(report) }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  CUSTOM SCRIPTS MANAGER — helpers
    // ═══════════════════════════════════════════════════════════════════════════

    // ── Persistence ──────────────────────────────────────────────────────────

    private fun loadCustomScriptsFromPrefs(prefs: android.content.SharedPreferences) {
        customScriptsList.clear()
        activeCustomScripts.clear()
        try {
            val json = prefs.getString(PREF_CUSTOM_SCRIPTS, "[]") ?: "[]"
            val arr  = org.json.JSONArray(json)
            val orderRaw = prefs.getString(PREF_CS_ORDER, "") ?: ""
            val orderIds = orderRaw.split(",").filter { it.isNotBlank() }

            val tmpMap = mutableMapOf<String, CustomScript>()
            for (i in 0 until arr.length()) {
                val o  = arr.getJSONObject(i)
                val cs = CustomScript(
                    id        = o.optString("id", "cs_$i"),
                    name      = o.optString("name", "Script ${i + 1}"),
                    icon      = o.optString("icon", "⚡"),
                    script    = o.optString("script", ""),
                    enabled   = o.optBoolean("enabled", false),
                    category  = o.optString("category", ""),
                    runTiming = o.optString("runTiming", "page_end"),
                    domains   = o.optString("domains", ""),
                    pinned    = o.optBoolean("pinned", false),
                    manualOnly = o.optBoolean("manualOnly", false)
                )
                tmpMap[cs.id] = cs
            }
            val ordered = mutableListOf<CustomScript>()
            orderIds.forEach { id -> tmpMap[id]?.let { ordered.add(it) } }
            tmpMap.values.forEach { cs -> if (ordered.none { it.id == cs.id }) ordered.add(cs) }
            customScriptsList.addAll(ordered)
        } catch (_: Exception) {}

        prefs.getString(PREF_CS_ACTIVE, "")
            ?.split(",")?.filter { it.isNotBlank() }
            ?.forEach { id ->
                customScriptsList.firstOrNull { it.id == id && !it.manualOnly }
                    ?.let { activeCustomScripts.add(it.id) }
            }

        // Keep enabled flag in sync with activeCustomScripts
        val synced = customScriptsList.map { cs ->
            cs.copy(enabled = !cs.manualOnly && activeCustomScripts.contains(cs.id))
        }
        customScriptsList.clear(); customScriptsList.addAll(synced)
        movePinnedScriptsToTop()
    }

    private fun seedBundledPwScriptsIfNeeded(prefs: android.content.SharedPreferences) {
        if (prefs.getBoolean(PREF_CS_PW_BUNDLE_SEEDED, false)) return

        val bundledScripts = listOf(
            CustomScript(
                id = CS_ID_PW_NEXT_LECTURE_V24,
                name = "PW Next-Lecture v2.4 FINAL",
                icon = "⏭",
                script = assets.open("pw_next_lecture_v24.js")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() },
                enabled = false,
                category = "PW Live",
                runTiming = "page_end",
                domains = "www.pw.live"
            ),
            CustomScript(
                id = CS_ID_PW_SUBJECT_NAV_V52,
                name = "PW Subject Navigation Buttons v5.2",
                icon = "🎯",
                script = assets.open("pw_subject_navigation_buttons_v52.js")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() },
                enabled = false,
                category = "PW Live",
                runTiming = "page_end",
                domains = "www.pw.live"
            )
        )
        val existingIds = customScriptsList.mapTo(mutableSetOf()) { it.id }
        bundledScripts.forEach { script ->
            if (existingIds.add(script.id)) {
                activeCustomScripts.remove(script.id)
                customScriptsList.add(script)
            }
        }

        persistCustomScripts()
        prefs.edit().putBoolean(PREF_CS_PW_BUNDLE_SEEDED, true).apply()
    }

    private fun seedAakashManualScriptsIfNeeded(prefs: android.content.SharedPreferences) {
        if (prefs.getBoolean(PREF_CS_AAKASH_MANUAL_SEEDED, false)) return

        val scripts = listOf(
            CustomScript(
                id = "cs_pw_digital_book_manual",
                name = "PwDigitalBook",
                icon = "📚",
                script = assets.open("manual_scripts/PwDigitalBook.js")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() },
                enabled = false,
                category = "Aakash eBooks",
                runTiming = "manual",
                manualOnly = true
            ),
            CustomScript(
                id = "cs_aakash_ebook_chapter_manual",
                name = "AakashEbookChapter",
                icon = "📖",
                script = assets.open("manual_scripts/AakashEbookChapter.js")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() },
                enabled = false,
                category = "Aakash eBooks",
                runTiming = "manual",
                manualOnly = true
            ),
            CustomScript(
                id = "cs_automate_aakash_ebook_manual",
                name = "AutomateAakashEbook",
                icon = "⚙️",
                script = assets.open("manual_scripts/AutomateAakashEbook.js")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() },
                enabled = false,
                category = "Aakash eBooks",
                runTiming = "manual",
                manualOnly = true
            )
        )
        val existingIds = customScriptsList.mapTo(mutableSetOf()) { it.id }
        scripts.forEach { script ->
            if (existingIds.add(script.id)) customScriptsList.add(script)
        }
        persistCustomScripts()
        prefs.edit().putBoolean(PREF_CS_AAKASH_MANUAL_SEEDED, true).apply()
    }

    private fun movePinnedScriptsToTop() {
        val ordered = customScriptsList.filter { it.pinned } + customScriptsList.filterNot { it.pinned }
        customScriptsList.clear()
        customScriptsList.addAll(ordered)
    }

    private fun persistCustomScripts() {
        val arr = org.json.JSONArray()
        customScriptsList.forEach { cs ->
            arr.put(
                org.json.JSONObject()
                    .put("id",        cs.id)
                    .put("name",      cs.name)
                    .put("icon",      cs.icon)
                    .put("script",    cs.script)
                    .put("enabled",   cs.enabled)
                    .put("category",  cs.category)
                    .put("runTiming", cs.runTiming)
                    .put("domains",   cs.domains)
                    .put("pinned",    cs.pinned)
                    .put("manualOnly", cs.manualOnly)
            )
        }
        val orderStr = customScriptsList.joinToString(",") { it.id }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(PREF_CUSTOM_SCRIPTS, arr.toString())
            .putString(PREF_CS_ACTIVE,      activeCustomScripts.joinToString(","))
            .putString(PREF_CS_ORDER,       orderStr)
            .apply()
    }

    private fun copyCustomScriptToClipboard(script: CustomScript) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("${script.name} script", script.script))
        Toast.makeText(this, "Copied full script: ${script.name}", Toast.LENGTH_SHORT).show()
    }

    private fun runManualCustomScript(script: CustomScript) {
        if (binding.webView.url.isNullOrBlank()) {
            Toast.makeText(this, "Open the target page before running this script", Toast.LENGTH_SHORT).show()
            return
        }
        // Evaluate the stored source directly; don't enable it or wrap it in the
        // page-load toggle lifecycle.
        binding.webView.evaluateJavascript(script.script, null)
        Toast.makeText(this, "Running ${script.name}", Toast.LENGTH_SHORT).show()
    }

    // ── Injection & cleanup ───────────────────────────────────────────────────

    /**
     * Injects every enabled script whose [CustomScript.runTiming] matches [timing]
     * and whose domain filter allows [pageUrl].
     *
     * Each injection is guarded by `window.__cs_done_<id>` so a script is never
     * run twice in the same page context.
     *
     * If the script returns `{ cleanup() { … } }` the cleanup function is stored at
     * `window.__cs_cleanup_<id>` so [disableCustomScript] can call it later.
     */
    private fun injectCustomScriptsForTiming(view: WebView, pageUrl: String, timing: String) {
        val enabled = customScriptsList.filter { cs ->
            !cs.manualOnly && cs.enabled && cs.runTiming == timing && isDomainAllowed(pageUrl, cs.domains)
        }
        if (enabled.isEmpty()) return

        enabled.forEach { cs ->
            val safeId     = cs.id.replace("-", "_")
            val guardKey   = "__cs_done_$safeId"
            val cleanupKey = "__cs_cleanup_$safeId"
            val escapedName = cs.name.replace("'", "\\'")
            // Embed the user script as an IIFE so `return { cleanup(){} }` works
            val js = """
                (function(){
                  try {
                    if(window['$guardKey']) return;
                    window['$guardKey'] = true;
                    var __r = (function(){
                      ${cs.script}
                    })();
                    if(__r && typeof __r.cleanup === 'function'){
                      window['$cleanupKey'] = __r.cleanup;
                    }
                  } catch(e) {
                    try{ AndroidConsole.log('error','[Script: $escapedName] '+e.toString()); }catch(_){}
                  }
                })();
            """.trimIndent()
            view.evaluateJavascript(js, null)
        }
    }

    /**
     * Calls the cleanup function for a script (if it registered one), then clears
     * the injection guard so the script can be re-injected if turned on again.
     */
    private fun disableCustomScript(cs: CustomScript) {
        val safeId     = cs.id.replace("-", "_")
        val cleanupKey = "__cs_cleanup_$safeId"
        val guardKey   = "__cs_done_$safeId"
        val bundledCleanup = when (cs.id) {
            CS_ID_PW_NEXT_LECTURE_V24 ->
                "try { if (window.__PWNextV24 && typeof window.__PWNextV24.destroy === 'function') window.__PWNextV24.destroy(); } finally { delete window.__PWNextV24; }"
            CS_ID_PW_SUBJECT_NAV_V52 ->
                "try { if (window.__PWNav && typeof window.__PWNav.destroy === 'function') window.__PWNav.destroy(); } finally { delete window.__PWNav; }"
            else -> ""
        }
        binding.webView.evaluateJavascript("""
            (function(){
              try {
                var fn = window['$cleanupKey'];
                if (typeof fn === 'function') { fn(); }
                delete window['$cleanupKey'];
                delete window['$guardKey'];
                if (typeof window.__cleanupFunction === 'function') {
                  try { window.__cleanupFunction(); } catch(_) {}
                }
              } catch(e) {}
              try { $bundledCleanup } catch(e) {}
            })();
        """.trimIndent(), null)
    }

    private fun isDomainAllowed(pageUrl: String, domainFilter: String): Boolean {
        if (domainFilter.isBlank()) return true
        return try {
            val host = android.net.Uri.parse(pageUrl).host ?: return false
            domainFilter.split(",").any { d ->
                val t = d.trim()
                t.isNotBlank() && (host == t || host.endsWith(".$t"))
            }
        } catch (_: Exception) { true }
    }

    // ── Section UI builder ───────────────────────────────────────────────────

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun buildCustomScriptsSection(
        container: LinearLayout,
        cBg: Int, cRow: Int, cAccent: Int, cAccent2: Int,
        cText: Int, cSub: Int, cDiv: Int, cDanger: Int, cSuccess: Int, cWarn: Int
    ) {
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        fun div() = View(this).apply {
            setBackgroundColor(cDiv)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        }

        // ── Section header ────────────────────────────────────────────────────
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16.dp(), 14.dp(), 16.dp(), 6.dp())
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "⚡ CUSTOM SCRIPTS"
            textSize = 10.5f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#7C6FF7"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val cnt = customScriptsList.size
        if (cnt > 0) {
            headerRow.addView(TextView(this).apply {
                text = "$cnt script${if (cnt != 1) "s" else ""}"
                textSize = 10f; setTextColor(cSub)
                setPadding(0, 0, 4.dp(), 0)
            })
        }
        container.addView(headerRow)

        val showRunTab = customScriptsRunTabSelected
        val toggleScripts = customScriptsList.filterNot { it.manualOnly }
        val runScripts = customScriptsList.filter { it.manualOnly }
        val visibleScripts = if (showRunTab) runScripts else toggleScripts

        // ── Toggle / Run sub-tabs ─────────────────────────────────────────────
        val modeTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(), 0, 12.dp(), 4.dp())
        }
        fun modeChip(label: String, count: Int, selected: Boolean, runTab: Boolean): TextView =
            TextView(this).apply {
                text = "$label  ·  $count"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (selected) Color.WHITE else cSub)
                setPadding(10.dp(), 7.dp(), 10.dp(), 7.dp())
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply {
                    if (runTab) leftMargin = 5.dp() else rightMargin = 5.dp()
                }
                background = GradientDrawable().apply {
                    cornerRadius = 9.dp().toFloat()
                    if (selected) {
                        setColor(cAccent)
                    } else {
                        setColor(Color.argb(22, 255, 255, 255))
                        setStroke(1, Color.argb(70, 168, 156, 248))
                    }
                }
                contentDescription = if (runTab) "Show manual Run scripts" else "Show Toggle scripts"
                isSelected = selected
                setOnClickListener {
                    if (customScriptsRunTabSelected != runTab) {
                        customScriptsRunTabSelected = runTab
                        binding.root.post { refreshPanelContent() }
                    }
                }
            }
        modeTabs.addView(modeChip("TOGGLE SCRIPTS", toggleScripts.size, !showRunTab, false))
        modeTabs.addView(modeChip("RUN SCRIPTS", runScripts.size, showRunTab, true))
        container.addView(modeTabs)

        container.addView(TextView(this).apply {
            text = if (showRunTab) {
                "Manual only · runs on this page when you tap Run"
            } else {
                "Persistent scripts · use the switch to enable or disable"
            }
            textSize = 10f
            setTextColor(cSub)
            setPadding(16.dp(), 0, 16.dp(), 7.dp())
        })

        // ── Active count badge ────────────────────────────────────────────────
        val activeCount = toggleScripts.count { it.enabled }
        if (!showRunTab && activeCount > 0) {
            val badge = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Color.argb(30, 124, 111, 247))
                setPadding(16.dp(), 7.dp(), 16.dp(), 7.dp())
                gravity = Gravity.CENTER_VERTICAL
            }
            badge.addView(TextView(this).apply {
                text = "⚡  $activeCount script${if (activeCount > 1) "s" else ""} active"
                textSize = 11f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#A89CF8"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            badge.addView(TextView(this).apply {
                text = "Disable all"
                textSize = 11f; setTextColor(cDanger); typeface = Typeface.DEFAULT_BOLD
                setPadding(10.dp(), 5.dp(), 10.dp(), 5.dp())
                background = GradientDrawable().apply {
                    setColor(Color.argb(40, 255, 107, 107)); cornerRadius = 14.dp().toFloat()
                }
                setOnClickListener {
                    customScriptsList.filter { !it.manualOnly && it.enabled }.forEach { cs ->
                        disableCustomScript(cs)
                        activeCustomScripts.remove(cs.id)
                    }
                    val disabledAll = customScriptsList.map { script ->
                        if (script.manualOnly) script else script.copy(enabled = false)
                    }
                    customScriptsList.clear(); customScriptsList.addAll(disabledAll)
                    persistCustomScripts()
                    binding.root.post { refreshPanelContent() }
                }
            })
            container.addView(badge)
            container.addView(div())
        }

        // ── Search (shown once there are 4+ scripts) ──────────────────────────
        var searchQuery = ""
        val searchField: EditText? = if (visibleScripts.size >= 4) {
            EditText(this).apply {
                hint = if (showRunTab) "🔍  Search run scripts…" else "🔍  Search toggle scripts…"
                textSize = 12f; setTextColor(cText); setHintTextColor(cSub)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#211E45")); cornerRadius = 10.dp().toFloat()
                    setStroke(1, Color.argb(60, 168, 156, 248))
                }
                setPadding(12.dp(), 9.dp(), 12.dp(), 9.dp())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = 12.dp(); rightMargin = 12.dp(); topMargin = 4.dp(); bottomMargin = 6.dp() }
            }.also { container.addView(it) }
        } else null

        // ── Script cards container ────────────────────────────────────────────
        val cardsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(cardsContainer)

        fun buildScriptCards(query: String) {
            cardsContainer.removeAllViews()
            val filtered = if (query.isBlank()) visibleScripts
                           else visibleScripts.filter {
                               it.name.contains(query, true) || it.category.contains(query, true)
                           }

            if (filtered.isEmpty() && visibleScripts.isNotEmpty()) {
                cardsContainer.addView(TextView(this).apply {
                    text = "No scripts match \"$query\""
                    textSize = 12f; setTextColor(cSub); gravity = Gravity.CENTER
                    setPadding(0, 18.dp(), 0, 18.dp())
                })
                return
            }

            filtered.forEach { cs ->
                val isOn      = cs.enabled
                val iconColor = if (isOn) cSuccess else cAccent2

                val cardWrap = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity     = Gravity.CENTER_VERTICAL
                    setBackgroundColor(cRow)
                }
                val csRef = cs
                val pinToggleListener = View.OnLongClickListener {
                    val idx = customScriptsList.indexOfFirst { it.id == csRef.id }
                    if (idx < 0) return@OnLongClickListener false
                    val updated = customScriptsList[idx].copy(pinned = !customScriptsList[idx].pinned)
                    customScriptsList[idx] = updated
                    movePinnedScriptsToTop()
                    persistCustomScripts()
                    Toast.makeText(
                        this@MainActivity,
                        if (updated.pinned) "\"${updated.name}\" pinned to top" else "\"${updated.name}\" unpinned",
                        Toast.LENGTH_SHORT
                    ).show()
                    binding.root.post { refreshPanelContent() }
                    true
                }
                cardWrap.setOnLongClickListener(pinToggleListener)

                // Icon circle
                val scriptIcon = TextView(this).apply {
                    text = cs.icon.take(2); textSize = 16f; setTextColor(iconColor)
                    gravity = Gravity.CENTER
                    val sz = 38.dp()
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                        leftMargin = 14.dp(); rightMargin = 10.dp()
                        topMargin  = 10.dp(); bottomMargin = 10.dp()
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.argb(40, Color.red(iconColor), Color.green(iconColor), Color.blue(iconColor)))
                        cornerRadius = 19.dp().toFloat()
                    }
                    contentDescription = if (cs.pinned) "Unpin ${cs.name}" else "Pin ${cs.name}"
                    setOnLongClickListener(pinToggleListener)
                }
                cardWrap.addView(scriptIcon)

                // Name + meta column
                val metaCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnLongClickListener(pinToggleListener)
                }
                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(TextView(this).apply {
                    text = cs.name; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cText)
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (cs.pinned) {
                    titleRow.addView(TextView(this).apply {
                        text = "📌 PINNED"
                        textSize = 8f; typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.parseColor("#C4B9FF"))
                        setPadding(5.dp(), 3.dp(), 5.dp(), 3.dp())
                        background = GradientDrawable().apply {
                            setColor(Color.argb(55, 124, 111, 247))
                            cornerRadius = 7.dp().toFloat()
                            setStroke(1, Color.argb(100, 168, 156, 248))
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { leftMargin = 5.dp() }
                    })
                }
                metaCol.addView(titleRow)
                val metaTxt = buildString {
                    if (cs.category.isNotBlank()) append("${cs.category}  ·  ")
                    append(
                        when {
                            cs.manualOnly -> "Run when tapped"
                            cs.runTiming == "page_start" -> "At page start"
                            else -> "After load"
                        }
                    )
                    if (cs.domains.isNotBlank()) append("  ·  ${cs.domains.split(",").first().trim()}")
                    append("  ·  ${cs.script.lines().size} lines")
                }
                metaCol.addView(TextView(this).apply {
                    text = metaTxt; textSize = 10.5f; setTextColor(cSub)
                    setPadding(0, 2.dp(), 0, 0)
                })
                cardWrap.addView(metaCol)

                // Copy the complete saved source to the clipboard.
                cardWrap.addView(TextView(this).apply {
                    text = "📋"; textSize = 14f; setTextColor(cAccent2)
                    gravity = Gravity.CENTER
                    minWidth = 36.dp()
                    setPadding(4.dp(), 0, 4.dp(), 0)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(cRow)
                    contentDescription = "Copy ${cs.name} script"
                    setOnClickListener { copyCustomScriptToClipboard(csRef) }
                    setOnLongClickListener(pinToggleListener)
                })

                // Edit button
                cardWrap.addView(TextView(this).apply {
                    text = "✏"; textSize = 14f; setTextColor(Color.parseColor("#A89CF8"))
                    gravity = Gravity.CENTER
                    setPadding(8.dp(), 0, 4.dp(), 0)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(cRow)
                    setOnLongClickListener(pinToggleListener)
                    setOnClickListener {
                        val current = customScriptsList.find { it.id == csRef.id } ?: return@setOnClickListener
                        showAddEditScriptDialog(current) { updated ->
                            val idx = customScriptsList.indexOfFirst { it.id == csRef.id }
                            if (idx >= 0) {
                                if (updated.enabled || activeCustomScripts.contains(csRef.id)) {
                                    disableCustomScript(current)
                                }
                                customScriptsList[idx] = updated.copy(enabled = activeCustomScripts.contains(updated.id))
                                if (activeCustomScripts.contains(updated.id)) {
                                    injectCustomScriptsForTiming(binding.webView, binding.webView.url ?: "", updated.runTiming)
                                }
                                persistCustomScripts()
                                binding.root.post { refreshPanelContent() }
                                Toast.makeText(this@MainActivity, "✓ Script updated", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                })

                // Delete button
                cardWrap.addView(TextView(this).apply {
                    text = "🗑"; textSize = 14f; setTextColor(Color.argb(160, 255, 100, 100))
                    gravity = Gravity.CENTER
                    setPadding(4.dp(), 0, 10.dp(), 0)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(cRow)
                    setOnLongClickListener(pinToggleListener)
                    setOnClickListener {
                        val toDelete = customScriptsList.find { it.id == csRef.id } ?: return@setOnClickListener
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Delete Script?")
                            .setMessage("Permanently delete \"${toDelete.name}\"?\nThis cannot be undone.")
                            .setPositiveButton("Delete") { _, _ ->
                                if (activeCustomScripts.contains(csRef.id)) {
                                    disableCustomScript(toDelete)
                                    activeCustomScripts.remove(csRef.id)
                                }
                                customScriptsList.removeAll { it.id == csRef.id }
                                persistCustomScripts()
                                Toast.makeText(this@MainActivity, "🗑 Deleted \"${toDelete.name}\"", Toast.LENGTH_SHORT).show()
                                binding.root.post { refreshPanelContent() }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                })

                if (cs.manualOnly) {
                    cardWrap.addView(TextView(this).apply {
                        text = "▶ Run"
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        minWidth = 58.dp()
                        setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { rightMargin = 8.dp() }
                        background = GradientDrawable().apply {
                            setColor(cAccent)
                            cornerRadius = 8.dp().toFloat()
                        }
                        contentDescription = "Run ${cs.name} on the current page"
                        setOnLongClickListener(pinToggleListener)
                        setOnClickListener { runManualCustomScript(csRef) }
                    })
                } else {
                    // Existing saved scripts retain their original toggle behavior.
                    cardWrap.addView(android.widget.Switch(this).apply {
                        isChecked = isOn
                        thumbTintList = android.content.res.ColorStateList.valueOf(
                            if (isOn) cSuccess else Color.parseColor("#6B6B8F"))
                        trackTintList = android.content.res.ColorStateList.valueOf(
                            if (isOn) Color.argb(100, Color.red(cSuccess), Color.green(cSuccess), Color.blue(cSuccess))
                            else Color.parseColor("#30FFFFFF"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { rightMargin = 8.dp() }
                        setOnLongClickListener(pinToggleListener)
                        setOnCheckedChangeListener { _, wantOn ->
                            thumbTintList = android.content.res.ColorStateList.valueOf(
                                if (wantOn) cSuccess else Color.parseColor("#6B6B8F"))
                            trackTintList = android.content.res.ColorStateList.valueOf(
                                if (wantOn) Color.argb(100, Color.red(cSuccess), Color.green(cSuccess), Color.blue(cSuccess))
                                else Color.parseColor("#30FFFFFF"))

                            val idx = customScriptsList.indexOfFirst { it.id == csRef.id }
                            if (idx < 0) return@setOnCheckedChangeListener
                            val updated = customScriptsList[idx].copy(enabled = wantOn)
                            customScriptsList[idx] = updated
                            if (wantOn) {
                                activeCustomScripts.add(csRef.id)
                                injectCustomScriptsForTiming(binding.webView, binding.webView.url ?: "", updated.runTiming)
                            } else {
                                activeCustomScripts.remove(csRef.id)
                                disableCustomScript(updated)
                            }
                            persistCustomScripts()
                        }
                    })
                }

                cardsContainer.addView(cardWrap)
                cardsContainer.addView(div())
            }

            // Empty state
            if (visibleScripts.isEmpty()) {
                cardsContainer.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity     = Gravity.CENTER
                    setPadding(16.dp(), 24.dp(), 16.dp(), 16.dp())
                    addView(TextView(this@MainActivity).apply {
                        text = if (showRunTab) "▶" else "⚡"
                        textSize = 36f; gravity = Gravity.CENTER
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = if (showRunTab) "No Run scripts yet" else "No Toggle scripts yet"
                        textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cText); gravity = Gravity.CENTER
                        setPadding(0, 8.dp(), 0, 4.dp())
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = if (showRunTab) {
                            "Add or import scripts here. They run only when you tap Run."
                        } else {
                            "Add or import scripts here. They keep the existing on/off toggle behavior."
                        }
                        textSize = 12f; setTextColor(cSub); gravity = Gravity.CENTER
                    })
                })
            }
        }

        buildScriptCards("")
        searchField?.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString() ?: ""; buildScriptCards(searchQuery)
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        // ── Import / Export row ───────────────────────────────────────────────
        val ioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12.dp(), 8.dp(), 12.dp(), 4.dp())
            gravity = Gravity.CENTER_VERTICAL
        }
        fun ioBtn(label: String, color: Int, action: () -> Unit): TextView =
            TextView(this).apply {
                text = label; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(color); gravity = Gravity.CENTER
                setPadding(10.dp(), 7.dp(), 10.dp(), 7.dp())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6.dp() }
                background = GradientDrawable().apply {
                    setColor(Color.argb(30, Color.red(color), Color.green(color), Color.blue(color)))
                    cornerRadius = 10.dp().toFloat()
                    setStroke(1, Color.argb(80, Color.red(color), Color.green(color), Color.blue(color)))
                }
                setOnClickListener { action() }
            }
        ioRow.addView(ioBtn("📤 Export ${if (showRunTab) "Run" else "Toggle"}", cAccent2) {
            exportCustomScripts(showRunTab)
        })
        ioRow.addView(ioBtn("📥 Import ${if (showRunTab) "Run" else "Toggle"}", cAccent2) {
            importCustomScripts(showRunTab)
        })
        container.addView(ioRow)
        container.addView(div())

        // ── Add Script button ─────────────────────────────────────────────────
        container.addView(TextView(this).apply {
            text = if (showRunTab) "＋  Add Run Script" else "＋  Add Toggle Script"
            textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, 13.dp(), 0, 13.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 12.dp(); rightMargin = 12.dp(); topMargin = 6.dp(); bottomMargin = 8.dp() }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7C6FF7")); cornerRadius = 12.dp().toFloat()
            }
            elevation = 4.dp().toFloat()
            setOnClickListener {
                showAddEditScriptDialog(null, manualOnlyForNewScript = showRunTab) { newScript ->
                    val savedScript = if (showRunTab) newScript.copy(enabled = false) else newScript
                    customScriptsList.add(savedScript)
                    if (savedScript.enabled) {
                        activeCustomScripts.add(savedScript.id)
                        injectCustomScriptsForTiming(
                            binding.webView,
                            binding.webView.url ?: "",
                            savedScript.runTiming
                        )
                    }
                    persistCustomScripts()
                    Toast.makeText(
                        this@MainActivity,
                        "✓ Script \"${savedScript.name}\" saved!",
                        Toast.LENGTH_SHORT
                    ).show()
                    binding.root.post { refreshPanelContent() }
                }
            }
        })
    }

    /**
     * Single entry point for code detected in AI provider chats.
     *
     * The WebView-side detector is intentionally conservative, but it cannot
     * parse a block while ChatGPT is still streaming it. Always validate again
     * on the Android side before opening Script Manager so a partial or
     * non-browser block can never become a saved toggle.
     */
    private fun openDetectedScriptEditor(rawCode: String, languageHint: String? = null) {
        val code = normalizeDetectedJavaScript(rawCode, languageHint) ?: return
        customScriptsRunTabSelected = false
        showAddEditScriptDialog(
            existing        = null,
            prefilledScript = code,
            autoAiFill      = true
        ) { newScript ->
            customScriptsList.add(newScript)
            if (newScript.enabled) {
                activeCustomScripts.add(newScript.id)
                injectCustomScriptsForTiming(
                    binding.webView,
                    binding.webView.url ?: "",
                    newScript.runTiming
                )
            }
            persistCustomScripts()
            Toast.makeText(
                this@MainActivity,
                "✓ Toggle \"${newScript.name}\" saved!",
                Toast.LENGTH_SHORT
            ).show()
            binding.root.post { refreshPanelContent() }
        }
    }

    /**
     * Normalizes only harmless code-block wrappers. It deliberately does not
     * try to guess where code starts or ends inside prose; guessing is what
     * caused half scripts and non-console content to reach Script Manager.
     */
    private fun normalizeDetectedJavaScript(
        rawCode: String,
        languageHint: String? = null
    ): String? {
        var code = rawCode
            .replace("\u200B", "")
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        val language = languageHint?.trim()?.lowercase(Locale.US).orEmpty()
        val javascriptLanguage = Regex(
            "^(js|javascript|mjs|cjs|ecmascript|jsx|tsx|ts|typescript|node|nodejs|vanilla|" +
                "es[0-9]+|esnext|babel|coffeescript|coffee|livescript|flow|react|vue|svelte|angular|solid|next|nuxt|astro)$"
        ).matches(language)
        val plainTextLanguage = Regex("^(text|plain|plaintext|txt)$").matches(language)
        if (language.isNotEmpty() && !javascriptLanguage && !plainTextLanguage) {
            Toast.makeText(this, "⚠ This block is not browser JavaScript", Toast.LENGTH_SHORT).show()
            return null
        }

        if (code.startsWith("```") && code.endsWith("```")) {
            val lines = code.split('\n').toMutableList()
            if (lines.size >= 2) {
                lines.removeAt(0)
                lines.removeAt(lines.lastIndex)
                code = lines.joinToString("\n").trim()
            }
        }

        val firstLine = code.lineSequence().firstOrNull()?.trim()?.lowercase(Locale.US)
        if (firstLine != null && firstLine.matches(Regex("^(javascript|js|ecmascript|mjs|cjs)$"))) {
            code = code.lineSequence().drop(1).joinToString("\n").trim()
        }

        if (code.isBlank()) {
            Toast.makeText(this, "⚠ The detected block is empty", Toast.LENGTH_SHORT).show()
            return null
        }

        // NOTE: do NOT use the 'm' (multiline) flag here.  With 'm', '^' matches the
        // start of every line, which causes false-positives for JS code that contains
        // HTML inside template literals (e.g. `panel.innerHTML = \`<div>…\``) or SQL
        // strings.  Without 'm', '^' only matches the very start of the whole string,
        // so only code that literally *begins* with HTML / SQL / shell is rejected.
        val preamble = code.take(400)   // check only the opening of the block
        val looksNonBrowser = listOf(
            Regex("(?i)^\\s*<(!doctype|html|head|body|style|script|div)\\b"),
            Regex("(?i)^\\s*(SELECT|INSERT|UPDATE|DELETE|CREATE)\\s"),
            Regex("(?i)^\\s*(#!/|echo\\s+|sudo\\s+|npm\\s+|pip\\s+|python\\s+)"),
            Regex("^\\s*(def\\s+\\w+\\s*\\(|from\\s+\\w+\\s+import\\s+)"),
            Regex("(?s)^\\s*(body|html|#[\\w-]+|\\.[\\w-]+)\\s*\\{.*\\}\\s*$"),
            Regex("(?s)^\\s*\\{\\s*[\"'][\\w-]+[\"']\\s*:")
        ).any { it.containsMatchIn(preamble) }
        if (looksNonBrowser) {
            Toast.makeText(this, "⚠ This block is not browser JavaScript", Toast.LENGTH_SHORT).show()
            return null
        }

        val hasJavaScriptSignal = javascriptLanguage || Regex(
            "(?s)\\b(const|let|var|function|class|if|for|while|try|async|await|return|new)\\b" +
                "|=>|[;{}]|\\b(document|window|console|location|navigator|fetch|setTimeout|setInterval|requestAnimationFrame|alert|confirm|prompt)\\s*[.(]" +
                "|(?:^|[;\\n])\\s*[_A-Za-z\\x24][\\w$]*(?:\\s*(?:\\?\\.|\\.)\\s*[_A-Za-z\\x24][\\w$]*)*\\s*\\([^;\\n]*\\)\\s*;?\\s*$" +
                "|(?:^|[;\\n])\\s*[_A-Za-z\\x24][\\w$]*\\s*=(?!=|>)\\s*\\S" +
                "|(?:^|[;\\n])\\s*(?:\\+\\+|--)\\s*[_A-Za-z\\x24][\\w$]*\\s*;?\\s*$" +
                "|(?:^|[;\\n])\\s*[_A-Za-z\\x24][\\w$]*\\s*(?:\\+\\+|--)\\s*;?\\s*$"
        ).containsMatchIn(code) ||
            Regex("""^-?\d+(?:\.\d+)?(?:\s*(?:\*\*|[+\-*/%])\s*-?\d+(?:\.\d+)?)+\s*;?$""").containsMatchIn(code) ||
            Regex("""^(?:true|false|null|undefined|NaN|Infinity)\s*;?$""").containsMatchIn(code)
        if (!hasJavaScriptSignal) {
            Toast.makeText(this, "⚠ No browser JavaScript was detected in this block", Toast.LENGTH_SHORT).show()
            return null
        }

        if (hasIncompleteJavaScriptEnding(code)) {
            Toast.makeText(this, "⚠ Script ends with an unfinished expression", Toast.LENGTH_LONG).show()
            return null
        }

        val syntaxErr = validateJsSyntaxBasic(code)
        if (syntaxErr != null) {
            Toast.makeText(this, "⚠ Script is incomplete: $syntaxErr", Toast.LENGTH_LONG).show()
            return null
        }
        return code
    }

    private fun hasIncompleteJavaScriptEnding(code: String): Boolean {
        val visibleCode = StringBuilder()
        var state = 0 // 0=code, 1=single quote, 2=double quote, 3=template, 4=line comment, 5=block comment
        var escaped = false
        var index = 0
        while (index < code.length) {
            val char = code[index]
            val next = code.getOrNull(index + 1)
            when (state) {
                4 -> {
                    if (char == '\n') {
                        state = 0
                        visibleCode.append('\n')
                    }
                    index++
                    continue
                }
                5 -> {
                    if (char == '*' && next == '/') {
                        state = 0
                        index += 2
                    } else index++
                    continue
                }
                1, 2, 3 -> {
                    if (escaped) escaped = false
                    else if (char == '\\') escaped = true
                    else if ((state == 1 && char == '\'') ||
                        (state == 2 && char == '"') ||
                        (state == 3 && char == '`')
                    ) {
                        state = 0
                        visibleCode.append('x')
                    }
                    index++
                    continue
                }
            }

            if (char == '/' && next == '/') {
                state = 4
                index += 2
                continue
            }
            if (char == '/' && next == '*') {
                state = 5
                index += 2
                continue
            }
            when (char) {
                '\'' -> state = 1
                '"' -> state = 2
                '`' -> state = 3
                else -> visibleCode.append(char)
            }
            index++
        }

        val tail = visibleCode.toString().trimEnd()
        val unfinishedOperator = Regex(
            """(?:=>|&&|\|\||\?\?|(?<![=<>!])=(?!=|>)|(?<!\+)\+(?!\+)|(?<!-)-(?!-)|[*.%,?:])\s*$"""
        ).containsMatchIn(tail)
        val unfinishedKeyword = Regex(
            """\b(?:const|let|var|new|throw|extends|import|export|await|else|try|finally)\s*$"""
        ).containsMatchIn(tail)
        val unfinishedDeclaration = Regex(
            """\b(?:const|let|var|function|class)\s+[A-Za-z_]\w*\s*(?:\([^)]*\))?\s*$"""
        ).containsMatchIn(tail)
        val unfinishedControlHeader = Regex(
            """\b(?:if|for|while|switch|catch)\s*\([^)]*\)\s*$"""
        ).containsMatchIn(tail)
        return unfinishedOperator || unfinishedKeyword || unfinishedDeclaration || unfinishedControlHeader
    }

    // ── Add / Edit Script Dialog ──────────────────────────────────────────────

    @SuppressLint("SetTextI18n")
    private fun showAddEditScriptDialog(
        existing: CustomScript?,
        prefilledScript: String? = null,
        autoAiFill: Boolean = false,
        manualOnlyForNewScript: Boolean = false,
        onSave: (CustomScript) -> Unit
    ) {
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()

        val isEdit = existing != null
        val isRunScript = existing?.manualOnly ?: manualOnlyForNewScript
        val C_BG   = Color.parseColor("#1A1836")
        val C_TEXT = Color.parseColor("#EDE9FF")
        val C_SUB  = Color.parseColor("#9892C8")
        val C_ACC  = Color.parseColor("#7C6FF7")
        val C_ACC2 = Color.parseColor("#A89CF8")
        val C_DIV  = Color.parseColor("#302D60")

        fun fieldBg() = GradientDrawable().apply {
            setColor(Color.parseColor("#0F0D2B"))
            cornerRadius = 10.dp().toFloat()
            setStroke(1, Color.argb(80, 168, 156, 248))
        }

        // Root view (inside a ScrollView)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C_BG)
        }

        // Dialog header
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#23204A"))
            setPadding(18.dp(), 16.dp(), 18.dp(), 16.dp())
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "⚡"; textSize = 22f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10.dp() }
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = if (isEdit) "Edit Script" else if (isRunScript) "New Run Script" else "New Toggle Script"
                    textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(C_TEXT)
                })
                addView(TextView(this@MainActivity).apply {
                    text = if (isRunScript) {
                        "Runs only when you tap Run; never runs on page load"
                    } else {
                        "Use its toggle to start or stop page-load execution"
                    }
                    textSize = 10f; setTextColor(C_SUB); setPadding(0, 2.dp(), 0, 0)
                })
            })
        })

        // Helper: labelled field with optional AI-fill button
        fun labelRow(label: String, aiAction: (() -> Unit)? = null): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(16.dp(), 10.dp(), 16.dp(), 2.dp())
                addView(TextView(this@MainActivity).apply {
                    text = label; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(C_ACC2)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (aiAction != null) {
                    addView(TextView(this@MainActivity).apply {
                        text = "🤖 AI Fill"
                        textSize = 10f; typeface = Typeface.DEFAULT_BOLD
                        setTextColor(C_ACC)
                        setPadding(8.dp(), 4.dp(), 8.dp(), 4.dp())
                        background = GradientDrawable().apply {
                            setColor(Color.argb(40, 124, 111, 247))
                            cornerRadius = 8.dp().toFloat()
                            setStroke(1, Color.argb(80, 168, 156, 248))
                        }
                        setOnClickListener { aiAction() }
                    })
                }
            }

        fun editField(hint: String, initVal: String = "", multiline: Boolean = false, minLines: Int = 1): EditText =
            EditText(this).apply {
                this.hint = hint; textSize = 13f
                setText(initVal); setTextColor(C_TEXT); setHintTextColor(C_SUB)
                background = fieldBg()
                setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                if (multiline) {
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    isSingleLine = false
                    this.minLines = minLines
                    maxLines = if (minLines >= 8) Int.MAX_VALUE else minLines
                    if (minLines >= 8) {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            220.dp()
                        ).apply {
                            leftMargin = 14.dp(); rightMargin = 14.dp(); bottomMargin = 4.dp()
                        }
                        setVerticalScrollBarEnabled(true)
                        // Do NOT set isScrollbarFadingEnabled = false here.
                        // Disabling fade forces the scrollbar to draw on every frame; on
                        // certain Android versions the ScrollBarDrawable is null at that
                        // point, triggering the same NPE as ScrollView.draw(). Leave
                        // fading enabled (the default) so the drawable is only needed
                        // when the user is actively scrolling, by which time the OS has
                        // initialised it.
                        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                    }
                    setHorizontallyScrolling(false)
                    gravity = Gravity.TOP or Gravity.START
                    typeface = Typeface.MONOSPACE
                    textSize = 11.5f
                }
                if (layoutParams == null) {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = 14.dp(); rightMargin = 14.dp(); bottomMargin = 4.dp() }
                }
            }

        // ── Script code (comes first so AI fill can read it) ──────────────────
        root.addView(labelRow("JavaScript Code  *"))
        val scriptField = editField(
            hint      = "// Your JavaScript here…\n// Tip: return { cleanup(){ … } } to enable auto-cleanup",
            initVal   = prefilledScript ?: existing?.script ?: "",
            multiline = true, minLines = 10
        )
        root.addView(scriptField)
        root.addView(TextView(this).apply {
            text = "▣  Paste from clipboard & replace"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(12.dp(), 9.dp(), 12.dp(), 9.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 14.dp(); rightMargin = 14.dp(); bottomMargin = 8.dp() }
            background = GradientDrawable().apply {
                setColor(Color.argb(45, 124, 111, 247))
                cornerRadius = 9.dp().toFloat()
                setStroke(1, Color.argb(120, 168, 156, 248))
            }
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val text = try {
                    clipboard.primaryClip?.let { clip ->
                        if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(this@MainActivity).toString() else ""
                    } ?: ""
                } catch (_: Exception) { "" }
                if (text.isBlank()) {
                    Toast.makeText(this@MainActivity, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                } else {
                    scriptField.setText(text)
                    scriptField.setSelection(scriptField.text.length)
                    Toast.makeText(this@MainActivity, "Script pasted", Toast.LENGTH_SHORT).show()
                }
            }
        })

        // ── Name ──────────────────────────────────────────────────────────────
        lateinit var nameField:     EditText
        lateinit var iconField:     EditText
        lateinit var categoryField: EditText

        fun doAiFill(target: String) {
            val code = scriptField.text.toString().trim()
            if (code.length < 10) {
                Toast.makeText(this, "Paste your script first, then tap AI Fill", Toast.LENGTH_SHORT).show()
                return
            }
            callGroqForScriptMeta(code) { name, icon, _, category ->
                runOnUiThread {
                    when (target) {
                        "name"     -> nameField.setText(name)
                        "icon"     -> iconField.setText(icon)
                        "category" -> categoryField.setText(category)
                        "all"      -> { nameField.setText(name); iconField.setText(icon); categoryField.setText(category) }
                    }
                }
            }
        }

        root.addView(labelRow("Script Name  *") { doAiFill("name") })
        nameField = editField("e.g. Motion Blur", initVal = existing?.name ?: "")
        root.addView(nameField)

        root.addView(labelRow("Icon (emoji or text)") { doAiFill("icon") })
        iconField = editField("e.g. 🎬", initVal = existing?.icon ?: "⚡")
        root.addView(iconField)

        root.addView(labelRow("Category (optional)") { doAiFill("category") })
        categoryField = editField("e.g. Display, Video, Utilities…", initVal = existing?.category ?: "")
        root.addView(categoryField)

        // ── Run timing ────────────────────────────────────────────────────────
        val runTimingLabel = labelRow("Run Timing")
        runTimingLabel.visibility = if (isRunScript) View.GONE else View.VISIBLE
        root.addView(runTimingLabel)
        var chosenTiming = existing?.runTiming ?: "page_end"

        val btnPageEnd   = TextView(this)
        val btnPageStart = TextView(this)
        fun timingBg(active: Boolean) = GradientDrawable().apply {
            cornerRadius = 10.dp().toFloat()
            if (active) setColor(C_ACC) else { setColor(Color.argb(25, 255, 255, 255)); setStroke(1, Color.argb(80, 168, 156, 248)) }
        }
        fun refreshTimingBtns() {
            btnPageEnd.setTextColor(if (chosenTiming == "page_end") Color.WHITE else C_SUB)
            btnPageEnd.background   = timingBg(chosenTiming == "page_end")
            btnPageStart.setTextColor(if (chosenTiming == "page_start") Color.WHITE else C_SUB)
            btnPageStart.background = timingBg(chosenTiming == "page_start")
        }
        btnPageEnd.apply {
            text = "After page loads"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(8.dp(), 7.dp(), 8.dp(), 7.dp())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6.dp() }
            setOnClickListener { chosenTiming = "page_end"; refreshTimingBtns() }
        }
        btnPageStart.apply {
            text = "At page start"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(8.dp(), 7.dp(), 8.dp(), 7.dp())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { chosenTiming = "page_start"; refreshTimingBtns() }
        }
        refreshTimingBtns()
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(14.dp(), 4.dp(), 14.dp(), 4.dp())
            addView(btnPageEnd); addView(btnPageStart)
            visibility = if (isRunScript) View.GONE else View.VISIBLE
        })

        // ── Domain filter ─────────────────────────────────────────────────────
        val domainFilterLabel = labelRow("Run only on domains (blank = everywhere)")
        domainFilterLabel.visibility = if (isRunScript) View.GONE else View.VISIBLE
        root.addView(domainFilterLabel)
        val domainsField = editField("e.g. pw.live, youtube.com", initVal = existing?.domains ?: "")
        domainsField.visibility = if (isRunScript) View.GONE else View.VISIBLE
        root.addView(domainsField)

        // ── "AI Fill All" shortcut ────────────────────────────────────────────
        root.addView(TextView(this).apply {
            text = "🤖  Fill all fields from script"
            textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(C_ACC2); gravity = Gravity.CENTER
            setPadding(0, 8.dp(), 0, 8.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 14.dp(); rightMargin = 14.dp(); topMargin = 4.dp() }
            background = GradientDrawable().apply {
                setColor(Color.argb(30, 124, 111, 247))
                cornerRadius = 10.dp().toFloat()
                setStroke(1, Color.argb(80, 168, 156, 248))
            }
            setOnClickListener { doAiFill("all") }
        })

        // ── Error / validation message ────────────────────────────────────────
        val errorText = TextView(this).apply {
            textSize = 11f; setTextColor(Color.parseColor("#FF6B6B"))
            setPadding(16.dp(), 4.dp(), 16.dp(), 4.dp())
            visibility = View.GONE
        }
        root.addView(errorText)

        root.addView(View(this).apply {
            setBackgroundColor(C_DIV)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { topMargin = 8.dp() }
        })

        // ── Buttons ───────────────────────────────────────────────────────────
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12.dp(), 10.dp(), 12.dp(), 12.dp())
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(C_BG)
        }

        // Build dialog (wrapping root in a ScrollView)
        val scrollWrap = SafeScrollView(this).apply { setBackgroundColor(C_BG); addView(root) }
        val dialog = AlertDialog.Builder(this).setView(scrollWrap).create()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(C_BG); cornerRadius = 18.dp().toFloat()
        })

        btnRow.addView(TextView(this).apply {
            text = "Cancel"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(C_SUB); gravity = Gravity.CENTER
            setPadding(18.dp(), 10.dp(), 18.dp(), 10.dp())
            background = GradientDrawable().apply {
                setColor(Color.argb(25, 255, 255, 255)); cornerRadius = 10.dp().toFloat()
                setStroke(1, Color.argb(60, 168, 156, 248))
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 8.dp() }
            setOnClickListener { dialog.dismiss() }
        })
        btnRow.addView(TextView(this).apply {
            text = if (isEdit) "💾  Save Changes" else "💾  Save Script"
            textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(18.dp(), 10.dp(), 18.dp(), 10.dp())
            background = GradientDrawable().apply {
                setColor(C_ACC); cornerRadius = 10.dp().toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                val code    = scriptField.text.toString()
                val nm      = nameField.text.toString().trim()
                val ic      = iconField.text.toString().trim().let { if (it.isBlank()) "⚡" else it }
                errorText.visibility = View.GONE

                if (code.isBlank()) {
                    errorText.text = "⚠ Script code cannot be empty"
                    errorText.visibility = View.VISIBLE; return@setOnClickListener
                }
                if (nm.isBlank()) {
                    errorText.text = "⚠ Script name cannot be empty"
                    errorText.visibility = View.VISIBLE; return@setOnClickListener
                }
                val savedScript = CustomScript(
                    id        = existing?.id ?: "cs_${System.currentTimeMillis()}",
                    name      = nm,
                    icon      = ic,
                    script    = code,
                    enabled   = existing?.enabled ?: false,
                    category  = categoryField.text.toString().trim(),
                    runTiming = chosenTiming,
                    domains   = domainsField.text.toString().trim(),
                    pinned    = existing?.pinned ?: false,
                    manualOnly = existing?.manualOnly ?: manualOnlyForNewScript
                )
                dialog.dismiss()
                onSave(savedScript)
            }
        })

        root.addView(btnRow)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.93f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        if (autoAiFill) {
            scriptField.post { doAiFill("all") }
        }
    }

    // ── JS Syntax Validator ───────────────────────────────────────────────────

    /**
     * Lightweight structural JS syntax check (no JS engine required).
     * Catches unbalanced braces, brackets, parens and unclosed strings.
     * Returns an error description or null if no obvious issues found.
     */
    private fun validateJsSyntaxBasic(code: String): String? {
        val delimiters = ArrayDeque<Char>()
        var inSingle      = false
        var inDouble      = false
        var inTemplate    = false
        var inLineComment = false
        var inBlockComment = false
        var i = 0
        while (i < code.length) {
            val c  = code[i]
            val nc = if (i + 1 < code.length) code[i + 1] else '\u0000'
            when {
                inLineComment   -> { if (c == '\n') inLineComment   = false; i++; continue }
                inBlockComment  -> {
                    if (c == '*' && nc == '/') { inBlockComment = false; i += 2 } else i++; continue
                }
                inSingle        -> { if (c == '\\') { i += 2; continue }; if (c == '\'') inSingle   = false; i++; continue }
                inDouble        -> { if (c == '\\') { i += 2; continue }; if (c == '"')  inDouble   = false; i++; continue }
                inTemplate      -> { if (c == '\\') { i += 2; continue }; if (c == '`')  inTemplate = false; i++; continue }
                c == '/' && nc == '/'  -> { inLineComment = true;  i += 2; continue }
                c == '/' && nc == '*'  -> { inBlockComment = true; i += 2; continue }
                c == '\'' -> { inSingle   = true; i++; continue }
                c == '"'  -> { inDouble   = true; i++; continue }
                c == '`'  -> { inTemplate = true; i++; continue }
                c == '{' || c == '[' || c == '(' -> delimiters.addLast(c)
                c == '}' || c == ']' || c == ')' -> {
                    val expected = when (c) {
                        '}' -> '{'
                        ']' -> '['
                        else -> '('
                    }
                    if (delimiters.isEmpty() || delimiters.removeLast() != expected) {
                        return "Mismatched '$c' near position $i"
                    }
                }
            }
            i++
        }
        if (inSingle)      return "Unclosed single-quote string"
        if (inDouble)      return "Unclosed double-quote string"
        if (inTemplate)    return "Unclosed template literal"
        if (inBlockComment)return "Unclosed block comment (/* … */)"
        if (delimiters.isNotEmpty()) {
            val missing = when (delimiters.last()) {
                '{' -> '}'
                '[' -> ']'
                else -> ')'
            }
            return "Missing closing '$missing'"
        }
        return null
    }

    // ── Groq AI autofill ─────────────────────────────────────────────────────

    private fun callGroqForScriptMeta(
        scriptCode: String,
        onResult: (name: String, icon: String, desc: String, category: String) -> Unit
    ) {
        val p2 = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val hasKey = (p2.getString(PREF_GROQ_API_KEY, "") ?: "").isNotBlank() ||
                     (p2.getString(PREF_OPENROUTER_API_KEY, "") ?: "").isNotBlank()
        if (!hasKey) {
            Toast.makeText(this, "⚠️ Add a Groq or OpenRouter key in the AI tab to use AI Fill", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "🤖 AI is reading your script…", Toast.LENGTH_SHORT).show()

        val sys = "You are a JavaScript script labeler. Output ONLY a raw single-line JSON with these 4 keys: " +
                  "\"name\" (max 30 chars, friendly display name), " +
                  "\"icon\" (single emoji matching the script purpose), " +
                  "\"description\" (max 60 chars, one line, what it does), " +
                  "\"category\" (one of: Display, Video, CSS, Utilities, Performance, Privacy, Productivity, Other). " +
                  "No markdown, no code fences, no extra text."
        val prompt = "Label this JS script:\n\n${scriptCode.take(3000)}"

        callAiApi(listOf("system" to sys, "user" to prompt)) { response, _ ->
            if (response == null) { onResult("", "⚡", "", ""); return@callAiApi }
            try {
                val raw = when {
                    response.trimStart().startsWith("{") -> response.trim()
                    else -> {
                        val s = response.indexOf("{"); val e = response.lastIndexOf("}") + 1
                        if (s >= 0 && e > s) response.substring(s, e) else response.trim()
                    }
                }
                val o = org.json.JSONObject(raw)
                onResult(
                    o.optString("name", ""),
                    o.optString("icon", "⚡"),
                    o.optString("description", ""),
                    o.optString("category", "")
                )
            } catch (_: Exception) { onResult("", "⚡", "", "") }
        }
    }

    // ── Import / Export ───────────────────────────────────────────────────────

    private fun exportCustomScripts(manualOnly: Boolean) {
        val scriptsToExport = customScriptsList.filter { it.manualOnly == manualOnly }
        val typeLabel = if (manualOnly) "Run" else "Toggle"
        if (scriptsToExport.isEmpty()) {
            Toast.makeText(this, "No $typeLabel scripts to export", Toast.LENGTH_SHORT).show(); return
        }
        val arr = org.json.JSONArray()
        scriptsToExport.forEach { cs ->
            arr.put(org.json.JSONObject()
                .put("id", cs.id).put("name", cs.name).put("icon", cs.icon)
                .put("script", cs.script).put("enabled", cs.enabled)
                .put("category", cs.category).put("runTiming", cs.runTiming)
                .put("domains", cs.domains).put("pinned", cs.pinned)
                .put("manualOnly", cs.manualOnly))
        }
        val json = arr.toString(2)
        try {
            val f = File(cacheDir, "custom_${typeLabel.lowercase()}_scripts_export.json")
            f.writeText(json)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "${packageName}.fileprovider", f)
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "$typeLabel Scripts Export")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Export ${scriptsToExport.size} $typeLabel scripts"))
        } catch (_: Exception) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("custom_scripts", json))
            Toast.makeText(
                this,
                "📋 $typeLabel scripts JSON copied to clipboard (${scriptsToExport.size} scripts)",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    @SuppressLint("SetTextI18n")
    private fun importCustomScripts(manualOnly: Boolean) {
        pendingCustomScriptImportManualOnly = manualOnly
        val typeLabel = if (manualOnly) "Run" else "Toggle"
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp + 0.5f).toInt()
        val C_BG   = Color.parseColor("#1A1836")
        val C_TEXT = Color.parseColor("#EDE9FF")
        val C_SUB  = Color.parseColor("#9892C8")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C_BG); setPadding(16.dp(), 16.dp(), 16.dp(), 8.dp())
        }
        root.addView(TextView(this).apply {
            text = "📥  Import $typeLabel Scripts"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(C_TEXT); setPadding(0, 0, 0, 4.dp())
        })
        root.addView(TextView(this).apply {
            text = "Paste JSON exported from this app or choose its JSON file.\n" +
                "Imported scripts will be saved as $typeLabel scripts and start disabled. Duplicate IDs are skipped."
            textSize = 11f; setTextColor(C_SUB); setPadding(0, 0, 0, 10.dp())
        })
        val pasteField = EditText(this).apply {
            hint = "[{\"id\":\"cs_…\",\"name\":\"…\", …}]"
            textSize = 11f; setTextColor(C_TEXT); setHintTextColor(C_SUB)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F0D2B")); cornerRadius = 10.dp().toFloat()
                setStroke(1, Color.argb(80, 168, 156, 248))
            }
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
            minLines = 6; isSingleLine = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setHorizontallyScrolling(false)
        }

        val importActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8.dp() }
        }
        importActions.addView(TextView(this).apply {
            text = "📋"; textSize = 18f; gravity = Gravity.CENTER
            setTextColor(C_TEXT)
            contentDescription = "Paste JSON from clipboard"
            minWidth = 48.dp(); minHeight = 44.dp()
            background = GradientDrawable().apply {
                setColor(Color.argb(38, 124, 111, 247))
                cornerRadius = 9.dp().toFloat()
                setStroke(1, Color.argb(90, 168, 156, 248))
            }
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val text = try {
                    clipboard.primaryClip?.let { clip ->
                        if (clip.itemCount > 0) {
                            clip.getItemAt(0).coerceToText(this@MainActivity)?.toString().orEmpty()
                        } else ""
                    }.orEmpty()
                } catch (_: Exception) { "" }
                if (text.isBlank()) {
                    Toast.makeText(this@MainActivity, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                } else {
                    pasteField.setText(text)
                    pasteField.setSelection(pasteField.text.length)
                    Toast.makeText(this@MainActivity, "JSON pasted", Toast.LENGTH_SHORT).show()
                }
            }
        })
        importActions.addView(TextView(this).apply {
            text = "📂  Choose JSON file"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(C_TEXT)
            minHeight = 44.dp()
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { leftMargin = 8.dp() }
            background = GradientDrawable().apply {
                setColor(Color.argb(38, 124, 111, 247))
                cornerRadius = 9.dp().toFloat()
                setStroke(1, Color.argb(90, 168, 156, 248))
            }
            setOnClickListener {
                try {
                    customScriptJsonPickerLauncher.launch(
                        arrayOf("application/json", "text/*", "application/octet-stream")
                    )
                } catch (error: Exception) {
                    Toast.makeText(
                        this@MainActivity,
                        "Could not open file picker: ${error.message?.take(80) ?: "unknown error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        })
        root.addView(importActions)
        root.addView(pasteField)

        val dialog = AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton("Import", null)
            .setNegativeButton("Cancel", null)
            .create()
        pendingCustomScriptImportDialog = dialog
        dialog.setOnDismissListener {
            if (pendingCustomScriptImportDialog === dialog) {
                pendingCustomScriptImportDialog = null
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (importCustomScriptsJson(pasteField.text.toString(), manualOnly)) dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun importCustomScriptsJson(rawJson: String, targetManualOnly: Boolean? = null): Boolean {
        val raw = rawJson.trim()
        if (raw.isBlank()) {
            Toast.makeText(this, "Nothing to import", Toast.LENGTH_SHORT).show()
            return false
        }
        val typeLabel = targetManualOnly?.let { if (it) "Run" else "Toggle" }.orEmpty()
        val importedTypeLabel = if (typeLabel.isBlank()) "" else "$typeLabel "

        return try {
            val arr = org.json.JSONArray(raw)
            val existingIds = customScriptsList.mapTo(mutableSetOf()) { it.id }
            val toImport = mutableListOf<CustomScript>()
            var skipped = 0
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id").ifBlank { "cs_${System.currentTimeMillis()}_$i" }
                if (!existingIds.add(id)) {
                    skipped++
                    continue
                }
                toImport.add(
                    CustomScript(
                        id = id,
                        name = o.optString("name", "Imported Script"),
                        icon = o.optString("icon", "⚡"),
                        script = o.optString("script", ""),
                        enabled = false,
                        category = o.optString("category", ""),
                        runTiming = o.optString("runTiming", "page_end"),
                        domains = o.optString("domains", ""),
                        pinned = o.optBoolean("pinned", false),
                        manualOnly = targetManualOnly ?: o.optBoolean("manualOnly", false)
                    )
                )
            }
            customScriptsList.addAll(toImport)
            movePinnedScriptsToTop()
            persistCustomScripts()
            Toast.makeText(
                this,
                "✓ Imported ${toImport.size} ${importedTypeLabel}script${if (toImport.size != 1) "s" else ""}" +
                    if (skipped > 0) " ($skipped skipped)" else "",
                Toast.LENGTH_LONG
            ).show()
            binding.root.post { refreshPanelContent() }
            true
        } catch (error: Exception) {
            Toast.makeText(
                this,
                "⚠ Invalid JSON: ${error.message?.take(80) ?: "invalid file"}",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }
}

class PipActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MainActivity.dispatchPipAction(intent.action)
    }
}

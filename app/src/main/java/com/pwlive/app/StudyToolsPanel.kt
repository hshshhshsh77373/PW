package com.pwlive.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.print.PrintJob
import android.print.PrintManager
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * The learning and page-print actions that are available only in Main PW's
 * floating Settings Panel > Tools chip.
 */
internal class StudyToolsPanel(
    private val context: Context,
    private val webView: WebView,
    private val preferences: SharedPreferences,
    private val onRefreshPanel: () -> Unit,
    private val onOpenUrl: (String) -> Unit
) {
    private data class SavedLesson(
        val id: String,
        val label: String,
        val url: String,
        val savedAt: Long
    )

    private data class PrintTarget(
        val id: String,
        val label: String,
        val scrollHeight: Int,
        val visibleHeight: Int,
        val scrollWidth: Int,
        val visibleWidth: Int
    )

    private data class Palette(
        val row: Int,
        val accent: Int,
        val accent2: Int,
        val text: Int,
        val sub: Int,
        val divider: Int,
        val danger: Int
    )

    private var findPanelOpen = false
    private var findQuery = ""
    private var findMatchCount = 0
    private var findActiveOrdinal = -1
    private var findCountLabel: TextView? = null
    private var activeFindListener: WebView.FindListener? = null

    private var savedLessonsPanelOpen = false
    private var saveFormOpen = false
    private var editingLessonId: String? = null
    private var pendingDeleteLessonId: String? = null
    private var savedLessonsLoadFailed = false
    private var savedLessons = readSavedLessons()

    private var advancedPrintOpen = false
    private var printScanInProgress = false
    private var printScanError: String? = null
    private var printTargets = emptyList<PrintTarget>()
    private var printScanGeneration = 0
    private val printHandler = Handler(Looper.getMainLooper())
    private var activePrintJob: PrintJob? = null
    private var printJobWatcher: Runnable? = null

    fun buildView(
        rowColor: Int,
        accentColor: Int,
        accent2Color: Int,
        textColor: Int,
        subColor: Int,
        dividerColor: Int,
        dangerColor: Int
    ): View {
        val palette = Palette(
            rowColor, accentColor, accent2Color, textColor, subColor,
            dividerColor, dangerColor
        )
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(), 8.dp(), 12.dp(), 6.dp())
        }

        root.addView(TextView(context).apply {
            text = "PAGE & LEARNING TOOLS"
            textSize = 10f
            letterSpacing = 0.1f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.sub)
            setPadding(4.dp(), 2.dp(), 4.dp(), 9.dp())
        })

        root.addView(featureCard(
            icon = "⌕",
            title = "Find on Page",
            subtitle = "Search and move through matches",
            actionText = if (findPanelOpen) "Close" else "Find",
            accent = palette.accent,
            palette = palette
        ) {
            if (findPanelOpen) closeFindPanel() else findPanelOpen = true
            onRefreshPanel()
        })

        root.addView(featureCard(
            icon = "🔖",
            title = "Saved Lessons",
            subtitle = if (savedLessonsLoadFailed) {
                "Saved list needs attention"
            } else {
                "${savedLessons.size} saved · quick access"
            },
            actionText = if (savedLessonsPanelOpen) "Close" else "Open",
            accent = palette.accent2,
            palette = palette
        ) {
            savedLessonsPanelOpen = !savedLessonsPanelOpen
            if (!savedLessonsPanelOpen) {
                saveFormOpen = false
                editingLessonId = null
                pendingDeleteLessonId = null
            }
            onRefreshPanel()
        })

        root.addView(featureCard(
            icon = "▤",
            title = "Advanced Print",
            subtitle = "Scan page scroll areas and print by section",
            actionText = if (advancedPrintOpen) "Close" else "Open",
            accent = palette.accent,
            palette = palette
        ) {
            advancedPrintOpen = !advancedPrintOpen
            printScanGeneration++
            printScanInProgress = false
            if (advancedPrintOpen) {
                scanPrintTargets()
            } else {
                printTargets = emptyList()
                printScanError = null
            }
            onRefreshPanel()
        })

        if (findPanelOpen) {
            root.addView(findPanel(palette))
        }
        if (savedLessonsPanelOpen) {
            root.addView(savedLessonsPanel(palette))
        }
        if (advancedPrintOpen) {
            root.addView(advancedPrintPanel(palette))
        }
        return root
    }

    /** Clear page highlights whenever the panel or Tools chip is hidden. */
    fun onPanelHidden() {
        closeFindPanel()
        savedLessonsPanelOpen = false
        saveFormOpen = false
        editingLessonId = null
        pendingDeleteLessonId = null
        advancedPrintOpen = false
        printScanGeneration++
        printScanInProgress = false
    }

    /** A new document invalidates any count/highlights from the old page. */
    fun onPageNavigationStarted() {
        printScanGeneration++
        printScanInProgress = false
        printTargets = emptyList()
        printScanError = null
        restorePrintOverrides()
        val shouldRefresh = advancedPrintOpen || findPanelOpen
        if (findPanelOpen || findQuery.isNotBlank()) {
            closeFindPanel()
        }
        if (shouldRefresh) onRefreshPanel()
    }

    fun dispose() {
        closeFindPanel()
        printScanGeneration++
        printHandler.removeCallbacksAndMessages(null)
        printJobWatcher = null
        activePrintJob = null
        restorePrintOverrides()
    }

    private fun featureCard(
        icon: String,
        title: String,
        subtitle: String,
        actionText: String,
        accent: Int,
        palette: Palette,
        action: () -> Unit
    ): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(), 11.dp(), 10.dp(), 11.dp())
            background = cardBackground(accent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 9.dp() }
        }

        card.addView(TextView(context).apply {
            text = icon
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(accent)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(38, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            layoutParams = LinearLayout.LayoutParams(38.dp(), 38.dp()).apply {
                rightMargin = 11.dp()
            }
        })

        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        labels.addView(TextView(context).apply {
            text = title
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.text)
            maxLines = 1
        })
        labels.addView(TextView(context).apply {
            text = subtitle
            textSize = 10.5f
            setTextColor(palette.sub)
            setPadding(0, 2.dp(), 0, 0)
            maxLines = 2
        })
        card.addView(labels)
        card.addView(pill(actionText, accent, Color.WHITE, palette, action))
        card.setOnClickListener { action() }
        return card
    }

    private fun findPanel(palette: Palette): View {
        val card = panelCard(palette.accent)
        addPanelHeading(card, "Search this page", "Find text in the current lesson or notes.", palette)

        val searchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = verticalParams(top = 12)
        }
        val input = EditText(context).apply {
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Type a word or phrase"
            setHintTextColor(palette.sub)
            setTextColor(palette.text)
            textSize = 13f
            setPadding(12.dp(), 8.dp(), 10.dp(), 8.dp())
            background = fieldBackground(palette.accent)
            layoutParams = LinearLayout.LayoutParams(0, 44.dp(), 1f)
            setText(findQuery)
            setSelection(text?.length ?: 0)
        }
        val resultLabel = TextView(context).apply {
            text = findSummary()
            textSize = 10.5f
            setTextColor(palette.sub)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, 34.dp(), 1f)
        }
        findCountLabel = resultLabel

        val searchButton = pill("Search", palette.accent, Color.WHITE, palette) {
            searchFor(input.text?.toString().orEmpty(), resultLabel)
            hideKeyboard(input)
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchFor(input.text?.toString().orEmpty(), resultLabel)
                hideKeyboard(input)
                true
            } else {
                false
            }
        }
        searchRow.addView(input)
        searchRow.addView(searchButton.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, 36.dp()
            ).apply { leftMargin = 7.dp() }
        })
        card.addView(searchRow)

        val resultRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = verticalParams(top = 6)
        }
        resultRow.addView(resultLabel)
        resultRow.addView(pill("Clear", palette.row, palette.accent2, palette) {
            input.setText("")
            findQuery = ""
            clearMatches()
            resultLabel.text = "Enter a phrase to search"
        })
        card.addView(resultRow)

        val navigationRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = verticalParams(top = 8)
        }
        navigationRow.addView(pill("‹  Previous", palette.row, palette.accent2, palette) {
            if (findQuery.isNotBlank() && findMatchCount > 0) webView.findNext(false)
        }, LinearLayout.LayoutParams(0, 36.dp(), 1f).apply { rightMargin = 5.dp() })
        navigationRow.addView(pill("Next  ›", palette.accent, Color.WHITE, palette) {
            if (findQuery.isNotBlank() && findMatchCount > 0) webView.findNext(true)
        }, LinearLayout.LayoutParams(0, 36.dp(), 1f).apply { leftMargin = 5.dp() })
        card.addView(navigationRow)

        if (findQuery.isNotBlank()) {
            input.post {
                if (findPanelOpen && input.text?.toString() == findQuery) {
                    searchFor(findQuery, resultLabel)
                }
            }
        }
        return card
    }

    private fun savedLessonsPanel(palette: Palette): View {
        val card = panelCard(palette.accent2)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headingColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headingColumn.addView(TextView(context).apply {
            text = "Your saved lessons"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.text)
        })
        headingColumn.addView(TextView(context).apply {
            text = "Stored on this device"
            textSize = 10.5f
            setTextColor(palette.sub)
            setPadding(0, 2.dp(), 0, 0)
        })
        header.addView(headingColumn)
        header.addView(pill(
            savedLessons.size.toString(),
            palette.row,
            palette.accent2,
            palette
        ) {})
        card.addView(header)

        if (savedLessonsLoadFailed) {
            card.addView(TextView(context).apply {
                text = "The saved list could not be read. It has been left unchanged; try restarting the app."
                textSize = 11f
                setTextColor(palette.danger)
                setPadding(0, 12.dp(), 0, 4.dp())
            })
            return card
        }

        val currentUrl = webView.url.orEmpty()
        val canSaveCurrent = isSavableUrl(currentUrl)
        card.addView(pill(
            "＋  Save current lesson",
            if (canSaveCurrent) palette.accent else palette.row,
            if (canSaveCurrent) Color.WHITE else palette.sub,
            palette
        ) {
            if (canSaveCurrent) {
                saveFormOpen = !saveFormOpen
                editingLessonId = null
                pendingDeleteLessonId = null
                onRefreshPanel()
            } else {
                Toast.makeText(context, "Open a web lesson or notes page first.", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            isEnabled = canSaveCurrent
            alpha = if (canSaveCurrent) 1f else 0.7f
            layoutParams = verticalParams(top = 12)
        })

        if (saveFormOpen) {
            card.addView(saveCurrentForm(palette, currentUrl))
        }
        card.addView(TextView(context).apply {
            text = if (savedLessons.isEmpty()) "QUICK ACCESS" else "SAVED · ${savedLessons.size}"
            textSize = 9.5f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.sub)
            setPadding(2.dp(), 14.dp(), 2.dp(), 7.dp())
        })

        if (savedLessons.isEmpty()) {
            card.addView(TextView(context).apply {
                text = "Your saved lessons will appear here."
                textSize = 11f
                setTextColor(palette.sub)
                setPadding(2.dp(), 4.dp(), 2.dp(), 2.dp())
            })
        } else {
            savedLessons.sortedByDescending { it.savedAt }.forEachIndexed { index, lesson ->
                card.addView(savedLessonRow(lesson, palette))
                if (index < savedLessons.size - 1) {
                    card.addView(View(context).apply {
                        setBackgroundColor(palette.divider)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, 1
                        ).apply {
                            topMargin = 8.dp()
                            bottomMargin = 8.dp()
                        }
                    })
                }
            }
        }
        return card
    }

    private fun advancedPrintPanel(palette: Palette): View {
        val card = panelCard(palette.accent)
        addPanelHeading(
            card,
            "Print a page or scroll area",
            "Scans vertical and horizontal areas in this page. Embedded frames and shadow-root content are not scanned.",
            palette
        )

        card.addView(pill(
            if (printScanInProgress) "Scanning…" else "↻  Scan again",
            palette.row,
            if (printScanInProgress) palette.sub else palette.accent2,
            palette
        ) {
            if (!printScanInProgress) scanPrintTargets()
        }.apply {
            isEnabled = !printScanInProgress
            alpha = if (printScanInProgress) 0.65f else 1f
            layoutParams = verticalParams(top = 10)
        })

        if (printScanInProgress && printTargets.isEmpty()) {
            card.addView(TextView(context).apply {
                text = "Checking the current page for scrollable content…"
                textSize = 10.5f
                setTextColor(palette.sub)
                setPadding(2.dp(), 10.dp(), 2.dp(), 2.dp())
            })
        } else if (printScanError != null) {
            card.addView(TextView(context).apply {
                text = printScanError
                textSize = 10.5f
                setTextColor(palette.danger)
                setPadding(2.dp(), 10.dp(), 2.dp(), 2.dp())
            })
        } else if (printTargets.isEmpty()) {
            card.addView(TextView(context).apply {
                text = "No scan results yet. Try scanning again after the page finishes loading."
                textSize = 10.5f
                setTextColor(palette.sub)
                setPadding(2.dp(), 10.dp(), 2.dp(), 2.dp())
            })
        } else {
            card.addView(TextView(context).apply {
                text = "CHOOSE WHAT TO PRINT"
                textSize = 9.5f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.sub)
                setPadding(2.dp(), 13.dp(), 2.dp(), 7.dp())
            })
            printTargets.forEachIndexed { index, target ->
                if (index > 0) {
                    card.addView(View(context).apply {
                        setBackgroundColor(palette.divider)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, 1
                        ).apply {
                            topMargin = 7.dp()
                            bottomMargin = 7.dp()
                        }
                    })
                }
                card.addView(printTargetRow(target, palette))
            }
        }
        card.addView(TextView(context).apply {
            text = "Print opens Android’s system preview. Scroll containers are expanded for the print job and restored afterward."
            textSize = 9.5f
            setTextColor(palette.sub)
            setPadding(2.dp(), 10.dp(), 2.dp(), 0)
        })
        return card
    }

    private fun printTargetRow(target: PrintTarget, palette: Palette): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        labels.addView(TextView(context).apply {
            text = target.label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.text)
            maxLines = 2
        })
        labels.addView(TextView(context).apply {
            text = if (target.id == PAGE_PRINT_TARGET_ID) {
                "Entire page · ${target.scrollWidth} × ${target.scrollHeight} px"
            } else {
                "${target.scrollWidth} × ${target.scrollHeight} px content · " +
                    "${target.visibleWidth} × ${target.visibleHeight} px visible"
            }
            textSize = 9.5f
            setTextColor(palette.sub)
            setPadding(0, 2.dp(), 4.dp(), 0)
            maxLines = 2
        })
        row.addView(labels)
        row.addView(pill(
            "Flash",
            palette.row,
            palette.accent2,
            palette
        ) {
            flashPrintTarget(target)
        }.apply {
            contentDescription = "Flash ${target.label} on the page"
            setPadding(8.dp(), 7.dp(), 8.dp(), 7.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 5.dp() }
        })
        val currentJob = activePrintJob
        val canStart = currentJob == null || isPrintJobFinished(currentJob)
        row.addView(pill(
            "Print",
            if (canStart) palette.accent else palette.row,
            if (canStart) Color.WHITE else palette.sub,
            palette
        ) {
            startPrint(target)
        }.apply {
            isEnabled = canStart
            alpha = if (canStart) 1f else 0.65f
            setPadding(8.dp(), 7.dp(), 8.dp(), 7.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 5.dp() }
        })
        return row
    }

    private fun flashPrintTarget(target: PrintTarget) {
        try {
            webView.evaluateJavascript(flashPrintTargetScript(target.id)) { result ->
                if (result?.trim() != "true") {
                    Toast.makeText(
                        context,
                        "That area is no longer on the page. Scan again.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not highlight a scrollable print area", error)
            Toast.makeText(context, "Could not highlight that area.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun flashPrintTargetScript(targetId: String): String {
        val quotedTargetId = JSONObject.quote(targetId)
        return """
            (function() {
              var doc = document;
              var targetId = $quotedTargetId;
              var isPage = targetId === '$PAGE_PRINT_TARGET_ID';
              var target = isPage
                ? (doc.body || doc.documentElement)
                : ((window.__pwAdvancedPrintTargets || [])[Number(targetId)] || null);
              if (!target || !target.isConnected || !doc.documentElement) return false;

              var previous = window.__pwAdvancedPrintFlash;
              if (previous) {
                if (previous.frame) cancelAnimationFrame(previous.frame);
                if (previous.overlay && previous.overlay.parentNode) {
                  previous.overlay.parentNode.removeChild(previous.overlay);
                }
                delete window.__pwAdvancedPrintFlash;
              }

              try {
                if (isPage) {
                  window.scrollTo({ top: 0, left: 0, behavior: 'smooth' });
                } else {
                  target.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'center' });
                }
              } catch (_) {}

              var overlay = doc.createElement('div');
              overlay.setAttribute('aria-hidden', 'true');
              overlay.style.cssText =
                'position:fixed;z-index:2147483647;pointer-events:none;box-sizing:border-box;' +
                'border:4px solid #A89CF8;border-radius:10px;' +
                'background:rgba(124,111,247,0.10);' +
                'box-shadow:0 0 0 2px rgba(255,255,255,0.75),0 0 24px rgba(124,111,247,0.95);' +
                'opacity:0.45;transition:opacity 100ms linear;';
              doc.documentElement.appendChild(overlay);

              var state = { overlay: overlay, frame: 0 };
              window.__pwAdvancedPrintFlash = state;
              function positionOverlay() {
                var rect = isPage
                  ? { left: 3, top: 3, width: window.innerWidth - 6, height: window.innerHeight - 6 }
                  : target.getBoundingClientRect();
                overlay.style.left = rect.left + 'px';
                overlay.style.top = rect.top + 'px';
                overlay.style.width = Math.max(0, rect.width) + 'px';
                overlay.style.height = Math.max(0, rect.height) + 'px';
              }
              function removeOverlay() {
                if (window.__pwAdvancedPrintFlash !== state) return;
                if (overlay.parentNode) overlay.parentNode.removeChild(overlay);
                delete window.__pwAdvancedPrintFlash;
              }
              function pulse() {
                if (window.__pwAdvancedPrintFlash !== state) return;
                positionOverlay();
                var elapsed = Date.now() - pulse.startedAt;
                overlay.style.opacity = String(0.4 + 0.6 * Math.abs(Math.sin(elapsed / 190)));
                if (elapsed < 2200) {
                  state.frame = requestAnimationFrame(pulse);
                } else {
                  removeOverlay();
                }
              }
              function followScroll() {
                if (window.__pwAdvancedPrintFlash !== state) return;
                positionOverlay();
                if (Date.now() - state.startedAt < 900) {
                  state.frame = requestAnimationFrame(followScroll);
                } else {
                  pulse.startedAt = Date.now();
                  pulse();
                }
              }
              state.startedAt = Date.now();
              state.frame = requestAnimationFrame(followScroll);
              return true;
            })();
        """.trimIndent()
    }

    private fun scanPrintTargets() {
        val requestGeneration = ++printScanGeneration
        printScanInProgress = true
        printScanError = null
        printTargets = emptyList()
        onRefreshPanel()
        try {
            webView.evaluateJavascript(PRINT_SCAN_SCRIPT) { rawResult ->
                if (requestGeneration != printScanGeneration) return@evaluateJavascript
                printScanInProgress = false
                try {
                    val array = JSONArray(rawResult ?: "[]")
                    printTargets = buildList {
                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index) ?: continue
                            val id = item.optString("id")
                            if (id.isBlank()) continue
                            add(PrintTarget(
                                id = id,
                                label = item.optString("label", "Scrollable section")
                                    .take(MAX_PRINT_LABEL_LENGTH),
                                scrollHeight = item.optInt("scrollHeight").coerceAtLeast(0),
                                visibleHeight = item.optInt("visibleHeight").coerceAtLeast(0),
                                scrollWidth = item.optInt("scrollWidth").coerceAtLeast(0),
                                visibleWidth = item.optInt("visibleWidth").coerceAtLeast(0)
                            ))
                        }
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "Could not read scrollable print areas", error)
                    printTargets = emptyList()
                    printScanError = "Could not scan this page. Reload it and try again."
                }
                onRefreshPanel()
            }
        } catch (error: RuntimeException) {
            if (requestGeneration != printScanGeneration) return
            printScanInProgress = false
            printScanError = "Could not scan this page. Reload it and try again."
            Log.w(TAG, "Could not scan scrollable print areas", error)
            onRefreshPanel()
        }
    }

    private fun startPrint(target: PrintTarget) {
        val existingJob = activePrintJob
        if (existingJob != null && !isPrintJobFinished(existingJob)) {
            Toast.makeText(context, "Finish or cancel the current print job first.", Toast.LENGTH_SHORT).show()
            return
        }
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (manager == null) {
            Toast.makeText(context, "Android printing is not available on this device.", Toast.LENGTH_LONG).show()
            return
        }
        val pageUrl = webView.url.orEmpty()
        try {
            webView.evaluateJavascript(preparePrintScript(target.id)) { result ->
                if (webView.url.orEmpty() != pageUrl) {
                    restorePrintOverrides()
                    Toast.makeText(context, "The page changed before printing could start.", Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }
                if (result?.trim() != "true") {
                    Toast.makeText(context, "That scroll area is no longer available. Scan again.", Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }
                try {
                    val jobName = printJobName(target.label)
                    val adapter = webView.createPrintDocumentAdapter(jobName)
                    val job = manager.print(jobName, adapter, null)
                    activePrintJob = job
                    watchPrintJob(job)
                    onRefreshPanel()
                } catch (error: RuntimeException) {
                    restorePrintOverrides()
                    Log.e(TAG, "Could not start print job", error)
                    Toast.makeText(context, "Could not open Android print preview.", Toast.LENGTH_LONG).show()
                }
            }
        } catch (error: RuntimeException) {
            restorePrintOverrides()
            Log.e(TAG, "Could not prepare page for printing", error)
            Toast.makeText(context, "Could not prepare this page for printing.", Toast.LENGTH_LONG).show()
        }
    }

    private fun printJobName(targetLabel: String): String {
        val title = webView.title?.trim().orEmpty().ifBlank { targetLabel }
        return "Main PW - ${title.replace(Regex("\\s+"), " ").take(80)}"
    }

    private fun watchPrintJob(job: PrintJob) {
        printJobWatcher?.let { printHandler.removeCallbacks(it) }
        val watcher = object : Runnable {
            override fun run() {
                if (activePrintJob !== job) return
                if (isPrintJobFinished(job)) {
                    activePrintJob = null
                    printJobWatcher = null
                    restorePrintOverrides()
                    if (advancedPrintOpen) onRefreshPanel()
                } else {
                    printHandler.postDelayed(this, PRINT_JOB_POLL_INTERVAL_MS)
                }
            }
        }
        printJobWatcher = watcher
        printHandler.postDelayed(watcher, PRINT_JOB_POLL_INTERVAL_MS)
    }

    private fun isPrintJobFinished(job: PrintJob): Boolean =
        job.isCompleted || job.isCancelled || job.isFailed

    private fun restorePrintOverrides() {
        runCatching {
            webView.evaluateJavascript(PRINT_CLEANUP_SCRIPT, null)
        }.onFailure { error ->
            Log.w(TAG, "Could not restore print-only page styles", error)
        }
    }

    private fun preparePrintScript(targetId: String): String {
        val quotedTargetId = JSONObject.quote(targetId)
        return """
            (function() {
              var doc = document;
              var body = doc.body;
              var head = doc.head;
              if (!body || !head) return false;
              var existing = window.__pwAdvancedPrintState;
              if (existing) {
                existing.attributes.forEach(function(item) {
                  if (item.had) item.element.setAttribute(item.name, item.value);
                  else item.element.removeAttribute(item.name);
                });
                if (existing.style && existing.style.parentNode) existing.style.parentNode.removeChild(existing.style);
                delete window.__pwAdvancedPrintState;
              }
              var targetId = $quotedTargetId;
              var target = targetId === '$PAGE_PRINT_TARGET_ID'
                ? (doc.scrollingElement || doc.documentElement)
                : ((window.__pwAdvancedPrintTargets || [])[Number(targetId)] || null);
              if (!target || !target.isConnected) return false;
              var state = { attributes: [], style: null };
              function mark(element, name) {
                state.attributes.push({
                  element: element,
                  name: name,
                  had: element.hasAttribute(name),
                  value: element.getAttribute(name)
                });
                element.setAttribute(name, '1');
              }
              function canExpand(element) {
                return element.scrollHeight > element.clientHeight ||
                  element.scrollWidth > element.clientWidth;
              }
              var selector = 'data-pw-advanced-print-target';
              var expandSelector = 'data-pw-advanced-print-expand';
              var ancestorSelector = 'data-pw-advanced-print-ancestor';
              var hideSelector = 'data-pw-advanced-print-hide';
              mark(doc.documentElement, expandSelector);
              mark(body, expandSelector);
              if (targetId === '$PAGE_PRINT_TARGET_ID') {
                Array.prototype.forEach.call(body.querySelectorAll('*'), function(element) {
                  if (canExpand(element)) mark(element, expandSelector);
                });
              } else {
                mark(target, selector);
                if (canExpand(target)) mark(target, expandSelector);
                Array.prototype.forEach.call(target.querySelectorAll('*'), function(element) {
                  if (canExpand(element)) mark(element, expandSelector);
                });
                var keep = new Set([target]);
                var parent = target.parentElement;
                while (parent && parent !== doc.documentElement) {
                  keep.add(parent);
                  if (parent !== body) mark(parent, ancestorSelector);
                  parent = parent.parentElement;
                }
                Array.prototype.forEach.call(body.querySelectorAll('*'), function(element) {
                  if (!keep.has(element) && !target.contains(element)) mark(element, hideSelector);
                });
              }
              var style = doc.createElement('style');
              style.setAttribute('data-pw-advanced-print-style', '1');
              style.media = 'print';
              style.textContent =
                '@media print {' +
                'html,body{height:auto!important;min-height:0!important;max-height:none!important;overflow:visible!important;}' +
                '[data-pw-advanced-print-hide="1"]{display:none!important;}' +
                '[data-pw-advanced-print-expand="1"]{height:auto!important;min-height:0!important;max-height:none!important;overflow:visible!important;overflow-x:visible!important;overflow-y:visible!important;contain:none!important;}' +
                '[data-pw-advanced-print-ancestor="1"]{position:static!important;height:auto!important;max-height:none!important;overflow:visible!important;contain:none!important;transform:none!important;}' +
                '[data-pw-advanced-print-target="1"]{position:static!important;width:auto!important;max-width:none!important;height:auto!important;max-height:none!important;overflow:visible!important;overflow-x:visible!important;overflow-y:visible!important;contain:none!important;transform:none!important;}' +
                '}';
              state.style = style;
              window.__pwAdvancedPrintState = state;
              head.appendChild(style);
              return true;
            })();
        """.trimIndent()
    }

    private fun saveCurrentForm(palette: Palette, currentUrl: String): View {
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = innerCardBackground(palette.accent2)
            setPadding(10.dp(), 10.dp(), 10.dp(), 10.dp())
            layoutParams = verticalParams(top = 9)
        }
        form.addView(TextView(context).apply {
            text = "Give this lesson a label"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.text)
        })
        val labelInput = labelEditText(defaultLessonLabel(currentUrl), palette)
        form.addView(labelInput, verticalParams(top = 7))
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = verticalParams(top = 8)
        }
        actions.addView(pill("Cancel", palette.row, palette.sub, palette) {
            saveFormOpen = false
            onRefreshPanel()
        })
        actions.addView(pill("Save lesson", palette.accent, Color.WHITE, palette) {
            val label = labelInput.text?.toString()?.trim().orEmpty()
            if (label.isBlank()) {
                labelInput.error = "Enter a label"
            } else if (!isSavableUrl(currentUrl)) {
                Toast.makeText(context, "This page cannot be saved as a lesson.", Toast.LENGTH_SHORT).show()
            } else {
                saveLesson(label.take(MAX_LABEL_LENGTH), currentUrl)
                saveFormOpen = false
                onRefreshPanel()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, 36.dp()
        ).apply { leftMargin = 7.dp() })
        form.addView(actions)
        return form
    }

    private fun savedLessonRow(lesson: SavedLesson, palette: Palette): View {
        val item = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(9.dp(), 8.dp(), 8.dp(), 8.dp())
            background = innerCardBackground(palette.accent2)
            layoutParams = verticalParams()
        }

        if (editingLessonId == lesson.id) {
            item.addView(TextView(context).apply {
                text = "Rename saved lesson"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.text)
            })
            val input = labelEditText(lesson.label, palette)
            item.addView(input, verticalParams(top = 7))
            val buttons = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = verticalParams(top = 7)
            }
            buttons.addView(pill("Cancel", palette.row, palette.sub, palette) {
                editingLessonId = null
                onRefreshPanel()
            })
            buttons.addView(pill("Save", palette.accent, Color.WHITE, palette) {
                val label = input.text?.toString()?.trim().orEmpty()
                if (label.isBlank()) {
                    input.error = "Enter a label"
                } else {
                    replaceLesson(lesson.copy(label = label.take(MAX_LABEL_LENGTH)))
                    editingLessonId = null
                    onRefreshPanel()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, 36.dp()
            ).apply { leftMargin = 7.dp() })
            item.addView(buttons)
            return item
        }

        if (pendingDeleteLessonId == lesson.id) {
            item.addView(TextView(context).apply {
                text = "Remove “${lesson.label}” from Saved Lessons?"
                textSize = 11.5f
                setTextColor(palette.text)
                maxLines = 2
            })
            val buttons = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = verticalParams(top = 8)
            }
            buttons.addView(pill("Keep", palette.row, palette.sub, palette) {
                pendingDeleteLessonId = null
                onRefreshPanel()
            })
            buttons.addView(pill("Remove", palette.danger, Color.WHITE, palette) {
                deleteLesson(lesson.id)
                pendingDeleteLessonId = null
                onRefreshPanel()
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, 36.dp()
            ).apply { leftMargin = 7.dp() })
            item.addView(buttons)
            return item
        }

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleColumn.addView(TextView(context).apply {
            text = lesson.label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.text)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titleColumn.addView(TextView(context).apply {
            text = displayAddress(lesson.url)
            textSize = 10f
            setTextColor(palette.sub)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setPadding(0, 3.dp(), 0, 0)
        })
        top.addView(titleColumn)

        val more = TextView(context).apply {
            text = "⋮"
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(palette.accent2)
            contentDescription = "Manage ${lesson.label}"
            layoutParams = LinearLayout.LayoutParams(34.dp(), 36.dp()).apply {
                leftMargin = 4.dp()
            }
        }
        more.setOnClickListener { anchor ->
            PopupMenu(context, anchor).apply {
                menu.add("Rename").setOnMenuItemClickListener {
                    editingLessonId = lesson.id
                    pendingDeleteLessonId = null
                    onRefreshPanel()
                    true
                }
                menu.add("Remove").setOnMenuItemClickListener {
                    pendingDeleteLessonId = lesson.id
                    editingLessonId = null
                    onRefreshPanel()
                    true
                }
            }.show()
        }
        top.addView(more)
        item.addView(top)
        item.addView(TextView(context).apply {
            text = "Saved ${formatSavedDate(lesson.savedAt)} · tap to open"
            textSize = 9.5f
            setTextColor(palette.sub)
            setPadding(1.dp(), 6.dp(), 0, 0)
        })
        item.setOnClickListener { onOpenUrl(lesson.url) }
        item.contentDescription = "Open saved lesson ${lesson.label}"
        return item
    }

    private fun searchFor(rawQuery: String, resultLabel: TextView) {
        val query = rawQuery.trim()
        findQuery = query
        findCountLabel = resultLabel
        if (query.isEmpty()) {
            clearMatches()
            resultLabel.text = "Enter a phrase to search"
            return
        }

        findMatchCount = 0
        findActiveOrdinal = -1
        resultLabel.text = "Searching…"
        webView.clearMatches()
        val listener = WebView.FindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            if (isDoneCounting && findPanelOpen && findQuery == query) {
                findMatchCount = numberOfMatches
                findActiveOrdinal = activeMatchOrdinal
                findCountLabel?.text = findSummary()
            }
        }
        activeFindListener = listener
        webView.setFindListener(listener)
        webView.findAllAsync(query)
    }

    private fun findSummary(): String = when {
        findQuery.isBlank() -> "Enter a phrase to search"
        findMatchCount <= 0 -> "No matches"
        findActiveOrdinal >= 0 -> "${findActiveOrdinal + 1} of $findMatchCount"
        else -> "$findMatchCount matches"
    }

    private fun clearMatches() {
        webView.clearMatches()
        webView.setFindListener(null)
        activeFindListener = null
        findMatchCount = 0
        findActiveOrdinal = -1
    }

    private fun closeFindPanel() {
        clearMatches()
        findPanelOpen = false
        findQuery = ""
        findCountLabel = null
    }

    private fun saveLesson(label: String, url: String) {
        val updated = savedLessons.toMutableList()
        val existingIndex = updated.indexOfFirst { it.url == url }
        val entry = if (existingIndex >= 0) {
            updated[existingIndex].copy(label = label, savedAt = System.currentTimeMillis())
                .also { updated.removeAt(existingIndex) }
        } else {
            SavedLesson(UUID.randomUUID().toString(), label, url, System.currentTimeMillis())
        }
        updated.add(0, entry)
        if (writeSavedLessons(updated)) {
            savedLessonsPanelOpen = true
            Toast.makeText(
                context,
                if (existingIndex >= 0) "Saved lesson updated" else "Lesson saved",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(context, "Could not save this lesson.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun replaceLesson(replacement: SavedLesson) {
        val updated = savedLessons.map { if (it.id == replacement.id) replacement else it }
        if (!writeSavedLessons(updated)) {
            Toast.makeText(context, "Could not update this lesson.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteLesson(id: String) {
        if (!writeSavedLessons(savedLessons.filterNot { it.id == id })) {
            Toast.makeText(context, "Could not remove this lesson.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Lesson removed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun readSavedLessons(): MutableList<SavedLesson> {
        return try {
            val json = JSONArray(preferences.getString(PREF_SAVED_LESSONS, "[]") ?: "[]")
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val label = item.optString("label").trim()
                    val url = item.optString("url").trim()
                    if (label.isBlank() || !isSavableUrl(url)) continue
                    add(SavedLesson(id, label.take(MAX_LABEL_LENGTH), url, item.optLong("savedAt")))
                }
            }.toMutableList().also { savedLessonsLoadFailed = false }
        } catch (error: Exception) {
            savedLessonsLoadFailed = true
            Log.e(TAG, "Could not read saved lessons", error)
            mutableListOf()
        }
    }

    private fun writeSavedLessons(lessons: List<SavedLesson>): Boolean {
        if (savedLessonsLoadFailed) return false
        return try {
            val json = JSONArray()
            lessons.forEach { lesson ->
                json.put(JSONObject().apply {
                    put("id", lesson.id)
                    put("label", lesson.label)
                    put("url", lesson.url)
                    put("savedAt", lesson.savedAt)
                })
            }
            preferences.edit().putString(PREF_SAVED_LESSONS, json.toString()).apply()
            savedLessons = lessons.toMutableList()
            true
        } catch (error: Exception) {
            Log.e(TAG, "Could not write saved lessons", error)
            false
        }
    }

    private fun isSavableUrl(url: String): Boolean {
        if (url.isBlank() || url.length > MAX_SAVED_URL_LENGTH) return false
        return try {
            val uri = Uri.parse(url)
            (uri.scheme.equals("https", ignoreCase = true) ||
                uri.scheme.equals("http", ignoreCase = true)) &&
                !uri.host.isNullOrBlank()
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun defaultLessonLabel(url: String): String {
        val title = webView.title?.trim().orEmpty()
        if (title.isNotBlank()) return title.take(MAX_LABEL_LENGTH)
        return Uri.parse(url).host?.removePrefix("www.")?.take(MAX_LABEL_LENGTH)
            ?: "Saved lesson"
    }

    private fun displayAddress(url: String): String {
        val uri = Uri.parse(url)
        val host = uri.host?.removePrefix("www.")
        val path = uri.path.orEmpty().trimEnd('/')
        val address = if (host.isNullOrBlank()) url else host + path
        return address.takeIf { it.length <= 64 } ?: address.take(61) + "…"
    }

    private fun formatSavedDate(timeMs: Long): String {
        if (timeMs <= 0L) return "earlier"
        return SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(timeMs))
    }

    private fun addPanelHeading(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        palette: Palette
    ) {
        parent.addView(TextView(context).apply {
            text = title
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.text)
        })
        parent.addView(TextView(context).apply {
            text = subtitle
            textSize = 10.5f
            setTextColor(palette.sub)
            setPadding(0, 3.dp(), 0, 0)
        })
    }

    private fun panelCard(accent: Int): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(12.dp(), 12.dp(), 12.dp(), 12.dp())
        background = cardBackground(accent)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = 1.dp()
            bottomMargin = 10.dp()
        }
    }

    private fun cardBackground(accent: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#292653"), Color.parseColor("#211E45"))
        ).apply {
            cornerRadius = 17.dp().toFloat()
            setStroke(1.dp(), Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }

    private fun innerCardBackground(accent: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent)))
            cornerRadius = 13.dp().toFloat()
            setStroke(1.dp(), Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }

    private fun fieldBackground(accent: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor("#181630"))
            cornerRadius = 12.dp().toFloat()
            setStroke(1.dp(), Color.argb(140, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }

    private fun pill(
        text: String,
        backgroundColor: Int,
        textColor: Int,
        palette: Palette,
        action: () -> Unit
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = 10.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(textColor)
        setPadding(11.dp(), 7.dp(), 11.dp(), 7.dp())
        background = GradientDrawable().apply {
            cornerRadius = 18.dp().toFloat()
            setColor(backgroundColor)
            setStroke(1.dp(), Color.argb(
                65,
                Color.red(palette.accent2),
                Color.green(palette.accent2),
                Color.blue(palette.accent2)
            ))
        }
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun labelEditText(initialValue: String, palette: Palette): EditText =
        EditText(context).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = "e.g. Physics · Chapter 4"
            setHintTextColor(palette.sub)
            setTextColor(palette.text)
            textSize = 12f
            filters = arrayOf(InputFilter.LengthFilter(MAX_LABEL_LENGTH))
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
            background = fieldBackground(palette.accent2)
            setText(initialValue)
            setSelection(text?.length ?: 0)
        }

    private fun verticalParams(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = top.dp() }

    private fun hideKeyboard(view: View) {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun Int.dp(): Int =
        (this * context.resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val TAG = "PWStudyTools"
        private const val PREF_SAVED_LESSONS = "main_pw_saved_lessons_v1"
        private const val MAX_LABEL_LENGTH = 80
        private const val MAX_SAVED_URL_LENGTH = 8 * 1024
        private const val MAX_PRINT_LABEL_LENGTH = 84
        private const val PAGE_PRINT_TARGET_ID = "page"
        private const val PRINT_JOB_POLL_INTERVAL_MS = 700L

        private const val PRINT_SCAN_SCRIPT = """
            (function() {
              var doc = document;
              var body = doc.body;
              if (!body) return [];
              var page = doc.scrollingElement || doc.documentElement;
              var pageHeight = Math.max(
                doc.documentElement ? doc.documentElement.scrollHeight : 0,
                body.scrollHeight || 0
              );
              var pageWidth = Math.max(
                doc.documentElement ? doc.documentElement.scrollWidth : 0,
                body.scrollWidth || 0
              );
              var pageVisible = doc.documentElement ? doc.documentElement.clientHeight : window.innerHeight;
              var pageVisibleWidth = doc.documentElement ? doc.documentElement.clientWidth : window.innerWidth;
              var results = [{
                id: 'page',
                label: 'Entire page',
                scrollHeight: pageHeight,
                visibleHeight: pageVisible || 0,
                scrollWidth: pageWidth,
                visibleWidth: pageVisibleWidth || 0
              }];
              var candidates = [];
              var nodes = body.querySelectorAll('*');
              function clean(value) {
                return String(value || '').replace(/\s+/g, ' ').trim().slice(0, 84);
              }
              Array.prototype.forEach.call(nodes, function(element) {
                if (!element || element === page || element === body) return;
                var rect = element.getBoundingClientRect();
                if (rect.width <= 0 || rect.height <= 0) return;
                var style = window.getComputedStyle(element);
                if (!style) return;
                var vertical = /^(auto|scroll|overlay|hidden)$/.test(style.overflowY) &&
                  element.scrollHeight > element.clientHeight;
                var horizontal = /^(auto|scroll|overlay|hidden)$/.test(style.overflowX) &&
                  element.scrollWidth > element.clientWidth;
                if (!vertical && !horizontal) return;
                var heading = element.querySelector('h1,h2,h3,h4,[role="heading"]');
                var classes = typeof element.className === 'string'
                  ? element.className.split(/\s+/).filter(Boolean).slice(0, 2).join(' ')
                  : '';
                var label = clean(element.getAttribute('aria-label')) ||
                  clean(element.getAttribute('title')) ||
                  clean(heading && (heading.innerText || heading.textContent)) ||
                  clean(element.id) ||
                  clean(classes) ||
                  clean(element.innerText || element.textContent) ||
                  (element.tagName.toLowerCase() + ' scroll area');
                candidates.push({
                  element: element,
                  label: label,
                  scrollHeight: element.scrollHeight,
                  visibleHeight: element.clientHeight,
                  scrollWidth: element.scrollWidth,
                  visibleWidth: element.clientWidth
                });
              });
              candidates.sort(function(a, b) {
                return Math.max(b.scrollHeight, b.scrollWidth) - Math.max(a.scrollHeight, a.scrollWidth);
              });
              window.__pwAdvancedPrintTargets = candidates.map(function(item) {
                return item.element;
              });
              candidates.forEach(function(candidate, index) {
                results.push({
                  id: String(index),
                  label: candidate.label,
                  scrollHeight: candidate.scrollHeight,
                  visibleHeight: candidate.visibleHeight,
                  scrollWidth: candidate.scrollWidth,
                  visibleWidth: candidate.visibleWidth
                });
              });
              return results;
            })();
        """

        private const val PRINT_CLEANUP_SCRIPT = """
            (function() {
              var state = window.__pwAdvancedPrintState;
              if (!state) return true;
              state.attributes.forEach(function(item) {
                if (item.had) item.element.setAttribute(item.name, item.value);
                else item.element.removeAttribute(item.name);
              });
              if (state.style && state.style.parentNode) state.style.parentNode.removeChild(state.style);
              delete window.__pwAdvancedPrintState;
              return true;
            })();
        """
    }
}

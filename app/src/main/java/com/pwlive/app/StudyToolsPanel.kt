package com.pwlive.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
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
 * The two learning actions that are available only in Main PW's floating
 * Settings Panel > Tools chip.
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
            text = "LEARNING TOOLS"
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

        if (findPanelOpen) {
            root.addView(findPanel(palette))
        }
        if (savedLessonsPanelOpen) {
            root.addView(savedLessonsPanel(palette))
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
    }

    /** A new document invalidates any count/highlights from the old page. */
    fun onPageNavigationStarted() {
        if (!findPanelOpen && findQuery.isBlank()) return
        closeFindPanel()
        onRefreshPanel()
    }

    fun dispose() {
        closeFindPanel()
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
    }
}

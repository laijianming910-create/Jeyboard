package com.jeyboard.app

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * Jeyboard IME. Native views, fully offline, dynamic color following system.
 * Chinese pinyin candidates show English gloss on top, Chinese below.
 * Tap candidate = Chinese, long-press candidate = English.
 * Preedit pinyin stays inside the keyboard (never in the target field).
 * No key sound, no vibration.
 */
class JeyboardService : InputMethodService() {

    private enum class Mode { CHINESE, ENGLISH }
    private enum class Panel { NONE, PHRASES, CLIPS, SYMBOLS, NUMBERS, SETTINGS, EXPANDED }
    private enum class Shift { OFF, ON, CAPS }
    private enum class IconKind { PHRASES, CLIPS, CHEVRON_DOWN, CHEVRON_UP, SHIFT, ENTER }

    /** Small line-icon drawn on canvas (no emoji, no text labels). */
    private inner class IconView(
        private val kind: IconKind,
        var color: Int,
        var accentColor: Int,
        var shiftState: Shift = Shift.OFF
    ) : View(this@JeyboardService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            val cx = w / 2f; val cy = h / 2f
            val s = min(w, h)
            paint.color = color
            paint.strokeWidth = s * 0.075f
            when (kind) {
                IconKind.PHRASES -> {
                    // speech bubble with two lines
                    val r = RectF(cx - s * 0.34f, cy - s * 0.30f, cx + s * 0.34f, cy + s * 0.18f)
                    canvas.drawRoundRect(r, s * 0.12f, s * 0.12f, paint)
                    val tail = Path().apply {
                        moveTo(cx - s * 0.16f, cy + s * 0.18f)
                        lineTo(cx - s * 0.20f, cy + s * 0.36f)
                        lineTo(cx + s * 0.02f, cy + s * 0.18f)
                    }
                    canvas.drawPath(tail, paint)
                    canvas.drawLine(cx - s * 0.18f, cy - s * 0.12f, cx + s * 0.18f, cy - s * 0.12f, paint)
                    canvas.drawLine(cx - s * 0.18f, cy + s * 0.02f, cx + s * 0.08f, cy + s * 0.02f, paint)
                }
                IconKind.CLIPS -> {
                    // clipboard board with clip + lines
                    val r = RectF(cx - s * 0.27f, cy - s * 0.26f, cx + s * 0.27f, cy + s * 0.36f)
                    canvas.drawRoundRect(r, s * 0.09f, s * 0.09f, paint)
                    val clip = RectF(cx - s * 0.13f, cy - s * 0.38f, cx + s * 0.13f, cy - s * 0.16f)
                    fill.color = color
                    canvas.drawRoundRect(clip, s * 0.07f, s * 0.07f, fill)
                    canvas.drawLine(cx - s * 0.14f, cy + s * 0.02f, cx + s * 0.14f, cy + s * 0.02f, paint)
                    canvas.drawLine(cx - s * 0.14f, cy + s * 0.16f, cx + s * 0.14f, cy + s * 0.16f, paint)
                }
                IconKind.CHEVRON_DOWN, IconKind.CHEVRON_UP -> {
                    // wide shallow V
                    val dir = if (kind == IconKind.CHEVRON_DOWN) 1f else -1f
                    val path = Path().apply {
                        moveTo(cx - s * 0.34f, cy - dir * s * 0.13f)
                        lineTo(cx, cy + dir * s * 0.15f)
                        lineTo(cx + s * 0.34f, cy - dir * s * 0.13f)
                    }
                    paint.strokeWidth = s * 0.09f
                    canvas.drawPath(path, paint)
                }
                IconKind.SHIFT -> {
                    // upward wide V; accent when active, underline when caps-locked
                    val active = shiftState != Shift.OFF
                    paint.color = if (active) accentColor else color
                    paint.strokeWidth = s * if (active) 0.11f else 0.09f
                    val path = Path().apply {
                        moveTo(cx - s * 0.30f, cy + s * 0.10f)
                        lineTo(cx, cy - s * 0.18f)
                        lineTo(cx + s * 0.30f, cy + s * 0.10f)
                    }
                    canvas.drawPath(path, paint)
                    if (shiftState == Shift.CAPS) {
                        paint.strokeWidth = s * 0.09f
                        canvas.drawLine(cx - s * 0.30f, cy + s * 0.30f, cx + s * 0.30f, cy + s * 0.30f, paint)
                    }
                }
                IconKind.ENTER -> {
                    // Large return arrow: down on the right, left, arrowhead.
                    paint.strokeWidth = s * 0.10f
                    val path = Path().apply {
                        moveTo(cx + s * 0.30f, cy - s * 0.32f)
                        lineTo(cx + s * 0.30f, cy + s * 0.16f)
                        lineTo(cx - s * 0.26f, cy + s * 0.16f)
                    }
                    canvas.drawPath(path, paint)
                    val head = Path().apply {
                        moveTo(cx - s * 0.08f, cy - s * 0.02f)
                        lineTo(cx - s * 0.28f, cy + s * 0.16f)
                        lineTo(cx - s * 0.08f, cy + s * 0.34f)
                    }
                    canvas.drawPath(head, paint)
                }
            }
        }
    }

    /** Key that fires on ACTION_DOWN instead of waiting for ACTION_UP, so fast
     *  typing doesn't feel laggy. Optional long-press action (delete repeat,
     *  top-row numbers) runs after a hold; the down action still fires first. */
    private inner class KeyTextView : TextView(this@JeyboardService) {
        var normalColor: Int = 0
        var onDownAction: (() -> Unit)? = null
        var onLongAction: (() -> Unit)? = null
        var onUpAction: (() -> Unit)? = null
        /** Letter keys: show a Gboard-style preview popup while pressed. */
        var showPreview: Boolean = false
        /** Small long-press alternate shown in the top-right corner
         *  (top row: q=1, w=2, ... p=0), Gboard style. */
        var hint: String? = null
        var hintColor: Int = 0
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.DEFAULT
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val h = hint ?: return
            hintPaint.color = hintColor
            hintPaint.textSize = 10f * resources.displayMetrics.scaledDensity
            canvas.drawText(
                h, width - dp(5).toFloat(),
                dp(13).toFloat(), hintPaint
            )
        }
        private var longRunnable: Runnable? = null

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    background = pressedBg()
                    if (showPreview) showKeyPreview(this)
                    onDownAction?.invoke()
                    onLongAction?.let { action ->
                        val r = Runnable { hideKeyPreview(); action() }
                        longRunnable = r
                        handler.postDelayed(r, 380)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    background = roundedBg(normalColor)
                    hideKeyPreview()
                    longRunnable?.let { handler.removeCallbacks(it) }
                    longRunnable = null
                    onUpAction?.invoke()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private var mode = Mode.CHINESE
    private var panel = Panel.NONE
    private var shift = Shift.OFF
    private var lastShiftTap = 0L
    private val composing = StringBuilder()
    private var candidates: List<Candidate> = emptyList()
    private var isPasswordField = false
    private var selectedPhrase = -1
    private var selectedClip = -1
    private var clearArmed = false
    private var clearLearningArmed = false

    // in-keyboard phrase editor
    private var editingPhrase = false
    private var editIndex = -1
    private val phraseBuffer = StringBuilder()

    // learning caches (mirrors of Store, refreshed on start)
    private var boostCache: MutableMap<String, Int> = HashMap()
    private var bigramCache: MutableMap<String, Int> = HashMap()
    private var lastChoiceCache: MutableMap<String, String> = HashMap()
    private var userWordsCache: List<UserWord> = emptyList()
    private var prevCommittedWord: String? = null
    private val recentSequence = ArrayList<UserWord>()
    private var lastCommitAt = 0L

    private val handler = Handler(Looper.getMainLooper())
    private var deleteRepeat: Runnable? = null
    private var clipboardManager: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { captureClip() }

    // views
    // NOTE: field initializers run in the constructor, before the Service
    // context is attached — Theme.palette(this) here dereferences a null base
    // context and crashes service creation (keyboard never appears). Start
    // from the context-free fallback; onCreate replaces it with the real one.
    private var palette: Palette = Theme.fallbackPalette(dark = false)
    private var rootView: LinearLayout? = null
    private var editorHeader: LinearLayout? = null
    private var editorDisplay: TextView? = null
    private var topBarContainer: FrameLayout? = null
    private var toolbarView: LinearLayout? = null
    private var candidateBar: LinearLayout? = null
    private var preeditLabel: TextView? = null
    private var candidateRow: LinearLayout? = null
    private var candidateScroll: HorizontalScrollView? = null
    private var expandIcon: IconView? = null
    private var keyboardView: LinearLayout? = null
    private var symbolsView: LinearLayout? = null
    private var numbersView: LinearLayout? = null
    private var panelView: LinearLayout? = null
    private var panelTitle: TextView? = null
    private var panelActions: LinearLayout? = null
    private var panelList: LinearLayout? = null
    private var expandedView: LinearLayout? = null
    private var expandedGrid: GridLayout? = null
    private val letterKeys = ArrayList<Pair<TextView, Char>>()
    private var shiftIcon: IconView? = null
    private var segmentKeyLabel: TextView? = null
    private var lastUpperApplied: Boolean? = null
    private var prevBigramCache: Map<String, Int> = emptyMap()
    private var seqCountsCache: MutableMap<String, Int> = HashMap()
    private var persistLearningRunnable: Runnable? = null
    private val candidateCellPool = ArrayList<LinearLayout>()
    private val candidateDividerPool = ArrayList<View>()
    private val spaceKeys = ArrayList<TextView>()
    private val commaKeys = ArrayList<TextView>()
    private val periodKeys = ArrayList<TextView>()
    private class EnterKey(val icon: IconView, val label: TextView)
    private val enterKeys = ArrayList<EnterKey>()
    private var outerView: FrameLayout? = null
    private var previewLabel: TextView? = null
    /** Keyboard height scale (80%..125%), read from Store at build time. */
    private var heightScale: Float = 1f
    private val symbolKeys = ArrayList<Pair<TextView, Pair<Int, Int>>>()
    private var symbolRowsCn: List<List<String>> = emptyList()
    private var symbolRowsEn: List<List<String>> = emptyList()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private fun rowHeight(): Int =
        (dp(if (isLandscape()) 42 else 54) * heightScale).toInt()
    /** Scale a dp dimension by the user's keyboard height setting. */
    private fun sdp(v: Int): Int = (dp(v) * heightScale).toInt()

    private var dictLoadStarted = false

    /** Load the dictionary off the main thread, once; retry on later shows
     *  if a previous attempt failed, instead of staying empty forever. */
    private fun ensureDictLoading() {
        if (Dict.ready || dictLoadStarted) return
        dictLoadStarted = true
        Thread {
            val ok = runCatching { Dict.load(applicationContext) }.isSuccess && Dict.ready
            if (!ok) dictLoadStarted = false
            handler.post { if (composing.isNotEmpty()) { updateCandidates(); refreshAll() } }
        }.start()
    }

    override fun onCreate() {
        super.onCreate()
        palette = Theme.palette(this)
        runCatching { reloadLearningCaches() }
        runCatching {
            clipboardManager =
                getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboardManager?.addPrimaryClipChangedListener(clipListener)
        }
        ensureDictLoading()
    }

    override fun onDestroy() {
        clipboardManager?.removePrimaryClipChangedListener(clipListener)
        stopDeleteRepeat()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        runCatching {
            palette = Theme.palette(this)
            if (rootView != null) {
                setInputView(onCreateInputView())
                refreshAll()
            }
        }
    }

    private fun reloadLearningCaches() {
        boostCache = HashMap(Store.userBoost(this))
        bigramCache = HashMap(Store.bigram(this))
        lastChoiceCache = HashMap(Store.lastChoices(this))
        userWordsCache = Store.userWords(this)
        seqCountsCache = HashMap(Store.seqCounts(this))
        refreshPrevBigram()
    }

    private fun refreshPrevBigram() {
        val prev = prevCommittedWord
        prevBigramCache = if (prev == null) emptyMap() else {
            val prefix = "$prev|"
            bigramCache.entries.filter { it.key.startsWith(prefix) }
                .associate { it.key.substring(prefix.length) to it.value }
        }
    }

    /** Persist learning caches coalesced, off the typing path. */
    private fun schedulePersistLearning() {
        persistLearningRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            runCatching {
                Store.saveLearningSnapshot(
                    this, boostCache, bigramCache, lastChoiceCache,
                    userWordsCache, seqCountsCache
                )
            }
        }
        persistLearningRunnable = r
        handler.postDelayed(r, 1500)
    }

    private fun flushPersistLearning() {
        persistLearningRunnable?.let {
            handler.removeCallbacks(it)
            it.run()
        }
        persistLearningRunnable = null
    }

    override fun onCreateInputView(): View {
        ensureDictLoading()
        // Never let view construction crash the IME (repeated crashes can get
        // the keyboard disabled by the system): on failure retry once with
        // the neutral fallback palette, then a minimal placeholder view.
        return runCatching { buildInputView(useFallbackPalette = false) }.getOrElse {
            runCatching { buildInputView(useFallbackPalette = true) }.getOrElse {
                TextView(this).apply {
                    text = "Jeyboard"
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(24), dp(16), dp(24))
                }
            }
        }
    }

    private fun buildInputView(useFallbackPalette: Boolean): View {
        palette = if (useFallbackPalette) Theme.fallbackPalette(Theme.isDark(this))
        else Theme.palette(this)
        heightScale = runCatching { Store.keyboardHeightPercent(this) }
            .getOrDefault(100) / 100f
        letterKeys.clear(); spaceKeys.clear(); commaKeys.clear()
        periodKeys.clear(); enterKeys.clear(); symbolKeys.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
            setPadding(dp(4), dp(2), dp(4), dp(46))
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
        }
        // Keep keys above the system quick-switch / hide row (green circles in
        // J's screenshot): pad by the navigation-bar inset, with a floor so
        // OEMs that don't deliver the inset to the IME still don't overlap.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val nav = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars())
            } else {
                @Suppress("DEPRECATION")
                android.graphics.Insets.of(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                )
            }
            // Some OEMs report a small/zero navigation inset to the IME while
            // still drawing the globe/hide buttons over it (J's green
            // circles). Take the max of the reported inset, the system's
            // navigation_bar_height dimen, and a 40dp floor, so keys always
            // sit fully above the system row like Gboard.
            val navBarDimen = runCatching {
                val id = resources.getIdentifier(
                    "navigation_bar_height", "dimen", "android"
                )
                if (id > 0) resources.getDimensionPixelSize(id) else 0
            }.getOrDefault(0)
            val bottomClear = max(max(nav.bottom, navBarDimen), dp(40))
            v.setPadding(
                max(dp(4), nav.left), dp(2),
                max(dp(4), nav.right), bottomClear + dp(6)
            )
            insets
        }
        root.addView(buildEditorHeader())
        root.addView(buildTopBar())
        val content = FrameLayout(this)
        keyboardView = buildKeyboard()
        symbolsView = buildSymbols()
        numbersView = buildNumbers()
        panelView = buildPanel()
        expandedView = buildExpanded()
        content.addView(keyboardView)
        content.addView(symbolsView)
        content.addView(numbersView)
        content.addView(panelView)
        content.addView(expandedView)
        root.addView(content)
        rootView = root
        // Outer frame hosts the key-preview bubble as an overlay positioned
        // exactly above the pressed key. (PopupWindow anchoring inside an
        // IME window proved unreliable on J's phone: the bubble landed at
        // the bottom of the screen instead of at the key.)
        // Outer frame is transparent; the keyboard body (root) starts
        // 26dp down, reserving a see-through strip above the candidate
        // bar where the preedit pill floats Gboard-style (blue box in
        // J's reference screenshot). The strip is always reserved, so
        // the keyboard height never jumps when composing starts/stops,
        // and the app shows through it — no background band.
        runCatching {
            window?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        val outer = FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(26) })
        }
        outerView = outer
        // Floating preedit pill: background wraps only the typed letters,
        // appears only while composing, floats above the candidate strip.
        preeditLabel = TextView(this).apply {
            setTextColor(palette.text)
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            background = GradientDrawable().apply {
                setColor(palette.key)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), palette.divider)
            }
            setPadding(dp(10), dp(3), dp(10), dp(3))
            includeFontPadding = false
            maxWidth = (resources.displayMetrics.widthPixels * 0.7f).toInt()
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            elevation = dp(6).toFloat()
        }
        outer.addView(preeditLabel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = dp(12)
            topMargin = dp(2)
        })
        previewLabel = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            elevation = dp(8).toFloat()
        }
        outer.addView(previewLabel, FrameLayout.LayoutParams(dp(56), dp(58)))
        refreshAll()
        root.post { root.requestApplyInsets() }
        return outer
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        composing.clear()
        candidates = emptyList()
        panel = Panel.NONE
        editingPhrase = false
        selectedPhrase = -1; selectedClip = -1; clearArmed = false
        clearLearningArmed = false
        prevCommittedWord = null
        prevBigramCache = emptyMap()
        recentSequence.clear()
        isPasswordField = isPassword(info)
        if (isNumericField(info)) panel =
            if (runCatching { Store.numberPad(this) }.getOrDefault(true)) Panel.NUMBERS
            else Panel.SYMBOLS
        runCatching { reloadLearningCaches() }
        captureClip()
        requestHighRefreshRate()
        runCatching { refreshAll() }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        flushPersistLearning()
        composing.clear()
        candidates = emptyList()
        stopDeleteRepeat()
        super.onFinishInputView(finishingInput)
    }

    private fun isPassword(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private fun isNumericField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        return cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
    }

    private fun requestHighRefreshRate() {
        runCatching {
            val win = window?.window ?: return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            val display = win.decorView.display ?: return
            val current = display.mode
            val modes = display.supportedModes.toList()
            val same = modes.filter {
                it.physicalWidth == current.physicalWidth &&
                    it.physicalHeight == current.physicalHeight
            }
            val best = (same.ifEmpty { modes }).maxByOrNull { it.refreshRate } ?: return
            val attrs = win.attributes
            attrs.preferredDisplayModeId = best.modeId
            attrs.preferredRefreshRate = max(120f, best.refreshRate)
            win.attributes = attrs
        }
    }

    // ------------------------------------------------------------------ view helpers

    private fun roundedBg(color: Int, radiusDp: Int = 9): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    /** Clear visual pressed feedback (no sound, no vibration): dynamic-color
     *  pressed fill plus an accent stroke, visible at a glance. */
    private fun pressedBg(): GradientDrawable = GradientDrawable().apply {
        setColor(palette.keyPressed)
        cornerRadius = dp(9).toFloat()
        setStroke(dp(2), palette.accent)
    }

    /** Gboard-style key preview: the pressed letter, larger, in a bubble
     *  directly above the key. Implemented as an overlay inside the
     *  keyboard's own frame (PopupWindow anchoring in an IME window put
     *  the bubble at the bottom of J's screen). Shown on ACTION_DOWN,
     *  hidden on up/cancel, no animation delay, no sound/vibration. */
    private fun showKeyPreview(key: TextView) {
        runCatching {
            val outer = outerView ?: return
            val label = previewLabel ?: return
            label.text = key.text
            label.setTextColor(palette.text)
            label.background = GradientDrawable().apply {
                setColor(palette.key)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), palette.divider)
            }
            val w = key.width + dp(18)
            val h = dp(58)
            val keyLoc = IntArray(2); key.getLocationOnScreen(keyLoc)
            val outerLoc = IntArray(2); outer.getLocationOnScreen(outerLoc)
            val keyLeft = keyLoc[0] - outerLoc[0]
            val keyTop = keyLoc[1] - outerLoc[1]
            val x = (keyLeft + key.width / 2 - w / 2)
                .coerceIn(dp(2), max(dp(2), outer.width - w - dp(2)))
            // Directly above the key; for the top row this overlays the
            // candidate bar, which is exactly what Gboard does.
            val y = max(0, keyTop - h - dp(4))
            label.layoutParams = FrameLayout.LayoutParams(w, h).apply {
                leftMargin = x
                topMargin = y
            }
            label.visibility = View.VISIBLE
            label.bringToFront()
        }
    }

    private fun hideKeyPreview() {
        runCatching { previewLabel?.visibility = View.GONE }
    }

    private fun keyParams(weight: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
            setMargins(dp(3), dp(4), dp(3), dp(4))
        }

    /** Pressed-state background only: no sound, no vibration. For non-key
     *  views (shift holder); fires on ACTION_DOWN like the keys. */
    private fun pressable(v: View, normalColor: Int, onDown: () -> Unit) {
        v.isSoundEffectsEnabled = false
        v.isHapticFeedbackEnabled = false
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.background = pressedBg()
                    onDown()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.background = roundedBg(normalColor)
                    true
                }
                else -> false
            }
        }
    }

    private fun makeKey(
        label: String, weight: Float = 1f, special: Boolean = false,
        sizeSp: Float = 20f, onLong: (() -> Unit)? = null, onClick: () -> Unit
    ): TextView {
        val bgColor = if (special) palette.special else palette.key
        val tv = KeyTextView().apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(palette.text)
            textSize = sizeSp
            background = roundedBg(bgColor)
            normalColor = bgColor
            layoutParams = keyParams(weight)
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            onDownAction = onClick
            onLongAction = onLong
        }
        return tv
    }

    private fun makeDeleteKey(weight: Float): TextView {
        val tv = makeKey("⌫", weight, special = true, sizeSp = 20f,
            onLong = {
                stopDeleteRepeat()
                val r = object : Runnable {
                    override fun run() {
                        onDelete()
                        handler.postDelayed(this, 55)
                    }
                }
                deleteRepeat = r
                handler.postDelayed(r, 60)
            }) { onDelete() }
        (tv as KeyTextView).onUpAction = { stopDeleteRepeat() }
        return tv
    }

    /** Enter key with a custom-drawn return icon at 32dp visual size
     *  (the ↵ glyph rendered tiny on J's phone). Editor action labels
     *  （搜索/发送/…) replace the icon with text via updateEnterLabel. */
    private fun makeEnterKey(weight: Float): View {
        val icon = IconView(IconKind.ENTER, palette.text, palette.accent)
        val label = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(palette.text)
            textSize = 15f
            visibility = View.GONE
        }
        enterKeys.add(EnterKey(icon, label))
        val holder = FrameLayout(this).apply {
            background = roundedBg(palette.special)
            layoutParams = keyParams(weight)
            isClickable = true
            contentDescription = "回车"
            addView(icon, FrameLayout.LayoutParams(dp(32), dp(32)).apply {
                gravity = Gravity.CENTER
            })
            addView(label, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        pressable(holder, palette.special) { onEnter() }
        return holder
    }

    /** Undo a just-typed letter (top-row long-press number replaces it). */
    private fun undoLetter(ch: Char) {
        when {
            editingPhrase -> {
                if (phraseBuffer.isNotEmpty() &&
                    phraseBuffer[phraseBuffer.length - 1].lowercaseChar() == ch) {
                    phraseBuffer.deleteCharAt(phraseBuffer.length - 1)
                }
            }
            mode == Mode.CHINESE -> {
                if (composing.isNotEmpty() && composing[composing.length - 1] == ch) {
                    composing.deleteCharAt(composing.length - 1)
                    if (composing.isEmpty()) candidates = emptyList()
                    else updateCandidates()
                }
            }
            composing.isNotEmpty() -> {
                if (composing[composing.length - 1].lowercaseChar() == ch) {
                    composing.deleteCharAt(composing.length - 1)
                    if (composing.isEmpty()) candidates = emptyList()
                    else updateCandidates()
                }
            }
            else -> ic()?.deleteSurroundingText(1, 0)
        }
    }

    private fun stopDeleteRepeat() {
        deleteRepeat?.let { handler.removeCallbacks(it) }
        deleteRepeat = null
    }

    private fun spacer(weight: Float): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, weight)
    }

    private fun divider(vertical: Boolean = false): View = View(this).apply {
        setBackgroundColor(palette.divider)
        layoutParams = if (vertical) {
            LinearLayout.LayoutParams(dp(1), dp(26)).apply {
                gravity = Gravity.CENTER_VERTICAL
                setMargins(dp(1), 0, dp(1), 0)
            }
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
    }

    // ------------------------------------------------------------------ top area

    private fun buildEditorHeader(): LinearLayout {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(4), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
            visibility = View.GONE
        }
        editorDisplay = TextView(this).apply {
            setTextColor(palette.text)
            textSize = 17f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            background = roundedBg(palette.key, 12)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(editorDisplay)
        header.addView(panelActionButton("取消") { cancelPhraseEdit() })
        header.addView(panelActionButton("保存") { savePhraseEdit() })
        editorHeader = header
        return header
    }

    private fun buildTopBar(): View {
        // Compact single-row top area (J: green-box toolbar shrink, more
        // compact). Idle toolbar ~44dp; candidate row a bit taller for
        // the two-line cells. The preedit pill is NOT in this row — it
        // floats above it (see buildInputView), so candidates get the
        // full width. Inner containers have no background of their own;
        // only the root paints palette.bg, so no background band.
        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, sdp(44)
            )
        }
        topBarContainer = container
        // idle toolbar: [app icon] | [常用语] | [剪贴板] | [hide chevron]
        toolbarView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val appIcon = ImageView(this).apply {
            runCatching { setImageResource(R.drawable.m_icon) }
                .onFailure { setBackgroundColor(palette.candidateHi) }
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        toolbarView?.addView(toolbarCell(appIcon, dp(48), 0f, "设置") {
            openPanel(Panel.SETTINGS)
        })
        toolbarView?.addView(divider(vertical = true))
        toolbarView?.addView(toolbarCell(
            IconView(IconKind.PHRASES, palette.sub, palette.accent),
            0, 1f, "常用语"
        ) { openPanel(Panel.PHRASES) })
        toolbarView?.addView(divider(vertical = true))
        toolbarView?.addView(toolbarCell(
            IconView(IconKind.CLIPS, palette.sub, palette.accent),
            0, 1f, "剪贴板"
        ) { captureClip(); openPanel(Panel.CLIPS) })
        toolbarView?.addView(divider(vertical = true))
        toolbarView?.addView(toolbarCell(
            IconView(IconKind.CHEVRON_DOWN, palette.sub, palette.accent),
            dp(48), 0f, "收起键盘"
        ) { requestHideSelf(0) })
        container.addView(toolbarView)

        // composing: [candidates... full width][expand chevron], one row
        candidateBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        candidateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        candidateScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
            )
            addView(candidateRow)
        }
        candidateBar?.addView(candidateScroll)
        expandIcon = IconView(IconKind.CHEVRON_DOWN, palette.sub, palette.accent)
        val expandHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                dp(40), ViewGroup.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            contentDescription = "展开候选"
            addView(expandIcon, FrameLayout.LayoutParams(dp(32), dp(32)).apply {
                gravity = Gravity.CENTER
            })
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    openPanel(if (panel == Panel.EXPANDED) Panel.NONE else Panel.EXPANDED)
                }
                true
            }
        }
        candidateBar?.addView(expandHolder)
        container.addView(candidateBar)
        return container
    }

    /** Toolbar cell with a small icon centered inside; whole cell is the
     *  touch target, icon itself stays ~28dp. */
    private fun toolbarCell(
        icon: View, widthPx: Int, weight: Float, desc: String, onClick: () -> Unit
    ): FrameLayout {
        val cell = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                widthPx, ViewGroup.LayoutParams.MATCH_PARENT, weight
            )
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            contentDescription = desc
        }
        icon.layoutParams = FrameLayout.LayoutParams(dp(28), dp(28)).apply {
            gravity = Gravity.CENTER
        }
        cell.addView(icon)
        cell.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onClick()
            true
        }
        return cell
    }

    // ------------------------------------------------------------------ keyboards

    private fun buildKeyboard(): LinearLayout {
        val kb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val longPressNums = "1234567890"
        rows.forEachIndexed { rowIdx, letters ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowHeight()
                )
            }
            if (rowIdx == 1) row.addView(spacer(0.5f))
            if (rowIdx == 2) row.addView(makeShiftKey())
            letters.forEachIndexed { i, ch ->
                val key = if (rowIdx == 0) {
                    val num = longPressNums[i].toString()
                    makeKey(ch.toString(), 1f, onLong = {
                        undoLetter(ch)
                        commitSymbol(num)
                    }) { onLetter(ch) }
                } else {
                    makeKey(ch.toString(), 1f) { onLetter(ch) }
                }
                (key as KeyTextView).showPreview = true
                if (rowIdx == 0) {
                    (key as KeyTextView).hint = longPressNums[i].toString()
                    (key as KeyTextView).hintColor =
                        (palette.sub and 0x00FFFFFF) or (0xB0 shl 24)
                }
                letterKeys.add(key to ch)
                row.addView(key)
            }
            if (rowIdx == 1) row.addView(spacer(0.5f))
            if (rowIdx == 2) row.addView(makeDeleteKey(1.5f))
            kb.addView(row)
        }
        kb.addView(buildBottomRow("123") { openNumberPanel() })
        return kb
    }

    private fun makeShiftKey(): View {
        val icon = IconView(IconKind.SHIFT, palette.text, palette.accent)
        shiftIcon = icon
        // Chinese mode: this key is the 分词键 ('词) inserting a segmentation
        // separator; English mode: shift chevron with caps lock.
        val label = TextView(this).apply {
            text = "'词"
            gravity = Gravity.CENTER
            setTextColor(palette.text)
            textSize = 17f
        }
        segmentKeyLabel = label
        val holder = FrameLayout(this).apply {
            background = roundedBg(palette.special)
            layoutParams = keyParams(1.5f)
            isClickable = true
            contentDescription = "分词"
            addView(icon, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(label, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        pressable(holder, palette.special) { onShiftKey() }
        return holder
    }

    private fun onShiftKey() {
        if (mode == Mode.CHINESE) {
            // 分词键： force a segmentation point in the composing pinyin
            if (composing.isNotEmpty()) {
                if (!composing.endsWith("'") && composing.length < 30) {
                    composing.append('\'')
                    updateCandidates()
                }
            } else {
                commitText("'")
            }
            refreshAll(light = true)
            return
        }
        onShift()
    }

    private fun openNumberPanel() {
        openPanel(if (Store.numberPad(this)) Panel.NUMBERS else Panel.SYMBOLS)
    }

    private fun buildBottomRow(symbolsLabel: String, onSymbols: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeight()
            )
        }
        row.addView(makeKey(symbolsLabel, 1.5f, special = true, sizeSp = 16f) { onSymbols() })
        val comma = makeKey("，", 1f, sizeSp = 18f) {
            commitSymbol(if (mode == Mode.CHINESE) "，" else ",")
        }
        commaKeys.add(comma); row.addView(comma)
        row.addView(makeKey("中/英", 1.4f, special = true, sizeSp = 15f) { toggleMode() })
        val space = makeKey("中文", 4.2f, sizeSp = 14f) { onSpace() }
        space.setTextColor(palette.sub)
        spaceKeys.add(space); row.addView(space)
        val period = makeKey("。", 1f, sizeSp = 18f) {
            commitSymbol(if (mode == Mode.CHINESE) "。" else ".")
        }
        periodKeys.add(period); row.addView(period)
        row.addView(makeEnterKey(1.7f))
        return row
    }

    /** 9-key numeric pad shifted RIGHT (J: 9键整体靠右边一点， thumb
     *  side). Layout: a narrow utility column on the left, the 1-9 block
     *  occupying the right ~78%:
     *    ⌫  1 2 3
     *    -  4 5 6
     *    .  7 8 9
     *    ABC #+= 0 ⏎   (0 under 8, enter under 9)
     *  Switchable with the symbol page via #+= / 9键. */
    private fun buildNumbers(): LinearLayout {
        val view = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9")
        )
        val side = listOf("-", ".")
        rows.forEachIndexed { r, nums ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowHeight()
                )
            }
            if (r == 0) {
                row.addView(makeDeleteKey(1f))
            } else {
                val s = side[r - 1]
                row.addView(makeKey(s, 1f, special = true, sizeSp = 20f) { commitSymbol(s) })
            }
            nums.forEach { n -> row.addView(makeKey(n, 1.15f, sizeSp = 22f) { commitSymbol(n) }) }
            view.addView(row)
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeight()
            )
        }
        bottom.addView(makeKey("ABC", 1f, special = true, sizeSp = 15f) { openPanel(Panel.NONE) })
        bottom.addView(makeKey("#+=", 1.15f, special = true, sizeSp = 15f) {
            Store.setNumberPad(this, false)
            openPanel(Panel.SYMBOLS)
        })
        bottom.addView(makeKey("0", 1.15f, sizeSp = 22f) { commitSymbol("0") })
        bottom.addView(makeEnterKey(1.15f))
        view.addView(bottom)
        return view
    }

    private fun buildSymbols(): LinearLayout {
        val view = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("，", "。", "？", "！", "、", "；", "：", "“", "”", "…"),
            listOf("（", "）", "《", "》", "【", "】", "—", "·", "￥", "@"),
            listOf("#", "+", "-", "*", "=", "%", "&", "_", "~", "9键")
        )
        val enRows = listOf(
            rows[0],
            listOf(",", ".", "?", "!", "'", "\"", ";", ":", "(", ")"),
            listOf("[", "]", "{", "}", "<", ">", "/", "\\", "|", "@"),
            listOf("#", "+", "-", "*", "=", "%", "&", "_", "~", "9键")
        )
        symbolRowsCn = rows
        symbolRowsEn = enRows
        rows.forEachIndexed { r, symbols ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowHeight()
                )
            }
            symbols.forEachIndexed { i, sym ->
                val isPadToggle = sym == "9键"
                val key = makeKey(sym, 1f, special = isPadToggle,
                    sizeSp = if (isPadToggle) 13f else 18f) {
                    if (isPadToggle) {
                        Store.setNumberPad(this, true)
                        openPanel(Panel.NUMBERS)
                    } else {
                        commitSymbol(currentSymbolLabel(r, i))
                    }
                }
                symbolKeys.add(key to (r to i))
                row.addView(key)
            }
            if (r == 3) row.addView(makeDeleteKey(1.4f))
            view.addView(row)
        }
        view.addView(buildBottomRow("ABC") { openPanel(Panel.NONE) })
        return view
    }

    private fun currentSymbolLabel(r: Int, i: Int): String =
        if (mode == Mode.CHINESE) symbolRowsCn[r][i] else symbolRowsEn[r][i]

    // ------------------------------------------------------------------ panels

    private fun buildPanel(): LinearLayout {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeight() * 4
            )
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(4), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
            )
        }
        panelTitle = TextView(this).apply {
            setTextColor(palette.text)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(panelTitle)
        panelActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(panelActions)
        header.addView(panelActionButton("✕") { openPanel(Panel.NONE) })
        view.addView(header)
        view.addView(divider())
        panelList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(panelList)
        }
        view.addView(scroll)
        return view
    }

    private fun buildExpanded(): LinearLayout {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeight() * 4
            )
        }
        expandedGrid = GridLayout(this).apply {
            columnCount = 4
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(expandedGrid)
        }
        view.addView(scroll)
        return view
    }

    private fun openPanel(p: Panel) {
        panel = p
        selectedPhrase = -1; selectedClip = -1; clearArmed = false
        if (p != Panel.SETTINGS) clearLearningArmed = false
        refreshAll()
    }

    private fun panelActionButton(label: String, danger: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(if (danger) Color.parseColor("#D64545") else palette.gloss)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            setOnClickListener { onClick() }
        }

    private fun panelRow(text: String, pinned: Boolean, selected: Boolean,
                         onTap: () -> Unit, onLong: () -> Unit): View {
        return TextView(this).apply {
            this.text = if (pinned) "📌 $text" else text
            setTextColor(palette.text)
            textSize = 16f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (selected) setBackgroundColor(palette.candidateHi)
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            setOnClickListener { onTap() }
            setOnLongClickListener { onLong(); true }
        }
    }

    // ------------------------------------------------------------------ refresh

    /** [light] = typing-path refresh: candidate bar + labels that can change
     *  per keystroke only; skips panel re-renders and symbol relabeling. */
    private fun refreshAll(light: Boolean = false) {
        if (rootView == null) return
        val composingNow = composing.isNotEmpty()
        toolbarView?.visibility = if (composingNow) View.GONE else View.VISIBLE
        candidateBar?.visibility = if (composingNow) View.VISIBLE else View.GONE
        preeditLabel?.visibility = if (composingNow) View.VISIBLE else View.GONE
        topBarContainer?.let { bar ->
            // Compact one row in both states; height follows the user's
            // size setting, with a floor so the two-line candidate text
            // is never clipped at 80%.
            val want = if (composingNow) max(dp(50), sdp(54)) else sdp(44)
            if (bar.layoutParams.height != want) {
                bar.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, want
                )
            }
        }
        editorHeader?.visibility = if (editingPhrase) View.VISIBLE else View.GONE
        if (editingPhrase) {
            editorDisplay?.text =
                if (phraseBuffer.isEmpty()) "输入常用语…" else phraseBuffer.toString() + "▏"
            editorDisplay?.setTextColor(
                if (phraseBuffer.isEmpty()) palette.sub else palette.text
            )
        }
        keyboardView?.visibility = if (panel == Panel.NONE) View.VISIBLE else View.GONE
        symbolsView?.visibility = if (panel == Panel.SYMBOLS) View.VISIBLE else View.GONE
        numbersView?.visibility = if (panel == Panel.NUMBERS) View.VISIBLE else View.GONE
        panelView?.visibility = if (panel == Panel.PHRASES || panel == Panel.CLIPS ||
            panel == Panel.SETTINGS) View.VISIBLE else View.GONE
        expandedView?.visibility = if (panel == Panel.EXPANDED) View.VISIBLE else View.GONE
        expandIcon?.let {
            // chevron points down to expand, up to collapse (same wide-V style)
            val wantUp = panel == Panel.EXPANDED
            it.contentDescription = if (wantUp) "收起候选" else "展开候选"
            it.scaleY = if (wantUp) -1f else 1f
        }
        val upper = mode == Mode.ENGLISH && shift != Shift.OFF
        if (lastUpperApplied != upper) {
            lastUpperApplied = upper
            letterKeys.forEach { (tv, ch) ->
                tv.text = if (upper) ch.uppercase() else ch.toString()
            }
        }
        shiftIcon?.let {
            it.shiftState = if (mode == Mode.CHINESE) Shift.OFF else shift
            it.visibility = if (mode == Mode.CHINESE) View.GONE else View.VISIBLE
            it.invalidate()
        }
        segmentKeyLabel?.visibility =
            if (mode == Mode.CHINESE) View.VISIBLE else View.GONE
        spaceKeys.forEach { it.text = if (mode == Mode.CHINESE) "中文" else "English" }
        commaKeys.forEach { it.text = if (mode == Mode.CHINESE) "，" else "," }
        periodKeys.forEach { it.text = if (mode == Mode.CHINESE) "。" else "." }
        if (!light) {
            symbolKeys.forEach { (tv, pos) ->
                tv.text = currentSymbolLabel(pos.first, pos.second)
            }
            updateEnterLabel()
        }
        if (composingNow) renderCandidates()
        if (panel == Panel.EXPANDED) renderExpanded()
        if (!light) {
            if (panel == Panel.PHRASES) renderPhrases()
            if (panel == Panel.CLIPS) renderClips()
            if (panel == Panel.SETTINGS) renderSettings()
        }
    }

    private fun updateEnterLabel() {
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val label = when {
            editingPhrase -> "保存"
            info?.actionLabel != null -> info.actionLabel.toString()
            noEnter -> "↵"
            action == EditorInfo.IME_ACTION_SEARCH -> "搜索"
            action == EditorInfo.IME_ACTION_SEND -> "发送"
            action == EditorInfo.IME_ACTION_GO -> "前往"
            action == EditorInfo.IME_ACTION_NEXT -> "下一步"
            action == EditorInfo.IME_ACTION_DONE -> "完成"
            else -> "↵"
        }
        enterKeys.forEach { key ->
            if (label == "↵") {
                key.icon.visibility = View.VISIBLE
                key.label.visibility = View.GONE
            } else {
                key.icon.visibility = View.GONE
                key.label.visibility = View.VISIBLE
                key.label.text = label
            }
        }
    }

    /** Gloss shown above a candidate. The FIRST candidate is never
     *  ellipsized (either line). Others cap at 24 chars; segmented phrases
     *  with very long combined gloss show blank (smooth input first).
     *  Full gloss still commits on long-press. In English mode the top
     *  line is the Chinese meaning, capped shorter. */
    private fun displayGloss(cand: Candidate, index: Int): String {
        val g = cand.gloss.substringBefore(" / ").trim()
        if (g.isEmpty()) return " "
        if (index == 0) return g
        val cap = if (mode == Mode.ENGLISH) 12 else 24
        return when {
            cand.segmented && g.length > cap -> " "
            g.length > cap -> g.take(cap - 1) + "…"
            else -> g
        }
    }

    /** Candidate main-line text with English capitalization applied from
     *  what the user typed (eng -> English, ENG -> ENGLISH). */
    private fun displayWord(cand: Candidate): String {
        if (mode != Mode.ENGLISH) return cand.word
        val typed = composing.toString()
        return when {
            typed.length > 1 && typed.all { it.isUpperCase() } ->
                cand.word.uppercase()
            typed.firstOrNull()?.isUpperCase() == true ->
                cand.word.replaceFirstChar { it.uppercase() }
            else -> cand.word
        }
    }

    private val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Width in px of [text] at [sp], for exact candidate cell sizing. */
    private fun textWidthPx(text: String, sp: Float): Int {
        measurePaint.textSize = sp * resources.displayMetrics.scaledDensity
        return kotlin.math.ceil(measurePaint.measureText(text)).toInt()
    }

    private fun obtainCandidateCell(): LinearLayout {
        if (candidateCellPool.isNotEmpty()) {
            return candidateCellPool.removeAt(candidateCellPool.size - 1)
        }
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(2), dp(9), dp(2))
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
        }
        cell.addView(TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
        })
        cell.addView(TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            // Chinese (main line) is NEVER ellipsized: the cell is sized
            // to the measured text width in candidateCell().
            ellipsize = null
        })
        return cell
    }

    private fun candidateCell(cand: Candidate, index: Int, inGrid: Boolean): View {
        val cell = obtainCandidateCell()
        val normalBg = if (index == 0) roundedBg(palette.candidateHi, 10) else null
        cell.background = normalBg
        val glossView = cell.getChildAt(0) as TextView
        val wordView = cell.getChildAt(1) as TextView
        val glossText = displayGloss(cand, index)
        val wordText = displayWord(cand)
        glossView.text = glossText
        wordView.text = wordText
        if (mode == Mode.ENGLISH) {
            // Chinese meaning on top (muted), English below in difficulty color
            glossView.setTextColor(palette.sub)
            wordView.setTextColor(Theme.glossColor(cand.difficulty, palette.isDark))
        } else {
            glossView.setTextColor(Theme.glossColor(cand.difficulty, palette.isDark))
            wordView.setTextColor(palette.text)
        }
        // Exact cell width from measured text: main line always fits in
        // full; gloss shrinks its font (12sp -> 9sp) before ellipsizing.
        // First candidate: no width cap at all, neither line truncates.
        val padPx = dp(18)
        var glossSp = 12f
        val glossCapPx = if (index == 0) Int.MAX_VALUE else dp(150)
        while (glossSp > 9f && textWidthPx(glossText, glossSp) > glossCapPx) {
            glossSp -= 0.5f
        }
        glossView.textSize = glossSp
        val glossW = min(textWidthPx(glossText, glossSp), glossCapPx)
        var wordSp = 20f
        if (inGrid) {
            // Grid columns are fixed: shrink the main line instead of ever
            // ellipsizing it.
            val colW = resources.displayMetrics.widthPixels / 4 - dp(28)
            while (wordSp > 12f && textWidthPx(wordText, wordSp) > colW) {
                wordSp -= 1f
            }
            glossView.textSize = min(glossSp, 11f)
        }
        wordView.textSize = wordSp
        val wordW = textWidthPx(wordText, wordSp)
        cell.layoutParams = if (inGrid) {
            GridLayout.LayoutParams().apply {
                width = 0
                height = max(dp(50), sdp(54))
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
        } else {
            LinearLayout.LayoutParams(
                max(wordW, glossW) + padPx, ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        }
        // Visual pressed feedback on candidate tap (no sound/vibration);
        // returning false keeps click + long-press working.
        cell.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.background = pressedBg()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.background = normalBg
            }
            false
        }
        cell.setOnClickListener { commitCandidate(cand, longPress = false) }
        cell.setOnLongClickListener { commitCandidate(cand, longPress = true); true }
        return cell
    }

    private fun recycleCandidateCells(parent: ViewGroup) {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child is LinearLayout && child.childCount == 2 &&
                child.getChildAt(0) is TextView) {
                if (candidateCellPool.size < 72) candidateCellPool.add(child)
            } else if (child is View && child !is TextView) {
                if (candidateDividerPool.size < 32) candidateDividerPool.add(child)
            }
        }
        parent.removeAllViews()
    }

    private fun renderCandidates() {
        preeditLabel?.text = if (mode == Mode.ENGLISH) composing.toString()
        else Dict.segmentInput(composing.toString())
        val row = candidateRow ?: return
        recycleCandidateCells(row)
        if (candidates.isEmpty()) {
            row.addView(TextView(this).apply {
                text = "词库加载中…"
                setTextColor(palette.sub)
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
            })
        }
        // Row shows the first 24; the expand chevron reveals all 60. Fewer
        // cells rebuilt per keystroke = smoother fast typing.
        candidates.take(24).forEachIndexed { index, cand ->
            if (index > 0) {
                row.addView(
                    if (candidateDividerPool.isNotEmpty()) {
                        candidateDividerPool.removeAt(candidateDividerPool.size - 1)
                    } else divider(vertical = true)
                )
            }
            row.addView(candidateCell(cand, index, inGrid = false))
        }
        candidateScroll?.scrollTo(0, 0)
    }

    private fun renderExpanded() {
        val grid = expandedGrid ?: return
        recycleCandidateCells(grid)
        if (candidates.isEmpty()) {
            grid.addView(TextView(this).apply {
                text = "词库加载中…"
                setTextColor(palette.sub)
                textSize = 15f
                setPadding(dp(16), dp(20), dp(16), dp(20))
            })
            return
        }
        candidates.forEachIndexed { index, cand ->
            grid.addView(candidateCell(cand, index, inGrid = true))
        }
    }

    // ------------------------------------------------------------------ panel content

    private fun renderPhrases() {
        panelTitle?.text = "常用语"
        val actions = panelActions ?: return
        actions.removeAllViews()
        val phrases = Store.phrases(this)
        if (selectedPhrase in phrases.indices) {
            actions.addView(panelActionButton("编辑") {
                startPhraseEdit(selectedPhrase, phrases[selectedPhrase])
            })
            actions.addView(panelActionButton("删除", danger = true) {
                val list = Store.phrases(this)
                if (selectedPhrase in list.indices) list.removeAt(selectedPhrase)
                Store.savePhrases(this, list)
                selectedPhrase = -1
                renderPhrases()
            })
            actions.addView(panelActionButton("取消") { selectedPhrase = -1; renderPhrases() })
        } else {
            actions.addView(spacer(1f))
            actions.addView(panelActionButton("＋ 添加") { startPhraseEdit(-1, "") })
        }
        val list = panelList ?: return
        list.removeAllViews()
        if (phrases.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "＋ 添加常用语"
                setTextColor(palette.gloss)
                textSize = 17f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(28), dp(16), dp(28))
                isClickable = true
                isSoundEffectsEnabled = false
                isHapticFeedbackEnabled = false
                setOnClickListener { startPhraseEdit(-1, "") }
            })
            list.addView(TextView(this).apply {
                text = "就在键盘里添加，不用跳到应用；添加后点一下就发出去"
                setTextColor(palette.sub)
                textSize = 13f
                gravity = Gravity.CENTER
            })
            return
        }
        phrases.forEachIndexed { index, phrase ->
            list.addView(panelRow(phrase, false, index == selectedPhrase,
                onTap = {
                    if (selectedPhrase == index) {
                        selectedPhrase = -1; renderPhrases()
                    } else {
                        commitPlainText(phrase)
                        openPanel(Panel.NONE)
                    }
                },
                onLong = { selectedPhrase = index; renderPhrases() }
            ))
            list.addView(divider())
        }
    }

    private fun renderClips() {
        panelTitle?.text = "剪贴板"
        val actions = panelActions ?: return
        actions.removeAllViews()
        val clips = Store.clips(this)
        if (selectedClip in clips.indices) {
            val item = clips[selectedClip]
            actions.addView(panelActionButton(if (item.pinned) "取消置顶" else "置顶") {
                val list = Store.clips(this)
                if (selectedClip in list.indices) {
                    val old = list.removeAt(selectedClip)
                    val updated = old.copy(pinned = !old.pinned)
                    if (updated.pinned) list.add(0, updated) else list.add(updated)
                    val sorted = list.filter { it.pinned } + list.filter { !it.pinned }
                    Store.saveClips(this, sorted)
                }
                selectedClip = -1
                renderClips()
            })
            actions.addView(panelActionButton("存为常用语") {
                Store.addPhrase(this, item.text)
                selectedClip = -1
                renderClips()
            })
            actions.addView(panelActionButton("删除", danger = true) {
                val list = Store.clips(this)
                if (selectedClip in list.indices) list.removeAt(selectedClip)
                Store.saveClips(this, list)
                selectedClip = -1
                renderClips()
            })
            actions.addView(panelActionButton("取消") { selectedClip = -1; renderClips() })
        } else {
            actions.addView(spacer(1f))
            if (clips.isNotEmpty()) {
                actions.addView(panelActionButton(
                    if (clearArmed) "确认清空" else "清空", danger = clearArmed
                ) {
                    if (clearArmed) {
                        Store.saveClips(this, emptyList())
                        clearArmed = false
                        renderClips()
                    } else {
                        clearArmed = true
                        renderClips()
                    }
                })
            }
        }
        val list = panelList ?: return
        list.removeAllViews()
        if (clips.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "还没有复制过内容"
                setTextColor(palette.sub)
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(28), dp(16), dp(28))
            })
            return
        }
        clips.forEachIndexed { index, item ->
            list.addView(panelRow(item.text, item.pinned, index == selectedClip,
                onTap = {
                    if (selectedClip == index) {
                        selectedClip = -1; renderClips()
                    } else {
                        commitPlainText(item.text)
                        openPanel(Panel.NONE)
                    }
                },
                onLong = { selectedClip = index; renderClips() }
            ))
            list.addView(divider())
        }
    }

    private fun settingsRow(label: String, value: String, danger: Boolean = false,
                            onTap: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            setOnClickListener { onTap() }
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(if (danger) Color.parseColor("#D64545") else palette.text)
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = value
            setTextColor(palette.sub)
            textSize = 15f
        })
        return row
    }

    /** Keyboard height adjustment (80%..125%, step 5%): slider applies on
     *  release by rebuilding the input view, keeping the settings panel
     *  open so J sees the new size immediately. */
    private fun buildHeightSetting(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val current = Store.keyboardHeightPercent(this)
        val title = TextView(this).apply {
            text = "键盘高度：$current%"
            setTextColor(palette.text)
            textSize = 16f
        }
        wrap.addView(title)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(this).apply {
            text = "矮"
            setTextColor(palette.sub)
            textSize = 13f
        })
        val seek = SeekBar(this).apply {
            max = 9 // 80,85,...,125
            progress = (current - 80) / 5
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    title.text = "键盘高度：${80 + progress * 5}%"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    val percent = 80 + (bar?.progress ?: 4) * 5
                    if (percent != Store.keyboardHeightPercent(this@JeyboardService)) {
                        Store.setKeyboardHeightPercent(this@JeyboardService, percent)
                        // Rebuild at the new size, staying in settings.
                        setInputView(onCreateInputView())
                        panel = Panel.SETTINGS
                        refreshAll()
                    }
                }
            })
        }
        row.addView(seek)
        row.addView(TextView(this).apply {
            text = "高"
            setTextColor(palette.sub)
            textSize = 13f
        })
        row.addView(panelActionButton("恢复默认") {
            if (Store.keyboardHeightPercent(this) != 100) {
                Store.setKeyboardHeightPercent(this, 100)
                setInputView(onCreateInputView())
                panel = Panel.SETTINGS
                refreshAll()
            }
        })
        wrap.addView(row)
        return wrap
    }

    private fun renderSettings() {
        panelTitle?.text = "设置"
        panelActions?.removeAllViews()
        val list = panelList ?: return
        list.removeAllViews()
        list.addView(settingsRow(
            "数字键盘", if (Store.numberPad(this)) "9键" else "符号页"
        ) {
            Store.setNumberPad(this, !Store.numberPad(this))
            renderSettings()
        })
        list.addView(divider())
        list.addView(settingsRow(
            "动态颜色（跟随系统）", if (Store.dynamicColor(this)) "开" else "关"
        ) {
            Store.setDynamicColor(this, !Store.dynamicColor(this))
            palette = Theme.palette(this)
            setInputView(onCreateInputView())
            refreshAll()
        })
        list.addView(divider())
        list.addView(buildHeightSetting())
        list.addView(divider())
        list.addView(settingsRow(
            "清除学习记录", if (clearLearningArmed) "再点一次确认" else "",
            danger = clearLearningArmed
        ) {
            if (clearLearningArmed) {
                persistLearningRunnable?.let { handler.removeCallbacks(it) }
                persistLearningRunnable = null
                Store.clearLearning(this)
                reloadLearningCaches()
                prevCommittedWord = null
                prevBigramCache = emptyMap()
                recentSequence.clear()
                clearLearningArmed = false
            } else {
                clearLearningArmed = true
            }
            renderSettings()
        })
        list.addView(divider())
        list.addView(settingsRow("打开 Jeyboard 应用", "") { openApp() })
        list.addView(divider())
        list.addView(divider())
        val legend = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(4))
        }
        legend.addView(TextView(this).apply {
            text = "英文难度："
            setTextColor(palette.text)
            textSize = 14f
        })
        listOf("绿 简单", "蓝", "紫", "橙", "红 难").forEachIndexed { i, label ->
            legend.addView(TextView(this).apply {
                text = "● $label  "
                setTextColor(Theme.glossColor(i + 1, palette.isDark))
                textSize = 14f
            })
        }
        list.addView(legend)
        list.addView(TextView(this).apply {
            text = "Jeyboard 1.2.3 · 中文词库 108,578 条 · 英文词库 51,125 条 · 全离线、无联网权限\n" +
                "学习记录只存在这台手机里，越用越顺手，可在应用里导出/导入"
            setTextColor(palette.sub)
            textSize = 13f
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setLineSpacing(0f, 1.35f)
        })
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
        requestHideSelf(0)
    }

    // ------------------------------------------------------------------ phrase editor

    private fun startPhraseEdit(index: Int, initial: String) {
        editingPhrase = true
        editIndex = index
        phraseBuffer.setLength(0)
        phraseBuffer.append(initial)
        composing.clear()
        candidates = emptyList()
        panel = Panel.NONE
        selectedPhrase = -1
        refreshAll()
    }

    private fun cancelPhraseEdit() {
        editingPhrase = false
        editIndex = -1
        phraseBuffer.setLength(0)
        composing.clear()
        candidates = emptyList()
        panel = Panel.PHRASES
        refreshAll()
    }

    private fun savePhraseEdit() {
        if (composing.isNotEmpty()) {
            val first = candidates.firstOrNull()
            if (first != null && mode == Mode.CHINESE) phraseBuffer.append(first.word)
            else phraseBuffer.append(composing)
            composing.clear()
            candidates = emptyList()
        }
        val text = phraseBuffer.toString().trim()
        if (text.isNotEmpty()) {
            val list = Store.phrases(this)
            if (editIndex in list.indices) list[editIndex] = text
            else if (!list.contains(text)) list.add(text)
            Store.savePhrases(this, list)
        }
        editingPhrase = false
        editIndex = -1
        phraseBuffer.setLength(0)
        panel = Panel.PHRASES
        refreshAll()
    }

    // ------------------------------------------------------------------ input logic

    private fun ic() = currentInputConnection

    /** Route committed text: into the phrase editor buffer, or the target field. */
    private fun commitText(text: String) {
        if (editingPhrase) {
            phraseBuffer.append(text)
        } else {
            ic()?.commitText(text, 1)
        }
    }

    private fun commitPlainText(text: String) {
        if (composing.isNotEmpty()) commitComposingRaw()
        commitText(text)
    }

    private fun commitComposingRaw() {
        if (composing.isEmpty()) return
        commitText(composing.toString())
        composing.clear()
        candidates = emptyList()
        if (panel == Panel.EXPANDED) panel = Panel.NONE
    }

    private fun onLetter(ch: Char) {
        if (mode == Mode.ENGLISH) {
            val out = if (shift != Shift.OFF) ch.uppercase() else ch.toString()
            if (isPasswordField && !editingPhrase) {
                commitText(out)
            } else {
                if (composing.length >= 30) return
                composing.append(out)
                updateCandidates()
            }
            if (shift == Shift.ON) shift = Shift.OFF
            refreshAll(light = true)
            return
        }
        if (composing.length >= 30) return
        composing.append(ch)
        updateCandidates()
        refreshAll(light = true)
    }

    private fun updateCandidates() {
        if (composing.isEmpty()) {
            candidates = emptyList()
            return
        }
        if (mode == Mode.ENGLISH) {
            candidates = Dict.lookupEnglish(composing.toString(), boostCache)
            return
        }
        candidates = Dict.lookup(
            input = composing.toString(),
            userBoost = boostCache,
            lastChoiceWord = lastChoiceCache[composing.toString()],
            prevWord = prevCommittedWord,
            bigram = bigramCache,
            userWords = userWordsCache,
            prevBigram = prevBigramCache
        )
    }

    private fun learnEnglish(word: String) {
        if (isPasswordField || editingPhrase) return
        val key = "en:" + word.lowercase()
        boostCache[key] = min(60, (boostCache[key] ?: 0) + 1)
        schedulePersistLearning()
    }

    private fun commitCandidate(cand: Candidate, longPress: Boolean) {
        if (mode == Mode.ENGLISH) {
            // Tap = English word + space; long-press = Chinese meaning.
            if (longPress) {
                if (cand.gloss.isBlank()) return
                commitText(cand.gloss)
            } else {
                val word = displayWord(cand)
                commitText("$word ")
                learnEnglish(word)
            }
            composing.clear()
            candidates = emptyList()
            if (panel == Panel.EXPANDED) panel = Panel.NONE
            refreshAll()
            return
        }
        val english = longPress
        val typedInput = composing.toString()
        val consumedInput = typedInput.take(min(cand.consumed, typedInput.length))
        commitText(if (english) englishOf(cand) else cand.word)
        if (!isPasswordField && !editingPhrase && !english) {
            learn(cand, consumedInput)
        }
        if (cand.consumed < composing.length) {
            composing.delete(0, cand.consumed)
            updateCandidates()
        } else {
            composing.clear()
            candidates = emptyList()
            if (panel == Panel.EXPANDED) panel = Panel.NONE
        }
        refreshAll()
    }

    /** Smart memory, in-memory only on the typing path (persisted coalesced
     *  by schedulePersistLearning): frequency, last-choice pin, bigram,
     *  repeated sequences learned as user phrases. */
    private fun learn(cand: Candidate, consumedInput: String) {
        boostCache[cand.word] = min(60, (boostCache[cand.word] ?: 0) + 1)
        if (consumedInput.isNotEmpty()) lastChoiceCache[consumedInput] = cand.word
        prevCommittedWord?.let { prev ->
            if (prev != cand.word) {
                val key = "$prev|${cand.word}"
                bigramCache[key] = min(60, (bigramCache[key] ?: 0) + 1)
            }
        }
        // sequence learning: words committed close together form a phrase
        val now = System.currentTimeMillis()
        if (now - lastCommitAt > 8000) recentSequence.clear()
        lastCommitAt = now
        val entry = Dict.findWord(cand.word)
            ?: userWordsCache.firstOrNull { it.word == cand.word }
        if (entry != null) {
            recentSequence.add(entry)
            while (recentSequence.size > 4) recentSequence.removeAt(0)
            for (len in 2..recentSequence.size) {
                learnSequenceInMemory(
                    recentSequence.subList(recentSequence.size - len, recentSequence.size)
                )
            }
        }
        prevCommittedWord = cand.word
        refreshPrevBigram()
        schedulePersistLearning()
    }

    private fun learnSequenceInMemory(parts: List<UserWord>) {
        if (parts.size < 2) return
        val word = parts.joinToString("") { it.word }
        if (word.length > 12) return
        val count = min(60, (seqCountsCache[word] ?: 0) + 1)
        seqCountsCache[word] = count
        if (count < 2) return
        val entry = UserWord(
            word = word,
            pinyin = parts.joinToString("") { it.pinyin },
            initials = parts.joinToString("") { it.initials },
            gloss = parts.joinToString(" ") { it.gloss.substringBefore(" / ").trim() }
                .trim().ifEmpty { word },
            count = count
        )
        val list = userWordsCache.toMutableList()
        val existing = list.indexOfFirst { it.word == word }
        if (existing >= 0) list[existing] = entry else list.add(0, entry)
        userWordsCache = list.sortedByDescending { it.count }.take(500)
    }

    private fun englishOf(cand: Candidate): String {
        var g = cand.gloss.substringBefore(" / ").trim()
        g = g.removeSurrounding("(", ")").trim()
        return if (g.isEmpty()) cand.word else g
    }

    private fun commitSymbol(sym: String) {
        if (mode == Mode.ENGLISH && composing.isNotEmpty()) {
            if (sym == "'") {
                composing.append('\'')
                updateCandidates()
                refreshAll(light = true)
                return
            }
            val typed = composing.toString()
            commitText(typed)
            learnEnglish(typed)
            composing.clear()
            candidates = emptyList()
            if (panel == Panel.EXPANDED) panel = Panel.NONE
            commitText(sym)
            refreshAll()
            return
        }
        if (composing.isNotEmpty()) {
            val first = candidates.firstOrNull()
            if (first != null && mode == Mode.CHINESE) {
                val rest = composing.substring(min(first.consumed, composing.length))
                val typed = composing.toString()
                commitText(first.word)
                if (!isPasswordField && !editingPhrase) {
                    learn(first, typed.take(min(first.consumed, typed.length)))
                }
                composing.clear()
                candidates = emptyList()
                if (panel == Panel.EXPANDED) panel = Panel.NONE
                if (rest.isNotEmpty()) commitText(rest)
            } else {
                commitComposingRaw()
            }
        }
        commitText(sym)
        refreshAll()
    }

    private fun onSpace() {
        if (mode == Mode.CHINESE && composing.isNotEmpty()) {
            val first = candidates.firstOrNull()
            if (first != null) {
                commitCandidate(first, longPress = false)
                return
            }
            commitComposingRaw()
            refreshAll()
            return
        }
        if (mode == Mode.ENGLISH && composing.isNotEmpty()) {
            // Space commits the typed word as-is (and learns it).
            val typed = composing.toString()
            commitText("$typed ")
            learnEnglish(typed)
            composing.clear()
            candidates = emptyList()
            if (panel == Panel.EXPANDED) panel = Panel.NONE
            refreshAll()
            return
        }
        commitText(" ")
        refreshAll()
    }

    private fun onDelete() {
        if (composing.isNotEmpty()) {
            composing.deleteCharAt(composing.length - 1)
            if (composing.isEmpty()) {
                candidates = emptyList()
                if (panel == Panel.EXPANDED) panel = Panel.NONE
            } else {
                updateCandidates()
            }
            refreshAll()
            return
        }
        if (editingPhrase) {
            if (phraseBuffer.isNotEmpty()) {
                phraseBuffer.deleteCharAt(phraseBuffer.length - 1)
            }
            refreshAll()
            return
        }
        val connection = ic() ?: return
        val selected = connection.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            connection.commitText("", 1)
        } else {
            connection.deleteSurroundingText(1, 0)
        }
    }

    private fun onEnter() {
        if (editingPhrase) {
            savePhraseEdit()
            return
        }
        if (composing.isNotEmpty() && mode == Mode.CHINESE) {
            commitComposingRaw()
            refreshAll()
            return
        }
        if (composing.isNotEmpty()) {
            val typed = composing.toString()
            commitText(typed)
            learnEnglish(typed)
            composing.clear()
            candidates = emptyList()
            if (panel == Panel.EXPANDED) panel = Panel.NONE
        }
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noEnter && action != EditorInfo.IME_ACTION_NONE &&
            action != EditorInfo.IME_ACTION_UNSPECIFIED
        ) {
            ic()?.performEditorAction(action)
        } else {
            ic()?.commitText("\n", 1)
        }
    }

    private fun onShift() {
        if (mode == Mode.CHINESE) return // Chinese mode uses the 分词键 instead
        val now = System.currentTimeMillis()
        shift = when {
            shift == Shift.CAPS -> Shift.OFF
            shift == Shift.ON && now - lastShiftTap < 350 -> Shift.CAPS
            shift == Shift.ON -> Shift.OFF
            else -> Shift.ON
        }
        lastShiftTap = now
        refreshAll()
    }

    private fun toggleMode() {
        if (composing.isNotEmpty()) commitComposingRaw()
        mode = if (mode == Mode.CHINESE) Mode.ENGLISH else Mode.CHINESE
        if (mode == Mode.CHINESE) shift = Shift.OFF
        refreshAll()
    }

    // ------------------------------------------------------------------ clipboard

    private fun captureClip() {
        runCatching {
            val cm = clipboardManager ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            if (Build.VERSION.SDK_INT >= 33) {
                val sensitive = clip.description.extras
                    ?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) ?: false
                if (sensitive) return
            }
            val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
            if (Store.recordClip(this, text) && panel == Panel.CLIPS) {
                handler.post { renderClips() }
            }
        }
    }
}

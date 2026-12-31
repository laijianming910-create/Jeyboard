package com.jeyboard.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max

/** Jeyboard home: enable/switch keyboard, test typing, manage phrases & clipboard. */
class MainActivity : Activity() {

    // Gboard-style dynamic color following the system (see Theme.kt)
    private lateinit var palette: Palette
    private val bg get() = palette.bg
    private val card get() = palette.card
    private val textColor get() = palette.text
    private val subColor get() = palette.sub
    private val accent get() = palette.accent
    private val accentBg get() = palette.candidateHi

    private var statusText: TextView? = null
    private var phraseListView: LinearLayout? = null
    private var phraseInput: EditText? = null
    private var phraseSaveButton: TextView? = null
    private var editingIndex = -1
    private var clipListView: LinearLayout? = null
    private var scrollView: ScrollView? = null
    private var phrasesSection: View? = null

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = Theme.palette(this)
        requestHighRefreshRate()
        // Never crash on launch: if the full UI fails to build on some ROM,
        // show a minimal screen that can still enable/switch the keyboard.
        val ui = runCatching { buildUi() }.getOrElse {
            palette = Theme.fallbackPalette(Theme.isDark(this))
            runCatching { buildUi() }.getOrElse { buildFallbackUi() }
        }
        setContentView(ui)
        if (intent?.getStringExtra("tab") == "phrases") {
            scrollView?.post {
                phrasesSection?.let { scrollView?.smoothScrollTo(0, it.top) }
                phraseInput?.requestFocus()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra("tab") == "phrases") {
            scrollView?.post {
                phrasesSection?.let { scrollView?.smoothScrollTo(0, it.top) }
                phraseInput?.requestFocus()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requestHighRefreshRate()
        // Each section guarded separately so one bad data store or OEM quirk
        // cannot crash the whole launch.
        runCatching { refreshStatus() }
        runCatching { renderPhrases() }
        runCatching { renderClips() }
    }

    /** Minimal launch screen if the full UI cannot be built. */
    private fun buildFallbackUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        root.addView(label("Jeyboard", 28f, textColor, bold = true).apply {
            gravity = Gravity.CENTER
        })
        root.addView(button("① 启用键盘", primary = true) {
            runCatching { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        })
        root.addView(button("② 切换到 Jeyboard") {
            runCatching {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showInputMethodPicker()
            }
        })
        return root
    }

    /** Ask the system for the fastest display mode at the current resolution,
     *  preferring 120 Hz or above, same as Jadio/Jtudy. */
    private fun requestHighRefreshRate() {
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val current = display.mode
            val modes = display.supportedModes.toList()
            val same = modes.filter {
                it.physicalWidth == current.physicalWidth &&
                    it.physicalHeight == current.physicalHeight
            }
            val best = (same.ifEmpty { modes }).maxByOrNull { it.refreshRate } ?: return
            val attrs = window.attributes
            attrs.preferredDisplayModeId = best.modeId
            attrs.preferredRefreshRate = max(120f, best.refreshRate)
            window.attributes = attrs
        }
    }

    // ------------------------------------------------------------------ UI helpers

    private fun rounded(color: Int, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(card)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(16), dp(8), dp(16), dp(8)) }
    }

    private fun button(text: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 16f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) palette.onAccent else accent)
            background = rounded(if (primary) palette.accent else accentBg, 12)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(6)) }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun smallButton(text: String, danger: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(if (danger) Color.parseColor("#D64545") else accent)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(0, dp(20), 0, dp(28))
        }
        // header: M icon + title centered
        root.addView(ImageView(this).apply {
            runCatching { setImageResource(R.drawable.m_icon) }
                .onFailure { setBackgroundColor(accentBg) }
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        root.addView(label("Jeyboard", 30f, textColor, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        root.addView(label("打中文，看英文 · 边打字边学英语", 14f, subColor).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        })

        // setup card
        val setup = card()
        statusText = label("", 15f, textColor)
        setup.addView(statusText)
        setup.addView(button("① 启用键盘", primary = true) {
            runCatching { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        })
        setup.addView(button("② 切换到 Jeyboard") {
            runCatching {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showInputMethodPicker()
            }
        })
        setup.addView(label(
            "第一次用：先点①，在列表里打开 Jeyboard 的开关（系统会弹一个提醒，" +
                "所有第三方键盘都会有，点「确定」就行）；再点②，选中 Jeyboard。",
            13f, subColor
        ).apply { setPadding(0, dp(6), 0, 0) })
        root.addView(setup)

        // test card
        val test = card()
        test.addView(label("试一试", 17f, textColor, bold = true))
        test.addView(label("点下面的框，打拼音试试，比如 nihao、xuexi", 13f, subColor)
            .apply { setPadding(0, dp(2), 0, dp(8)) })
        test.addView(EditText(this).apply {
            hint = "在这里打字…"
            textSize = 17f
            setTextColor(textColor)
            setHintTextColor(subColor)
            background = rounded(palette.bg, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minLines = 2
        })
        root.addView(test)

        // keyboard height card (80%..125%, step 5%)
        val heightCard = card()
        heightCard.addView(label("键盘大小", 17f, textColor, bold = true))
        val heightValue = label(
            "键盘高度：${Store.keyboardHeightPercent(this)}%", 14f, subColor
        ).apply { setPadding(0, dp(2), 0, dp(4)) }
        heightCard.addView(heightValue)
        val heightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heightRow.addView(label("矮", 13f, subColor))
        heightRow.addView(SeekBar(this).apply {
            max = 9
            progress = (Store.keyboardHeightPercent(this@MainActivity) - 80) / 5
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    val percent = 80 + progress * 5
                    heightValue.text = "键盘高度：$percent%"
                    if (fromUser) Store.setKeyboardHeightPercent(
                        this@MainActivity, percent
                    )
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
        heightRow.addView(label("高", 13f, subColor))
        heightCard.addView(heightRow)
        heightCard.addView(label(
            "拖动调整键盘高低（80%–125%），下次打开键盘生效；键盘里点我的图标进设置也能调。",
            13f, subColor
        ).apply { setPadding(0, dp(4), 0, 0) })
        root.addView(heightCard)

        // phrases card (default empty)
        val phrases = card()
        phrasesSection = phrases
        phrases.addView(label("常用语", 17f, textColor, bold = true))
        phrases.addView(label("默认空着，由你自己添加。在键盘里点常用语图标就能添加和发送，这里也可以管理。",
            13f, subColor).apply { setPadding(0, dp(2), 0, dp(8)) })
        phraseInput = EditText(this).apply {
            hint = "输入一句常用语…"
            textSize = 16f
            setTextColor(textColor)
            setHintTextColor(subColor)
            background = rounded(palette.bg, 12)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        phrases.addView(phraseInput)
        phraseSaveButton = button("添加常用语", primary = true) { savePhrase() }
        phrases.addView(phraseSaveButton)
        phraseListView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        phrases.addView(phraseListView)
        root.addView(phrases)

        // clipboard card
        val clips = card()
        clips.addView(label("剪贴板", 17f, textColor, bold = true))
        clips.addView(label("最近复制的内容（保留 20 条，置顶的不被刷掉）。只存在你手机里。",
            13f, subColor).apply { setPadding(0, dp(2), 0, dp(8)) })
        clipListView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        clips.addView(clipListView)
        clips.addView(button("清空剪贴板记录") {
            Store.saveClips(this, emptyList())
            renderClips()
        })
        root.addView(clips)

        // backup card: export / import phrases + clipboard (SAF, no permission)
        val backup = card()
        backup.addView(label("备份与恢复", 17f, textColor, bold = true))
        backup.addView(label(
            "把常用语、剪贴板和学习记录（你打字的习惯）导出成一个文件存起来，" +
                "换手机或重装后导入就能恢复，打字一样顺手。" +
                "导出时选一个你记得住的位置（比如「下载」文件夹）。",
            13f, subColor).apply { setPadding(0, dp(2), 0, dp(8)) })
        backup.addView(button("导出常用语、剪贴板和学习记录", primary = true) { startExport() })
        backup.addView(button("导入备份文件") { startImport() })
        root.addView(backup)

        // how to use
        val help = card()
        help.addView(label("怎么用", 17f, textColor, bold = true))
        help.addView(label(
            "· 打拼音，待选栏里每个词上面是英文、下面是中文\n" +
            "· 点中文上屏中文；长按候选词，直接上屏英文\n" +
            "· 可以连打一串拼音（如 woaixuexi），选完一个词剩下的继续选\n" +
            "· 也可以打简拼，如 nh → 你好，bj → 北京\n" +
            "· 空格选第一个候选；回车把拼音字母直接上屏\n" +
            "· 中文模式左下角是分词键「'词」，点一下给长拼音断词；英文模式是 ⇧，连点两下锁定大写\n" +
            "· 打错、少打或多打一个字母也能出候选；长串拼音会自动智能分词\n" +
            "· 英文按难度变色：绿最简单，蓝、紫、橙，红最难\n" +
            "· 顶部一排图标：最左是我（点开设置），中间是常用语和剪贴板，最右收起键盘\n" +
            "· 常用语和剪贴板都在键盘里添加/查看，不用跳到应用\n" +
            "· 候选栏右边的 ∨ 可以展开全部候选；数字键是 9 键，可切换符号页\n" +
            "· 颜色跟随系统动态取色；按键只有视觉反馈，无声音、无震动\n" +
            "· 键盘高低可以调：在上面的「键盘大小」里拖，或在键盘设置里调\n" +
            "· 顶排字母长按出数字（q 是 1，w 是 2……p 是 0），数字标在键的右上角\n" +
            "· 常用语、剪贴板和学习记录可以在「备份与恢复」里导出/导入，换手机也不怕",
            14f, textColor
        ).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.35f) })
        val legend = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        legend.addView(label("英文难度：", 14f, textColor))
        listOf("绿 简单", "蓝", "紫", "橙", "红 难").forEachIndexed { i, name ->
            legend.addView(label("● $name  ", 14f,
                Theme.glossColor(i + 1, palette.isDark)))
        }
        help.addView(legend)
        root.addView(help)

        // about / privacy / attribution
        val about = card()
        about.addView(label("词库与隐私", 17f, textColor, bold = true))
        about.addView(label(
            "词库共 108,578 条：中文词与英文释义来自 CC-CEDICT（CC BY-SA 4.0），" +
            "词频排序来自 jieba 词典（MIT）。\n\n" +
            "Jeyboard 全离线、没有任何联网权限：你打的字、常用语、剪贴板、" +
            "使用习惯都只存在这台手机里，不会上传到任何地方。",
            14f, textColor
        ).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.35f) })
        root.addView(about)

        scrollView = ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        }
        return scrollView as ScrollView
    }

    // ------------------------------------------------------------------ data UI

    private fun refreshStatus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        val current = Settings.Secure.getString(
            contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
        ) ?: ""
        statusText?.text = when {
            current.startsWith(packageName) -> "✓ Jeyboard 正在使用中"
            enabled -> "已启用，还差一步：点②切换到 Jeyboard"
            else -> "还没启用，按下面两步来"
        }
    }

    private fun savePhrase() {
        val text = phraseInput?.text?.toString()?.trim() ?: return
        if (text.isEmpty()) return
        val list = Store.phrases(this)
        if (editingIndex in list.indices) {
            list[editingIndex] = text
        } else if (!list.contains(text)) {
            list.add(text)
        }
        Store.savePhrases(this, list)
        editingIndex = -1
        phraseInput?.setText("")
        phraseSaveButton?.text = "添加常用语"
        renderPhrases()
    }

    private fun renderPhrases() {
        val container = phraseListView ?: return
        container.removeAllViews()
        val phrases = Store.phrases(this)
        if (phrases.isEmpty()) {
            container.addView(label("还没有常用语，在上面添加第一句吧", 14f, subColor)
                .apply { setPadding(0, dp(10), 0, dp(2)) })
            return
        }
        phrases.forEachIndexed { index, phrase ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(label(phrase, 16f, textColor).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(smallButton("编辑") {
                editingIndex = index
                phraseInput?.setText(phrase)
                phraseInput?.setSelection(phrase.length)
                phraseInput?.requestFocus()
                phraseSaveButton?.text = "保存修改"
            })
            row.addView(smallButton("删除", danger = true) {
                val list = Store.phrases(this)
                if (index in list.indices) list.removeAt(index)
                Store.savePhrases(this, list)
                if (editingIndex == index) {
                    editingIndex = -1
                    phraseInput?.setText("")
                    phraseSaveButton?.text = "添加常用语"
                }
                renderPhrases()
            })
            container.addView(row)
        }
    }

    private fun renderClips() {
        val container = clipListView ?: return
        container.removeAllViews()
        val clips = Store.clips(this)
        if (clips.isEmpty()) {
            container.addView(label("还没有复制过内容", 14f, subColor)
                .apply { setPadding(0, dp(6), 0, dp(2)) })
            return
        }
        clips.forEach { item ->
            container.addView(label(
                if (item.pinned) "📌 ${item.text}" else item.text, 15f, textColor
            ).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(7), 0, dp(7))
            })
        }
    }

    // ------------------------------------------------------------------ backup (SAF)

    private fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "jeyboard-backup.json")
        }
        runCatching { startActivityForResult(intent, REQ_EXPORT) }
            .onFailure { toast("打不开文件选择器") }
    }

    private fun startImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        runCatching { startActivityForResult(intent, REQ_IMPORT) }
            .onFailure { toast("打不开文件选择器") }
    }

    @Deprecated("SAF via startActivityForResult, no androidx needed")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> {
                val ok = runCatching {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(Store.exportJson(this).toByteArray(Charsets.UTF_8))
                    } ?: error("no stream")
                }.isSuccess
                toast(if (ok) "备份已导出 ✓" else "导出失败，再试一次")
            }
            REQ_IMPORT -> {
                val raw = runCatching {
                    contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    }
                }.getOrNull()
                val result = raw?.let { Store.importBackup(this, it) }
                if (result == null) {
                    toast("这个文件里没有可导入的常用语、剪贴板或学习记录")
                } else {
                    toast("导入完成：常用语 +${result.phrases} 条，剪贴板 +${result.clips} 条，" +
                        "学习记录 +${result.learning} 条 ✓")
                    renderPhrases()
                    renderClips()
                }
            }
        }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private companion object {
        const val REQ_EXPORT = 1001
        const val REQ_IMPORT = 1002
    }
}

package app.applelogcam

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// ---------------------------------------------------------------- modelo

sealed class MItem(val label: String, val help: String)

/** Lista de valores; abre uma página com as opções. [standby] = só muda fora da gravação. */
class MChoice(
    label: String,
    help: String,
    val options: () -> List<String>,
    val selected: () -> Int,
    val standby: Boolean = false,
    val enabled: () -> Boolean = { true },
    val onSelect: (Int) -> Unit
) : MItem(label, help)

/** Liga/desliga. */
class MToggle(
    label: String,
    help: String,
    val get: () -> Boolean,
    val standby: Boolean = false,
    val enabled: () -> Boolean = { true },
    val set: (Boolean) -> Unit
) : MItem(label, help)

/** Ação direta (importar, abrir galeria, testar...). */
class MAction(
    label: String,
    help: String,
    val value: () -> String = { "" },
    val standby: Boolean = false,
    val danger: Boolean = false,
    val plain: Boolean = false,
    val onClick: () -> Unit
) : MItem(label, help)

/** Valor só de leitura. */
class MInfo(label: String, help: String, val value: () -> String) : MItem(label, help)

/** Abre uma página com mais itens. */
class MPage(label: String, help: String, val value: () -> String = { "" }, val items: () -> List<MItem>) : MItem(label, help)

class MSection(val title: String, val footer: String = "", val items: () -> List<MItem>)

// ---------------------------------------------------------------- tela

/** Ajustes em tela cheia, no jeito de listas agrupadas do sistema. */
class SettingsSheet(
    context: Context,
    private val sections: () -> List<MSection>,
    private val isRecording: () -> Boolean,
    private val flash: (String) -> Unit,
    private val onClosed: () -> Unit
) : FrameLayout(context) {

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private class Level(val title: String, val build: () -> List<MSection>)

    private val stack = ArrayList<Level>()
    private val titleView: TextView
    private val backView: TextView
    private val scroll: ScrollView
    private val list: LinearLayout
    val isOpen get() = visibility == View.VISIBLE

    init {
        setBackgroundColor(Ui.BG)
        visibility = View.GONE
        isClickable = true
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val header = FrameLayout(context).apply { setPadding(dpi(8), dpi(10), dpi(8), dpi(6)) }
        titleView = TextView(context).apply {
            textSize = 17f; setTextColor(Ui.CREAM); typeface = Ui.BOLD; gravity = Gravity.CENTER
        }
        backView = TextView(context).apply {
            textSize = 17f; setTextColor(Ui.AMBER); typeface = Ui.COND_REG
            setPadding(dpi(8), dpi(8), dpi(8), dpi(8))
            setOnClickListener { back() }
        }
        val done = TextView(context).apply {
            text = "OK"; textSize = 17f; setTextColor(Ui.AMBER); typeface = Ui.BOLD
            setPadding(dpi(12), dpi(8), dpi(12), dpi(8))
            setOnClickListener { close() }
        }
        header.addView(titleView, LayoutParams(MATCH, dpi(44), Gravity.CENTER))
        header.addView(backView, LayoutParams(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        header.addView(done, LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        col.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(16), dpi(4), dpi(16), dpi(40))
        }
        scroll.addView(list, LayoutParams(MATCH, WRAP))
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        addView(col, LayoutParams(MATCH, MATCH))
    }

    private fun dpi(v: Int) = context.dpi(v)

    fun open() {
        stack.clear()
        stack += Level("Ajustes", sections)
        rebuild()
        visibility = View.VISIBLE
        alpha = 0f
        translationY = dpi(40).toFloat()
        animate().alpha(1f).translationY(0f).setDuration(200L).setInterpolator(DecelerateInterpolator()).start()
    }

    fun close() {
        if (!isOpen) return
        animate().alpha(0f).translationY(dpi(40).toFloat()).setDuration(160L).withEndAction {
            visibility = View.GONE
            onClosed()
        }.start()
    }

    fun back() {
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            rebuild()
        } else close()
    }

    fun refresh() {
        if (isOpen) rebuild()
    }

    private fun push(title: String, build: () -> List<MSection>) {
        stack += Level(title, build)
        rebuild()
        scroll.scrollTo(0, 0)
    }

    fun rebuild() {
        val lvl = stack.lastOrNull() ?: return
        titleView.text = lvl.title
        backView.text = if (stack.size > 1) "‹ " + stack[stack.size - 2].title else ""
        backView.visibility = if (stack.size > 1) View.VISIBLE else View.INVISIBLE
        val y = scroll.scrollY
        list.removeAllViews()
        for (sec in lvl.build()) {
            val items = sec.items()
            if (items.isEmpty()) continue
            if (sec.title.isNotEmpty()) {
                list.addView(TextView(context).apply {
                    text = sec.title.uppercase()
                    textSize = 12.5f; setTextColor(Ui.DIM); typeface = Ui.COND_REG; letterSpacing = 0.03f
                    setPadding(dpi(16), dpi(22), dpi(16), dpi(7))
                })
            } else {
                list.addView(View(context), LinearLayout.LayoutParams(1, dpi(18)))
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply { setColor(Ui.CARD); cornerRadius = context.dp(12f) }
                clipToOutline = true
            }
            items.forEachIndexed { i, item ->
                if (i > 0) card.addView(View(context).apply { setBackgroundColor(Ui.SEP) },
                    LinearLayout.LayoutParams(MATCH, 1).apply { leftMargin = dpi(16) })
                card.addView(row(item))
            }
            list.addView(card, LinearLayout.LayoutParams(MATCH, WRAP))
            if (sec.footer.isNotEmpty()) {
                list.addView(TextView(context).apply {
                    text = sec.footer
                    textSize = 12.5f; setTextColor(Ui.DIM); typeface = Ui.COND_REG
                    setLineSpacing(0f, 1.15f)
                    setPadding(dpi(16), dpi(7), dpi(16), 0)
                })
            }
        }
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun blocked(standby: Boolean): Boolean {
        if (standby && isRecording()) {
            flash("Pare a gravação para mudar isso")
            return true
        }
        return false
    }

    private fun row(item: MItem): View {
        val r = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dpi(48)
            setPadding(dpi(16), dpi(10), dpi(14), dpi(10))
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(context).apply {
            text = item.label; textSize = 16f; typeface = Ui.COND_REG
            setTextColor(if (item is MAction && item.danger) Ui.RED else if (item is MAction && !item.plain) Ui.AMBER else Ui.CREAM)
        }
        texts.addView(title)
        if (item.help.isNotEmpty() && item !is MChoice && item !is MPage) {
            texts.addView(TextView(context).apply {
                text = item.help; textSize = 12.5f; setTextColor(Ui.DIM); typeface = Ui.COND_REG
                setLineSpacing(0f, 1.1f)
                setPadding(0, dpi(2), 0, 0)
            })
        }
        r.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))

        fun value(v: String, chevron: Boolean) {
            if (v.isNotEmpty()) r.addView(TextView(context).apply {
                text = v; textSize = 15f; setTextColor(if (v == "✓") Ui.AMBER else Ui.DIM); typeface = Ui.COND_REG
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dpi(190)
                setPadding(dpi(10), 0, 0, 0)
            })
            if (chevron) r.addView(TextView(context).apply {
                text = "›"; textSize = 20f; setTextColor(0xFF5A5A5E.toInt()); setPadding(dpi(8), 0, 0, dpi(2))
            })
        }

        when (item) {
            is MToggle -> {
                val sw = Toggle(context)
                sw.setInitial(item.get())
                val enabled = item.enabled()
                r.alpha = if (enabled) 1f else 0.4f
                r.addView(sw)
                r.setOnClickListener {
                    if (!enabled || blocked(item.standby)) return@setOnClickListener
                    val v = !item.get()
                    item.set(v)
                    sw.checked = item.get()
                    r.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
            }
            is MChoice -> {
                val opts = item.options()
                val enabled = item.enabled()
                r.alpha = if (enabled) 1f else 0.4f
                value(opts.getOrElse(item.selected()) { "" }, true)
                r.setOnClickListener {
                    if (!enabled || blocked(item.standby)) return@setOnClickListener
                    push(item.label) { listOf(choicePage(item)) }
                }
            }
            is MAction -> {
                value(item.value(), false)
                r.setOnClickListener {
                    if (blocked(item.standby)) return@setOnClickListener
                    item.onClick()
                }
            }
            is MInfo -> value(item.value(), false)
            is MPage -> {
                value(item.value(), true)
                r.setOnClickListener {
                    push(item.label) { listOf(MSection("", item.help, item.items)) }
                }
            }
        }
        if (item !is MInfo) r.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.setBackgroundColor(Ui.CARD_PRESS)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.setBackgroundColor(0)
            }
            false
        }
        return r
    }

    private fun choicePage(item: MChoice): MSection = MSection("", item.help) {
        val opts = item.options()
        val sel = item.selected()
        opts.mapIndexed { i, o ->
            MAction(o, "", { if (i == sel) "✓" else "" }, plain = true) {
                item.onSelect(i)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                back()
            }
        }
    }
}

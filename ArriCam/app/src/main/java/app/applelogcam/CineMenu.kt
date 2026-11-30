package app.applelogcam

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// ---------------------------------------------------------------- modelo do menu

sealed class MItem(val label: String, val help: String)

/** Parâmetro com lista de valores; abre um seletor. [standby] = só muda fora da gravação. */
class MChoice(
    label: String,
    help: String,
    val options: () -> List<String>,
    val selected: () -> Int,
    val standby: Boolean = false,
    val enabled: () -> Boolean = { true },
    val onSelect: (Int) -> Unit
) : MItem(label, help)

/** Ação direta (importar, abrir galeria, testar...). */
class MAction(
    label: String,
    help: String,
    val value: () -> String = { "" },
    val standby: Boolean = false,
    val danger: Boolean = false,
    val onClick: () -> Unit
) : MItem(label, help)

/** Valor só de leitura. */
class MInfo(label: String, help: String, val value: () -> String) : MItem(label, help)

/** Abre uma página com mais itens. */
class MPage(label: String, help: String, val value: () -> String = { "" }, val items: () -> List<MItem>) : MItem(label, help)

class MCategory(val label: String, val items: () -> List<MItem>)

// ---------------------------------------------------------------- tela

/**
 * Menu em tela cheia no jeito de câmera de cinema: categorias numeradas à esquerda, lista de parâmetros com o
 * valor à direita, caminho no topo, teclas de função e linha de ajuda embaixo.
 */
class CineMenu(
    context: Context,
    private val categories: () -> List<MCategory>,
    private val status: () -> String,
    private val isRecording: () -> Boolean,
    private val flash: (String) -> Unit,
    private val onClosed: () -> Unit
) : FrameLayout(context) {

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val BG = 0xFA09090A.toInt()
        val SIDE = 0xFF101011.toInt()
        val PRESS = 0x24EDE6D6
        val SELECT_BG = 0x1AFFB000
    }

    private var cat = 0
    private val stack = ArrayList<MItem>()   // MPage ou MChoice abertos
    private var help = ""

    private lateinit var statusText: TextView
    private lateinit var crumbs: TextView
    private lateinit var catBox: LinearLayout
    private lateinit var listHolder: FrameLayout
    private lateinit var helpText: TextView
    private lateinit var backKey: TextView

    val isOpen get() = visibility == VISIBLE

    init {
        setBackgroundColor(BG)
        visibility = GONE
        isClickable = true
    }

    private fun tv(s: String, sizeSp: Float, color: Int, tf: Typeface = Ui.COND, spacing: Float = 0.1f) =
        TextView(context).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            typeface = tf
            letterSpacing = spacing
            includeFontPadding = false
        }

    private fun line(vertical: Boolean = false) = View(context).apply { setBackgroundColor(Ui.LINE) }.also {
        it.layoutParams = if (vertical) LinearLayout.LayoutParams(context.dpi(1), MATCH)
        else LinearLayout.LayoutParams(MATCH, context.dpi(1))
    }

    private fun pressable(base: Int = 0) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(PRESS))
        addState(intArrayOf(), ColorDrawable(base))
    }

    private fun softKey(label: String, color: Int = Ui.CREAM, action: () -> Unit) =
        tv(label, 12f, color, Ui.COND, 0.2f).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xFF141415.toInt())
                cornerRadius = context.dp(4f)
                setStroke(context.dpi(1), Ui.FAINT)
            }
            setPadding(context.dpi(14), context.dpi(9), context.dpi(14), context.dpi(9))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                action()
            }
        }

    // ---------------------------------------------------------------- abrir / navegar

    fun open() {
        stack.clear()
        help = ""
        build()
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(140).start()
    }

    fun close() {
        if (!isOpen) return
        visibility = GONE
        onClosed()
    }

    /** Voltar: fecha o seletor/página aberta; na raiz fecha o menu. */
    fun back() {
        if (stack.isNotEmpty()) {
            stack.removeAt(stack.size - 1)
            render(direction = -1)
        } else {
            close()
        }
    }

    /** Remonta tudo (mudou a orientação da tela). */
    fun rebuild() {
        if (isOpen) build()
    }

    /** Atualiza valores sem mudar de página. */
    fun refresh() {
        if (isOpen) render(direction = 0)
    }

    private fun push(item: MItem) {
        stack += item
        help = item.help
        render(direction = 1)
    }

    // ---------------------------------------------------------------- esqueleto

    private fun build() {
        removeAllViews()
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val d = context
        val col = LinearLayout(d).apply { orientation = LinearLayout.VERTICAL }

        // cabeçalho: nome + status da câmera
        val header = LinearLayout(d).apply {
            orientation = if (portrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (portrait) Gravity.START else Gravity.CENTER_VERTICAL
            setPadding(d.dpi(20), d.dpi(12), d.dpi(20), d.dpi(10))
        }
        val brand = LinearLayout(d).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(View(d).apply { setBackgroundColor(Ui.AMBER) }, LinearLayout.LayoutParams(d.dpi(4), d.dpi(16)))
        brand.addView(tv("ARRI CAM", 15f, Ui.CREAM, Ui.COND, 0.32f), LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(10) })
        brand.addView(tv("MENU", 11f, Ui.DIM, Ui.COND, 0.32f), LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(12) })
        header.addView(brand)
        if (!portrait) header.addView(View(d), LinearLayout.LayoutParams(0, 1, 1f))
        statusText = tv("", 11f, Ui.CREAM_DIM, Ui.MONO, 0.04f).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(statusText, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (portrait) topMargin = d.dpi(8) })
        col.addView(header)
        col.addView(line())

        crumbs = tv("", 11f, Ui.DIM, Ui.MONO, 0.06f).apply {
            setPadding(d.dpi(20), d.dpi(8), d.dpi(20), d.dpi(8))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
        }
        col.addView(crumbs)
        col.addView(line())

        // corpo: categorias + lista
        catBox = LinearLayout(d).apply {
            orientation = if (portrait) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(0, if (portrait) 0 else d.dpi(6), 0, d.dpi(6))
        }
        listHolder = FrameLayout(d)
        if (portrait) {
            val strip = HorizontalScrollView(d).apply {
                isHorizontalScrollBarEnabled = false
                setBackgroundColor(SIDE)
            }
            strip.addView(catBox)
            col.addView(strip, LinearLayout.LayoutParams(MATCH, WRAP))
            col.addView(line())
            col.addView(listHolder, LinearLayout.LayoutParams(MATCH, 0, 1f))
        } else {
            val body = LinearLayout(d).apply { orientation = LinearLayout.HORIZONTAL }
            val side = ScrollView(d).apply {
                isVerticalScrollBarEnabled = false
                setBackgroundColor(SIDE)
            }
            side.addView(catBox)
            body.addView(side, LinearLayout.LayoutParams(d.dpi(214), MATCH))
            body.addView(line(vertical = true))
            body.addView(listHolder, LinearLayout.LayoutParams(0, MATCH, 1f))
            col.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        col.addView(line())

        // rodapé: teclas de função e ajuda
        val footer = LinearLayout(d).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d.dpi(14), d.dpi(8), d.dpi(14), d.dpi(10))
        }
        backKey = softKey("‹  BACK") { back() }
        footer.addView(backKey)
        footer.addView(softKey("HOME") {
            stack.clear()
            help = ""
            render(direction = -1)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(8) })
        helpText = tv("", 12f, Ui.DIM, Ui.COND_REG, 0.02f).apply {
            maxLines = if (portrait) 3 else 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.15f)
            setPadding(d.dpi(16), 0, d.dpi(16), 0)
        }
        footer.addView(helpText, LinearLayout.LayoutParams(0, WRAP, 1f))
        footer.addView(softKey("EXIT", Ui.AMBER) { close() })
        col.addView(footer)

        addView(col, LayoutParams(MATCH, MATCH))
        render(direction = 0)
    }

    // ---------------------------------------------------------------- conteúdo

    private fun valueOf(item: MItem): String = when (item) {
        is MChoice -> item.options().getOrNull(item.selected()) ?: "—"
        is MAction -> item.value()
        is MInfo -> item.value()
        is MPage -> item.value()
    }

    private fun render(direction: Int) {
        val cats = categories()
        if (cats.isEmpty()) return
        cat = cat.coerceIn(0, cats.size - 1)
        statusText.text = status()

        // caminho
        val path = buildList {
            add("MENU")
            add(cats[cat].label)
            for (s in stack) add(s.label)
        }
        crumbs.text = path.joinToString("  ›  ")

        // categorias
        catBox.removeAllViews()
        val portrait = catBox.orientation == LinearLayout.HORIZONTAL
        for ((i, c) in cats.withIndex()) catBox.addView(categoryRow(i, c, i == cat, portrait))

        backKey.text = if (stack.isEmpty()) "‹  CLOSE" else "‹  BACK"
        helpText.text = help.ifEmpty { "Toque num parâmetro para ver o valor e a explicação." }

        // lista da página atual
        val top = stack.lastOrNull()
        val page: View = when (top) {
            is MChoice -> picker(top)
            is MPage -> list(top.label, top.items())
            else -> list(cats[cat].label, cats[cat].items())
        }
        listHolder.removeAllViews()
        listHolder.addView(page, LayoutParams(MATCH, MATCH))
        if (direction != 0) {
            page.translationX = context.dp(28f) * direction
            page.alpha = 0f
            page.animate().translationX(0f).alpha(1f).setDuration(170).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private fun categoryRow(i: Int, c: MCategory, selected: Boolean, portrait: Boolean): View {
        val d = context
        val row = LinearLayout(d).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pressable(if (selected) SELECT_BG else 0)
            setPadding(if (portrait) d.dpi(14) else 0, d.dpi(if (portrait) 12 else 11), d.dpi(16), d.dpi(if (portrait) 12 else 11))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                cat = i
                stack.clear()
                help = ""
                render(direction = 0)
            }
        }
        if (!portrait) {
            row.addView(View(d).apply { setBackgroundColor(if (selected) Ui.AMBER else 0) }, LinearLayout.LayoutParams(d.dpi(3), d.dpi(22)))
        }
        row.addView(
            tv(String.format("%02d", i + 1), 11f, if (selected) Ui.AMBER else Ui.FAINT, Ui.MONO_BOLD, 0f),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(if (portrait) 0 else 14) }
        )
        row.addView(
            tv(c.label, 13f, if (selected) Ui.CREAM else Ui.DIM, Ui.COND, 0.18f),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(10) }
        )
        if (portrait && selected) {
            val wrap = LinearLayout(d).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(row)
            wrap.addView(View(d).apply { setBackgroundColor(Ui.AMBER) }, LinearLayout.LayoutParams(MATCH, d.dpi(2)))
            return wrap
        }
        return row
    }

    private fun list(title: String, items: List<MItem>): View {
        val d = context
        val scroll = ScrollView(d).apply { isVerticalScrollBarEnabled = false }
        val box = LinearLayout(d).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, d.dpi(4), 0, d.dpi(16))
        }
        box.addView(tv(title, 11f, Ui.AMBER, Ui.COND, 0.3f).apply {
            setPadding(d.dpi(20), d.dpi(10), d.dpi(20), d.dpi(8))
        })
        for (item in items) {
            box.addView(itemRow(item))
            box.addView(line().apply { (layoutParams as LinearLayout.LayoutParams).setMargins(d.dpi(20), 0, 0, 0) })
        }
        scroll.addView(box)
        return scroll
    }

    private fun itemRow(item: MItem): View {
        val d = context
        val enabled = (item as? MChoice)?.enabled?.invoke() ?: true
        val row = LinearLayout(d).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pressable()
            setPadding(d.dpi(20), d.dpi(13), d.dpi(16), d.dpi(13))
            minimumHeight = d.dpi(48)
        }
        val labelColor = when {
            !enabled -> Ui.FAINT
            item is MAction && item.danger -> Ui.RED
            else -> Ui.CREAM
        }
        row.addView(tv(item.label, 14f, labelColor, Ui.COND, 0.1f), LinearLayout.LayoutParams(0, WRAP, 1f))
        val value = valueOf(item)
        if (value.isNotEmpty()) {
            val valueColor = when {
                !enabled -> Ui.FAINT
                item is MInfo -> Ui.CREAM_DIM
                else -> Ui.AMBER
            }
            row.addView(tv(value, 13f, valueColor, Ui.MONO_BOLD, 0.02f).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(12) })
        }
        if (item !is MInfo) {
            row.addView(tv("›", 18f, if (enabled) Ui.DIM else Ui.FAINT, Ui.COND, 0f),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(12) })
        }
        row.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            help = item.help
            when (item) {
                is MChoice -> when {
                    !enabled -> { flash("INDISPONÍVEL NESTA CÂMERA"); render(0) }
                    item.standby && isRecording() -> { flash("PARE A GRAVAÇÃO PRIMEIRO"); render(0) }
                    else -> push(item)
                }
                is MPage -> push(item)
                is MAction -> {
                    if (item.standby && isRecording()) flash("PARE A GRAVAÇÃO PRIMEIRO") else item.onClick()
                    if (isOpen) render(0)
                }
                is MInfo -> render(0)
            }
        }
        return row
    }

    private fun picker(item: MChoice): View {
        val d = context
        val scroll = ScrollView(d).apply { isVerticalScrollBarEnabled = false }
        val box = LinearLayout(d).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, d.dpi(4), 0, d.dpi(16))
        }
        box.addView(tv(item.label, 11f, Ui.AMBER, Ui.COND, 0.3f).apply {
            setPadding(d.dpi(20), d.dpi(10), d.dpi(20), d.dpi(8))
        })
        val sel = item.selected()
        for ((i, opt) in item.options().withIndex()) {
            val on = i == sel
            val row = LinearLayout(d).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pressable(if (on) SELECT_BG else 0)
                setPadding(0, d.dpi(13), d.dpi(16), d.dpi(13))
                minimumHeight = d.dpi(48)
            }
            row.addView(View(d).apply { setBackgroundColor(if (on) Ui.AMBER else 0) }, LinearLayout.LayoutParams(d.dpi(3), d.dpi(22)))
            row.addView(tv(if (on) "●" else "○", 12f, if (on) Ui.AMBER else Ui.FAINT, Ui.MONO, 0f),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(17) })
            row.addView(tv(opt, 14f, if (on) Ui.CREAM else Ui.CREAM_DIM, Ui.MONO_BOLD, 0.03f),
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = d.dpi(14) })
            row.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (item.standby && isRecording()) {
                    flash("PARE A GRAVAÇÃO PRIMEIRO")
                    return@setOnClickListener
                }
                item.onSelect(i)
                // mostra a marcação nova por um instante e volta para a lista
                render(0)
                postDelayed({ if (isOpen && stack.lastOrNull() === item) back() }, 160)
            }
            box.addView(row)
            box.addView(line().apply { (layoutParams as LinearLayout.LayoutParams).setMargins(d.dpi(20), 0, 0, 0) })
        }
        scroll.addView(box)
        return scroll
    }
}

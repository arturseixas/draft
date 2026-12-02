package app.applelogcam

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** Faixa de amostras: 7 cores de referência em cima e uma escada de cinza embaixo, já com o estilo. */
class SwatchBar(context: Context) : View(context) {
    var colors = IntArray(0)
        set(v) { field = v; invalidate() }
    var ramp = IntArray(0)
        set(v) { field = v; invalidate() }
    private val p = Paint()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(context.dpi(112), widthMeasureSpec), resolveSize(context.dpi(36), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val top = height * 0.62f
        if (colors.isNotEmpty()) {
            val w = width.toFloat() / colors.size
            for ((i, c) in colors.withIndex()) {
                p.color = c
                canvas.drawRect(i * w, 0f, (i + 1) * w - 1f, top - 1f, p)
            }
        }
        if (ramp.isNotEmpty()) {
            val w = width.toFloat() / ramp.size
            for ((i, c) in ramp.withIndex()) {
                p.color = c
                canvas.drawRect(i * w, top, (i + 1) * w, height.toFloat(), p)
            }
        }
    }
}

/**
 * Gaveta de estilos de diretor. Fica ao lado (ou embaixo, em pé) para a imagem ao vivo continuar visível:
 * tocar num estilo aplica na hora e dá para comparar.
 */
class StylePanel(
    context: Context,
    private val current: () -> String,
    private val profileOk: () -> Boolean,
    private val onPick: (Style?) -> Unit,
    private val onExport: (Style) -> Unit
) : FrameLayout(context) {

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val FRAME_NAMES = mapOf(1.37f to "1.37:1", 1.43f to "1.43:1 IMAX", 1.66f to "1.66:1", 1.85f to "1.85:1", 2.0f to "2.00:1", 2.39f to "2.39:1")
    }

    private lateinit var detail: LinearLayout
    private lateinit var list: LinearLayout
    val isOpen get() = visibility == VISIBLE

    init {
        visibility = GONE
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

    private fun pressable(base: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x24EDE6D6))
        addState(intArrayOf(), ColorDrawable(base))
    }

    fun open() {
        build()
        visibility = VISIBLE
    }

    fun close() {
        visibility = GONE
    }

    private fun build() {
        removeAllViews()
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val d = context

        // área livre: tocar fora fecha
        addView(View(d).apply {
            setBackgroundColor(0x33000000)
            setOnClickListener { close() }
        }, LayoutParams(MATCH, MATCH))

        val drawer = LinearLayout(d).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF50B0B0C.toInt())
            isClickable = true
        }
        val header = LinearLayout(d).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d.dpi(18), d.dpi(12), d.dpi(12), d.dpi(8))
        }
        header.addView(View(d).apply { setBackgroundColor(Ui.AMBER) }, LinearLayout.LayoutParams(d.dpi(4), d.dpi(16)))
        header.addView(tv("STYLES", 15f, Ui.CREAM, Ui.COND, 0.32f), LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = d.dpi(10) })
        header.addView(View(d), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(tv("✕", 20f, Ui.CREAM, Ui.COND, 0f).apply {
            setPadding(d.dpi(14), d.dpi(4), d.dpi(6), d.dpi(4))
            setOnClickListener { close() }
        })
        drawer.addView(header)

        detail = LinearLayout(d).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d.dpi(18), d.dpi(4), d.dpi(18), d.dpi(12))
        }
        drawer.addView(detail)
        drawer.addView(View(d).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(MATCH, d.dpi(1)))

        val scroll = ScrollView(d).apply { isVerticalScrollBarEnabled = false }
        list = LinearLayout(d).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, d.dpi(4), 0, d.dpi(16))
        }
        scroll.addView(list)
        drawer.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val dm = resources.displayMetrics
        val lp = if (portrait) LayoutParams(MATCH, (dm.heightPixels * 0.56f).toInt(), Gravity.BOTTOM)
        else LayoutParams(d.dpi(400).coerceAtMost((dm.widthPixels * 0.5f).toInt()), MATCH, Gravity.END)
        addView(drawer, lp)
        render()
    }

    private fun render() {
        val d = context
        val sel = Styles.byId(current())

        // detalhe do estilo escolhido
        detail.removeAllViews()
        detail.addView(tv(sel?.name ?: "SEM ESTILO", 18f, Ui.CREAM, Ui.COND, 0.16f))
        detail.addView(tv(sel?.subtitle ?: "Cor do perfil, sem look de diretor.", 12f, Ui.DIM, Ui.COND_REG, 0.02f),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = d.dpi(4) })
        if (sel != null) {
            val frame = FRAME_NAMES.entries.firstOrNull { kotlin.math.abs(it.key - sel.frameLine) < 0.01f }?.value ?: "—"
            val guide = when (sel.guide) {
                Guide.SYMMETRY -> " · SIMETRIA"
                Guide.THIRDS -> " · TERÇOS"
                else -> ""
            }
            val extras = buildList {
                if (sel.grain > 0f) add("GRÃO ${(sel.grain * 100).toInt()}%")
                if (sel.vignette > 0f) add("VINHETA ${(sel.vignette * 100).toInt()}%")
            }.joinToString(" · ")
            detail.addView(tv("$frame$guide · OBTURADOR ${sel.shutter}" + if (extras.isEmpty()) "" else " · $extras", 10f, Ui.AMBER, Ui.MONO, 0.04f),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = d.dpi(8) })
            detail.addView(tv(sel.about, 12f, Ui.CREAM_DIM, Ui.COND_REG, 0.02f).apply { setLineSpacing(0f, 1.2f) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = d.dpi(8) })
            detail.addView(tv("EXPORTAR LUT .CUBE", 11f, Ui.CREAM, Ui.COND, 0.16f).apply {
                background = GradientDrawable().apply {
                    cornerRadius = d.dp(6f)
                    setStroke(d.dpi(1), Ui.FAINT)
                }
                setPadding(d.dpi(12), d.dpi(7), d.dpi(12), d.dpi(7))
                setOnClickListener { onExport(sel) }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = d.dpi(10) })
        }
        if (!profileOk()) {
            detail.addView(tv("A cor dos estilos só entra com perfil log ou HLG (os perfis Rec.709 já saem prontos).", 11f, Ui.RED, Ui.COND_REG, 0.02f),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = d.dpi(8) })
        }

        // lista
        list.removeAllViews()
        list.addView(styleRow(null, sel == null))
        for (s in Styles.ALL) list.addView(styleRow(s, s.id == sel?.id))
    }

    private fun styleRow(style: Style?, selected: Boolean): View {
        val d = context
        val row = LinearLayout(d).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pressable(if (selected) 0x1AFFB000 else 0)
            setPadding(0, d.dpi(9), d.dpi(14), d.dpi(9))
        }
        row.addView(View(d).apply { setBackgroundColor(if (selected) Ui.AMBER else 0) }, LinearLayout.LayoutParams(d.dpi(3), d.dpi(36)))
        val (colors, ramp) = Styles.swatch(style)
        row.addView(SwatchBar(d).apply {
            this.colors = colors
            this.ramp = ramp
        }, LinearLayout.LayoutParams(d.dpi(112), d.dpi(36)).apply { leftMargin = d.dpi(15) })
        val text = LinearLayout(d).apply { orientation = LinearLayout.VERTICAL }
        text.addView(tv(style?.name ?: "NENHUM", 14f, if (selected) Ui.AMBER else Ui.CREAM, Ui.COND, 0.12f))
        text.addView(tv(style?.subtitle ?: "Sem look de diretor", 11f, Ui.DIM, Ui.COND_REG, 0.02f).apply {
            maxLines = 2
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = d.dpi(3) })
        row.addView(text, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = d.dpi(14) })
        row.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onPick(style)
            render()
        }
        return row
    }

    @Suppress("unused")
    private fun pct(v: Float) = String.format(Locale.US, "%d%%", (v * 100).toInt())
}

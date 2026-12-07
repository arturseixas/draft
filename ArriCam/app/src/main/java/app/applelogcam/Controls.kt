package app.applelogcam

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Seletor horizontal de texto (como o seletor de modos da câmera do iPhone): o item escolhido fica no meio,
 * em amarelo. Arraste ou toque num nome para trocar.
 */
class Carousel(context: Context) : View(context) {
    var items: List<String> = emptyList()
        set(v) { field = v; layoutItems(); offset = centerOf(selected); invalidate() }
    var selected = 0
        private set
    var onSelect: ((Int) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Ui.COND; textSize = context.sp(13f); letterSpacing = 0.06f; textAlign = Paint.Align.CENTER
    }
    private val gap = context.dp(24f)
    private var centers = FloatArray(0)
    private var offset = 0f
    private var downX = 0f
    private var lastX = 0f
    private var moved = false
    private var anim: ValueAnimator? = null

    init {
        isClickable = true
    }

    fun select(i: Int, animate: Boolean) {
        if (items.isEmpty()) return
        val k = i.coerceIn(0, items.size - 1)
        selected = k
        if (animate) settle(centerOf(k)) else { anim?.cancel(); offset = centerOf(k); invalidate() }
    }

    private fun layoutItems() {
        centers = FloatArray(items.size)
        var x = 0f
        for (i in items.indices) {
            val w = paint.measureText(items[i])
            centers[i] = x + w / 2f
            x += w + gap
        }
    }

    private fun centerOf(i: Int) = if (i in centers.indices) centers[i] else 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(context.dpi(320), widthMeasureSpec), resolveSize(context.dpi(36), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f - (paint.ascent() + paint.descent()) / 2f
        val half = width / 2f
        for (i in items.indices) {
            val x = half + centers[i] - offset
            if (x < -context.dp(80f) || x > width + context.dp(80f)) continue
            val fade = (1f - abs(x - half) / (half + context.dp(20f))).coerceIn(0f, 1f)
            paint.color = if (i == selected) Ui.AMBER else Ui.CREAM
            paint.alpha = if (i == selected) 255 else (70 + 150 * fade).toInt()
            canvas.drawText(items[i], x, cy, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (items.isEmpty() || !isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.cancel()
                downX = e.x; lastX = e.x; moved = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > context.dp(6f)) moved = true
                if (moved) {
                    offset = (offset - (e.x - lastX)).coerceIn(centerOf(0), centerOf(items.size - 1))
                    invalidate()
                }
                lastX = e.x
            }
            MotionEvent.ACTION_UP -> {
                val target = if (moved) offset else offset + (e.x - width / 2f)
                var best = 0
                for (i in items.indices) if (abs(centers[i] - target) < abs(centers[best] - target)) best = i
                val changed = best != selected
                selected = best
                settle(centerOf(best))
                if (changed) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onSelect?.invoke(best)
                }
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> settle(centerOf(selected))
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun settle(to: Float) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(offset, to).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { offset = it.animatedValue as Float; invalidate() }
            start()
        }
    }
}

/** Botão redondo com ícone desenhado (sem imagens): ajustes, trocar câmera, lanterna, controles. */
class IconButton(context: Context, private val icon: Int) : View(context) {
    companion object {
        const val GEAR = 0
        const val FLIP = 1
        const val BOLT = 2
        const val SLIDERS = 3
        const val CLOSE = 4
    }

    var on = false
        set(v) { field = v; invalidate() }
    var filled = true

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x59000000 }
    private val bgOn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.AMBER }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = context.dp(1.7f); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = context.dpi(40)
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        alpha = if (pressed) 0.5f else 1f
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        if (filled || on) canvas.drawCircle(cx, cy, r, if (on) bgOn else bg)
        val c = if (on) Ui.BG else Ui.CREAM
        stroke.color = c
        fill.color = c
        val u = r * 0.5f
        when (icon) {
            GEAR -> {
                path.reset()
                val teeth = 8
                for (i in 0 until teeth * 2) {
                    val a = Math.PI * i / teeth
                    val rr = if (i % 2 == 0) u * 1.0f else u * 0.78f
                    val x = cx + (rr * cos(a)).toFloat()
                    val y = cy + (rr * sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx, cy, u * 0.34f, stroke)
            }
            FLIP -> {
                val oval = RectF(cx - u, cy - u * 0.85f, cx + u, cy + u * 0.85f)
                canvas.drawArc(oval, 200f, 140f, false, stroke)
                canvas.drawArc(oval, 20f, 140f, false, stroke)
                // pontas das setas
                arrowHead(canvas, oval, 340f, true)
                arrowHead(canvas, oval, 160f, true)
            }
            BOLT -> {
                path.reset()
                path.moveTo(cx + u * 0.15f, cy - u * 1.05f)
                path.lineTo(cx - u * 0.55f, cy + u * 0.12f)
                path.lineTo(cx - u * 0.02f, cy + u * 0.12f)
                path.lineTo(cx - u * 0.18f, cy + u * 1.05f)
                path.lineTo(cx + u * 0.55f, cy - u * 0.15f)
                path.lineTo(cx + u * 0.02f, cy - u * 0.15f)
                path.close()
                if (on) canvas.drawPath(path, fill) else canvas.drawPath(path, stroke)
            }
            SLIDERS -> {
                for (k in 0..2) {
                    val y = cy - u * 0.62f + k * u * 0.62f
                    canvas.drawLine(cx - u, y, cx + u, y, stroke)
                    val kx = cx + (if (k == 1) -0.35f else 0.4f) * u
                    canvas.drawCircle(kx, y, u * 0.2f, fill)
                }
            }
            CLOSE -> {
                canvas.drawLine(cx - u * 0.6f, cy - u * 0.6f, cx + u * 0.6f, cy + u * 0.6f, stroke)
                canvas.drawLine(cx + u * 0.6f, cy - u * 0.6f, cx - u * 0.6f, cy + u * 0.6f, stroke)
            }
        }
    }

    private fun arrowHead(canvas: Canvas, oval: RectF, deg: Float, cw: Boolean) {
        val a = Math.toRadians(deg.toDouble())
        val x = oval.centerX() + (oval.width() / 2f * cos(a)).toFloat()
        val y = oval.centerY() + (oval.height() / 2f * sin(a)).toFloat()
        val t = a + if (cw) Math.PI / 2 else -Math.PI / 2
        val l = context.dp(4.5f)
        for (s in listOf(-0.6, 0.6)) {
            val b = t + Math.PI + s
            canvas.drawLine(x, y, x + (l * cos(b)).toFloat(), y + (l * sin(b)).toFloat(), stroke)
        }
    }
}

/** Interruptor no estilo do sistema (verde quando ligado). */
class Toggle(context: Context) : View(context) {
    var checked = false
        set(v) {
            if (field == v) return
            field = v
            anim?.cancel()
            anim = ValueAnimator.ofFloat(t, if (v) 1f else 0f).apply {
                duration = 160L
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    private var t = 0f
    private var anim: ValueAnimator? = null
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    fun setInitial(v: Boolean) {
        anim?.cancel()
        checked = v
        anim?.cancel()
        t = if (v) 1f else 0f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(context.dpi(51), context.dpi(31))
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        val off = 0xFF39393D.toInt()
        val r = ((off shr 16 and 255) + ((Ui.GREEN shr 16 and 255) - (off shr 16 and 255)) * t).toInt()
        val g = ((off shr 8 and 255) + ((Ui.GREEN shr 8 and 255) - (off shr 8 and 255)) * t).toInt()
        val b = ((off and 255) + ((Ui.GREEN and 255) - (off and 255)) * t).toInt()
        track.color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        canvas.drawRoundRect(0f, 0f, w, h, h / 2f, h / 2f, track)
        val kr = h / 2f - context.dp(2f)
        val kx = h / 2f + (w - h) * t
        canvas.drawCircle(kx, h / 2f, kr, knob)
    }
}

package app.applelogcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Resultado do teste de alcance dinâmico. Exposições em ns; sinal e ruído em luz linear (branco difuso = 1). */
class DrResult(
    val valid: Boolean,
    val message: String,
    val drSnr1: Double = Double.NaN,
    val drSnr2: Double = Double.NaN,
    val extrapolated1: Boolean = false,
    val extrapolated2: Boolean = false,
    val clipLog2: Double = Double.NaN,
    val slope: Double = Double.NaN,
    val exposures: DoubleArray = DoubleArray(0),
    val signal: DoubleArray = DoubleArray(0),
    val noise: DoubleArray = DoubleArray(0),
    val clipped: BooleanArray = BooleanArray(0),
    val darkMean: Double = Double.NaN,
    val darkSigma: Double = Double.NaN,
    val iso: Int = 0,
    val hlg: Boolean = true
) {
    val clipExposureNs get() = Math.pow(2.0, clipLog2)

    /** Texto para colar (resumo + tabela). */
    fun report(): String {
        val pt = Locale.US
        val sb = StringBuilder()
        sb.append("Arri Cam · teste de alcance dinâmico\n")
        if (!valid) {
            sb.append("Inválido: ").append(message).append('\n')
        } else {
            sb.append(String.format(pt, "SNR 1: %.2f stops%s\n", drSnr1, if (extrapolated1) " (extrapolado)" else ""))
            sb.append(String.format(pt, "SNR 2: %.2f stops%s\n", drSnr2, if (extrapolated2) " (extrapolado)" else ""))
            sb.append(String.format(pt, "Clip: %.1f ms · EI %d · entrada %s\n", clipExposureNs / 1e6, iso, if (hlg) "HLG10" else "SDR"))
            sb.append(String.format(pt, "Inclinação sinal x exposição: %.3f\n", slope))
            sb.append(String.format(pt, "Preto tampado: média %.6f · ruído %.6f\n", darkMean, darkSigma))
        }
        sb.append("passo;exposicao_ms;sinal;ruido;snr;clip\n")
        for (i in exposures.indices) {
            val snr = if (noise[i] > 0) signal[i] / noise[i] else 0.0
            sb.append(String.format(pt, "%d;%.4f;%.6f;%.6f;%.2f;%s\n", i + 1, exposures[i] / 1e6, signal[i], noise[i], snr, if (clipped[i]) "s" else "n"))
        }
        return sb.toString()
    }
}

/**
 * Varredura de exposição sobre uma área plana (EI fixo no mínimo, obturador de longo para curto em meio stop).
 * Em cada passo lê o canal verde de um recorte central, tira o gradiente de luz com um plano e guarda média e ruído.
 * Alcance dinâmico = stops entre o clip e a exposição onde o sinal/ruído cai a 1 (ou 2).
 */
class DrTest(val exposures: LongArray, val iso: Int, val hlg: Boolean) {

    enum class Phase { SWEEP, DARK_WAIT, DARK, DONE }

    companion object {
        const val PATCH = 192
        private const val SETTLE = 6
        private const val SAMPLES = 5
        private const val MAX_WAIT = 24
        private const val DARK_SAMPLES = 10
        private const val DARK_TIMEOUT = 360

        private val HLG_LUT = DoubleArray(1024) { c ->
            val s = c / 1023.0
            val a = 0.17883277; val b = 0.28466892; val cc = 0.55991073
            val e = if (s <= 0.5) s * s / 3.0 else (exp((s - cc) / a) + b) / 12.0
            e / 0.26496256
        }
        private val SDR_LUT = DoubleArray(1024) { c ->
            val v = c / 1023.0
            if (v < 0.081) v / 4.5 else Math.pow((v + 0.099) / 1.099, 1.0 / 0.45)
        }

        /** Exposições da varredura: do maior tempo permitido até o menor, dividindo por √2. */
        fun sweep(longest: Long, shortest: Long): LongArray {
            val out = ArrayList<Long>()
            var e = longest.toDouble()
            while (e >= shortest) {
                out += e.roundToLong()
                e /= sqrt(2.0)
            }
            if (out.isEmpty() || out.last() > shortest * 1.2) out += shortest
            return out.toLongArray()
        }
    }

    var phase = Phase.SWEEP
        private set
    var step = 0
        private set
    private var frame = 0
    private val sumMean = DoubleArray(exposures.size)
    private val sumSigma = DoubleArray(exposures.size)
    private val count = IntArray(exposures.size)
    private val sumExp = DoubleArray(exposures.size)
    private val expCount = IntArray(exposures.size)
    private var darkWait = 0
    private var darkFrame = 0
    private var darkSumMean = 0.0
    private var darkSumSigma = 0.0
    private var darkCount = 0

    /** Média e desvio do canal verde de um recorte n×n (pixels RGB10_A2), depois de tirar um plano de luz. */
    fun stats(px: IntArray, n: Int): DoubleArray {
        val lut = if (hlg) HLG_LUT else SDR_LUT
        val c = (n - 1) / 2.0
        var sum = 0.0
        var sx = 0.0
        var sy = 0.0
        for (y in 0 until n) {
            val dy = y - c
            for (x in 0 until n) {
                val v = lut[(px[y * n + x] shr 10) and 0x3FF]
                sum += v
                sx += (x - c) * v
                sy += dy * v
            }
        }
        var sxx = 0.0
        for (x in 0 until n) sxx += (x - c) * (x - c)
        sxx *= n
        val total = n * n
        val a = sum / total
        val bx = sx / sxx
        val by = sy / sxx
        var ss = 0.0
        for (y in 0 until n) {
            val dy = y - c
            for (x in 0 until n) {
                val r = lut[(px[y * n + x] shr 10) and 0x3FF] - a - bx * (x - c) - by * dy
                ss += r * r
            }
        }
        return doubleArrayOf(a, sqrt(ss / (total - 3)))
    }

    /**
     * Um frame da varredura. [exp] é a exposição real informada pela câmera (0 se não chegou).
     * Devolve true quando o passo terminou e a exposição pedida precisa mudar.
     */
    fun onSweepFrame(px: IntArray, exp: Long): Boolean {
        frame++
        val settle = if (step == 0) SETTLE * 2 else SETTLE
        if (frame <= settle) return false
        val want = exposures[step]
        val mismatch = exp > 0 && abs(exp - want) > want * 0.05 + 2_000
        if (mismatch && frame < settle + MAX_WAIT) return false
        val s = stats(px, DrTest.PATCH)
        sumMean[step] += s[0]
        sumSigma[step] += s[1]
        count[step]++
        if (exp > 0) {
            sumExp[step] += exp.toDouble()
            expCount[step]++
        }
        if (count[step] >= SAMPLES) {
            step++
            frame = 0
            if (step >= exposures.size) phase = Phase.DARK_WAIT
            return true
        }
        return false
    }

    /** Fase do preto: espera a lente ser tampada e mede. Devolve true quando terminou. */
    fun onDarkFrame(px: IntArray): Boolean {
        val s = stats(px, PATCH)
        when (phase) {
            Phase.DARK_WAIT -> {
                darkWait++
                val last = exposures.indices.lastOrNull { count[it] > 0 }
                val lastMean = if (last != null) sumMean[last] / count[last] else 0.0
                if (s[0] < max(lastMean * 0.25, 0.0005)) {
                    phase = Phase.DARK
                    darkFrame = 0
                } else if (darkWait > DARK_TIMEOUT) {
                    phase = Phase.DONE
                    return true
                }
            }
            Phase.DARK -> {
                darkFrame++
                if (darkFrame > 4) {
                    darkSumMean += s[0]
                    darkSumSigma += s[1]
                    darkCount++
                    if (darkCount >= DARK_SAMPLES) {
                        phase = Phase.DONE
                        return true
                    }
                }
            }
            else -> return true
        }
        return false
    }

    fun skipDark() {
        phase = Phase.DONE
    }

    fun compute(): DrResult {
        val idx = ArrayList<Int>()
        for (i in exposures.indices) {
            if (count[i] == 0) continue
            val e = expOf(i)
            if (idx.isNotEmpty() && expOf(idx.last()) <= e * 1.02) continue   // a câmera não aceitou um tempo menor
            idx += i
        }
        val n = idx.size
        val e = DoubleArray(n) { expOf(idx[it]) }
        val m = DoubleArray(n) { sumMean[idx[it]] / count[idx[it]] }
        val s = DoubleArray(n) { sumSigma[idx[it]] / count[idx[it]] }
        val black = if (darkCount > 0) darkSumMean / darkCount else 0.0
        val darkSig = if (darkCount > 0) darkSumSigma / darkCount else Double.NaN
        val net = DoubleArray(n) { m[it] - black }
        val smax = net.maxOrNull() ?: 0.0
        val clipped = BooleanArray(n) { net[it] >= 0.97 * smax }

        fun fail(msg: String) = DrResult(
            false, msg, exposures = e, signal = net, noise = s, clipped = clipped,
            darkMean = black, darkSigma = darkSig, iso = iso, hlg = hlg
        )

        if (n < 6 || smax <= 0.0) return fail("Poucos passos medidos. Tente de novo sem mexer o celular.")
        if (!clipped[0]) return fail("A folha não estourou nem no tempo mais longo. Use uma área mais clara ou mais luz.")
        val k = (0 until n).firstOrNull { !clipped[it] }
            ?: return fail("Estourou em todos os tempos. Use menos luz na folha (sem sol direto).")
        if (n - k < 4) return fail("Poucos passos abaixo do clip. Use menos luz na folha.")

        val le = DoubleArray(n) { log2(e[it]) }
        fun lg(v: Double) = log2(max(v, 1e-9))
        val t = (lg(0.97 * smax) - lg(net[k - 1])) / (lg(net[k]) - lg(net[k - 1]))
        val leClip = le[k - 1] + t.coerceIn(0.0, 1.0) * (le[k] - le[k - 1])
        val snr = DoubleArray(n) { if (s[it] > 0 && net[it] > 0) net[it] / s[it] else 1e-3 }

        fun cross(target: Double): Pair<Double, Boolean> {
            if (snr[k] < target) return le[k] to false
            for (j in k + 1 until n) {
                if (snr[j] < target) {
                    val f = (lg(target) - lg(snr[j - 1])) / (lg(snr[j]) - lg(snr[j - 1]))
                    return (le[j - 1] + f * (le[j] - le[j - 1])) to false
                }
            }
            // não chegou lá: extrapola a reta log(SNR) x log(exposição) dos últimos passos
            val tail = (max(k, n - 5) until n).toList()
            val p = fit(tail.map { le[it] }, tail.map { lg(snr[it]) })
            if (p == null || p.first <= 0.05) return Double.NaN to true
            return ((lg(target) - p.second) / p.first) to true
        }

        val (le2, ex2) = cross(2.0)
        val (le1, ex1) = cross(1.0)
        val lin = (k until n).filter { snr[it] > 10 }
        val slope = if (lin.size >= 3) fit(lin.map { le[it] }, lin.map { lg(net[it]) })?.first ?: Double.NaN else Double.NaN

        return DrResult(
            true, "",
            drSnr1 = leClip - le1, drSnr2 = leClip - le2,
            extrapolated1 = ex1, extrapolated2 = ex2,
            clipLog2 = leClip, slope = slope,
            exposures = e, signal = net, noise = s, clipped = clipped,
            darkMean = black, darkSigma = darkSig, iso = iso, hlg = hlg
        )
    }

    private fun expOf(i: Int) = if (expCount[i] > 0) sumExp[i] / expCount[i] else exposures[i].toDouble()

    /** Reta por mínimos quadrados: devolve (inclinação, intercepto). */
    private fun fit(x: List<Double>, y: List<Double>): Pair<Double, Double>? {
        if (x.size < 2) return null
        val mx = x.average()
        val my = y.average()
        var sxy = 0.0
        var sxx = 0.0
        for (i in x.indices) {
            sxy += (x[i] - mx) * (y[i] - my)
            sxx += (x[i] - mx) * (x[i] - mx)
        }
        if (sxx <= 0) return null
        val b = sxy / sxx
        return b to (my - b * mx)
    }
}

/** Gráfico do teste: sinal e ruído (log2) contra exposição em stops a partir do clip. */
class DrGraph(context: Context) : View(context) {
    var result: DrResult? = null
        set(v) { field = v; invalidate() }

    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.LINE; strokeWidth = context.dp(1f) }
    private val sig = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CREAM; strokeWidth = context.dp(2f); style = Paint.Style.STROKE }
    private val noi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.AMBER; strokeWidth = context.dp(2f); style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = context.dp(1.5f); style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(context.dp(4f), context.dp(4f)), 0f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.MONO; textSize = context.sp(9f); color = Ui.DIM }
    private val tag = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.COND; textSize = context.sp(10f); letterSpacing = 0.1f }

    override fun onDraw(canvas: Canvas) {
        val r = result ?: return
        if (r.exposures.isEmpty()) return
        val ref = r.signal.maxOrNull()?.takeIf { it > 0 } ?: return
        val clip = if (r.clipLog2.isNaN()) log2(r.exposures.first()) else r.clipLog2
        val xs = r.exposures.map { log2(it) - clip }
        val ys = r.signal.map { log2(max(it, 1e-9) / ref) }
        val ns = r.noise.map { log2(max(it, 1e-9) / ref) }
        val drMax = listOf(r.drSnr1, r.drSnr2).filter { !it.isNaN() }.maxOrNull() ?: 0.0
        val xMin = floor(min(xs.minOrNull() ?: -10.0, -drMax) - 0.5)
        val xMax = ceil((xs.maxOrNull() ?: 1.0) + 0.3)
        val yMin = floor((ns + ys).minOrNull()?.coerceAtLeast(-18.0) ?: -14.0) - 1
        val yMax = 1.0

        val padL = context.dp(30f)
        val padB = context.dp(18f)
        val padT = context.dp(6f)
        val w = width - padL - context.dp(6f)
        val h = height - padB - padT
        fun px(x: Double) = (padL + (x - xMin) / (xMax - xMin) * w).toFloat()
        fun py(y: Double) = (padT + (yMax - y) / (yMax - yMin) * h).toFloat()

        var gx = ceil(xMin / 2) * 2
        while (gx <= xMax) {
            canvas.drawLine(px(gx), padT, px(gx), padT + h, grid)
            canvas.drawText("${gx.toInt()}", px(gx) - context.dp(6f), height - context.dp(4f), label)
            gx += 2
        }
        var gy = ceil(yMin / 2) * 2
        while (gy <= yMax) {
            canvas.drawLine(padL, py(gy), padL + w, py(gy), grid)
            canvas.drawText("${gy.toInt()}", context.dp(2f), py(gy) + context.dp(3f), label)
            gy += 2
        }

        fun series(v: List<Double>, p: Paint) {
            val path = Path()
            for (i in xs.indices) {
                val x = px(xs[i]); val y = py(v[i])
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, p)
            dot.color = p.color
            for (i in xs.indices) canvas.drawCircle(px(xs[i]), py(v[i]), context.dp(2.2f), dot)
        }
        series(ys, sig)
        series(ns, noi)

        fun marker(dr: Double, color: Int, text: String) {
            if (dr.isNaN()) return
            val x = px(-dr)
            mark.color = color
            canvas.drawLine(x, padT, x, padT + h, mark)
            tag.color = color
            canvas.drawText(text, x + context.dp(4f), padT + context.dp(12f), tag)
        }
        marker(r.drSnr2, Ui.AMBER, "SNR 2")
        marker(r.drSnr1, Ui.RED, "SNR 1")
        mark.color = Ui.CREAM
        canvas.drawLine(px(0.0), padT, px(0.0), padT + h, mark)
        tag.color = Ui.CREAM
        canvas.drawText("CLIP", px(0.0) + context.dp(4f), padT + context.dp(12f), tag)
    }

    @Suppress("unused")
    private fun ln2(v: Double) = ln(v) / ln(2.0)
}

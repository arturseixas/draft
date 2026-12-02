package app.applelogcam

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.provider.MediaStore
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/** Mesma matemática do shader, na CPU (para gerar LUTs e amostras). Matrizes em ordem de linha. */
object ColorMath {
    val M2020_AWG4 = doubleArrayOf(
        0.89547497, 0.04361456, 0.06091048,
        0.04450566, 0.85456707, 0.10092727,
        0.00000000, 0.02577705, 0.97422295
    )
    val MAWG4_2020 = doubleArrayOf(
        1.11946906, -0.05519563, -0.06427343,
        -0.05848446, 1.17673493, -0.11825048,
        0.00154745, -0.03113533, 1.02958788
    )
    private val M2020_AWG3 = doubleArrayOf(
        1.01279820, -0.07404461, 0.06124647,
        -0.04072239, 0.85968176, 0.18104004,
        -0.00482472, 0.07448893, 0.93033446
    )
    private val MAWG3_2020 = doubleArrayOf(
        0.99068876, 0.09253986, -0.08322856,
        0.04663233, 1.18752669, -0.23415907,
        0.00140332, -0.09460178, 1.09319869
    )
    private val M2020_SG3C = doubleArrayOf(
        1.03814406, -0.09545269, 0.05730863,
        0.04794892, 0.79386185, 0.15818923,
        0.03013205, 0.04088579, 0.92898215
    )
    private val MSG3C_2020 = doubleArrayOf(
        0.96004634, 0.11953298, -0.07957932,
        -0.05223948, 1.26430575, -0.21206627,
        -0.02884051, -0.05952097, 1.08836147
    )
    private val M2020_VGAM = doubleArrayOf(
        0.92985523, 0.01236611, 0.05777920,
        0.02656303, 0.87213595, 0.10130086,
        0.00795962, 0.02920300, 0.96283643
    )
    private val MVGAM_2020 = doubleArrayOf(
        1.07635213, -0.01314544, -0.06320834,
        -0.03186080, 1.15105219, -0.11919078,
        -0.00793186, -0.03480269, 1.04273477
    )
    val M2020_709 = doubleArrayOf(
        1.66049100, -0.58764114, -0.07284986,
        -0.12455047, 1.13289990, -0.00834942,
        -0.01815076, -0.10057890, 1.11872966
    )
    /** Luminância (linha Y) do AWG4. */
    val Y_AWG4 = doubleArrayOf(0.254524176, 0.781477733, -0.036001909)

    fun mul(m: DoubleArray, v: DoubleArray) = doubleArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2]
    )

    // ---- curvas
    private const val LC4_A = 2231.82630906769
    private const val LC4_B = 0.90713587487781
    private const val LC4_C = 0.09286412512219
    private const val LC4_S = 0.11359720861100
    private const val LC4_T = -0.01805699611991
    const val LC4_MID = 0.27844
    const val LC4_BLACK = 0.09286412512219

    fun logc4(x: Double) = if (x >= LC4_T) (ln(LC4_A * x + 64.0) / ln(2.0) - 6.0) / 14.0 * LC4_B + LC4_C else (x - LC4_T) / LC4_S
    fun logc4Inv(y: Double) = if (y >= 0.0) (2.0.pow(14.0 * (y - LC4_C) / LC4_B + 6.0) - 64.0) / LC4_A else y * LC4_S + LC4_T

    private fun logc3(x: Double) = if (x > 0.010591) 0.247190 * log10(5.555556 * x + 0.052272) + 0.385537 else 5.367655 * x + 0.092809
    private fun logc3Inv(y: Double) = if (y > 0.14965783) (10.0.pow((y - 0.385537) / 0.247190) - 0.052272) / 5.555556 else (y - 0.092809) / 5.367655
    private fun slog3(x: Double) = if (x >= 0.01125) (420.0 + log10((x + 0.01) / 0.19) * 261.5) / 1023.0 else (x * (171.2102946929 - 95.0) / 0.01125 + 95.0) / 1023.0
    private fun slog3Inv(y: Double) = if (y >= 0.16736099) 10.0.pow((y * 1023.0 - 420.0) / 261.5) * 0.19 - 0.01 else (y * 1023.0 - 95.0) * 0.01125 / (171.2102946929 - 95.0)
    private fun vlog(x: Double) = if (x < 0.01) 5.6 * x + 0.125 else 0.241514 * log10(x + 0.00873) + 0.598206
    private fun vlogInv(y: Double) = if (y < 0.181) (y - 0.125) / 5.6 else 10.0.pow((y - 0.598206) / 0.241514) - 0.00873
    private fun appleLog(r: Double) = when {
        r >= 0.01 -> 0.08550479 * ln(r + 0.00964052) / ln(2.0) + 0.69336945
        r >= -0.05641088 -> 47.28711236 * (r + 0.05641088) * (r + 0.05641088)
        else -> 0.0
    }
    private fun appleLogInv(p: Double) = when {
        p >= 0.20855532 -> 2.0.pow((p - 0.69336945) / 0.08550479) - 0.00964052
        p >= 0.0 -> sqrt(p / 47.28711236) - 0.05641088
        else -> -0.05641088
    }
    private const val HLG_A = 0.17883277
    private const val HLG_B = 0.28466892
    private const val HLG_C = 0.55991073
    private const val HLG_REF = 0.26496256
    private fun hlgInv(s0: Double): Double {
        val s = s0.coerceIn(0.0, 1.0)
        return if (s <= 0.5) s * s / 3.0 else (exp((s - HLG_C) / HLG_A) + HLG_B) / 12.0
    }
    private fun hlgOetf(e0: Double): Double {
        val e = maxOf(e0, 0.0)
        return if (e <= 1.0 / 12.0) sqrt(3.0 * e) else HLG_A * ln(12.0 * e - HLG_B) + HLG_C
    }

    private fun map3(v: DoubleArray, f: (Double) -> Double) = doubleArrayOf(f(v[0]), f(v[1]), f(v[2]))

    /** Sinal do perfil -> reflectância linear BT.2020 (como o decode() do shader). */
    fun decode(s: DoubleArray, mode: Int): DoubleArray = when (mode) {
        LogRenderer.OUT_LOGC4 -> mul(MAWG4_2020, map3(s) { logc4Inv(it) })
        LogRenderer.OUT_APPLE_LOG -> map3(s) { appleLogInv(it) }
        LogRenderer.OUT_LOGC3 -> mul(MAWG3_2020, map3(s) { logc3Inv(it) })
        LogRenderer.OUT_SLOG3 -> mul(MSG3C_2020, map3(s) { slog3Inv(it) })
        LogRenderer.OUT_VLOG -> mul(MVGAM_2020, map3(s) { vlogInv(it) })
        else -> map3(s) { hlgInv(it) / HLG_REF }
    }

    /** Reflectância linear BT.2020 -> sinal do perfil (como o encode() do shader). */
    fun encode(r: DoubleArray, mode: Int): DoubleArray = when (mode) {
        LogRenderer.OUT_LOGC4 -> map3(mul(M2020_AWG4, r)) { logc4(it) }
        LogRenderer.OUT_APPLE_LOG -> map3(r) { appleLog(it) }
        LogRenderer.OUT_LOGC3 -> map3(mul(M2020_AWG3, r)) { logc3(it) }
        LogRenderer.OUT_SLOG3 -> map3(mul(M2020_SG3C, r)) { slog3(it) }
        LogRenderer.OUT_VLOG -> map3(mul(M2020_VGAM, r)) { vlog(it) }
        else -> map3(r) { hlgOetf(it * HLG_REF) }
    }
}

/**
 * Correção de cor de um estilo, aplicada em LogC4/AWG4 como os looks da ARRI:
 * temperatura/tint, contraste no cinza, CDL, tons separados em sombras e altas luzes, fade, ombro e saturação.
 */
class Grade(
    val temp: Double = 0.0,
    val tint: Double = 0.0,
    val contrast: Double = 1.0,
    val sat: Double = 1.0,
    val slope: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
    val offset: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    val power: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
    val shadow: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    val high: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    val fade: Double = 0.0,
    val roll: Double = 0.0,
    val mono: Boolean = false
) {
    private fun smooth(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** AWG4 linear -> AWG4 linear graduado. */
    fun apply(lin0: DoubleArray): DoubleArray {
        val y = ColorMath.Y_AWG4
        val gr = 1 + 0.10 * temp
        val gg = 1 - 0.06 * tint
        val gb = 1 - 0.10 * temp
        val norm = gr * y[0] + gg * y[1] + gb * y[2]
        val lin = doubleArrayOf(lin0[0] * gr / norm, lin0[1] * gg / norm, lin0[2] * gb / norm)

        val v = DoubleArray(3)
        for (i in 0..2) {
            var x = ColorMath.logc4(lin[i])
            x = (x - ColorMath.LC4_MID) * contrast + ColorMath.LC4_MID
            x = x * slope[i] + offset[i]
            x = sign(x) * abs(x).pow(power[i])
            v[i] = x
        }
        val l = v[0] * 0.25 + v[1] * 0.70 + v[2] * 0.05
        val sw = 1 - smooth(0.12, 0.42, l)
        val hw = smooth(0.30, 0.62, l)
        for (i in 0..2) {
            var x = v[i] + shadow[i] * sw + high[i] * hw
            x += fade * (1 - smooth(ColorMath.LC4_BLACK, ColorMath.LC4_MID + 0.08, x))
            if (roll > 0 && x > 0.40) x = 0.40 + (x - 0.40) / (1 + roll * (x - 0.40) * 6)
            v[i] = ColorMath.logc4Inv(x)
        }
        val lum = v[0] * y[0] + v[1] * y[1] + v[2] * y[2]
        return if (mono) doubleArrayOf(lum, lum, lum)
        else doubleArrayOf(lum + (v[0] - lum) * sat, lum + (v[1] - lum) * sat, lum + (v[2] - lum) * sat)
    }
}

/** Guia de composição que o estilo liga. */
object Guide {
    const val KEEP = 0
    const val THIRDS = 1
    const val SYMMETRY = 2
}

class Style(
    val id: String,
    val name: String,
    val subtitle: String,
    val about: String,
    val frameLine: Float,
    val guide: Int,
    val shutter: String,
    val grain: Float,
    val vignette: Float,
    val grade: Grade
)

object Styles {
    private fun d(vararg v: Double) = v

    val ALL: List<Style> = listOf(
        Style(
            "wes", "WES ANDERSON", "Pastel quente, simetria, cores chapadas",
            "Câmera parada e centralizada, personagens de frente para a lente, panorâmicas secas de 90° e travellings laterais. " +
                "Grande angular (.5× ou 1×) a meia distância e cenário com poucas cores bem escolhidas.",
            1.37f, Guide.SYMMETRY, "180°", 0.08f, 0f,
            Grade(temp = 0.30, tint = 0.10, contrast = 0.90, sat = 1.20, offset = d(0.006, 0.004, -0.004),
                shadow = d(0.006, 0.004, 0.006), high = d(0.010, 0.010, -0.010), fade = 0.018, roll = 0.6)
        ),
        Style(
            "nolan", "CHRISTOPHER NOLAN", "Película, pretos fundos, cor contida",
            "Luz natural e prática, pouca câmera na mão, planos amplos com muito céu e closes na tele (5×). " +
                "Figurino em tons neutros; o contraste vem da luz, não da cor.",
            1.43f, Guide.KEEP, "180°", 0.22f, 0.10f,
            Grade(temp = -0.05, contrast = 1.10, sat = 0.88, shadow = d(-0.008, 0.0, 0.012), high = d(0.010, 0.004, -0.006), roll = 0.3)
        ),
        Style(
            "oppenheim", "LANCE OPPENHEIM", "Documentário com cara de ficção",
            "Quadros compostos e quase simétricos, câmera estável no tripé ou gimbal, pessoas pequenas dentro do cenário. " +
                "Sol forte, cor viva e limpa, movimentos lentos que revelam o lugar.",
            1.85f, Guide.SYMMETRY, "180°", 0.05f, 0f,
            Grade(temp = 0.20, tint = 0.12, contrast = 1.04, sat = 1.28, shadow = d(-0.006, 0.004, 0.014), high = d(0.012, 0.006, -0.004), roll = 0.8)
        ),
        Style(
            "villeneuve", "DENIS VILLENEUVE", "Quase monocromático, névoa, escala",
            "Silhuetas, figuras pequenas em paisagens enormes, contraluz e névoa. Uma cor dominante por cena e muito espaço vazio no quadro.",
            2.39f, Guide.KEEP, "180°", 0.10f, 0.15f,
            Grade(temp = 0.08, contrast = 0.98, sat = 0.58, shadow = d(0.002, 0.002, 0.006), high = d(0.010, 0.006, -0.004), fade = 0.012, roll = 0.6)
        ),
        Style(
            "fincher", "DAVID FINCHER", "Verde-amarelado, controle total",
            "Câmera sempre apoiada, movimentos precisos que acompanham o ator, luz suave vinda de cima e sombras esverdeadas. Nada tremido.",
            2.39f, Guide.THIRDS, "180°", 0f, 0.10f,
            Grade(temp = 0.05, tint = -0.30, contrast = 1.06, sat = 0.72, shadow = d(-0.004, 0.008, 0.004), high = d(0.008, 0.010, -0.010), roll = 0.4)
        ),
        Style(
            "wkw", "WONG KAR-WAI", "Neon, verde e vermelho, câmera na mão",
            "Câmera na mão, neon e lâmpadas dentro do quadro, enquadramentos por portas, vidros e espelhos. " +
                "Obturador aberto (360°) borra o movimento como nos filmes dele.",
            1.66f, Guide.KEEP, "360°", 0.35f, 0.25f,
            Grade(temp = 0.08, tint = -0.15, contrast = 1.16, sat = 1.36, shadow = d(-0.008, 0.010, 0.006), high = d(0.016, 0.004, -0.012), roll = 0.2)
        ),
        Style(
            "kubrick", "STANLEY KUBRICK", "Simetria e ponto de fuga central",
            "Ponto de fuga no centro, corredores e salas vistos de frente, grande angular e travelling para a frente. Luz que parece vir do próprio cenário.",
            1.66f, Guide.SYMMETRY, "180°", 0.10f, 0f,
            Grade(contrast = 1.05, sat = 0.94, shadow = d(0.0, 0.0, 0.006), high = d(0.006, 0.004, 0.0), roll = 0.3)
        ),
        Style(
            "coppola", "SOFIA COPPOLA", "Pastel desbotado, luz suave",
            "Luz de janela, tons rosados e creme, planos longos e silenciosos com o personagem sozinho no quadro.",
            1.66f, Guide.KEEP, "180°", 0.20f, 0.10f,
            Grade(temp = 0.15, tint = 0.18, contrast = 0.86, sat = 0.86, shadow = d(0.010, 0.004, 0.012), high = d(0.010, 0.006, 0.002), fade = 0.035, roll = 0.9)
        ),
        Style(
            "jenkins", "BARRY JENKINS", "Pele rica, noites azul-magenta",
            "Close frontal com o personagem olhando para a lente, luz colorida na pele, cores saturadas e noites em azul e magenta.",
            2.39f, Guide.KEEP, "180°", 0.10f, 0.10f,
            Grade(temp = 0.06, tint = 0.10, contrast = 1.10, sat = 1.25, shadow = d(-0.006, 0.006, 0.020), high = d(0.014, 0.004, -0.004))
        ),
        Style(
            "malick", "TERRENCE MALICK", "Luz natural, hora dourada",
            "Só luz natural, contraluz no fim da tarde, grande angular bem perto das pessoas e câmera flutuando. Filme o que acontecer, não a cena ensaiada.",
            2.39f, Guide.KEEP, "180°", 0.10f, 0.08f,
            Grade(temp = 0.30, contrast = 0.96, sat = 1.06, shadow = d(0.004, 0.004, 0.006), high = d(0.016, 0.008, -0.010), roll = 0.9)
        ),
        Style(
            "mann", "MICHAEL MANN", "Noite digital, ciano e sódio",
            "Noite urbana com luz de rua, câmera na mão perto dos atores, EI alto sem medo do ruído. O céu da cidade vira parte da imagem.",
            2.39f, Guide.KEEP, "180°", 0.15f, 0.12f,
            Grade(temp = -0.30, tint = -0.08, contrast = 1.16, sat = 0.92, shadow = d(-0.012, 0.006, 0.022), high = d(0.014, 0.006, -0.008))
        ),
        Style(
            "aster", "ARI ASTER", "Terror à luz do dia, branco limpo",
            "Luz dura de dia, composições simétricas, câmera lenta e travada, zooms lentos. O desconforto vem do que está calmo demais.",
            2.0f, Guide.SYMMETRY, "180°", 0.05f, 0f,
            Grade(temp = 0.10, tint = 0.05, contrast = 0.92, sat = 0.90, shadow = d(0.004, 0.004, 0.004), high = d(0.006, 0.008, 0.0), fade = 0.015, roll = 1.0)
        ),
        Style(
            "glauber", "GLAUBER ROCHA", "Cinema Novo: preto e branco, sol duro",
            "Câmera na mão, sol a pino, rostos em close e cortes bruscos. Obturador mais fechado (90°) deixa o movimento seco.",
            1.37f, Guide.KEEP, "90°", 0.40f, 0.20f,
            Grade(contrast = 1.35, mono = true, roll = 0.2, offset = d(-0.006, -0.006, -0.006))
        )
    )

    fun byId(id: String?): Style? = ALL.firstOrNull { it.id == id }

    private const val SIZE = 33

    /** LUT 3D do estilo no domínio do perfil (sinal do perfil -> sinal do perfil), para o encaixe de look. */
    fun lutFor(style: Style, profile: Profile): CubeLut {
        val mode = profile.out
        val n = SIZE
        val data = FloatArray(n * n * n * 3)
        var k = 0
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val sig = doubleArrayOf(r / (n - 1.0), g / (n - 1.0), b / (n - 1.0))
            val refl = ColorMath.decode(sig, mode)
            val graded = style.grade.apply(ColorMath.mul(ColorMath.M2020_AWG4, refl))
            val out = ColorMath.encode(ColorMath.mul(ColorMath.MAWG4_2020, graded), mode)
            data[k++] = out[0].toFloat()
            data[k++] = out[1].toFloat()
            data[k++] = out[2].toFloat()
        }
        return CubeLut(style.name, n, data, 0f, 1f)
    }

    // cores de referência (BT.2020 linear): pele escura, pele clara, céu, folhagem, vermelho, laranja, amarelo
    private val SWATCH = arrayOf(
        doubleArrayOf(0.13713, 0.08499, 0.05747),
        doubleArrayOf(0.45154, 0.29605, 0.22337),
        doubleArrayOf(0.14252, 0.18527, 0.31119),
        doubleArrayOf(0.11765, 0.14597, 0.06170),
        doubleArrayOf(0.38325, 0.11421, 0.11866),
        doubleArrayOf(0.60099, 0.38122, 0.06666),
        doubleArrayOf(0.71463, 0.58373, 0.07543)
    )
    private val TONE = LogRenderer.toneParams(3.774)

    /** Aproxima a renderização ARRI do app: Rec.709, curva de tom e gamma 2.4. */
    private fun displayColor(refl: DoubleArray): Int {
        val l = ColorMath.mul(ColorMath.M2020_709, refl)
        val c = IntArray(3)
        for (i in 0..2) {
            val x = maxOf(l[i], 0.0)
            val xa = x.pow(TONE[0].toDouble())
            val t = xa / (xa.pow(TONE[3].toDouble()) * TONE[1] + TONE[2])
            c[i] = (t.coerceIn(0.0, 1.0).pow(1 / 2.4) * 255 + 0.5).toInt()
        }
        return Color.rgb(c[0], c[1], c[2])
    }

    private fun styled(style: Style?, refl: DoubleArray): Int {
        if (style == null) return displayColor(refl)
        val g = style.grade.apply(ColorMath.mul(ColorMath.M2020_AWG4, refl))
        return displayColor(ColorMath.mul(ColorMath.MAWG4_2020, g))
    }

    /** 7 amostras de cor + 12 degraus de cinza, já com o estilo e a renderização do monitor. */
    fun swatch(style: Style?): Pair<IntArray, IntArray> {
        val colors = IntArray(SWATCH.size) { styled(style, SWATCH[it]) }
        val ramp = IntArray(12) {
            val v = 0.18 * 2.0.pow(-6.0 + it * (10.3 / 11.0))
            styled(style, doubleArrayOf(v, v, v))
        }
        return colors to ramp
    }

    /** Salva a LUT do estilo como .cube em Download/ArriCam. Devolve o nome do arquivo. */
    fun exportCube(context: Context, style: Style, profile: Profile): String {
        val lut = lutFor(style, profile)
        val tag = profile.label.replace(" ", "").replace(".", "")
        val name = "ArriCam_${style.id}_${tag}.cube"
        val sb = StringBuilder(lut.data.size * 10)
        sb.append("TITLE \"Arri Cam · ${style.name} · ${profile.label} -> ${profile.label}\"\n")
        sb.append("# Look criativo (log -> log). Aplicar antes da transformação de exibição.\n")
        sb.append("LUT_3D_SIZE ${lut.size}\n")
        sb.append("DOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n")
        var i = 0
        while (i < lut.data.size) {
            sb.append(String.format(java.util.Locale.US, "%.6f %.6f %.6f\n", lut.data[i], lut.data[i + 1], lut.data[i + 2]))
            i += 3
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/ArriCam")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Não consegui criar o arquivo em Download/ArriCam")
        context.contentResolver.openOutputStream(uri)?.use { it.write(sb.toString().toByteArray()) }
            ?: throw IllegalStateException("Não consegui escrever a LUT")
        return name
    }
}

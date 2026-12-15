package app.applelogcam

import android.content.Context
import org.json.JSONObject
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Um look de película: estoque do negativo, formato e cópia. Os números vêm do cabeçalho do arquivo
 * assets/film/<id>.flm, gerado pelo modelo espectral (tools/film): cena -> negativo -> cópia 2383 -> projetor.
 *
 * O arquivo traz duas LUTs 3D em half float, já na ordem do glTexImage3D (r varia mais rápido):
 *  - negativo: log10 da exposição de cada camada -> densidade C, M, Y (com acopladores DIR)
 *  - cópia:    densidade do negativo -> imagem projetada em Rec.709 gamma 2.4
 */
class FilmLook(
    val id: String,
    val name: String,
    val title: String,
    val detail: String,
    /** Matriz 3x3 (linha por camada) de BT.2020 linear para exposição relativa de cada camada. */
    val m: FloatArray,
    val negN: Int, val negLo: Float, val negHi: Float,
    val prtN: Int, val prtLo: Float, val prtHi: Float,
    /** Largura da imagem no negativo, em mm (35 mm = 24.89, IMAX = 70.41...). */
    val frameMm: Float,
    /** Proporção de projeção (0 = usa o quadro inteiro). */
    val aspect: Float,
    /** 2 para anamórfico: o grão fica esticado na horizontal depois de desespremer. */
    val squeeze: Float,
    /** Granularidade RMS difusa por camada (R, G, B), ×1000, abertura de 48 µm, trecho reto da curva. */
    val grain: FloatArray,
    /** Quanto o grão cresce no pé da curva (Vision3 tem o grão mais forte nas sombras). 0 no P&B. */
    val grainToe: Float,
    val cellUm: Float,
    val mono: Boolean,
    /** "D" (luz do dia, 5500 K), "T" (tungstênio, 3200 K) ou "A" (branco automático: o look já traz a cor). */
    val balance: String,
    /** Brilho da lente (fração da luz espalhada) e raio, como fração da largura do quadro. */
    val bloom: Float,
    val bloomFrac: Float,
    val hal: FloatArray,
    val halUm: Float,
    val softUm: Float,
    val weaveUm: Float,
    val flicker: Float,
    val vignette: Float,
    val neg: ByteBuffer,
    val prt: ByteBuffer
) {
    companion object {
        /** Ordem no seletor da tela. */
        val ORDER = listOf("k250d", "k500t", "s16", "nolan", "nolanbw", "wes", "wes60", "kubrick", "tarantino", "a24")

        fun load(context: Context, id: String): FilmLook {
            context.assets.open("film/$id.flm").use { raw ->
                val input = DataInputStream(raw.buffered())
                val magic = ByteArray(4)
                input.readFully(magic)
                require(String(magic, Charsets.US_ASCII) == "FLM1") { "Arquivo de película inválido: $id" }
                val lenBytes = ByteArray(4)
                input.readFully(lenBytes)
                val len = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).int
                val hb = ByteArray(len)
                input.readFully(hb)
                val h = JSONObject(String(hb, Charsets.UTF_8))
                val negN = h.getInt("negN")
                val prtN = h.getInt("prtN")
                fun block(n: Int): ByteBuffer {
                    val bytes = ByteArray(n * n * n * 3 * 2)
                    input.readFully(bytes)
                    // half float little-endian do arquivo -> ordem nativa para o glTexImage3D
                    val src = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val dst = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
                    dst.asShortBuffer().put(src)
                    dst.position(0)
                    return dst
                }
                fun floats(key: String): FloatArray {
                    val a = h.getJSONArray(key)
                    return FloatArray(a.length()) { a.getDouble(it).toFloat() }
                }
                val neg = block(negN)
                val prt = block(prtN)
                return FilmLook(
                    id = h.getString("id"),
                    name = h.getString("name"),
                    title = h.getString("title"),
                    detail = h.getString("detail"),
                    m = floats("M"),
                    negN = negN, negLo = h.getDouble("negLo").toFloat(), negHi = h.getDouble("negHi").toFloat(),
                    prtN = prtN, prtLo = h.getDouble("prtLo").toFloat(), prtHi = h.getDouble("prtHi").toFloat(),
                    frameMm = h.getDouble("frameMm").toFloat(),
                    aspect = h.getDouble("aspect").toFloat(),
                    squeeze = h.optDouble("squeeze", 1.0).toFloat(),
                    grain = floats("grain"),
                    grainToe = h.optDouble("grainToe", 0.6).toFloat(),
                    cellUm = h.getDouble("cellUm").toFloat(),
                    mono = h.optBoolean("mono", false),
                    balance = h.optString("balance", "D"),
                    bloom = h.optDouble("bloom", 0.008).toFloat(),
                    bloomFrac = h.optDouble("bloomFrac", 0.025).toFloat(),
                    hal = floats("hal"),
                    halUm = h.getDouble("halUm").toFloat(),
                    softUm = h.getDouble("softUm").toFloat(),
                    weaveUm = h.getDouble("weaveUm").toFloat(),
                    flicker = h.getDouble("flicker").toFloat(),
                    vignette = h.getDouble("vignette").toFloat(),
                    neg = neg,
                    prt = prt
                )
            }
        }

        /** Só os nomes, sem carregar as LUTs (para o seletor). */
        fun names(context: Context): List<Pair<String, String>> = ORDER.mapNotNull { id ->
            try {
                context.assets.open("film/$id.flm").use { raw ->
                    val input = DataInputStream(raw)
                    val magic = ByteArray(4)
                    input.readFully(magic)
                    val lenBytes = ByteArray(4)
                    input.readFully(lenBytes)
                    val len = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).int
                    val hb = ByteArray(len)
                    input.readFully(hb)
                    val h = JSONObject(String(hb, Charsets.UTF_8))
                    id to h.getString("name")
                }
            } catch (_: Throwable) {
                null
            }
        }

        /** Proporção dos quadros de um look sem carregar as LUTs. */
        fun header(context: Context, id: String): JSONObject? = try {
            context.assets.open("film/$id.flm").use { raw ->
                val input = DataInputStream(raw)
                val magic = ByteArray(4)
                input.readFully(magic)
                val lenBytes = ByteArray(4)
                input.readFully(lenBytes)
                val len = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).int
                val hb = ByteArray(len)
                input.readFully(hb)
                JSONObject(String(hb, Charsets.UTF_8))
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/** Opções de película que o usuário pode desligar (todas ligadas por padrão). */
data class FilmOpts(
    val grain: Boolean = true,
    val halation: Boolean = true,
    val weave: Boolean = true,
    val matte: Boolean = true,
    val bloom: Boolean = true
)

package app.applelogcam

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.util.Half
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import kotlin.math.pow

/**
 * Shader único para tudo:
 *  entrada   HLG10 / BT.2020 (10 bits) ou SDR / BT.709-601 (8 bits) -> reflectância linear BT.2020
 *  saída     ARRI LogC4/AWG4, LogC3/AWG3, Apple Log, S-Log3/S-Gamut3.Cine, V-Log/V-Gamut, HLG,
 *            Rec.709 simples ou renderização estilo ARRI (Rec.709 gamma 2.4)
 *  LUTs      look criativo log->log (opcional) e LUT de exibição, na ordem do pipeline REVEAL
 *  monitor   zebra, focus peaking, false color e lupa (só no preview, nunca no arquivo)
 */
class LogRenderer {

    class Input {
        var hlg = true
        var tenBit = true
        var fullRange = true
        var kr = 0.2627f
        var kb = 0.0593f
        var texelX = 1f / 3840f
        var texelY = 1f / 2160f
    }

    class Params {
        var out = OUT_LOGC4
        var tools = false
        var zebra = -1f
        var peaking = false
        var falseColor = false
        var mag = 1f
        var useLut = false
        var useLook = false
        var lutIn = OUT_LOGC4
        var grain = 0f
        var vignette = 0f
    }

    companion object {
        const val TAG = "ArriCam"
        const val OUT_APPLE_LOG = 0
        const val OUT_HLG = 1
        const val OUT_709 = 2
        const val OUT_LOGC4 = 3
        const val OUT_LOGC3 = 4
        const val OUT_SLOG3 = 5
        const val OUT_VLOG = 6
        const val OUT_ARRI709 = 7
        /** Sinal cru da câmera, sem conversão (leitura do teste de alcance dinâmico). */
        const val OUT_RAW = 8

        fun outFor(p: Profile): Int = p.out

        // Curva de tom da renderização ARRI (Lottes): contraste e ombro, cinza 18% -> 0.40 em gamma 2.4.
        private const val TONE_A = 1.53
        private const val TONE_D = 1.0
        private const val TONE_MID_IN = 0.18
        private val TONE_MID_OUT = 0.40.pow(2.4)

        private const val VERTEX = """#version 300 es
in vec4 aPos;
in vec2 aTex;
uniform mat4 uTexMatrix;
uniform float uMag;
uniform vec2 uMagCenter;
out vec2 vTex;
void main() {
    gl_Position = aPos;
    vec2 t = uMagCenter + (aTex - uMagCenter) / uMag;
    vTex = (uTexMatrix * vec4(t, 0.0, 1.0)).xy;
}
"""

        // Variante A: YUV cru via EXT_YUV_target; a matriz (BT.2020/709/601) e a faixa são aplicadas aqui.
        private const val FRAG_HEAD_YUV = """#version 300 es
#extension GL_EXT_YUV_target : require
precision highp float;
uniform __samplerExternal2DY2YEXT uTex;
uniform int uFullRange;
uniform float uCodeMax;
uniform float uKr;
uniform float uKb;
in vec2 vTex;
vec3 readSignal(vec2 tc) {
    vec3 c = texture(uTex, tc).xyz * uCodeMax;
    bool ten = uCodeMax > 300.0;
    float k = ten ? 4.0 : 1.0;
    float m = ten ? 1023.0 : 255.0;
    float y; float cb; float cr;
    if (uFullRange == 1) {
        y = c.x / m; cb = c.y / m - 0.5; cr = c.z / m - 0.5;
    } else {
        y = (c.x - 16.0 * k) / (219.0 * k);
        cb = (c.y - 128.0 * k) / (224.0 * k);
        cr = (c.z - 128.0 * k) / (224.0 * k);
    }
    float r = y + 2.0 * (1.0 - uKr) * cr;
    float b = y + 2.0 * (1.0 - uKb) * cb;
    float g = (y - uKr * r - uKb * b) / (1.0 - uKr - uKb);
    return vec3(r, g, b);
}
float readLuma(vec2 tc) {
    return texture(uTex, tc).x;
}
"""

        // Variante B (fallback): o driver devolve RGB, ainda no sinal de origem (HLG ou SDR).
        private const val FRAG_HEAD_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
uniform float uKr;
uniform float uKb;
in vec2 vTex;
vec3 readSignal(vec2 tc) {
    return texture(uTex, tc).rgb;
}
float readLuma(vec2 tc) {
    return dot(texture(uTex, tc).rgb, vec3(uKr, 1.0 - uKr - uKb, uKb));
}
"""

        private const val FRAG_BODY = """
uniform int uOut;
uniform int uInputHlg;
uniform int uTools;
uniform float uZebra;
uniform int uPeaking;
uniform int uFalseColor;
uniform vec2 uTexel;
uniform float uClipStop;
uniform vec4 uTone;
uniform mediump sampler3D uLut;
uniform mediump sampler3D uLook;
uniform int uUseLut;
uniform int uUseLook;
uniform int uLutIn;
uniform vec2 uLutDomain;
uniform vec2 uLutScale;
uniform vec2 uLookDomain;
uniform vec2 uLookScale;
uniform float uGrain;
uniform float uVignette;
uniform float uSeed;
uniform float uAspect;
out vec4 fragColor;

const float HLG_A = 0.17883277;
const float HLG_B = 0.28466892;
const float HLG_C = 0.55991073;
// Luz de cena do sinal HLG 0.75 (branco difuso, BT.2408) = reflectância 1.0
const float HLG_REF_WHITE = 0.26496256;

// ---- matrizes (column-major), todas D65
const mat3 M709_TO_2020 = mat3(
    0.6274, 0.0691, 0.0164,
    0.3293, 0.9195, 0.0880,
    0.0433, 0.0114, 0.8956);
const mat3 M2020_TO_709 = mat3(
     1.6605, -0.1246, -0.0182,
    -0.5876,  1.1329, -0.1006,
    -0.0728, -0.0083,  1.1187);
const mat3 M2020_TO_AWG4 = mat3(
    0.89547497, 0.04450566, 0.00000000,
    0.04361456, 0.85456707, 0.02577705,
    0.06091048, 0.10092727, 0.97422295);
const mat3 MAWG4_TO_2020 = mat3(
    1.11946906, -0.05848446, 0.00154745,
    -0.05519563, 1.17673493, -0.03113533,
    -0.06427343, -0.11825048, 1.02958788);
const mat3 M2020_TO_AWG3 = mat3(
    1.01279820, -0.04072239, -0.00482472,
    -0.07404461, 0.85968176, 0.07448893,
    0.06124647, 0.18104004, 0.93033446);
const mat3 MAWG3_TO_2020 = mat3(
    0.99068876, 0.04663233, 0.00140332,
    0.09253986, 1.18752669, -0.09460178,
    -0.08322856, -0.23415907, 1.09319869);
const mat3 M2020_TO_SG3C = mat3(
    1.03814406, 0.04794892, 0.03013205,
    -0.09545269, 0.79386185, 0.04088579,
    0.05730863, 0.15818923, 0.92898215);
const mat3 MSG3C_TO_2020 = mat3(
    0.96004634, -0.05223948, -0.02884051,
    0.11953298, 1.26430575, -0.05952097,
    -0.07957932, -0.21206627, 1.08836147);
const mat3 M2020_TO_VGAM = mat3(
    0.92985523, 0.02656303, 0.00795962,
    0.01236611, 0.87213595, 0.02920300,
    0.05777920, 0.10130086, 0.96283643);
const mat3 MVGAM_TO_2020 = mat3(
    1.07635213, -0.03186080, -0.00793186,
    -0.01314544, 1.15105219, -0.03480269,
    -0.06320834, -0.11919078, 1.04273477);
const mat3 MAWG4_TO_709 = mat3(
    1.89312344, -0.20570036, -0.01270574,
    -0.78088150, 1.34025749, -0.15218488,
    -0.11224194, -0.13455713, 1.16489062);

// ---- HLG / Rec.709
float hlgInv(float s) {
    s = clamp(s, 0.0, 1.0);
    return (s <= 0.5) ? (s * s / 3.0) : ((exp((s - HLG_C) / HLG_A) + HLG_B) / 12.0);
}
float hlgOetf(float e) {
    e = max(e, 0.0);
    return (e <= 1.0 / 12.0) ? sqrt(3.0 * e) : HLG_A * log(12.0 * e - HLG_B) + HLG_C;
}
float inv709(float v) {
    v = clamp(v, 0.0, 1.0);
    return (v < 0.081) ? v / 4.5 : pow((v + 0.099) / 1.099, 1.0 / 0.45);
}
float oetf709(float l) {
    l = clamp(l, 0.0, 1.0);
    return (l < 0.018) ? 4.5 * l : 1.099 * pow(l, 0.45) - 0.099;
}

// ---- Apple Log (white paper da Apple)
float appleLog(float r) {
    if (r >= 0.01) return 0.08550479 * log2(r + 0.00964052) + 0.69336945;
    if (r >= -0.05641088) { float d = r + 0.05641088; return 47.28711236 * d * d; }
    return 0.0;
}
float appleLogInv(float p) {
    if (p >= 0.20855532) return exp2((p - 0.69336945) / 0.08550479) - 0.00964052;
    if (p >= 0.0) return sqrt(p / 47.28711236) - 0.05641088;
    return -0.05641088;
}

// ---- ARRI LogC4 (especificação ARRI, igual para todos os EI)
const float LC4_A = 2231.82630906769;
const float LC4_B = 0.90713587487781;
const float LC4_C = 0.09286412512219;
const float LC4_S = 0.11359720861100;
const float LC4_T = -0.01805699611991;
float logc4(float x) {
    return (x >= LC4_T) ? (log2(LC4_A * x + 64.0) - 6.0) / 14.0 * LC4_B + LC4_C : (x - LC4_T) / LC4_S;
}
float logc4Inv(float y) {
    return (y >= 0.0) ? (exp2(14.0 * (y - LC4_C) / LC4_B + 6.0) - 64.0) / LC4_A : y * LC4_S + LC4_T;
}

// ---- ARRI LogC3 (EI 800)
float logc3(float x) {
    return (x > 0.010591) ? 0.247190 * log2(5.555556 * x + 0.052272) * 0.30103 + 0.385537 : 5.367655 * x + 0.092809;
}
float logc3Inv(float y) {
    return (y > 0.14965783) ? (exp2((y - 0.385537) / 0.247190 * 3.32192809) - 0.052272) / 5.555556 : (y - 0.092809) / 5.367655;
}

// ---- Sony S-Log3
float slog3(float x) {
    return (x >= 0.01125) ? (420.0 + log2((x + 0.01) / 0.19) * 0.30103 * 261.5) / 1023.0
                          : (x * (171.2102946929 - 95.0) / 0.01125 + 95.0) / 1023.0;
}
float slog3Inv(float y) {
    return (y >= 0.16736099) ? exp2((y * 1023.0 - 420.0) / 261.5 * 3.32192809) * 0.19 - 0.01
                             : (y * 1023.0 - 95.0) * 0.01125 / (171.2102946929 - 95.0);
}

// ---- Panasonic V-Log
float vlog(float x) {
    return (x < 0.01) ? 5.6 * x + 0.125 : 0.241514 * log2(x + 0.00873) * 0.30103 + 0.598206;
}
float vlogInv(float y) {
    return (y < 0.181) ? (y - 0.125) / 5.6 : exp2((y - 0.598206) / 0.241514 * 3.32192809) - 0.00873;
}

// ---- renderização estilo ARRI: curva de tom por canal em AWG4, compressão de gamut, Rec.709 gamma 2.4
float tone(float x) {
    x = max(x, 0.0);
    float xa = pow(x, uTone.x);
    return xa / (pow(xa, uTone.w) * uTone.y + uTone.z);
}
const vec3 GC_THR = vec3(0.80, 0.80, 0.85);
const vec3 GC_S = vec3(0.2382612, 0.32198279, 0.21807608);
float gcComp(float d, float thr, float s) {
    if (d < thr) return d;
    float x = (d - thr) / s;
    return thr + s * x / pow(1.0 + pow(x, 1.2), 1.0 / 1.2);
}
vec3 gamutCompress(vec3 c) {
    float ach = max(c.r, max(c.g, c.b));
    if (ach <= 0.0) return vec3(0.0);
    vec3 d = (vec3(ach) - c) / ach;
    d = vec3(gcComp(d.r, GC_THR.r, GC_S.r), gcComp(d.g, GC_THR.g, GC_S.g), gcComp(d.b, GC_THR.b, GC_S.b));
    return vec3(ach) - d * ach;
}
vec3 arriLook(vec3 refl) {
    vec3 awg = M2020_TO_AWG4 * refl;
    vec3 t = vec3(tone(awg.r), tone(awg.g), tone(awg.b));
    vec3 lin = clamp(gamutCompress(MAWG4_TO_709 * t), 0.0, 1.0);
    return pow(lin, vec3(1.0 / 2.4));
}

// ---- Rec.709 simples (ombro suave)
float shoulder(float x) {
    x = max(x, 0.0);
    return (x < 0.8) ? x : 0.8 + 0.2 * (1.0 - exp(-(x - 0.8) / 0.2));
}
vec3 view709(vec3 refl) {
    vec3 l = M2020_TO_709 * refl;
    return vec3(oetf709(shoulder(l.r)), oetf709(shoulder(l.g)), oetf709(shoulder(l.b)));
}

vec3 sceneLinear(vec3 sig) {
    if (uInputHlg == 1) return vec3(hlgInv(sig.r), hlgInv(sig.g), hlgInv(sig.b)) / HLG_REF_WHITE;
    return M709_TO_2020 * vec3(inv709(sig.r), inv709(sig.g), inv709(sig.b));
}

vec3 encode(vec3 refl, int mode) {
    if (mode == 3) { vec3 a = M2020_TO_AWG4 * refl; return vec3(logc4(a.r), logc4(a.g), logc4(a.b)); }
    if (mode == 0) return vec3(appleLog(refl.r), appleLog(refl.g), appleLog(refl.b));
    if (mode == 4) { vec3 a = M2020_TO_AWG3 * refl; return vec3(logc3(a.r), logc3(a.g), logc3(a.b)); }
    if (mode == 5) { vec3 a = M2020_TO_SG3C * refl; return vec3(slog3(a.r), slog3(a.g), slog3(a.b)); }
    if (mode == 6) { vec3 a = M2020_TO_VGAM * refl; return vec3(vlog(a.r), vlog(a.g), vlog(a.b)); }
    if (mode == 1) {
        vec3 e = refl * HLG_REF_WHITE;
        return vec3(hlgOetf(e.r), hlgOetf(e.g), hlgOetf(e.b));
    }
    if (mode == 7) return arriLook(refl);
    return view709(refl);
}

// Volta do sinal log para reflectância (usado quando um look log->log passa pela renderização interna).
vec3 decode(vec3 s, int mode) {
    if (mode == 3) return MAWG4_TO_2020 * vec3(logc4Inv(s.r), logc4Inv(s.g), logc4Inv(s.b));
    if (mode == 0) return vec3(appleLogInv(s.r), appleLogInv(s.g), appleLogInv(s.b));
    if (mode == 4) return MAWG3_TO_2020 * vec3(logc3Inv(s.r), logc3Inv(s.g), logc3Inv(s.b));
    if (mode == 5) return MSG3C_TO_2020 * vec3(slog3Inv(s.r), slog3Inv(s.g), slog3Inv(s.b));
    if (mode == 6) return MVGAM_TO_2020 * vec3(vlogInv(s.r), vlogInv(s.g), vlogInv(s.b));
    if (mode == 1) return vec3(hlgInv(s.r), hlgInv(s.g), hlgInv(s.b)) / HLG_REF_WHITE;
    return M709_TO_2020 * vec3(inv709(s.r), inv709(s.g), inv709(s.b));
}

vec3 applyLut(vec3 c) {
    c = clamp((c - uLutDomain.x) / (uLutDomain.y - uLutDomain.x), 0.0, 1.0);
    return texture(uLut, c * uLutScale.x + uLutScale.y).rgb;
}
vec3 applyLook(vec3 c) {
    c = clamp((c - uLookDomain.x) / (uLookDomain.y - uLookDomain.x), 0.0, 1.0);
    return texture(uLook, c * uLookScale.x + uLookScale.y).rgb;
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Grão (mais forte nos meios-tons) e vinheta, aplicados na imagem já renderizada.
vec3 filmTexture(vec3 col) {
    if (uVignette > 0.0) {
        vec2 q = (vTex - 0.5) * vec2(uAspect, 1.0);
        float d = length(q) / length(vec2(uAspect, 1.0) * 0.5);
        col *= 1.0 - uVignette * smoothstep(0.35, 1.05, d);
    }
    if (uGrain > 0.0) {
        float n = hash12(gl_FragCoord.xy + uSeed) + hash12(gl_FragCoord.xy * 1.37 + uSeed * 0.71) - 1.0;
        float l = dot(col, vec3(0.2126, 0.7152, 0.0722));
        float amt = uGrain * 0.07 * max(1.0 - abs(l - 0.45) * 1.4, 0.15);
        col = clamp(col + n * amt, 0.0, 1.0);
    }
    return col;
}

vec3 falseColor(vec3 refl, vec3 disp) {
    float y = dot(refl, vec3(0.2627, 0.6780, 0.0593));
    float s = log2(max(y, 0.00001) / 0.18);
    if (s >= uClipStop - 0.25) return vec3(1.0, 0.12, 0.1);
    if (s >= 2.2) return vec3(1.0, 0.85, 0.1);
    if (s >= 0.8 && s < 1.4) return vec3(1.0, 0.55, 0.7);
    if (s >= -0.3 && s < 0.3) return vec3(0.2, 0.85, 0.3);
    if (s < -5.5) return vec3(0.45, 0.1, 0.7);
    if (s < -4.0) return vec3(0.15, 0.35, 1.0);
    float g = dot(disp, vec3(0.2126, 0.7152, 0.0722));
    return vec3(g);
}

void main() {
    if (uOut == 8) {
        fragColor = vec4(clamp(readSignal(vTex), 0.0, 1.0), 1.0);
        return;
    }
    vec3 refl = sceneLinear(readSignal(vTex));
    vec3 col;
    if (uUseLook == 1 || uUseLut == 1) {
        // Pipeline REVEAL: sinal log -> look log->log -> transformação de exibição
        vec3 sig = encode(refl, uLutIn);
        if (uUseLook == 1) sig = applyLook(sig);
        if (uUseLut == 1) col = applyLut(sig);
        else col = encode(decode(sig, uLutIn), uOut);
    } else {
        col = encode(refl, uOut);
    }
    col = filmTexture(col);
    if (uTools == 1) {
        vec3 v = view709(refl);
        if (uFalseColor == 1) col = falseColor(refl, v);
        if (uZebra > 0.0 && max(v.r, max(v.g, v.b)) >= uZebra) {
            float stripe = mod(gl_FragCoord.x + gl_FragCoord.y, 18.0);
            if (stripe < 7.0) col = mix(col, vec3(1.0), 0.75);
            else if (stripe < 9.0) col = mix(col, vec3(0.0), 0.5);
        }
        if (uPeaking == 1) {
            float lx = readLuma(vTex + vec2(uTexel.x, 0.0)) - readLuma(vTex - vec2(uTexel.x, 0.0));
            float ly = readLuma(vTex + vec2(0.0, uTexel.y)) - readLuma(vTex - vec2(0.0, uTexel.y));
            float g = abs(lx) + abs(ly);
            if (g > 0.09) col = mix(col, vec3(1.0, 0.27, 0.12), clamp((g - 0.09) * 12.0, 0.0, 0.9));
        }
    }
    fragColor = vec4(col, 1.0);
}
"""

        private val UNIFORMS = listOf(
            "uTexMatrix", "uTex", "uMag", "uMagCenter", "uFullRange", "uCodeMax", "uKr", "uKb",
            "uOut", "uInputHlg", "uTools", "uZebra", "uPeaking", "uFalseColor", "uTexel", "uClipStop", "uTone",
            "uLut", "uLook", "uUseLut", "uUseLook", "uLutIn", "uLutDomain", "uLutScale", "uLookDomain", "uLookScale",
            "uGrain", "uVignette", "uSeed", "uAspect"
        )

        /** Parâmetros b e c da curva de Lottes para um ponto de clip [hdrMax] (em reflectância). */
        fun toneParams(hdrMax: Double): FloatArray {
            val a = TONE_A
            val d = TONE_D
            val mi = TONE_MID_IN
            val mo = TONE_MID_OUT
            val h = hdrMax
            val den = (h.pow(a * d) - mi.pow(a * d)) * mo
            val b = (-mi.pow(a) + h.pow(a) * mo) / den
            val c = (h.pow(a * d) * mi.pow(a) - h.pow(a) * mi.pow(a * d) * mo) / den
            return floatArrayOf(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat())
        }

        private val TONE_HLG = toneParams(3.774)
        private val TONE_SDR = toneParams(1.0)
    }

    val texId: Int
    var usingYuvTarget = false
        private set

    private var program = 0
    private var frameNo = 0
    private var locPos = 0
    private var locTex = 0
    private val loc = HashMap<String, Int>()

    /** Encaixe de LUT 3D: 0 = exibição, 1 = look criativo. */
    private class Slot(var tex: Int = 0, var size: Int = 1, var min: Float = 0f, var max: Float = 1f, var loaded: Boolean = false)

    private val slots = arrayOf(Slot(), Slot())
    val hasLut get() = slots[0].loaded
    val hasLook get() = slots[1].loaded

    private var fbo = 0
    private var fboTex = 0
    private var fboSize = 0
    private val measureParams = Params().apply { out = OUT_RAW }

    /**
     * Desenha o sinal cru de um recorte n×n num framebuffer RGB10_A2 e lê os pixels (10 bits por canal).
     * [texMatrix] escolhe o recorte no buffer da câmera.
     */
    fun measure(texMatrix: FloatArray, input: Input, n: Int, out: IntBuffer) {
        if (fbo == 0 || fboSize != n) {
            if (fbo != 0) {
                GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
            }
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            fboTex = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, n, n, 0,
                GLES20.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            val f = IntArray(1)
            GLES30.glGenFramebuffers(1, f, 0)
            fbo = f[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0)
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) Log.w(TAG, "FBO de medição incompleto: 0x${Integer.toHexString(status)}")
            fboSize = n
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        draw(texMatrix, input, measureParams, 0, 0, n, n)
        out.position(0)
        GLES30.glReadPixels(0, 0, n, n, GLES20.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, out)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private val posBuf: FloatBuffer = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val texBuf: FloatBuffer = floatBuffer(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    init {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texId = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        var built = false
        if (extensions.contains("GL_EXT_YUV_target")) {
            try {
                build(FRAG_HEAD_YUV)
                usingYuvTarget = true
                built = true
            } catch (t: Throwable) {
                Log.w(TAG, "Shader EXT_YUV_target falhou, usando samplerExternalOES: ${t.message}")
            }
        }
        if (!built) build(FRAG_HEAD_OES)

        // Texturas 3D sempre presentes nas unidades 1 e 2 (vazias até carregar uma LUT).
        for (s in slots) {
            val lt = IntArray(1)
            GLES20.glGenTextures(1, lt, 0)
            s.tex = lt[0]
            upload(s, 1, FloatArray(3))
            s.loaded = false
        }
        Log.i(TAG, "Renderer: ${if (usingYuvTarget) "EXT_YUV_target" else "samplerExternalOES"}")
    }

    private fun build(fragHead: String) {
        val vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragHead + FRAG_BODY)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw RuntimeException("Link do shader falhou: $log")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (program != 0) GLES20.glDeleteProgram(program)
        program = p
        locPos = GLES20.glGetAttribLocation(p, "aPos")
        locTex = GLES20.glGetAttribLocation(p, "aTex")
        loc.clear()
        for (name in UNIFORMS) loc[name] = GLES20.glGetUniformLocation(p, name)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw RuntimeException("Compilação do shader falhou: $log")
        }
        return s
    }

    private fun u(name: String) = loc[name] ?: -1

    /** Carrega (ou esvazia, com null) a LUT de exibição. */
    fun setLut(lut: CubeLut?) = setSlot(slots[0], lut)

    /** Carrega (ou esvazia, com null) o look criativo log->log. */
    fun setLook(lut: CubeLut?) = setSlot(slots[1], lut)

    private fun setSlot(s: Slot, lut: CubeLut?) {
        if (lut == null) {
            s.loaded = false
            return
        }
        upload(s, lut.size, lut.data)
        s.min = lut.domainMin
        s.max = lut.domainMax
        s.loaded = true
    }

    private fun upload(s: Slot, n: Int, data: FloatArray) {
        val buf = ByteBuffer.allocateDirect(data.size * 2).order(ByteOrder.nativeOrder())
        for (v in data) buf.putShort(Half.toHalf(v))
        buf.position(0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_3D, s.tex)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, n, n, n, 0, GLES20.GL_RGB, GLES30.GL_HALF_FLOAT, buf)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
        s.size = n
    }

    fun draw(texMatrix: FloatArray, input: Input, p: Params, vx: Int, vy: Int, vw: Int, vh: Int) {
        GLES20.glViewport(vx, vy, vw, vh)
        GLES20.glUseProgram(program)

        val lut = slots[0]
        val look = slots[1]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_3D, lut.tex)
        GLES20.glUniform1i(u("uLut"), 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_3D, look.tex)
        GLES20.glUniform1i(u("uLook"), 2)
        GLES20.glUniform1i(u("uUseLut"), if (p.useLut && lut.loaded) 1 else 0)
        GLES20.glUniform1i(u("uUseLook"), if (p.useLook && look.loaded) 1 else 0)
        GLES20.glUniform1i(u("uLutIn"), p.lutIn)
        GLES20.glUniform2f(u("uLutDomain"), lut.min, lut.max)
        GLES20.glUniform2f(u("uLutScale"), (lut.size - 1f) / lut.size, 0.5f / lut.size)
        GLES20.glUniform2f(u("uLookDomain"), look.min, look.max)
        GLES20.glUniform2f(u("uLookScale"), (look.size - 1f) / look.size, 0.5f / look.size)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glUniform1i(u("uTex"), 0)
        GLES20.glUniformMatrix4fv(u("uTexMatrix"), 1, false, texMatrix, 0)
        GLES20.glUniform1f(u("uMag"), p.mag)
        GLES20.glUniform2f(u("uMagCenter"), 0.5f, 0.5f)
        GLES20.glUniform1i(u("uFullRange"), if (input.fullRange) 1 else 0)
        GLES20.glUniform1f(u("uCodeMax"), if (input.tenBit) 1023.984f else 255f)
        GLES20.glUniform1f(u("uKr"), input.kr)
        GLES20.glUniform1f(u("uKb"), input.kb)
        GLES20.glUniform1i(u("uOut"), p.out)
        GLES20.glUniform1i(u("uInputHlg"), if (input.hlg) 1 else 0)
        GLES20.glUniform1i(u("uTools"), if (p.tools) 1 else 0)
        GLES20.glUniform1f(u("uZebra"), p.zebra)
        GLES20.glUniform1i(u("uPeaking"), if (p.peaking) 1 else 0)
        GLES20.glUniform1i(u("uFalseColor"), if (p.falseColor) 1 else 0)
        GLES20.glUniform2f(u("uTexel"), input.texelX, input.texelY)
        // Stops acima do cinza 18% onde o sinal clipa: HLG10 chega a R ≈ 3.77, SDR a 1.0
        GLES20.glUniform1f(u("uClipStop"), if (input.hlg) 4.39f else 2.47f)
        GLES20.glUniform1f(u("uGrain"), p.grain)
        GLES20.glUniform1f(u("uVignette"), p.vignette)
        frameNo = (frameNo + 1) % 997
        GLES20.glUniform1f(u("uSeed"), frameNo * 1.618f)
        GLES20.glUniform1f(u("uAspect"), if (input.texelX > 0f) input.texelY / input.texelX else 1.7778f)
        val tone = if (input.hlg) TONE_HLG else TONE_SDR
        GLES20.glUniform4f(u("uTone"), tone[0], tone[1], tone[2], tone[3])

        GLES20.glEnableVertexAttribArray(locPos)
        GLES20.glVertexAttribPointer(locPos, 2, GLES20.GL_FLOAT, false, 8, posBuf)
        GLES20.glEnableVertexAttribArray(locTex)
        GLES20.glVertexAttribPointer(locTex, 2, GLES20.GL_FLOAT, false, 8, texBuf)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(locPos)
        GLES20.glDisableVertexAttribArray(locTex)
    }

    fun release() {
        if (program != 0) GLES20.glDeleteProgram(program)
        GLES20.glDeleteTextures(3, intArrayOf(texId, slots[0].tex, slots[1].tex), 0)
        if (fbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
            fbo = 0
        }
        program = 0
    }

    private fun floatBuffer(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 2 * 2).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(a); position(0)
        }
}

"""
Modelo espectral de negativo + cópia para gerar as LUTs do Arri Cam.

Dados de filme: perfis JSON do spektrafilm (Andrea Volpato), CC BY-SA 4.0, digitalizados das fichas
técnicas da Kodak. Implementação própria do caminho físico:

  cena linear BT.2020 -> espectro (base Mallett 2019) x iluminante de referência do negativo
  -> exposição de cada camada (sensibilidade espectral) -> curva característica com acopladores DIR
  -> densidade espectral do negativo (corantes + máscara laranja)
  -> copiadora aditiva (lâmpada halógena + filtro KG3, luzes de cópia por canal)
  -> curva da cópia (2383/2393) -> densidade espectral da cópia
  -> projetor de xenônio (Kinoton 75P) -> XYZ -> adaptação para D65 -> Rec.709

O shader do app faz: exposição (matriz 3x3) -> LUT do negativo -> grão na densidade -> LUT da cópia.
"""
import json
import os
import numpy as np
import colour

HERE = os.path.dirname(os.path.abspath(__file__))
SHAPE = colour.SpectralShape(380, 780, 5)
WL = SHAPE.wavelengths
CMFS = colour.MSDS_CMFS["CIE 1931 2 Degree Standard Observer"].copy().align(SHAPE).values
BASIS_709 = colour.recovery.MSDS_BASIS_FUNCTIONS_sRGB_MALLETT2019.copy().align(SHAPE).values  # 81x3, sRGB linear

M2020_TO_709 = colour.RGB_COLOURSPACES["ITU-R BT.2020"].matrix_RGB_to_XYZ
M2020_TO_709 = colour.RGB_COLOURSPACES["ITU-R BT.709"].matrix_XYZ_to_RGB @ M2020_TO_709
XYZ_TO_709 = colour.RGB_COLOURSPACES["ITU-R BT.709"].matrix_XYZ_to_RGB
D65_XYZ = colour.xy_to_XYZ(colour.CCS_ILLUMINANTS["CIE 1931 2 Degree Standard Observer"]["D65"])


def _norm(v):
    v = np.asarray(v, dtype=float)
    return v / v.mean()


def illuminant(name):
    if name in ("D50", "D55", "D65", "A"):
        sd = colour.SDS_ILLUMINANTS[name].copy().align(SHAPE)
        return _norm(sd.values)
    if name == "T":
        return _norm(colour.SDS_LIGHT_SOURCES["Incandescent"].copy().align(SHAPE).values)
    if name == "K75P":
        return _norm(colour.SDS_LIGHT_SOURCES["Kinoton 75P"].copy().align(SHAPE).values)
    if name == "TH-KG3":
        bb = colour.colorimetry.blackbody_spectral_radiance(WL * 1e-9, 3400)
        kg3 = np.loadtxt(os.path.join(HERE, "data/heat_absorbing/schott/KG3.csv"), delimiter=",")
        t = np.interp(WL, kg3[:, 0], kg3[:, 1], left=kg3[0, 1], right=0.0)
        # óptica da copiadora (vidro) corta o UV abaixo de ~400 nm
        uv = np.clip((WL - 385.0) / 25.0, 0.0, 1.0)
        return _norm(bb * t * uv)
    raise ValueError(name)


def _fill(a):
    """Preenche NaN nas pontas com o valor vizinho (corantes sem dado abaixo de 400 nm etc.)."""
    a = np.array(a, dtype=float)
    if a.ndim == 1:
        a = a[:, None]
    for c in range(a.shape[1]):
        col = a[:, c]
        ok = ~np.isnan(col)
        if ok.all():
            continue
        idx = np.arange(len(col))
        col[~ok] = np.interp(idx[~ok], idx[ok], col[ok])
        a[:, c] = col
    return a.squeeze()


class Stock:
    def __init__(self, name):
        d = json.load(open(os.path.join(HERE, "data", name + ".json")))
        self.name = name
        self.info = d["info"]
        data = d["data"]
        self.sens = np.nan_to_num(10.0 ** np.array(data["log_sensitivity"], dtype=float))  # 81x3
        self.dye = _fill(data["channel_density"])  # 81x3 (C, M, Y), pontas sem dado copiam o vizinho
        self.base = _fill(data["base_density"])
        self.logE = np.array(data["log_exposure"], dtype=float)
        dc = np.array(data["density_curves"], dtype=float)
        self.curves = dc - np.nanmin(dc, axis=0)
        self.ref_illum = self.info["reference_illuminant"]

    def dmax(self):
        return self.curves.max(axis=0)


def interp_curves(logE_px, logE, curves):
    out = np.empty_like(logE_px)
    for c in range(3):
        out[..., c] = np.interp(logE_px[..., c], logE, curves[:, c])
    return out


def reshape_sens(sens, shift, narrow):
    """Desloca (nm) e estreita/alarga cada curva de sensibilidade em volta do próprio pico."""
    out = sens.copy()
    for c in range(3):
        if shift[c] == 0.0 and narrow[c] == 1.0:
            continue
        sc = sens[:, c]
        pk = WL[np.argmax(sc)]
        src = pk + (WL - shift[c] - pk) * narrow[c]
        out[:, c] = np.interp(src, WL, sc, left=0.0, right=0.0)
    return out


class Negative:
    """Câmera -> densidade CMY do negativo (sem a base)."""

    # Acopladores DIR (inibição na mesma camada e entre camadas), linha doadora -> coluna receptora.
    def __init__(self, stock: Stock, couplers=1.0, gamma=1.0, shoulder=None, sat_couplers=1.0,
                 shift=(0.0, 0.0, 0.0), narrow=(1.0, 1.0, 1.0), toe_at=None, toe_k=1.0):
        self.s = stock
        ill = illuminant(stock.ref_illum)
        sens = reshape_sens(stock.sens, shift, narrow)
        self.sens = sens
        # exposição por camada a partir de RGB linear 709 (base Mallett), normalizada no cinza 18% (verde = 1)
        k = (BASIS_709 * ill[:, None]).T @ sens  # 3 (rgb) x 3 (camadas)
        mid = (0.184 * ill) @ sens
        self.M709 = (k / mid[1]).T  # camadas x rgb
        self.M2020 = self.M709 @ M2020_TO_709
        curves = stock.curves.copy()
        logE = stock.logE
        if gamma != 1.0 or shoulder is not None or toe_at is not None:
            # variação de contraste em torno do cinza médio (para emular estoques antigos)
            e0 = 0.0
            new = np.empty_like(curves)
            for c in range(3):
                x = e0 + (logE - e0) * gamma
                if toe_at is not None:
                    # pé mais curto: abaixo de toe_at a exposição cai mais rápido (sombras esmagadas)
                    x = np.where(x < toe_at, toe_at + (x - toe_at) * toe_k, x)
                v = np.interp(x, logE, curves[:, c])
                if shoulder is not None:
                    # ombro mais cedo: comprime acima de shoulder (logE) com saturação suave
                    d0 = np.interp(shoulder, logE, v)
                    top = v.max()
                    above = v > d0
                    span = max(top - d0, 1e-6)
                    v[above] = d0 + span * 0.55 * np.tanh((v[above] - d0) / (span * 0.55))
                new[:, c] = v
            curves = new
        self.curves = curves
        g_self = np.array([0.341, 0.324, 0.273])
        M = np.diag(g_self)
        M[0, 1], M[0, 2] = 0.355, 0.305
        M[1, 0], M[1, 2] = 0.154, 0.358
        M[2, 0], M[2, 1] = 0.171, 0.225
        M[0, 1:] *= sat_couplers
        M[1, [0, 2]] *= sat_couplers
        M[2, :2] *= sat_couplers
        self.Mc = M * couplers
        # curvas antes dos acopladores: numa rampa neutra a saída volta a ser a curva publicada
        amount = curves @ self.Mc
        self.curves0 = np.empty_like(curves)
        for c in range(3):
            le0 = logE - amount[:, c]
            self.curves0[:, c] = np.interp(logE, le0, curves[:, c])

    def exposure(self, rgb2020):
        return np.einsum("ij,...j->...i", self.M2020, rgb2020)

    def develop(self, logE_px):
        logE = self.s.logE
        d_init = interp_curves(logE_px, logE, self.curves)
        corr = np.einsum("...k,km->...m", d_init, self.Mc)
        return interp_curves(logE_px - corr, logE, self.curves0)

    def spectral(self, d_cmy):
        return np.einsum("...k,lk->...l", d_cmy, self.s.dye) + self.s.base


class PrintChain:
    """Densidade do negativo -> imagem projetada (Rec.709 linear, branco da cópia = 1)."""

    def __init__(self, neg_spectral_fn, neg_mid_cmy, print_stock: Stock, mid_target=0.10,
                 timing=(0.0, 0.0, 0.0), bw=False, flash=0.0, flare=0.0015, white=1.0, black=0.0):
        self.black = black
        self.p = print_stock
        self.white = white
        self.flash = flash
        self.flare = flare
        self.neg_spectral = neg_spectral_fn
        self.lamp = illuminant("TH-KG3")
        self.proj = illuminant("K75P")
        self.sens = print_stock.sens
        # branco: só a base da cópia na luz do projetor
        wl = self.proj * 10.0 ** (-print_stock.base)
        self.white_xyz = wl @ CMFS / (self.proj @ CMFS[:, 1])
        self.Ynorm = self.white_xyz[1]
        self.cat = colour.adaptation.matrix_chromatic_adaptation_VonKries(
            self.white_xyz / self.white_xyz[1], D65_XYZ, transform="CAT02")
        self.gain_log = np.zeros(3)
        self.raw_mid = None
        self.raw_mid = self.print_raw(np.asarray(neg_mid_cmy, dtype=float)[None, :])[0]
        self._balance(neg_mid_cmy, mid_target)
        self.gain_log = self.gain_log + np.array(timing)

    def print_raw(self, neg_cmy):
        T = 10.0 ** (-self.neg_spectral(neg_cmy))
        return np.einsum("...l,lk->...k", T * self.lamp, self.sens)

    def print_density(self, neg_cmy):
        raw = self.print_raw(neg_cmy)
        if self.flash > 0.0 and self.raw_mid is not None:
            # pré-flash da cópia: luz uniforme que levanta os pretos (look desbotado)
            raw = raw + self.flash * self.raw_mid
        raw = np.fmax(raw, 1e-12)
        logE = np.log10(raw) + self.gain_log
        return interp_curves(logE, self.p.logE, self.p.curves)

    def project(self, print_cmy):
        D = np.einsum("...k,lk->...l", print_cmy, self.p.dye) + self.p.base
        light = self.proj * 10.0 ** (-D)
        xyz = light @ CMFS / (self.proj @ CMFS[:, 1])
        xyz = xyz / self.Ynorm
        xyz = np.einsum("ij,...j->...i", self.cat, xyz)
        rgb = np.einsum("ij,...j->...i", XYZ_TO_709, xyz) * self.white
        # flare da lente do projetor e da sala: um pouco de luz branca espalhada por toda a tela
        rgb = rgb + self.flare
        if self.black > 0.0:
            # ponto de preto mais fundo (correção de cor digital que esmaga as sombras)
            rgb = (rgb - self.black) / (1.0 - self.black)
        return rgb

    def render(self, neg_cmy):
        return self.project(self.print_density(neg_cmy))

    def _balance(self, mid_cmy, target):
        from scipy.optimize import least_squares
        mid = np.asarray(mid_cmy, dtype=float)[None, :]

        black = self.black
        self.black = 0.0
        # equilibra antes do ponto de preto, com o alvo já compensado
        goal = target * (1.0 - black) + black

        def f(g):
            self.gain_log = g
            return np.log10(np.fmax(self.render(mid)[0], 1e-6)) - np.log10(goal)

        r = least_squares(f, np.zeros(3) + 0.5, xtol=1e-12, ftol=1e-12)
        self.gain_log = r.x
        self.black = black


# ---------------------------------------------------------------- saída de vídeo

def gamut_compress(rgb):
    """Compressão por distância (como no shader do app), protege o núcleo do gamut."""
    thr = np.array([0.80, 0.80, 0.85])
    s = np.array([0.2382612, 0.32198279, 0.21807608])
    ach = np.max(rgb, axis=-1, keepdims=True)
    safe = np.where(ach > 0, ach, 1.0)
    d = (ach - rgb) / safe
    x = np.fmax((d - thr) / s, 0.0)
    comp = thr + s * x / (1.0 + x ** 1.2) ** (1 / 1.2)
    d2 = np.where(d < thr, d, comp)
    out = ach - d2 * ach
    return np.where(ach > 0, out, 0.0)


def encode(rgb_lin):
    return np.clip(gamut_compress(rgb_lin), 0.0, 1.0) ** (1 / 2.4)


class BWNegative:
    """Negativo P&B pancromático (aproximação do Eastman Double-X 5222 revelado em D-96)."""

    def __init__(self, gamma=0.64, toe=0.28, mid_density=0.78, dmax=2.3, base=0.24):
        ill = illuminant("D55")
        # sensibilidade pancromática: sobe a partir de 380, plana no visível, cai depois de 640 nm
        rise = 1.0 / (1.0 + np.exp(-(WL - 395.0) / 8.0))
        fall = 1.0 / (1.0 + np.exp((WL - 655.0) / 12.0))
        sens = rise * fall * (1.0 + 0.25 * np.exp(-((WL - 450.0) / 40.0) ** 2))
        k = (BASIS_709 * ill[:, None]).T @ sens  # 3
        mid = (0.184 * ill) @ sens
        row = k / mid
        self.M709 = np.tile(row, (3, 1))
        self.M2020 = self.M709 @ M2020_TO_709
        self.logE = np.linspace(-3.0, 4.0, 256)
        x = self.logE
        # pé suave + reta + ombro, cinza médio (logE 0) na densidade mid_density
        def curve(x0):
            soft = toe * np.log1p(np.exp((x - x0) / toe))
            return dmax * np.tanh(gamma * soft / dmax)
        from scipy.optimize import brentq
        x0 = brentq(lambda v: np.interp(0.0, x, curve(v)) - mid_density, -3.0, 1.0)
        d = curve(x0)
        self.curve = d
        self.curves = np.stack([d, d, d], axis=1)
        self.base = base

    def exposure(self, rgb2020):
        return np.einsum("ij,...j->...i", self.M2020, rgb2020)

    def develop(self, logE_px):
        out = np.empty_like(logE_px)
        for c in range(3):
            out[..., c] = np.interp(logE_px[..., c], self.logE, self.curve)
        return out

    def spectral(self, d_cmy):
        # prata: densidade quase plana no espectro (levemente maior no azul)
        flat = 1.0 + 0.06 * (550.0 - WL) / 170.0
        return d_cmy.mean(axis=-1, keepdims=True) * flat + self.base


class Grade:
    """
    Marcação de laboratório / DI feita sobre o negativo, no espaço de exposição neutra equivalente
    (para cada camada, a exposição que um cinza precisaria para dar aquela densidade). Assim a saturação
    não mexe no neutro e os deslocamentos agem como luzes de cópia.

    Cor em coordenadas oponentes: a = R - G, b = (R + G)/2 - B. Ângulo 0 = amarelo, ~0.8 = pele,
    ~1.2 = vermelho, ~-1.1 = verde, ~-2.1 = ciano, ~-2.5 = céu, ~-2.9 = azul.
    tweaks: lista de (centro, largura, ganho de croma, rotação em rad, mudança de luminância em logE).
    """

    def __init__(self, neg, sat=1.0, tweaks=(), offset=(0.0, 0.0, 0.0), shadow_tint=(0.0, 0.0, 0.0),
                 high_tint=(0.0, 0.0, 0.0), contrast=1.0):
        self.contrast = contrast
        self.logE = neg.s.logE if hasattr(neg, "s") else neg.logE
        c = neg.curves
        self.curves = c + np.linspace(0, 1e-6, len(c))[:, None]
        self.sat = sat
        self.tweaks = tweaks
        self.offset = np.array(offset)
        self.shadow_tint = np.array(shadow_tint)
        self.high_tint = np.array(high_tint)

    def apply(self, D):
        e = np.empty_like(D)
        for k in range(3):
            e[..., k] = np.interp(D[..., k], self.curves[:, k], self.logE)
        m = e.mean(axis=-1)
        ch = e - m[..., None]
        m = m * self.contrast
        a = ch[..., 0] - ch[..., 1]
        b = 0.5 * (ch[..., 0] + ch[..., 1]) - ch[..., 2]
        r = np.hypot(a, b) * self.sat
        ang = np.arctan2(a, b)
        presence = np.clip(np.hypot(a, b) / 0.2, 0.0, 1.0)
        for (c0, wd, gain, rot, light) in self.tweaks:
            d = np.angle(np.exp(1j * (ang - c0)))
            w = np.exp(-(d / wd) ** 2) * presence
            r = r * (1.0 + (gain - 1.0) * w)
            ang = ang + rot * w
            m = m + light * w
        a = r * np.sin(ang)
        b = r * np.cos(ang)
        rg = b / 1.5
        ch = np.stack([(a + rg) / 2.0, (rg - a) / 2.0, -rg], axis=-1)
        ws = 1.0 / (1.0 + np.exp((m + 1.0) / 0.35))
        wh = 1.0 / (1.0 + np.exp(-(m - 0.8) / 0.35))
        e2 = m[..., None] + ch + self.offset + ws[..., None] * self.shadow_tint + wh[..., None] * self.high_tint
        out = np.empty_like(D)
        for k in range(3):
            out[..., k] = np.interp(e2[..., k], self.logE, self.curves[:, k])
        return out

"""Referência em numpy do que o shader faz (para calibrar grão, halation e nitidez)."""
import sys
import numpy as np
from scipy.ndimage import gaussian_filter, zoom
sys.path.insert(0, ".")
from model import Stock, Negative, BWNegative, PrintChain, encode
from gen_luts import LOOKS, MID

SELWYN = np.sqrt(np.pi) * 24.0  # raiz da área da abertura de 48 µm
GRAIN_K = 0.5                   # MTF da cópia/projeção sobre o grão do negativo


def make(look):
    neg = BWNegative() if look["neg"] == "bw" else Negative(Stock(look["neg"]), **look.get("negkw", {}))
    mid = neg.develop(np.log10(neg.exposure(np.full(3, 0.184))))
    chain = PrintChain(neg.spectral, mid, Stock("kodak_2383"), mid_target=MID, timing=look.get("timing", (0, 0, 0)))
    return neg, chain


def value_noise(h, w, cell_px, rng):
    if cell_px <= 1.0:
        return (rng.random((h, w)) + rng.random((h, w)) - 1.0) * np.sqrt(6.0)
    gh, gw = int(h / cell_px) + 3, int(w / cell_px) + 3
    lat = (rng.random((gh, gw)) - 0.5) * np.sqrt(12.0)
    up = zoom(lat, cell_px, order=1)[:h, :w]
    return up / 0.667


def run(img, look, frame_w_px, seed=0, grain=True, hal=True, soft=True):
    neg, chain = make(look)
    h, w, _ = img.shape
    p = look["frame"] * 1000.0 / frame_w_px  # µm por pixel
    lin = img.copy()
    if soft:
        s = look.get("softUm", 5.0) / p
        lin = np.stack([gaussian_filter(lin[..., c], s * (1.2 if c == 0 else 1.0)) for c in range(3)], -1)
    yy, xx = np.mgrid[0:h, 0:w]
    r2 = ((xx - w / 2) / (w / 2)) ** 2 * (w / h) ** 0 + ((yy - h / 2) / (w / 2)) ** 2
    lin = lin * (2.0 ** (-look.get("vignette", 0.25) * r2))[..., None]
    E = np.einsum("ij,...j->...i", neg.M2020, lin)
    if hal:
        a = np.array(look.get("hal", [0.015, 0.005, 0.0]))
        clip = 3.77
        boost = 1.0 + 3.0 * np.clip((lin.max(-1, keepdims=True) - 0.85 * clip) / (0.15 * clip), 0, 1)
        sb = 1.25 * 50.0 / p
        blur = np.stack([gaussian_filter((lin * boost)[..., c], sb) for c in range(3)], -1)
        Eh = np.einsum("ij,...j->...i", neg.M2020, blur)
        E = (E + a * Eh) / (1.0 + a)
    D = neg.develop(np.log10(np.fmax(E, 1e-6)))
    if grain:
        rng = np.random.default_rng(seed)
        g_eff = max(p, look["cell"])
        sig = look["grain"] / 1000.0 * np.array([0.85, 1.0, 1.35]) * SELWYN / g_eff * GRAIN_K
        if look.get("mono"):
            n = value_noise(h, w, g_eff / p, rng)[..., None] * np.ones(3)
            sig = np.full(3, look["grain"] / 1000.0 * SELWYN / g_eff * GRAIN_K)
        else:
            n = np.stack([value_noise(h, w, g_eff / p, rng) for _ in range(3)], -1)
        D = D + n * sig * np.sqrt(np.fmax(D, 0.02))
    out = encode(chain.render(D))
    asp = look.get("aspect", 0)
    if asp:
        fa = w / h
        if asp > fa:
            bh = int(round(h * (1 - fa / asp) / 2))
            out[:bh] = 0
            out[h - bh:] = 0
        else:
            bw = int(round(w * (1 - asp / fa) / 2))
            out[:, :bw] = 0
            out[:, w - bw:] = 0
    return out

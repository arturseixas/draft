"""Imita o shader do app a partir dos arquivos .flm (cor, grão, halation, bloom)."""
import sys, json, struct
import numpy as np
from scipy.interpolate import RegularGridInterpolator as RGI
from scipy.ndimage import gaussian_filter, zoom

def load(path):
    b = open(path, "rb").read()
    n = struct.unpack("<i", b[4:8])[0]
    h = json.loads(b[8:8 + n]); o = 8 + n
    N, P = h["negN"], h["prtN"]
    neg = np.frombuffer(b[o:o + N ** 3 * 6], np.float16).astype(float).reshape(N, N, N, 3); o += N ** 3 * 6
    prt = np.frombuffer(b[o:o + P ** 3 * 6], np.float16).astype(float).reshape(P, P, P, 3)
    g = np.linspace(h["negLo"], h["negHi"], N); p = np.linspace(h["prtLo"], h["prtHi"], P)
    h["fneg"] = RGI((g, g, g), neg); h["fprt"] = RGI((p, p, p), prt)
    return h

def noise(hh, ww, cell, rng):
    if cell <= 1.01:
        return (rng.random((hh, ww)) + rng.random((hh, ww)) - 1.0) * np.sqrt(6)
    lat = (rng.random((int(hh / cell) + 3, int(ww / cell) + 3)) - 0.5) * np.sqrt(12)
    return zoom(lat, cell, order=1)[:hh, :ww] / 0.667

def run(img, h, frame_w_px=None, seed=0, grain=True, hal=True, bloom=True, matte=False):
    H, W, _ = img.shape
    fw = frame_w_px or W
    px = h["frameMm"] * 1000 / fw
    M = np.array(h["M"]).reshape(3, 3)
    lin = np.fmax(img, 0)
    s = h["softUm"] / px
    if s > 0.25:
        lin = np.stack([gaussian_filter(lin[..., c], s * (1.2 if c == 0 else 1.0)) for c in range(3)], -1)
    E = lin @ M.T
    src = None
    if hal or bloom:
        pk = lin.max(-1, keepdims=True)
        boost = 1.0 + 15.0 * np.clip((pk - 0.85 * 3.77) / (0.15 * 3.77), 0, 1) ** 2
        src = lin * boost
    if bloom and h.get("bloom", 0) > 0:
        sb = h["bloomFrac"] * fw
        b = np.stack([gaussian_filter(src[..., c], (sb, sb * h.get("squeeze", 1.0))) for c in range(3)], -1)
        k = h["bloom"]
        E = (E + k * (b @ M.T)) / (1 + k)
    if hal:
        a = np.array(h["hal"])
        sh = 1.25 * h["halUm"] / px
        b = np.stack([gaussian_filter(src[..., c], (sh / h.get("squeeze", 1.0), sh)) for c in range(3)], -1)
        E = (E + a * (b @ M.T)) / (1 + a)
    le = np.clip(np.log10(np.fmax(E, 1e-6)), h["negLo"], h["negHi"])
    D = h["fneg"](le[..., ::-1].reshape(-1, 3)).reshape(H, W, 3)
    if grain:
        rng = np.random.default_rng(seed)
        py = px * h.get("squeeze", 1.0)
        gx, gy = max(px, h["cellUm"]), max(py, h["cellUm"])
        base = np.array(h["grain"]) / 1000 * 42.54 / np.sqrt(gx * gy) * 0.5
        cell = gx / px
        sh_ = noise(H, W, cell, rng)
        if h["mono"]:
            n = np.repeat(sh_[..., None], 3, -1)
            curve = np.sqrt(np.fmax(D, 0.02))
        else:
            n = np.stack([noise(H, W, cell, rng) for _ in range(3)], -1) * 0.85 + sh_[..., None] * 0.53
            curve = 1.0 + h["grainToe"] * np.exp(-np.fmax(D, 0) / 0.3)
        D = D + n * base * curve
    D = np.clip(D, h["prtLo"], h["prtHi"])
    out = h["fprt"](D[..., ::-1].reshape(-1, 3)).reshape(H, W, 3)
    return out

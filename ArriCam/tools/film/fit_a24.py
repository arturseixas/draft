import sys, numpy as np, imageio.v3 as iio
sys.path.insert(0, "."); sys.path.insert(0, "/home/claude/a24")
from model import *
from stats import stats
from PIL import Image

TARGET = dict(p10=0.029, p50=0.150, p90=0.431, p99=0.614, C=10.93, sh_a=-1.29, sh_b=3.62,
              mid_a=-5.0, mid_b=17.6, hi_a=-8.35, hi_b=30.35)
SRC = dict(p10=0.072, p50=0.278, p90=0.739, p99=0.957, C=14.24, sh_a=-0.54, sh_b=-1.68,
           mid_a=-2.35, mid_b=7.44, hi_a=-3.39, hi_b=10.73)
M709_2020 = colour.matrix_RGB_to_RGB(colour.RGB_COLOURSPACES["ITU-R BT.709"], colour.RGB_COLOURSPACES["ITU-R BT.2020"])

stills = []
for f in ["90cfe2c4", "4f4dade8", "ed832346"]:
    im = Image.open(f"/home/claude/a24/stills/{f}-image.png").convert("RGB")
    im = im.resize((360, int(360 * im.height / im.width)))
    c = np.asarray(im).astype(float) / 255.0
    lin = c ** 2.4 * 1.4   # cena aproximada: cinza 18% perto de 0.45 de código
    stills.append(lin @ M709_2020.T)

NEG = Negative(Stock("kodak_vision3_500t"))
MID = NEG.develop(np.log10(NEG.exposure(np.full(3, 0.184))))
DS = [NEG.develop(np.log10(np.fmax(NEG.exposure(s), 1e-6))) for s in stills]

def build(x):
    mid, white, sat, ma, mb, ha, hb, sa, sb, con, blk = x
    # tons em coordenadas oponentes -> exposição por camada (R, G, B)
    def tint(a, b):
        rg = b / 1.5
        return [(a + rg) / 2, (rg - a) / 2, -rg]
    g = Grade(NEG, sat=sat, offset=tint(ma, mb), high_tint=tint(ha, hb), shadow_tint=tint(sa, sb), contrast=con)
    pc = PrintChain(NEG.spectral, MID, Stock("kodak_2383"), mid_target=mid, white=white, flare=0.0005, black=blk)
    return g, pc

def evaluate(x):
    g, pc = build(x)
    res = []
    for D in DS:
        out = encode(pc.render(g.apply(D)))
        res.append(stats((out * 255).astype(np.uint8)))
    return {k: np.nanmedian([r[k] for r in res]) for k in TARGET}

if __name__ == "__main__":
    from scipy.optimize import least_squares
    keys = list(TARGET)
    scale = dict(p10=0.01, p50=0.02, p90=0.03, p99=0.03, C=1.5, sh_a=1.5, sh_b=1.5, mid_a=2, mid_b=2, hi_a=2, hi_b=2)
    # o alvo é o deslocamento vídeo - stills aplicado ao resultado do look neutro nas stills
    base = evaluate([0.11, 1.0, 1.0, 0, 0, 0, 0, 0, 0, 1.0, 0.0])
    goal = {k: base[k] + (TARGET[k] - SRC[k]) if k.endswith(("_a", "_b")) else
            (base[k] * TARGET[k] / SRC[k]) for k in keys}
    print("base", {k: round(v, 3) for k, v in base.items()})
    print("goal", {k: round(v, 3) for k, v in goal.items()})
    def f(x):
        e = evaluate(x)
        return [(e[k] - goal[k]) / scale[k] for k in keys]
    x0 = [0.02, 0.6, 0.62, -0.07, 0.25, -0.25, 0.5, 0.02, 0.17, 0.92, 0.002]
    lb = [0.01, 0.3, 0.3, -0.3, -0.3, -0.4, -0.4, -0.3, -0.3, 0.8, 0.0]
    ub = [0.15, 1.0, 1.5, 0.3, 0.4, 0.4, 0.6, 0.3, 0.3, 1.6, 0.02]
    r = least_squares(f, x0, bounds=(lb, ub), diff_step=0.02, max_nfev=60)
    print("x", np.round(r.x, 4).tolist())
    e = evaluate(r.x)
    for k in keys: print(f"{k:6s} got {e[k]:7.3f} goal {goal[k]:7.3f}")

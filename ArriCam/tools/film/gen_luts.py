"""Gera os arquivos .flm (cabeçalho JSON + LUT do negativo + LUT da cópia) para app/src/main/assets/film."""
import json
import os
import struct
import sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from model import Stock, Negative, BWNegative, PrintChain, encode

NEG_N = 33
PRT_N = 49
NEG_LO, NEG_HI = -3.5, 2.5
PRT_LO, PRT_HI = -0.1, 2.5
MID = 0.11   # cinza 18% -> 0.40 em gamma 2.4

# Formatos: largura da área de imagem no negativo (mm)
S35 = 24.89      # 35 mm 4-perf, abertura cheia
ACADEMY = 22.0   # 35 mm Academy 1.37
ANAMORPHIC = 21.95  # 35 mm anamórfico 2x (largura no negativo)
S16 = 12.52
IMAX = 70.41     # 65 mm 15-perf

LOOKS = [
    dict(id="k250d", name="250D", title="Kodak 250D · 35 mm",
         detail="Vision3 250D 5207, 35 mm, cópia Vision 2383",
         neg="kodak_vision3_250d", frame=S35, aspect=0, grain=7.0, cell=4.0),
    dict(id="k500t", name="500T", title="Kodak 500T · 35 mm",
         detail="Vision3 500T 5219, 35 mm, cópia Vision 2383",
         neg="kodak_vision3_500t", frame=S35, aspect=0, grain=9.0, cell=5.0),
    dict(id="s16", name="16 MM", title="Super 16 · 500T",
         detail="Vision3 500T 7219, Super 16, ampliado para cópia 35 mm 2383",
         neg="kodak_vision3_500t", frame=S16, aspect=0, grain=9.0, cell=5.0),
    dict(id="nolan", name="NOLAN", title="Nolan · IMAX 65 mm",
         detail="IMAX 15-perf 65 mm, Vision3 250D 5207, cópia 70 mm 2383, 1.43:1 (Oppenheimer, Dunkirk)",
         neg="kodak_vision3_250d", frame=IMAX, aspect=1.43, grain=7.0, cell=4.0, vignette=0.35),
    dict(id="nolanbw", name="NOLAN P&B", title="Nolan · IMAX P&B",
         detail="IMAX 65 mm Double-X 5222 copiado em 2383, 1.43:1 (Oppenheimer). Curva do 5222 aproximada.",
         neg="bw", frame=IMAX, aspect=1.43, grain=12.0, cell=6.0, mono=True, hal=[0.02, 0.02, 0.02],
         vignette=0.35),
    dict(id="wes", name="WES", title="Wes Anderson · 35 mm",
         detail="Vision3 200T 5213, 35 mm Academy 1.37:1, cópia 2383, marcação quente (Grand Budapest Hotel)",
         neg="kodak_vision3_200t", frame=ACADEMY, aspect=1.37, grain=7.0, cell=4.5,
         timing=[-0.045, -0.005, 0.05]),
    dict(id="kubrick", name="KUBRICK", title="Kubrick · 35 mm",
         detail="Eastman 100T 5247, 35 mm, 1.85:1 (O Iluminado). Curva do 5247 aproximada a partir do 200T.",
         neg="kodak_vision3_200t", negkw=dict(gamma=1.14, shoulder=1.15, sat_couplers=1.3),
         frame=S35, aspect=1.85, grain=11.0, cell=6.0, hal=[0.03, 0.01, 0.0],
         timing=[-0.02, 0.0, 0.02], vignette=0.3),
    dict(id="tarantino", name="TARANTINO", title="Tarantino · 35 mm anamórfico",
         detail="Vision3 250D 5207, 35 mm anamórfico 2x, 2.39:1, cópia 2383",
         neg="kodak_vision3_250d", frame=ANAMORPHIC, aspect=2.39, squeeze=2.0, grain=7.0, cell=4.0,
         timing=[-0.025, 0.0, 0.025], vignette=0.35),
]


def half(a):
    return np.asarray(a, dtype=np.float16).tobytes()


def build(look, out_dir):
    if look["neg"] == "bw":
        neg = BWNegative()
    else:
        neg = Negative(Stock(look["neg"]), **look.get("negkw", {}))
    mid = neg.develop(np.log10(neg.exposure(np.full(3, 0.184))))
    chain = PrintChain(neg.spectral, mid, Stock(look.get("print", "kodak_2383")), mid_target=MID,
                       timing=look.get("timing", (0, 0, 0)))

    g = np.linspace(NEG_LO, NEG_HI, NEG_N)
    # ordem do .cube / glTexImage3D: r varia mais rápido
    b, gg, r = np.meshgrid(g, g, g, indexing="ij")
    E = np.stack([r, gg, b], axis=-1)
    D = neg.develop(E).reshape(-1, 3)

    p = np.linspace(PRT_LO, PRT_HI, PRT_N)
    b, gg, r = np.meshgrid(p, p, p, indexing="ij")
    Dn = np.stack([r, gg, b], axis=-1)
    out = encode(chain.render(Dn)).reshape(-1, 3)

    header = dict(
        id=look["id"], name=look["name"], title=look["title"], detail=look["detail"],
        negN=NEG_N, prtN=PRT_N, negLo=NEG_LO, negHi=NEG_HI, prtLo=PRT_LO, prtHi=PRT_HI,
        M=[float(v) for v in neg.M2020.reshape(-1)],
        frameMm=look["frame"], aspect=look.get("aspect", 0), squeeze=look.get("squeeze", 1.0),
        grain=look["grain"], grainRgb=[0.85, 1.0, 1.35] if not look.get("mono") else [1.0, 1.0, 1.0],
        cellUm=look["cell"], mono=bool(look.get("mono", False)),
        hal=look.get("hal", [0.015, 0.005, 0.0]), halUm=50.0,
        softUm=5.0, weaveUm=7.0, flicker=0.005, vignette=look.get("vignette", 0.25),
        midDensity=[float(v) for v in mid],
    )
    hb = json.dumps(header, ensure_ascii=False).encode("utf-8")
    path = os.path.join(out_dir, look["id"] + ".flm")
    with open(path, "wb") as f:
        f.write(b"FLM1")
        f.write(struct.pack("<i", len(hb)))
        f.write(hb)
        f.write(half(D))
        f.write(half(out))
    return path, header


if __name__ == "__main__":
    out_dir = sys.argv[1]
    os.makedirs(out_dir, exist_ok=True)
    for lk in LOOKS:
        path, h = build(lk, out_dir)
        print(path, os.path.getsize(path), "mid", np.round(h["midDensity"], 3))

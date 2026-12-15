"""Gera os arquivos .flm (cabeçalho JSON + LUT do negativo + LUT da cópia) para app/src/main/assets/film."""
import json
import os
import struct
import sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from model import Stock, Negative, BWNegative, PrintChain, Grade, encode

NEG_N = 33
PRT_N = 49
NEG_LO, NEG_HI = -3.5, 2.5
PRT_LO, PRT_HI = -0.1, 2.5
MID = 0.11


def tint(a, b):
    """Tom em coordenadas oponentes (a = R - G, b = amarelo) -> deslocamento de exposição por camada."""
    rg = b / 1.5
    return [(a + rg) / 2, (rg - a) / 2, -rg]   # cinza 18% -> 0.40 em gamma 2.4

# Formatos: largura da área de imagem no negativo (mm)
S35 = 24.89      # 35 mm 4-perf, abertura cheia
ACADEMY = 22.0   # 35 mm Academy 1.37
ANAMORPHIC = 21.95  # 35 mm anamórfico 2x (largura no negativo)
S16 = 12.52
IMAX = 70.41     # 65 mm 15-perf

# Granularidade RMS difusa por camada (R, G, B), ×1000, abertura de 48 µm, trecho reto da curva,
# lida das fichas técnicas Kodak (H-1-5207, H-1-5219, H-1-5213); Double-X 5222: 14 (visual, D = 1.0).
G250D = [5.0, 6.5, 13.0]
G500T = [6.0, 7.5, 20.0]
G200T = [5.0, 6.0, 11.0]
G5247 = [8.0, 10.0, 18.0]        # estimado: estoque de 1974, mais granulado que o Vision3
G500T_PUSH = [7.8, 9.8, 26.0]    # 5219 puxado 1 stop (+30%)

# Pele 0.8, vermelho 1.18, amarelo 0.12, amarelo-verde -0.25, verde -1.1, ciano -2.1, céu -2.5, azul -2.9
LOOKS = [
    dict(id="k250d", name="250D", title="Kodak 250D · 35 mm", balance="D",
         detail="Vision3 250D 5207, 35 mm, cópia Vision 2383. Balanceado para luz do dia (5500 K).",
         neg="kodak_vision3_250d", frame=S35, aspect=0, grain=G250D, cell=4.0, bloom=0.008),
    dict(id="k500t", name="500T", title="Kodak 500T · 35 mm", balance="T",
         detail="Vision3 500T 5219, 35 mm, cópia Vision 2383. Balanceado para tungstênio (3200 K): de dia, use o filtro 85.",
         neg="kodak_vision3_500t", frame=S35, aspect=0, grain=G500T, cell=5.0, bloom=0.008),
    dict(id="s16", name="16 MM", title="Super 16 · 500T", balance="T",
         detail="Vision3 500T 7219, Super 16 ampliado para cópia 35 mm 2383. Tungstênio (3200 K).",
         neg="kodak_vision3_500t", frame=S16, aspect=0, grain=G500T, cell=5.0, bloom=0.012),
    dict(id="nolan", name="NOLAN", title="Nolan · IMAX 65 mm", balance="D",
         detail="IMAX 15-perf 65 mm, Vision3 250D 5207, finalização fotoquímica na FotoKem, cópia 70 mm 2383, 1.43:1 (Oppenheimer, Dunkirk).",
         neg="kodak_vision3_250d", frame=IMAX, aspect=1.43, grain=G250D, cell=4.0, vignette=0.35, bloom=0.006),
    dict(id="nolanbw", name="NOLAN P&B", title="Nolan · IMAX P&B", balance="D",
         detail="IMAX 65 mm Double-X 5222 (gama 0,65, RMS 14) copiado em filme colorido 2383, 1.43:1 (Oppenheimer). Curva do 5222 modelada.",
         neg="bw", frame=IMAX, aspect=1.43, grain=[14.0, 14.0, 14.0], cell=6.0, mono=True, hal=[0.02, 0.02, 0.02],
         vignette=0.35, bloom=0.006),
    dict(id="wes", name="WES 1930", title="Wes Anderson · 1930", balance="T",
         detail="Vision3 200T 5213, 35 mm Academy 1.37:1, cópia 2383. Partes de 1930 do Grand Budapest Hotel: desbotado e pastel, inspirado nos fotocromos (colorista Jill Bogdanowicz).",
         neg="kodak_vision3_200t", frame=ACADEMY, aspect=1.37, grain=G200T, cell=4.5, bloom=0.012,
         timing=[-0.035, 0.012, 0.045], flash=0.018,
         grade=dict(sat=0.72, tweaks=[(2.2, 0.6, 1.25, 0.0, 0.05), (0.8, 0.35, 1.05, 0.0, 0.03)])),
    dict(id="wes60", name="WES 1960", title="Wes Anderson · 1960", balance="T",
         detail="Vision3 200T 5213, 35 mm anamórfico 2.39:1, cópia 2383. Partes de 1960 do Grand Budapest Hotel: quente, amarelo e verde realçados, bem saturado.",
         neg="kodak_vision3_200t", frame=ANAMORPHIC, aspect=2.39, squeeze=2.0, grain=G200T, cell=4.5, bloom=0.012,
         timing=[-0.05, -0.005, 0.06],
         grade=dict(sat=1.18, tweaks=[(-0.45, 0.6, 1.35, 0.0, 0.03), (0.8, 0.35, 1.05, 0.0, 0.0)])),
    dict(id="kubrick", name="KUBRICK", title="Kubrick · 35 mm", balance="T",
         detail="Eastman 100T 5247 II, 35 mm, 1.85:1 (O Iluminado). Vermelhos fortes, verdes frios e escuros, céu claro, contraste alto, uns 8 stops de latitude. Curva aproximada a partir do 200T.",
         neg="kodak_vision3_200t", negkw=dict(gamma=1.15, shoulder=0.75, sat_couplers=1.15, toe_at=-0.9, toe_k=1.5),
         frame=S35, aspect=1.85, grain=G5247, cell=6.0, hal=[0.03, 0.01, 0.0], bloom=0.016,
         timing=[-0.02, 0.0, 0.02], vignette=0.3,
         grade=dict(tweaks=[(1.18, 0.45, 1.3, 0.0, 0.0), (0.8, 0.3, 0.85, 0.06, -0.03),
                            (-1.0, 0.5, 1.1, -0.45, -0.12), (-2.5, 0.45, 0.75, -0.25, 0.15)])),
    dict(id="tarantino", name="TARANTINO", title="Tarantino · 35 mm anamórfico", balance="T",
         detail="Vision3 500T 5219 puxado, Panavision anamórfico 2.39:1, look de Technicolor IB: cor cheia, pele mais funda, toque de azul nas sombras (Era Uma Vez em Hollywood).",
         neg="kodak_vision3_500t", negkw=dict(gamma=1.1), frame=ANAMORPHIC, aspect=2.39, squeeze=2.0,
         grain=G500T_PUSH, cell=5.5, timing=[-0.02, 0.0, 0.02], vignette=0.35, bloom=0.012,
         grade=dict(sat=1.22, tweaks=[(1.18, 0.45, 1.15, 0.0, 0.0), (0.8, 0.35, 1.12, 0.04, -0.06)],
                    shadow_tint=[-0.03, 0.0, 0.05])),
    # Ajustado pelas estatísticas do trailer do Pixels refeito "como se fosse da A24" contra as stills originais:
    # meio 1,6 stop mais escuro, altas luzes param em ~0,6, pretos esmagados, saturação ×0,6,
    # tom creme/oliva que cresce com o brilho. Branco automático (o look já traz a cor).
    dict(id="a24", name="A24", title="A24 · 35 mm 4:3", balance="A",
         detail="Vision3 500T 5219, 35 mm 4:3, cópia 2383 com correção escura: meios-tons baixos, altas luzes contidas, "
                "pretos fundos, pouca saturação e altas luzes creme-oliva. Calibrado no Pixels refeito como filme da A24.",
         neg="kodak_vision3_500t", frame=S35, aspect=1.33, grain=G500T, cell=5.0, vignette=0.6, bloom=0.015,
         mid=0.0171, white=0.679, black=0.0005, flare=0.0005,
         grade=dict(sat=0.568, offset=tint(-0.0674, 0.2631), high_tint=tint(-0.3163, 0.5287),
                    shadow_tint=tint(0.0978, 0.0476), contrast=0.839)),
]


def half(a):
    return np.asarray(a, dtype=np.float16).tobytes()


def build(look, out_dir):
    if look["neg"] == "bw":
        neg = BWNegative()
    else:
        neg = Negative(Stock(look["neg"]), **look.get("negkw", {}))
    mid = neg.develop(np.log10(neg.exposure(np.full(3, 0.184))))
    chain = PrintChain(neg.spectral, mid, Stock(look.get("print", "kodak_2383")), mid_target=look.get("mid", MID),
                       timing=look.get("timing", (0, 0, 0)), flash=look.get("flash", 0.0),
                       white=look.get("white", 1.0), black=look.get("black", 0.0), flare=look.get("flare", 0.0015))
    grade = Grade(neg, **look["grade"]) if "grade" in look else None

    g = np.linspace(NEG_LO, NEG_HI, NEG_N)
    # ordem do .cube / glTexImage3D: r varia mais rápido
    b, gg, r = np.meshgrid(g, g, g, indexing="ij")
    E = np.stack([r, gg, b], axis=-1)
    D = neg.develop(E)
    if grade is not None:
        D = grade.apply(D)
    D = D.reshape(-1, 3)

    p = np.linspace(PRT_LO, PRT_HI, PRT_N)
    b, gg, r = np.meshgrid(p, p, p, indexing="ij")
    Dn = np.stack([r, gg, b], axis=-1)
    out = encode(chain.render(Dn)).reshape(-1, 3)

    header = dict(
        id=look["id"], name=look["name"], title=look["title"], detail=look["detail"],
        negN=NEG_N, prtN=PRT_N, negLo=NEG_LO, negHi=NEG_HI, prtLo=PRT_LO, prtHi=PRT_HI,
        M=[float(v) for v in neg.M2020.reshape(-1)],
        frameMm=look["frame"], aspect=look.get("aspect", 0), squeeze=look.get("squeeze", 1.0),
        grain=look["grain"], cellUm=look["cell"], mono=bool(look.get("mono", False)),
        grainToe=0.0 if look.get("mono") else 0.6, balance=look["balance"],
        hal=look.get("hal", [0.02, 0.006, 0.0]), halUm=50.0,
        bloom=look.get("bloom", 0.008), bloomFrac=0.025,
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

import sys
sys.path.insert(0, ".")
import numpy as np, colour
from model import *
from render import chart

NAMES = {1: "pele", 2: "céu", 3: "folha", 10: "amar-verde", 12: "azul", 13: "verde", 14: "vermelho", 15: "amarelo", 17: "ciano"}

def lab_of(enc):
    lin = np.clip(enc, 0, 1) ** 2.4
    xyz = lin @ colour.RGB_COLOURSPACES["ITU-R BT.709"].matrix_RGB_to_XYZ.T
    return colour.XYZ_to_Lab(xyz, colour.xy_to_xyY(colour.XYZ_to_xy(D65_XYZ))[:2])

def run(negobj, timing=(0, 0, 0), grade=None, flash=0.0, mid=0.11):
    m = negobj.develop(np.log10(negobj.exposure(np.full(3, 0.184))))
    pc = PrintChain(negobj.spectral, m, Stock("kodak_2383"), mid_target=mid, timing=timing, flash=flash)
    c = chart()
    D = negobj.develop(np.log10(np.fmax(negobj.exposure(c), 1e-6)))
    if grade is not None:
        D = grade.apply(D)
    return encode(pc.render(D))

def report(label, enc):
    lab = lab_of(enc)
    out = []
    for i, n in NAMES.items():
        L, a, b = lab[i]
        out.append(f"{n} L{L:4.0f} C{np.hypot(a,b):4.0f} h{np.degrees(np.arctan2(b,a))%360:4.0f}")
    print(f"{label:10s} | " + " | ".join(out))

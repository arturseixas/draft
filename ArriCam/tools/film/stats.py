import imageio.v3 as iio, numpy as np, colour, sys
WP = colour.CCS_ILLUMINANTS["CIE 1931 2 Degree Standard Observer"]["D65"]
M = colour.RGB_COLOURSPACES["ITU-R BT.709"].matrix_RGB_to_XYZ
def stats(img):
    x = img[..., :3].astype(float) / 255.0
    lin = x ** 2.4
    Y = lin @ np.array([0.2126, 0.7152, 0.0722])
    lab = colour.XYZ_to_Lab(lin @ M.T, WP)
    L = lab[..., 0]; C = np.hypot(lab[..., 1], lab[..., 2])
    code = x @ np.array([0.2126, 0.7152, 0.0722])
    out = dict(p1=np.percentile(code, 1), p10=np.percentile(code, 10), p50=np.percentile(code, 50),
               p90=np.percentile(code, 90), p99=np.percentile(code, 99), C=C.mean())
    for name, lo, hi in [("sh", 0, 25), ("mid", 25, 60), ("hi", 60, 101)]:
        m = (L >= lo) & (L < hi)
        if m.sum() > 500:
            out[name + "_a"] = lab[..., 1][m].mean(); out[name + "_b"] = lab[..., 2][m].mean()
            out[name + "_C"] = C[m].mean()
        else:
            out[name + "_a"] = out[name + "_b"] = out[name + "_C"] = np.nan
    # grão: desvio do passa-alta em áreas lisas
    g = code
    hp = g[1:-1, 1:-1] - 0.25 * (g[:-2, 1:-1] + g[2:, 1:-1] + g[1:-1, :-2] + g[1:-1, 2:])
    grad = np.abs(g[1:-1, 2:] - g[1:-1, :-2]) + np.abs(g[2:, 1:-1] - g[:-2, 1:-1])
    flat = grad < np.percentile(grad, 30)
    out["noise"] = hp[flat].std()
    return out
if __name__ == "__main__":
    import glob
    rows = []
    for f in sorted(glob.glob(sys.argv[1])):
        im = iio.imread(f)
        s = stats(im)
        if s["p50"] < 0.03 or s["p99"] < 0.1:
            continue
        rows.append(s)
    keys = rows[0].keys()
    print(len(rows), "frames")
    for k in keys:
        v = np.array([r[k] for r in rows], float)
        print(f"{k:7s} median {np.nanmedian(v):7.3f}  p25 {np.nanpercentile(v,25):7.3f}  p75 {np.nanpercentile(v,75):7.3f}")

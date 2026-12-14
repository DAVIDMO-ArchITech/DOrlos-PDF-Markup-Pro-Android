"""Draws the Android launcher icons and the Play Store icon: a white feather on a bold red tile
(the same drawing as the Windows app). Needs Pillow.

Writes:
  app/src/main/res/mipmap-*/ic_launcher.png, ic_launcher_round.png      (legacy icons)
  app/src/main/res/mipmap-*/ic_launcher_foreground.png                 (adaptive icon foreground)
  app/src/main/res/drawable/ic_launcher_background.xml is hand-written  (the red gradient)
  docs/images/icon.png (256), store/icon-512.png (Play Store)
"""
import math, os
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = 1024
TOP, BOTTOM = (248, 72, 80), (178, 16, 34)


def gradient(size):
    g = Image.new("RGB", (size, size))
    px = g.load()
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2 * size)
            px[x, y] = tuple(int(TOP[i] + (BOTTOM[i] - TOP[i]) * t) for i in range(3))
    return g


def bez(p0, p1, p2, t):
    a = (1 - t) ** 2; b = 2 * (1 - t) * t; c = t * t
    return (a * p0[0] + b * p1[0] + c * p2[0], a * p0[1] + b * p1[1] + c * p2[1])


def feather_mask():
    m = Image.new("L", (S, S), 0)
    d = ImageDraw.Draw(m)
    p0, p1, p2 = (245, 845), (400, 470), (815, 175)
    n = 200
    spine = [bez(p0, p1, p2, i / n) for i in range(n + 1)]

    def normal(i):
        a = spine[max(0, i - 1)]; b = spine[min(n, i + 1)]
        dx, dy = b[0] - a[0], b[1] - a[1]; l = math.hypot(dx, dy)
        return (-dy / l, dx / l)

    start = int(n * 0.24)
    left, right = [], []
    for i in range(start, n + 1):
        t = (i - start) / (n - start)
        w = math.sin(math.pi * min(1, t ** 0.75)) * 165 * (1 - 0.15 * t)
        nx, ny = normal(i)
        x, y = spine[i]
        left.append((x + nx * w * 1.05, y + ny * w * 1.05))
        right.append((x - nx * w * 0.9, y - ny * w * 0.9))
    d.polygon(left + right[::-1], fill=255)
    d.line(spine[: start + 4], fill=255, width=38, joint="curve")
    d.ellipse((p0[0] - 19, p0[1] - 19, p0[0] + 19, p0[1] + 19), fill=255)
    for pts, fracs in ((left, (0.30, 0.55)), (right, (0.42, 0.68))):
        for f in fracs:
            k = int(f * (len(pts) - 1))
            ex, ey = pts[k]
            sx, sy = spine[start + k]
            ux, uy = ex - sx, ey - sy
            tip = (sx + ux * 0.35, sy + uy * 0.35)
            j = min(len(pts) - 1, k + 12)
            d.polygon([(ex + ux * 0.2, ey + uy * 0.2), tip, pts[j]], fill=0)
    d.line(spine[start + 6: n - 14], fill=0, width=14, joint="curve")
    return m


def feather_layer(scale=1.0):
    """The white feather with its soft shadow, on transparent, S×S. scale < 1 shrinks it about the centre."""
    m = feather_mask()
    if scale != 1.0:
        k = int(S * scale)
        small = m.resize((k, k), Image.LANCZOS)
        m = Image.new("L", (S, S), 0)
        m.paste(small, ((S - k) // 2, (S - k) // 2))
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    shadow = Image.new("RGBA", (S, S), (90, 0, 10, 0))
    shadow.putalpha(m.point(lambda a: int(a * 0.35)).filter(ImageFilter.GaussianBlur(18 * scale)))
    out.alpha_composite(shadow, (int(10 * scale), int(16 * scale)))
    white = Image.new("RGBA", (S, S), (255, 255, 255, 0))
    white.putalpha(m)
    out.alpha_composite(white)
    return out


def tile(shape):
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    mask = Image.new("L", (S, S), 0)
    d = ImageDraw.Draw(mask)
    if shape == "round": d.ellipse((24, 24, S - 24, S - 24), fill=255)
    elif shape == "square": d.rectangle((0, 0, S, S), fill=255)
    else: d.rounded_rectangle((40, 40, S - 40, S - 40), radius=220, fill=255)
    img.paste(gradient(S), (0, 0), mask)
    img.alpha_composite(feather_layer(0.9 if shape == "round" else 1.0))
    return img


DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
res = os.path.join(ROOT, "app", "src", "main", "res")
legacy, rnd = tile("rounded"), tile("round")
# adaptive foreground: 108 dp canvas, content kept inside the central 66 dp safe zone
fg = feather_layer(0.56)
for name, k in DENS.items():
    d = os.path.join(res, f"mipmap-{name}")
    os.makedirs(d, exist_ok=True)
    legacy.resize((int(48 * k), int(48 * k)), Image.LANCZOS).save(os.path.join(d, "ic_launcher.png"))
    rnd.resize((int(48 * k), int(48 * k)), Image.LANCZOS).save(os.path.join(d, "ic_launcher_round.png"))
    fg.resize((int(108 * k), int(108 * k)), Image.LANCZOS).save(os.path.join(d, "ic_launcher_foreground.png"))
os.makedirs(os.path.join(ROOT, "docs", "images"), exist_ok=True)
os.makedirs(os.path.join(ROOT, "store"), exist_ok=True)
legacy.resize((256, 256), Image.LANCZOS).save(os.path.join(ROOT, "docs", "images", "icon.png"))
tile("square").resize((512, 512), Image.LANCZOS).convert("RGB").save(os.path.join(ROOT, "store", "icon-512.png"))
print("icons written")

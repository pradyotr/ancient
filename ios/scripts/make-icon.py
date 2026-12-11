"""Generates the app icon: Madame Scrio's orb on a red background, with the Dota 2 logo painted around
the orb's surface in the orb's blue.

Input is scripts/icon-source.png (the earlier icon: the orb over the Dota logo). The logo is rebuilt from it
(the orb hid its middle) and wrapped onto the sphere. Writes the iOS AppIcon.png (1024x1024 RGB) and the
Android launcher icons. Needs Pillow and numpy.
It gets the same 3D treatment as the Zirbam icon: a background lit from the top left, a soft drop shadow
under the orb, the orb shaded like a sphere lit from the top left, and a bevelled rim (light top-left, dark
bottom-right) with a faint top gloss.

Usage, from the repo root: python ios/scripts/make-icon.py
       python ios/scripts/make-icon.py preview <out-dir>   # icon + home-screen preview sheet, app untouched
"""
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

SRC = "ios/scripts/icon-source.png"
OUT = "ios/App/Assets.xcassets/AppIcon.appiconset/AppIcon.png"
ANDROID = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
PAINT_ALPHA = 0.6  # how opaque the painted logo is
PAINT = np.array([80, 130, 230], float)  # the orb's deep blue

N = 1024
CX, CY, R0 = 511.0, 511.0, 299.0  # orb in the source image
LOGO_RED = np.array([121, 23, 26], float)  # median of the logo in the source
BG = np.array([150, 30, 34], float)  # a little brighter

src = Image.open(SRC).convert("RGB")
a = np.asarray(src).astype(float)
yy, xx = np.mgrid[:N, :N].astype(float)
dist = np.hypot(xx - CX, yy - CY)

# ---------- 1. Rebuild the full logo (part of it is under the orb) ----------
r, g, b = a[..., 0], a[..., 1], a[..., 2]
red = (r > 70) & (r > 2 * g) & (r > 2 * b)
red_img = Image.fromarray((red * 255).astype(np.uint8)).filter(ImageFilter.MedianFilter(9))
red = np.asarray(red_img) > 127

# Outer shape: the torn square, filled (the orb area is inside it).
outer = Image.fromarray((red * 255).astype(np.uint8))
ImageDraw.floodfill(outer, (0, 0), 128)
outer = np.asarray(outer) != 128  # everything not reachable from the corner

hidden = dist < 335  # orb and its glow
dark = outer & ~red & ~hidden


def hull_mask(points):
    from PIL import Image as I
    pts = np.array(points)
    # Monotone chain convex hull.
    pts = sorted(map(tuple, pts))
    def half(ps):
        h = []
        for p in ps:
            while len(h) >= 2 and (h[-1][0] - h[-2][0]) * (p[1] - h[-2][1]) - (h[-1][1] - h[-2][1]) * (p[0] - h[-2][0]) <= 0:
                h.pop()
            h.append(p)
        return h
    hull = half(pts)[:-1] + half(pts[::-1])[:-1]
    m = I.new("L", (N, N), 0)
    ImageDraw.Draw(m).polygon(hull, fill=255)
    return np.asarray(m) > 127


def piece(x0, x1, y0, y1):
    ys, xs = np.where(dark[y0:y1, x0:x1])
    return np.stack([xs + x0, ys + y0], 1)[::7]


tl = piece(100, 400, 150, 420)
tr = piece(600, 900, 150, 450)
bl = piece(100, 420, 560, 900)
br = piece(600, 920, 560, 900)
cut = hull_mask(np.concatenate([tl, br])) | hull_mask(tr) | hull_mask(bl)
logo_alpha = (outer & ~cut).astype(float)
logo_alpha = np.asarray(Image.fromarray((logo_alpha * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(1.2))) / 255.0

# Logo colour: the real texture where visible; noise around the median under the orb.
rng = np.random.default_rng(7)
noise = rng.normal(0, 1, (N, N))
noise = np.asarray(Image.fromarray(((noise * 40) + 128).clip(0, 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(1.5))).astype(float) - 128
synth = LOGO_RED[None, None, :] * (1 + noise[..., None] / 260)
logo_rgb = synth  # one texture everywhere, so there is no seam where the orb hid the logo

# ---------- 2. The orb, cut out of the source ----------
orb_mask = np.clip((R0 - dist) / 2.0 + 0.5, 0, 1)

# ---------- 3. New canvas ----------
R = 340.0  # new orb radius
S = R / R0


def ramp(t, stops):
    """Colour ramp through several (position, colour) stops."""
    t = np.clip(t, 0, 1)
    res = np.zeros(t.shape + (3,))
    for (p0, c0), (p1, c1) in zip(stops, stops[1:]):
        m = (t >= p0) & (t <= p1)
        k = np.clip((t - p0) / max(p1 - p0, 1e-6), 0, 1)[..., None]
        res[m] = (c0 * (1 - k) + c1 * k)[m]
    return res


# Background lit from the top left: bright red there, deep red in the bottom-right corner.
light_r = np.hypot((xx - N * 0.38) / N, (yy - N * 0.34) / N)
out = ramp(light_r / 0.9, [(0.0, np.array([214, 62, 58], float)), (0.45, BG), (1.0, np.array([84, 10, 14], float))])

# Soft drop shadow under the orb, cast down and to the right.
shadow = Image.fromarray(((np.hypot(xx - 512, yy - 512) < R) * 255).astype(np.uint8))
shadow = np.asarray(shadow.transform((N, N), Image.AFFINE, (1, 0, -12, 0, 1, -30)).filter(ImageFilter.GaussianBlur(30))) / 255.0
out = out * (1 - 0.55 * shadow[..., None]) + np.array([45, 4, 8], float) * 0.55 * shadow[..., None]

# Blue glow around the orb, like the original.
glow = np.exp(-np.clip(np.hypot(xx - 512, yy - 512) - R, 0, None) / 38.0) * (np.hypot(xx - 512, yy - 512) > R - 4)
glow_col = np.array([150, 200, 255], float)
out = out * (1 - 0.55 * glow[..., None]) + glow_col * 0.55 * glow[..., None]

# Scaled orb (sample the source with bilinear resize of the crop).
crop = src.crop((int(CX - R0 - 2), int(CY - R0 - 2), int(CX + R0 + 3), int(CY + R0 + 3)))
size = int(round(crop.width * S))
crop = np.asarray(crop.resize((size, size), Image.LANCZOS)).astype(float)
ox = int(round(512 - size / 2))
orb_rgb = np.zeros((N, N, 3))
orb_rgb[ox:ox + size, ox:ox + size] = crop[: N - ox, : N - ox]
d2 = np.hypot(xx - 512, yy - 512)
in_orb = np.clip((R - 1.5 - d2) / 2.0 + 0.5, 0, 1)

# ---------- 4. Paint the logo onto the sphere ----------
nx = (xx - 512) / R
ny = (yy - 512) / R
rr = np.clip(np.hypot(nx, ny), 0, 0.9999)
nz = np.sqrt(1 - rr ** 2)
THETA = np.radians(88)  # the logo wraps over the whole visible half of the orb  # half-angle of sphere the logo covers
u = np.arctan2(nx, nz) / THETA  # -1..1 across the logo
v = np.arctan2(ny, nz) / THETA
# Logo square in source: about x 35..992, y 40..965.
lx0, lx1, ly0, ly1 = 35, 992, 40, 965
sx = (u + 1) / 2 * (lx1 - lx0) + lx0
sy = (v + 1) / 2 * (ly1 - ly0) + ly0
valid = (sx >= 0) & (sx < N - 1) & (sy >= 0) & (sy < N - 1)
ix = np.clip(sx, 0, N - 2).astype(int)
iy = np.clip(sy, 0, N - 2).astype(int)
fx = (sx - ix)[..., None]
fy = (sy - iy)[..., None]


def sample(img):
    if img.ndim == 2:
        img = img[..., None]
    p = img[iy, ix] * (1 - fx) * (1 - fy) + img[iy, ix + 1] * fx * (1 - fy) + img[iy + 1, ix] * (1 - fx) * fy + img[iy + 1, ix + 1] * fx * fy
    return p


paint_a = sample(logo_alpha)[..., 0] * valid
paint_rgb = sample(logo_rgb)
if PAINT is not None:
    paint_rgb = PAINT[None, None, :] * (paint_rgb / LOGO_RED[None, None, :])  # keep the texture, change the colour
# Paint is lit like the sphere: brighter facing the viewer and toward the top-left light.
light = np.array([-0.45, -0.55, 0.70])
light /= np.linalg.norm(light)
lam = np.clip(nx * light[0] + ny * light[1] + nz * light[2], 0, 1)
shade = 0.55 + 0.6 * lam
paint_rgb = paint_rgb * shade[..., None]
# Paint thins out at the very edge where the surface turns away.
paint_a = paint_a * PAINT_ALPHA * np.clip(nz * 5, 0, 1)

orb_painted = orb_rgb * (1 - paint_a[..., None]) + paint_rgb * paint_a[..., None]

# Shade the whole orb like a sphere lit from the top left, so it stands out of the background.
orb_lam = np.clip(nx * light[0] + ny * light[1] + nz * light[2], 0, 1)
orb_painted = orb_painted * np.clip(0.58 + 0.55 * orb_lam, 0, 1.08)[..., None]
# Darker band along the bottom-right edge where the sphere turns away from the light.
edge_dark = np.exp(-((R - d2) / 26.0) ** 2) * (d2 < R) * np.clip((nx + ny) * 0.8, 0, 1)
orb_painted = orb_painted * (1 - 0.35 * edge_dark)[..., None]

# Glass highlights on top of the paint: a soft spot top-left and a rim.
spot = np.exp(-(((xx - (512 - 0.30 * R)) / (0.26 * R)) ** 2 + ((yy - (512 - 0.62 * R)) / (0.11 * R)) ** 2) * 2.2)
rim = np.exp(-((R - d2) / 10.0) ** 2) * (d2 < R)
orb_painted = orb_painted + (255 - orb_painted) * (0.75 * spot + 0.35 * rim)[..., None]

out = out * (1 - in_orb[..., None]) + orb_painted * in_orb[..., None]
icon = Image.fromarray(out.clip(0, 255).astype(np.uint8))


def rounded_mask(inset, radius):
    m = Image.new("L", (N, N), 0)
    ImageDraw.Draw(m).rounded_rectangle([inset, inset, N - 1 - inset, N - 1 - inset], radius=radius, fill=255)
    return m


def bevel(img):
    """Crisp rim: light along the top left, darker along the bottom right, plus a faint top gloss."""
    from PIL import ImageChops
    radius = int(0.2237 * N)  # close to iOS's icon corner
    width = 14
    outer = rounded_mask(0, radius)
    inner = rounded_mask(width, radius - width).filter(ImageFilter.GaussianBlur(5))
    ring = np.asarray(ImageChops.subtract(outer, inner), float) / 255
    diag = np.clip((xx + yy) / (2 * N), 0, 1)
    highlight = np.clip(1 - diag * 1.6, 0, 1)
    shade = np.clip((diag - 0.45) * 1.8, 0, 1)
    white = Image.new("RGB", (N, N), (255, 255, 255))
    dark = Image.new("RGB", (N, N), (60, 6, 10))
    img = Image.composite(white, img, Image.fromarray((ring * highlight * 0.75 * 255).astype(np.uint8), "L"))
    img = Image.composite(dark, img, Image.fromarray((ring * shade * 0.55 * 255).astype(np.uint8), "L"))
    gloss = np.clip(1 - yy / (0.5 * N), 0, 1) ** 2 * 0.08
    return Image.composite(white, img, Image.fromarray((gloss * 255).astype(np.uint8), "L"))


icon = bevel(icon)


def squircle_mask(size):
    m = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, size * 4 - 1, size * 4 - 1], radius=int(size * 4 * 0.2237), fill=255)
    return m.resize((size, size), Image.LANCZOS)


def preview(icons, out_path):
    """Icons at home-screen sizes on light and dark wallpapers."""
    sizes = [360, 180, 120, 60]
    pad = 40
    row_h = max(sizes) + 2 * pad + 40
    width = pad + sum(s + pad for s in sizes)
    sheet = Image.new("RGB", (width, row_h * len(icons) * 2), (0, 0, 0))
    draw = ImageDraw.Draw(sheet)
    y = 0
    for bg_name, bg in [("light wallpaper", (238, 238, 242)), ("dark wallpaper", (28, 28, 32))]:
        for name, ic in icons:
            draw.rectangle([0, y, width, y + row_h], fill=bg)
            draw.text((pad, y + 12), f"{name} - {bg_name}", fill=(120, 120, 120) if bg[0] > 128 else (170, 170, 170))
            x = pad
            for sz in sizes:
                sheet.paste(ic.resize((sz, sz), Image.LANCZOS), (x, y + pad + 20 + (max(sizes) - sz) // 2), squircle_mask(sz))
                x += sz + pad
            y += row_h
    sheet.save(out_path)


if len(sys.argv) >= 3 and sys.argv[1] == "preview":
    import os
    d = sys.argv[2]
    os.makedirs(d, exist_ok=True)
    icon.save(os.path.join(d, "AppIcon-new.png"))
    preview([("current", Image.open(OUT).convert("RGB")), ("new (3D)", icon)], os.path.join(d, "icon-preview.png"))
    print("wrote preview to", d)
    sys.exit(0)

icon.save(OUT)
print("wrote", OUT)
for name, size in ANDROID.items():
    path = f"android/app/src/main/res/mipmap-{name}/ic_launcher.png"
    icon.resize((size, size), Image.LANCZOS).convert("RGBA").save(path)
    print("wrote", path)

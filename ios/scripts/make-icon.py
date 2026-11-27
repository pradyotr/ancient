"""Generates App/Assets.xcassets/AppIcon.appiconset/AppIcon.png (1024x1024 RGB, no transparency).

Style: a glowing crystal (the Ancient) on a dark stone background, split into a green (Radiant) and
red (Dire) half. Needs Pillow: `pip install pillow`.
Usage: python scripts/make-icon.py [output.png]
"""
import sys

from PIL import Image, ImageDraw, ImageFilter

OUT = sys.argv[1] if len(sys.argv) > 1 else "App/Assets.xcassets/AppIcon.appiconset/AppIcon.png"
K = 2
S = 1024 * K

BG_TOP = (24, 20, 30)
BG_BOTTOM = (10, 9, 14)
RADIANT = (120, 220, 140)
DIRE = (235, 80, 60)


def px(v):
    return int(round(v * K))


img = Image.new("RGB", (S, S))
d = ImageDraw.Draw(img)
for y in range(S):
    t = y / S
    d.line([(0, y), (S, y)], fill=tuple(int(a + (b - a) * t) for a, b in zip(BG_TOP, BG_BOTTOM)))

# Soft glow behind the crystal.
glow = Image.new("RGB", (S, S), (0, 0, 0))
gd = ImageDraw.Draw(glow)
gd.ellipse([px(262), px(232), px(762), px(792)], fill=(130, 90, 70))
glow = glow.filter(ImageFilter.GaussianBlur(px(90)))
img = Image.blend(img, Image.composite(glow, img, glow.convert("L")), 0.9)
d = ImageDraw.Draw(img)

# Crystal: a tall diamond split down the middle.
top, mid_y, bottom = (512, 170), 560, (512, 860)
left, right = (340, mid_y), (684, mid_y)
d.polygon([tuple(map(px, top)), tuple(map(px, left)), tuple(map(px, bottom)), (px(512), px(mid_y))],
          fill=RADIANT)
d.polygon([tuple(map(px, top)), tuple(map(px, right)), tuple(map(px, bottom)), (px(512), px(mid_y))],
          fill=DIRE)
# Facet highlights.
d.polygon([tuple(map(px, top)), tuple(map(px, left)), (px(512), px(mid_y))], fill=(170, 240, 180))
d.polygon([tuple(map(px, top)), tuple(map(px, right)), (px(512), px(mid_y))], fill=(250, 130, 100))
d.line([tuple(map(px, top)), tuple(map(px, bottom))], fill=(255, 240, 220), width=px(6))

# Stone base.
d.rounded_rectangle([px(300), px(840), px(724), px(900)], radius=px(18), fill=(70, 64, 76))
d.rounded_rectangle([px(250), px(890), px(774), px(950)], radius=px(18), fill=(52, 48, 58))

out = img.resize((1024, 1024), Image.LANCZOS)
out.save(OUT, "PNG")
print("wrote", OUT, out.size, out.mode)

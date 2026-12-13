"""Generates the app banner and icon (style: neutral grays, Inter, a row of 16:9 tiles with the focused one in the middle).

Usage: python generate_icon.py NAME RES_FOLDER PREVIEW_FOLDER   (requires Pillow)
`LaunchOverlay.kt` (app launch animation) mirrors the `mark()` geometry: keep them in sync.
Writes drawable-xhdpi/banner.png, drawable-xxhdpi/banner.png and, in the preview folder, icon_512.png and banner.png.
"""
import os
import sys
from PIL import Image, ImageDraw, ImageFont

NAME, RES, PREVIEW = sys.argv[1], sys.argv[2], sys.argv[3]
FONT = os.path.join(RES, "font", "inter_semibold.ttf")
LIGHT, DARK = (245, 245, 247), (28, 28, 30)
SS = 4  # supersampling


def background(w, h):
    img = Image.new("RGB", (w, h))
    px = img.load()
    top, bottom = (44, 44, 46), (18, 18, 20)
    for y in range(h):
        t = y / (h - 1)
        c = tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
        for x in range(w):
            px[x, y] = c
    return img.convert("RGBA")


def mark(img, cx, cy, w, clip):
    """16:9 tiles as in the app: the one in the middle is focused (light, ring, progress bar),
    the two on the sides are dimmed and fade out towards the edge of [cx - clip/2, cx + clip/2]."""
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    h = w * 9 / 16
    gap = w * 0.12
    r = w * 0.14
    for k, alpha in ((-1, 70), (1, 70), (0, 255)):
        x0 = cx + k * (w + gap) - w / 2
        box = (x0, cy - h / 2, x0 + w, cy + h / 2)
        d.rounded_rectangle(box, radius=r, fill=LIGHT + (alpha,))
        if k == 0:
            ring = w * 0.07
            d.rounded_rectangle(
                (box[0] - ring, box[1] - ring, box[2] + ring, box[3] + ring),
                radius=r + ring, outline=LIGHT + (190,), width=max(2, round(w * 0.025)),
            )
            pad = w * 0.09
            bh = max(3, h * 0.07)
            y1 = box[3] - pad
            d.rounded_rectangle((box[0] + pad, y1 - bh, box[2] - pad, y1), radius=bh / 2, fill=(196, 196, 199))
            d.rounded_rectangle((box[0] + pad, y1 - bh, box[0] + pad + (w - 2 * pad) * 0.38, y1), radius=bh / 2, fill=DARK)
    # Fade the side tiles out towards the edges of the clip.
    mask = Image.new("L", img.size, 0)
    md = ImageDraw.Draw(mask)
    half, solid = clip / 2, w * 0.5 + w * 0.12
    for x in range(max(0, int(cx - half)), min(img.size[0], int(cx + half) + 1)):
        dist = abs(x - cx)
        f = 1.0 if dist <= solid else max(0.0, 1 - (dist - solid) / (half - solid))
        md.line((x, 0, x, img.size[1]), fill=round(255 * f))
    layer.putalpha(Image.composite(layer.getchannel("A"), Image.new("L", img.size, 0), mask))
    img.alpha_composite(layer)


def banner(w, h):
    W, H = w * SS, h * SS
    img = background(W, H)
    d = ImageDraw.Draw(img)
    font = ImageFont.truetype(FONT, round(H * 0.215))
    tw = d.textlength(NAME, font=font)
    tile_w = H * 0.36
    clip = tile_w * 1.9
    gap = H * 0.07
    total = clip + gap + tw
    left = (W - total) / 2
    mark(img, left + clip / 2, H / 2, tile_w, clip)
    asc, desc = font.getmetrics()
    d.text((left + clip + gap, H / 2 - (asc + desc) / 2 + H * 0.012), NAME, font=font, fill=LIGHT)
    return img.resize((w, h), Image.LANCZOS).convert("RGB")


def square(n):
    N = n * SS
    img = background(N, N)
    mark(img, N / 2, N / 2, N * 0.46, N)
    return img.resize((n, n), Image.LANCZOS).convert("RGB")


for dens, (w, h) in {"xhdpi": (640, 360), "xxhdpi": (960, 540)}.items():
    folder = os.path.join(RES, f"drawable-{dens}")
    os.makedirs(folder, exist_ok=True)
    banner(w, h).save(os.path.join(folder, "banner.png"), optimize=True)
os.makedirs(PREVIEW, exist_ok=True)
square(512).save(os.path.join(PREVIEW, "icon_512.png"), optimize=True)
banner(960, 540).save(os.path.join(PREVIEW, "banner.png"))

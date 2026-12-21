#!/usr/bin/env python3
"""Draws Proyecta's icons: the launcher icon for old Android versions (PNG) and the Android TV
banner. The adaptive icon (Android 8+) uses the same shapes as vectors, in
res/drawable/proyecta_launcher_fg.xml and proyecta_launcher_bg.xml.

The design is on a 108x108 canvas, like an adaptive icon: a screen with an arrow going into it.

usage: python3 tools/icons/make_icons.py   (from the repository root; needs Pillow)
"""
import os
from PIL import Image, ImageDraw, ImageFont

RES = "app/src/main/res"
BLUE_TOP = (47, 123, 245)
BLUE_BOTTOM = (29, 78, 216)
WHITE = (255, 255, 255, 255)
ACCENT = (255, 209, 102, 255)
SS = 4  # supersampling
FONT = "/usr/share/fonts/opentype/inter/InterDisplay-Bold.otf"


def gradient(w, h):
    img = Image.new("RGBA", (w, h))
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = (x / max(1, w - 1) * 0.35 + y / max(1, h - 1) * 0.65)
            px[x, y] = tuple(int(a + (b - a) * t) for a, b in zip(BLUE_TOP, BLUE_BOTTOM)) + (255,)
    return img


def line(d, p, q, width):
    d.line([p, q], fill=ACCENT, width=int(width))
    r = width / 2
    for x, y in (p, q):
        d.ellipse([x - r, y - r, x + r, y + r], fill=ACCENT)


def foreground(size, region=(18, 90)):
    """The screen and arrow, drawing the part of the 108 canvas given by region."""
    big = size * SS
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    a, b = region
    k = big / (b - a)

    def P(x, y):
        return ((x - a) * k, (y - a) * k)

    stroke = 5.5 * k
    # Screen: the outline is centered on the vector path, like strokeWidth in Android
    x0, y0 = P(28 - 2.75, 34 - 2.75)
    x1, y1 = P(80 + 2.75, 70 + 2.75)
    d.rounded_rectangle([x0, y0, x1, y1], radius=7.75 * k, outline=WHITE, width=int(stroke))
    # Stand
    sx0, sy0 = P(44, 75.5)
    sx1, sy1 = P(64, 80)
    d.rounded_rectangle([sx0, sy0, sx1, sy1], radius=2.25 * k, fill=WHITE)
    # Arrow going into the screen
    line(d, P(45.5, 60.5), P(62.5, 43.5), stroke)
    line(d, P(51.5, 43.5), P(62.5, 43.5), stroke)
    line(d, P(62.5, 43.5), P(62.5, 54.5), stroke)
    return img.resize((size, size), Image.LANCZOS)


def legacy_icon(size):
    """Launcher icon before Android 8: a rounded square with the design."""
    big = size * SS
    bg = gradient(size, size).resize((big, big))
    mask = Image.new("L", (big, big), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, big - 1, big - 1], radius=big * 0.22, fill=255)
    out = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    out.paste(bg, (0, 0), mask)
    out = out.resize((size, size), Image.LANCZOS)
    out.alpha_composite(foreground(size))
    return out


def banner():
    """Android TV banner: 320x180 px (160x90 dp at xhdpi)."""
    w, h = 320, 180
    img = gradient(w, h)
    icon = foreground(118, region=(22, 86))
    img.alpha_composite(icon, (14, (h - 118) // 2 - 4))
    d = ImageDraw.Draw(img)
    size = 50
    font = ImageFont.truetype(FONT, size)
    while d.textlength("Proyecta", font=font) > w - 138 - 14:
        size -= 1
        font = ImageFont.truetype(FONT, size)
    tw = d.textlength("Proyecta", font=font)
    x = 138 + (w - 138 - 14 - tw) / 2
    d.text((x, h / 2 - 6), "Proyecta", font=font, fill=WHITE, anchor="lm")
    small = ImageFont.truetype(FONT, 17)
    d.text((x + 2, h / 2 + 30), "PC y celular a la TV", font=small, fill=(220, 232, 255, 255), anchor="lm")
    return img.convert("RGB")


def main():
    for folder, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        legacy_icon(size).save(os.path.join(RES, "mipmap-" + folder, "ic_launcher.png"), optimize=True)
    banner().save(os.path.join(RES, "drawable-xhdpi", "atv_banner.png"), optimize=True)
    legacy_icon(512).save("docs/icono-512.png", optimize=True)


if __name__ == "__main__":
    main()

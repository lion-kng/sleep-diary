#!/usr/bin/env python3
"""Render a raster preview of the Sleep Diary adaptive icon (geometry mirrors the vector drawables)."""
from __future__ import annotations

import math
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT = Path(__file__).resolve().parent
S = 2048  # supersampled square; final is 1024
K = S / 108.0


def bezier(p0, p1, p2, p3, n=48):
    pts = []
    for i in range(n + 1):
        t = i / n
        u = 1 - t
        pts.append((
            u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
            u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1],
        ))
    return pts


def circle(draw, cx, cy, r, fill):
    draw.ellipse((cx * K - r * K, cy * K - r * K, cx * K + r * K, cy * K + r * K), fill=fill)


def make_background():
    ys, xs = np.mgrid[0:S, 0:S].astype(np.float32)
    t = (xs + ys) / (2 * (S - 1))
    stops = [(0.0, (24, 26, 59)), (0.55, (41, 41, 87)), (1.0, (75, 67, 143))]
    arr = np.zeros((S, S, 3), dtype=np.float32)
    for i in range(len(stops) - 1):
        a0, c0 = stops[i]
        a1, c1 = stops[i + 1]
        m = (t >= a0) & (t <= a1)
        f = ((t[m] - a0) / (a1 - a0))[:, None]
        arr[m] = np.array(c0, dtype=np.float32) * (1 - f) + np.array(c1, dtype=np.float32) * f
    # soft warm glow behind the crescent
    cx, cy = 45 * K, 48 * K
    dist = np.sqrt((xs - cx) ** 2 + (ys - cy) ** 2)
    a = np.clip(1 - dist / (38 * K), 0, 1) ** 2 * 0.18
    glow = np.array((255, 232, 186), dtype=np.float32)
    arr = arr * (1 - a[..., None]) + glow * a[..., None]
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB").convert("RGBA")

    ov = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    # horizon haze, same curves as the background vector
    wave1 = bezier((0, 88), (18, 80), (33, 91), (50, 87)) + bezier((50, 87), (68, 83), (84, 88), (108, 81))
    d.polygon([(x * K, y * K) for x, y in wave1] + [(S, S), (0, S)], fill=(166, 155, 216, 23))
    wave2 = bezier((0, 80), (18, 71), (36, 82), (55, 78)) + bezier((55, 78), (76, 73), (90, 80), (108, 76))
    d.polygon([(x * K, y * K) for x, y in wave2] + [(S, S), (0, S)], fill=(255, 255, 255, 13))
    img = Image.alpha_composite(img, ov)

    # faint background stars
    ov = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    for cx, cy, r, c in [(21, 24, 0.9, (231, 228, 255, 102)), (89, 23, 0.7, (255, 255, 255, 85)),
                         (91, 71, 0.8, (255, 255, 255, 85)), (18, 77, 0.6, (255, 255, 255, 68))]:
        circle(d, cx, cy, r, c)
    return Image.alpha_composite(img, ov)


def sparkle(draw, pts, fill):
    draw.polygon([(x * K, y * K) for x, y in pts], fill=fill)


def make_foreground(img):
    # crescent mask: outer circle minus offset inner circle
    mask = Image.new("L", (S, S), 0)
    md = ImageDraw.Draw(mask)
    circle(md, 45, 48, 25, 255)
    circle(md, 55, 43, 22, 0)
    moon = Image.new("RGBA", (S, S), (255, 240, 201, 255))
    img = Image.composite(moon, img, mask)

    ov = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    # main sparkle
    p = [
        (77, 27), (77.7, 31.7), (79.5, 33.5), (84.2, 34.2), (79.5, 34.9), (77.7, 36.7), (77, 41.4),
        (76.3, 36.7), (74.5, 34.9), (69.8, 34.2), (74.5, 33.5), (76.3, 31.7),
    ]
    # use cubic interpolation on each curved side for a smooth sparkle
    side1 = bezier((77, 27), (77.7, 31.7), (79.5, 33.5), (84.2, 34.2), 20)
    side2 = bezier((84.2, 34.2), (79.5, 34.9), (77.7, 36.7), (77, 41.4), 20)
    side3 = bezier((77, 41.4), (76.3, 36.7), (74.5, 34.9), (69.8, 34.2), 20)
    side4 = bezier((69.8, 34.2), (74.5, 33.5), (76.3, 31.7), (77, 27), 20)
    sparkle(d, side1 + side2 + side3 + side4, (255, 217, 168, 255))
    # small star
    side1 = bezier((82, 52.5), (82.5, 55.3), (83.7, 56.5), (86.5, 57), 16)
    side2 = bezier((86.5, 57), (83.7, 57.5), (82.5, 58.7), (82, 61.5), 16)
    side3 = bezier((82, 61.5), (81.5, 58.7), (80.3, 57.5), (77.5, 57), 16)
    side4 = bezier((77.5, 57), (80.3, 56.5), (81.5, 55.3), (82, 52.5), 16)
    sparkle(d, side1 + side2 + side3 + side4, (255, 237, 201, 255))
    # tiny lavender star
    circle(d, 64, 75, 1.6, (231, 228, 255, 204))
    return Image.alpha_composite(img, ov)


def downsample(img, mask):
    out = img.copy()
    out.putalpha(mask)
    return out.resize((1024, 1024), Image.LANCZOS)


def rounded_mask(radius_ratio=0.22):
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, S - 1, S - 1), radius=int(S * radius_ratio), fill=255)
    return m


def circle_mask():
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).ellipse((0, 0, S - 1, S - 1), fill=255)
    return m


def mono_layer():
    # Preview of the monochrome layer: white shapes on transparent
    m = Image.new("L", (S, S), 0)
    md = ImageDraw.Draw(m)
    circle(md, 45, 48, 25, 255)
    circle(md, 55, 43, 22, 0)
    side1 = bezier((77, 27), (77.7, 31.7), (79.5, 33.5), (84.2, 34.2), 20)
    side2 = bezier((84.2, 34.2), (79.5, 34.9), (77.7, 36.7), (77, 41.4), 20)
    side3 = bezier((77, 41.4), (76.3, 36.7), (74.5, 34.9), (69.8, 34.2), 20)
    side4 = bezier((69.8, 34.2), (74.5, 33.5), (76.3, 31.7), (77, 27), 20)
    md.polygon([(x * K, y * K) for x, y in side1 + side2 + side3 + side4], fill=255)
    s1 = bezier((82, 52.5), (82.5, 55.3), (83.7, 56.5), (86.5, 57), 16)
    s2 = bezier((86.5, 57), (83.7, 57.5), (82.5, 58.7), (82, 61.5), 16)
    s3 = bezier((82, 61.5), (81.5, 58.7), (80.3, 57.5), (77.5, 57), 16)
    s4 = bezier((77.5, 57), (80.3, 56.5), (81.5, 55.3), (82, 52.5), 16)
    md.polygon([(x * K, y * K) for x, y in s1 + s2 + s3 + s4], fill=255)
    circle(md, 64, 75, 1.6, 255)
    white = Image.new("RGBA", (S, S), (255, 255, 255, 255))
    white.putalpha(m)
    return white.resize((1024, 1024), Image.LANCZOS)


def font(size, bold=False):
    for p in [r"C:\Windows\Fonts\msyhbd.ttc" if bold else r"C:\Windows\Fonts\msyh.ttc",
              r"C:\Windows\Fonts\simhei.ttf", r"C:\Windows\Fonts\arialbd.ttf" if bold else r"C:\Windows\Fonts\arial.ttf"]:
        try:
            return ImageFont.truetype(p, size)
        except Exception:
            pass
    return ImageFont.load_default()


def main():
    bg = make_background()
    fg = make_foreground(bg)
    square = downsample(fg, rounded_mask(0.22))
    round_icon = downsample(fg, circle_mask())
    square.save(OUT / "icon_1024.png")
    round_icon.save(OUT / "icon_round_1024.png")
    mono_layer().save(OUT / "icon_monochrome_1024.png")

    # comparison sheet: light launcher background and dark launcher background
    sheet = Image.new("RGB", (1280, 700), (246, 246, 252))
    d = ImageDraw.Draw(sheet)
    d.rectangle((640, 0, 1280, 700), fill=(18, 19, 31))
    icon = square.resize((360, 360), Image.LANCZOS)
    icon_r = round_icon.resize((360, 360), Image.LANCZOS)
    sheet.paste(icon, (140, 110), icon)
    sheet.paste(icon_r, (780, 110), icon_r)
    d.text((320, 530), "睡眠日记", font=font(52, True), fill=(32, 32, 59), anchor="mt")
    d.text((960, 530), "睡眠日记", font=font(52, True), fill=(236, 236, 250), anchor="mt")
    d.text((320, 602), "圆角方形 · 浅色桌面", font=font(26), fill=(88, 91, 115), anchor="mt")
    d.text((960, 602), "圆形 · 深色桌面", font=font(26), fill=(213, 213, 229), anchor="mt")
    sheet.save(OUT / "icon_preview.png")
    print("wrote", OUT / "icon_1024.png", OUT / "icon_round_1024.png", OUT / "icon_monochrome_1024.png", OUT / "icon_preview.png")


if __name__ == "__main__":
    main()

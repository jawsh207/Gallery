#!/usr/bin/env python3
"""
Draws the made-up photo library the store screenshots show: mountains, seas, night skies, dunes,
forests, flowers, fruit, balloons and a skyline, all drawn here so nobody's photos are used.

Run from anywhere: python3 scripts/sample_photos.py OUTPUT_FOLDER   (needs numpy and Pillow)
Each picture is a JPEG with the date it was "taken" inside it, counted back from today so the
app's date headers and On this day memories have something to show. They're put in DCIM/Camera
and a few folders under Pictures, which the app shows as albums. The same pictures come out on
every run; only the dates move.
"""
import datetime
import math
import pathlib
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

W, H = 1200, 1600


def rgb(code):
    return np.array([int(code[i:i + 2], 16) for i in (0, 2, 4)], float)


def sky(w, h, *colours):
    """A top-to-bottom blend through the given colours."""
    stops = np.linspace(0, 1, len(colours))
    t = np.linspace(0, 1, h)
    table = np.array([rgb(c) for c in colours])
    rows = np.stack([np.interp(t, stops, table[:, i]) for i in range(3)], 1)
    return np.repeat(rows[:, None, :], w, 1)


def ridge(rng, w, rough=1.0):
    """A jagged but natural skyline, from -1 to 1 across the width."""
    x = np.arange(w) / w
    y = sum(rng.normal() / f ** 1.05 * np.sin(2 * math.pi * (f * x + rng.random())) for f in range(1, int(60 * rough) + 2))
    return y / np.abs(y).max()


def glow(img, cx, cy, r, colour, strength=1.0):
    """A soft round light, brightest in the middle."""
    h, w = img.shape[:2]
    y, x = np.mgrid[0:h, 0:w]
    a = np.exp(-((x - cx) ** 2 + (y - cy) ** 2) / (2 * r * r))[..., None] * strength
    return img * (1 - a) + rgb(colour) * a


def disc(img, cx, cy, r, colour):
    h, w = img.shape[:2]
    y, x = np.mgrid[0:h, 0:w]
    a = np.clip(r - np.hypot(x - cx, y - cy) + 0.5, 0, 1)[..., None]
    return img * (1 - a) + rgb(colour) * a


def below(img, line, top, bottom):
    """Fills everything under a skyline, blending from one colour down to another."""
    h, w = img.shape[:2]
    y = np.arange(h)[:, None]
    a = np.clip(y - line[None, :] + 0.5, 0, 1)[..., None]
    t = np.clip((y - line[None, :]) / (h * 0.45), 0, 1)[..., None]
    return img * (1 - a) + (rgb(top) * (1 - t) + rgb(bottom) * t) * a


def finish(img, rng, grain=3.0):
    """Darker corners and a little grain, as a camera would give."""
    h, w = img.shape[:2]
    y, x = np.mgrid[0:h, 0:w]
    d = np.hypot((x - w / 2) / w, (y - h / 2) / h)[..., None]
    img = img * (1 - 0.35 * d ** 2) + rng.normal(0, grain, (h, w, 1))
    return Image.fromarray(np.clip(img, 0, 255).astype("uint8"))


def mountains(rng, w, h, skies, near, far, sun=None):
    img = sky(w, h, *skies)
    if sun:
        img = glow(img, w * sun[0], h * sun[1], w * 0.28, sun[2], 0.7)
        img = disc(img, w * sun[0], h * sun[1], w * 0.055, "fff6dd")
    layers = 6
    for i in range(layers):
        t = i / (layers - 1)
        line = h * (0.46 + 0.11 * i) - ridge(rng, w, 1.0 - 0.6 * t) * h * (0.10 - 0.035 * t)
        c = rgb(far) * (1 - t) + rgb(near) * t
        code = "%02x%02x%02x" % tuple(int(v) for v in c)
        haze = "%02x%02x%02x" % tuple(int(v) for v in c * 0.65 + rgb(far) * 0.35)
        img = below(img, line, code, haze)
    return finish(img, rng)


def sea(rng, w, h, skies, deep, light, sun_x=0.5):
    img = sky(w, h, *skies)
    top = int(h * 0.56)
    img = glow(img, w * sun_x, top - h * 0.05, w * 0.3, light, 0.8)
    img = disc(img, w * sun_x, top - h * 0.06, w * 0.07, "fff3d0")
    water = img[:top][::-1][:h - top]
    water = np.concatenate([water, np.repeat(water[-1:], max(0, h - top - len(water)), 0)])
    depth = np.linspace(0.35, 0.85, h - top)[:, None, None]
    water = water * (1 - depth) + rgb(deep) * depth
    y, x = np.mgrid[0:h - top, 0:w]
    near = (y + 12) / (h - top)
    waves = sum(np.sin(x / (30 * near * k + 4) + y / (3.2 * near * k + 1) + rng.random() * 9) for k in (1, 1.7, 2.9))
    path = np.exp(-((x - w * sun_x) / (w * (0.05 + 0.16 * near))) ** 2)
    spark = np.clip(waves - 0.7, 0, 1) * path
    img[top:] = water + waves[..., None] * 5 + spark[..., None] * (rgb(light) - water) * 0.9
    return finish(img, rng)


def night(rng, w, h, skies, trees):
    img = sky(w, h, *skies)
    y, x = np.mgrid[0:h, 0:w]
    band = np.exp(-((y - (h * 0.15 + x * 0.55)) / (h * 0.12)) ** 2)
    cloud = np.asarray(Image.fromarray((rng.random((24, 18)) * 255).astype("uint8")).resize((w, h), Image.BICUBIC), float) / 255
    img += (band * cloud)[..., None] * np.array([70, 60, 95])
    for _ in range(1500):
        sx, sy = rng.integers(2, w - 2), rng.integers(2, int(h * 0.85))
        b = rng.power(0.5) * 200
        img[sy, sx] += b
        if b > 150:
            img[sy - 1:sy + 2, sx - 1:sx + 2] += b * 0.5
    line = h * 0.80 - ridge(rng, w, 0.15) * h * 0.03
    img = below(img, line, trees, trees)
    pic = Image.fromarray(np.clip(img, 0, 255).astype("uint8"))
    d = ImageDraw.Draw(pic)
    for _ in range(70):
        tx = int(rng.integers(0, w)); th = int(rng.integers(90, 300)); base = int(line[tx] + 30)
        for k in range(9):
            ww = th * 0.21 * (k + 1) / 9; yy = base - th + th * k / 9
            d.polygon([(tx, yy - th * 0.08), (tx - ww, yy + th * 0.13), (tx + ww, yy + th * 0.13)], fill="#" + trees)
    return finish(np.asarray(pic, float), rng, 2)


def dunes(rng, w, h, skies, light, shade):
    img = sky(w, h, *skies)
    x = np.arange(w) / w
    for i in range(5):
        line = h * (0.45 + 0.12 * i) + np.sin(2 * math.pi * (x * (0.7 + 0.25 * i) + rng.random())) * h * 0.06
        img = below(img, line, light, shade)
        crest = line + h * 0.05 * np.sin(2 * math.pi * (x * 1.1 + rng.random())) + h * 0.09
        y = np.arange(h)[:, None]
        a = (np.clip((y - crest[None]) / 40, 0, 1) * np.clip(1 - (y - crest[None]) / (h * 0.25), 0, 1))[..., None] * 0.45
        img = img * (1 - a) + rgb(shade) * a
    y, xx = np.mgrid[0:h, 0:w]
    img += (np.sin(y / 5 + np.sin(xx / 90) * 4) * (y > h * 0.62))[..., None] * 3
    return finish(img, rng)


def forest(rng, w, h, mist, trunk):
    img = sky(w, h, mist, mist)
    img = glow(img, w * 0.6, h * 0.3, w * 0.5, "fffbe6", 0.8)
    for layer in range(5):
        t = (layer + 1) / 5
        pic = Image.new("L", (w, h)); d = ImageDraw.Draw(pic)
        for _ in range(16 - layer * 2):
            tx = rng.integers(0, w); tw = 8 + t * t * 60 * (0.7 + rng.random() * 0.6); lean = rng.normal() * 25
            d.polygon([(tx - tw / 2, h), (tx + tw / 2, h), (tx + lean + tw / 3, 0), (tx + lean - tw / 3, 0)], fill=255)
        a = np.asarray(pic.filter(ImageFilter.GaussianBlur(4 - 3.5 * t)), float)[..., None] / 255
        c = rgb(mist) * (1 - t) * 0.85 + rgb(trunk) * (t + 0.15 * (1 - t))
        img = img * (1 - a) + c * a
        y = np.linspace(0, 1, h)[:, None, None]
        fog = np.clip(y - 0.55, 0, 1) * 0.8
        img = img * (1 - fog) + rgb(mist) * 0.92 * fog
    return finish(img, rng)


def flower(rng, w, h, back, petals, heart, count=13):
    base = np.asarray(Image.fromarray(rng.integers(60, 255, (7, 5, 3), dtype="uint8")).resize((w, h), Image.BICUBIC), float)
    pic = Image.fromarray(np.clip(rgb(back) * (0.55 + base / 380), 0, 255).astype("uint8")).convert("RGB")
    cx, cy, r = w * 0.52, h * 0.47, min(w, h) * 0.46
    for ring, size in ((0, 1.0), (1, 0.8), (2, 0.58)):
        for i in range(count):
            ang = 2 * math.pi * (i + ring * 0.5) / count + rng.normal() * 0.04
            leaf = Image.new("L", pic.size); d = ImageDraw.Draw(leaf)
            pts = []
            for s in np.linspace(0, math.pi * 2, 60):
                along = (1 - math.cos(s)) / 2 * r * size; side = math.sin(s) * r * size * 0.2 * (0.5 + along / (r * size))
                pts.append((cx + along * math.cos(ang) - side * math.sin(ang), cy + along * math.sin(ang) + side * math.cos(ang)))
            d.polygon(pts, fill=255)
            shade = 0.72 + 0.14 * ring + 0.14 * math.sin(ang)
            edge = leaf.filter(ImageFilter.GaussianBlur(14)).point(lambda v: v // 3)
            pic.paste(Image.new("RGB", pic.size, "#101408"), (6, 10), edge)
            pic.paste(Image.new("RGB", pic.size, tuple(int(min(255, v * shade)) for v in rgb(petals))), (0, 0), leaf)
    d = ImageDraw.Draw(pic)
    for i in range(420):
        a = i * 2.39996; q = math.sqrt(i / 420) * r * 0.24
        c = rgb(heart) * (0.65 + 0.35 * rng.random())
        d.ellipse([cx + q * math.cos(a) - 7, cy + q * math.sin(a) - 7, cx + q * math.cos(a) + 7, cy + q * math.sin(a) + 7], fill=tuple(int(v) for v in c))
    return finish(np.asarray(pic.filter(ImageFilter.GaussianBlur(1.2)), float), rng)


def fruit(rng, w, h, table, rind, flesh):
    pic = Image.fromarray(sky(w, h, table, table).astype("uint8")); spots = []
    for _ in range(400):
        r = rng.integers(int(w * 0.13), int(w * 0.2)); x, y = rng.integers(0, w), rng.integers(0, h)
        if all(math.hypot(x - a, y - b) > r + q + 12 for a, b, q in spots):
            spots.append((int(x), int(y), int(r)))
    shadow = Image.new("L", pic.size); d = ImageDraw.Draw(shadow)
    for x, y, r in spots:
        d.ellipse([x - r + 18, y - r + 26, x + r + 18, y + r + 26], fill=120)
    pic.paste(Image.new("RGB", pic.size, "#1c1408"), (0, 0), shadow.filter(ImageFilter.GaussianBlur(16)))
    d = ImageDraw.Draw(pic)
    for x, y, r in spots:
        d.ellipse([x - r, y - r, x + r, y + r], fill="#" + rind)
        d.ellipse([x - r * .91, y - r * .91, x + r * .91, y + r * .91], fill="#fff4d8")
        turn = rng.random() * 6
        for k in range(10):
            a = turn + k * math.pi / 5
            mid = (x + math.cos(a) * r * .07, y + math.sin(a) * r * .07)
            arc = [(x + math.cos(a + s) * r * .83, y + math.sin(a + s) * r * .83) for s in np.linspace(-.27, .27, 8)]
            d.polygon([mid] + arc, fill="#" + flesh)
    return finish(np.asarray(pic.filter(ImageFilter.GaussianBlur(1)), float), rng)


def balloons(rng, w, h, skies, hills, colours):
    base = mountains(rng, w, h, skies, hills, skies[-1])
    d = ImageDraw.Draw(base)
    for i, c in enumerate(colours):
        r = w * (0.17 - 0.035 * i); x = w * (0.3 + 0.27 * i); y = h * (0.28 + 0.1 * ((i * 2) % 3))
        for k, part in enumerate((1.0, 0.72, 0.42, 0.14)):
            col = rgb(c) if k % 2 == 0 else rgb("fff1d6")
            col = col * (0.82 + 0.06 * k)
            fill = tuple(int(v) for v in col)
            d.ellipse([x - r * part, y - r, x + r * part, y + r], fill=fill)
            d.polygon([(x - r * part * .93, y + r * .36), (x + r * part * .93, y + r * .36), (x + r * part * .2, y + r * 1.45), (x - r * part * .2, y + r * 1.45)], fill=fill)
        d.rectangle([x - r * .17, y + r * 1.62, x + r * .17, y + r * 1.86], fill="#5a3a22")
        for s in (-1, 1):
            d.line([(x + s * r * .19, y + r * 1.44), (x + s * r * .15, y + r * 1.64)], fill="#3b2a1a", width=3)
    return base


def city(rng, w, h, skies, wall, lamp):
    img = sky(w, h, *skies)
    img = glow(img, w * 0.5, h * 0.62, w * 0.6, skies[-1], 0.5)
    pic = Image.fromarray(np.clip(img, 0, 255).astype("uint8")); d = ImageDraw.Draw(pic)
    for layer in range(3):
        c = rgb(skies[-1]) * (0.5 - 0.22 * layer) + rgb(wall) * (0.5 + 0.22 * layer); x = -20
        while x < w:
            bw = int(rng.integers(60, 150)); top = h * (0.42 + 0.12 * layer) + rng.integers(-150, 120)
            d.rectangle([x, top, x + bw, h], fill=tuple(int(v) for v in c))
            for yy in range(int(top) + 16, h, 30):
                for xx in range(x + 12, x + bw - 14, 24):
                    if rng.random() < 0.2 + 0.13 * layer:
                        d.rectangle([xx, yy, xx + 10, yy + 14], fill=tuple(int(v) for v in rgb(lamp) * (0.7 + 0.3 * rng.random())))
            x += bw + int(rng.integers(0, 14))
    return finish(np.asarray(pic.filter(ImageFilter.GaussianBlur(0.8)), float), rng)


# Folder, how many days ago, time of day, landscape or not, and what to draw.
CAMERA, TRIP, GARDEN, KITCHEN = "DCIM/Camera", "Pictures/Mountain trip", "Pictures/Garden", "Pictures/Kitchen"
PHOTOS = [
    (CAMERA, 0, "08:12", False, mountains, (["2b4a78", "e79a6b", "ffd9a0"], "14202e", "c88a7a", (0.68, 0.36, "ffc27a"))),
    (GARDEN, 0, "07:55", False, flower, ("3c5a34", "f7b7c8", "e8b33a")),
    (KITCHEN, 0, "07:30", False, fruit, ("2f6f73", "f08a1d", "f9a73a")),
    (CAMERA, 1, "20:41", False, sea, (["35305f", "c2587a", "ffb277"], "1b2547", "ffc98a", 0.42)),
    (CAMERA, 1, "20:15", False, city, (["1c2350", "7c4a86", "f0946e"], "141830", "ffd68a")),
    (CAMERA, 1, "18:02", True, balloons, (["5aa7d8", "bfe0ea", "ffe9c9"], "3f6a4a", ["d8433b", "e8a326", "2f7fb5"])),
    (TRIP, 3, "09:20", True, mountains, (["4f8fc9", "a9d0ea", "eef6f8"], "24463a", "9dbcd0", None)),
    (TRIP, 3, "11:48", False, forest, ("cfdccb", "22301f")),
    (TRIP, 3, "13:05", False, mountains, (["3a7bbd", "8fc3e6", "e9f3f6"], "1f3b52", "a7c2d6", None)),
    (TRIP, 3, "22:37", False, night, (["060a1f", "14214a", "3b4a7a"], "04070f")),
    (TRIP, 4, "06:31", True, mountains, (["51407a", "d97b84", "ffd3a8"], "2a1c3a", "c98b9a", (0.35, 0.40, "ffcf9a"))),
    (CAMERA, 6, "17:12", False, dunes, (["4b86b8", "f2cfa0"], "e9a45e", "8a4a2c")),
    (GARDEN, 6, "10:26", False, flower, ("24483e", "fff6ea", "d99a1e", 17)),
    (GARDEN, 6, "10:31", False, flower, ("48603a", "8f6fd0", "f0d05a", 11)),
    (KITCHEN, 9, "12:10", False, fruit, ("8a3f4a", "8fb52e", "cfe06a")),
    (CAMERA, 9, "19:58", True, sea, (["0f4c75", "66a6c8", "ffe2b0"], "0c3350", "fff0c0", 0.66)),
    (CAMERA, 14, "16:40", False, forest, ("e6cfa4", "4a2c16")),
    (CAMERA, 14, "21:20", False, night, (["0a0620", "2a1550", "7a4a8a"], "07040f")),
    (GARDEN, 20, "09:05", False, flower, ("2c4a5a", "ff8a5a", "7a3410", 15)),
    (CAMERA, 20, "18:33", False, dunes, (["7a3a5a", "f5a27a"], "d9744a", "5a2436")),
    (CAMERA, 31, "07:44", False, balloons, (["7a6ab0", "f0a9a0", "ffe0b8"], "4a3a5a", ["2f9a8f", "d8563b", "e8b53a"])),
    (KITCHEN, 31, "13:20", False, fruit, ("e4d9c4", "e2c21f", "f6e36a")),
    # A year and two years ago this week, for On this day.
    (CAMERA, 365, "19:30", False, sea, (["20304f", "e07a5a", "ffd08a"], "152238", "ffd9a0", 0.6)),
    (CAMERA, 365, "19:02", False, mountains, (["2f5f8f", "f2b08a", "ffe6c0"], "1c2a3a", "b89a9a", (0.5, 0.38, "ffd9a0"))),
    (CAMERA, 366, "12:15", False, flower, ("35502c", "ffd24a", "6a3a12", 19)),
    (CAMERA, 731, "10:10", False, mountains, (["6aa9d8", "cfe6ef", "f6f6ee"], "2f5a3a", "a9c6c9", None)),
    (CAMERA, 731, "15:45", False, forest, ("d4e0dc", "1c2c2c")),
    (CAMERA, 732, "21:50", False, city, (["0a1230", "2a3a70", "8a6a9a"], "0a0e20", "ffe2a0")),
]


def main():
    out = pathlib.Path(sys.argv[1])
    today = datetime.date.today()
    for i, (folder, ago, clock, wide, draw, args) in enumerate(PHOTOS):
        w, h = (H, W) if wide else (W, H)
        taken = datetime.datetime.combine(today - datetime.timedelta(days=ago), datetime.time.fromisoformat(clock))
        picture = draw(np.random.default_rng(100 + i), w, h, *args)
        exif = Image.Exif()
        exif[0x0132] = taken.strftime("%Y:%m:%d %H:%M:%S")
        exif.get_ifd(0x8769)[0x9003] = taken.strftime("%Y:%m:%d %H:%M:%S")
        exif.get_ifd(0x8769)[0x9011] = "+00:00"  # Android ignores the date without a time zone
        path = out / folder / taken.strftime("IMG_%Y%m%d_%H%M%S.jpg")
        path.parent.mkdir(parents=True, exist_ok=True)
        exif.get_ifd(0x8825).update({1: "N", 2: (40.0, 26.0, 46.0), 3: "W", 4: (79.0, 58.0, 56.0)})
        picture.save(path, quality=92, exif=exif)
    print(f"Drew {len(PHOTOS)} pictures in {out}")


if __name__ == "__main__":
    main()

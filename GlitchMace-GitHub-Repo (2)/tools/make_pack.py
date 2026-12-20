#!/usr/bin/env python3
"""
Builds the GlitchMace resource pack (animated glitching textures + models).
Run:  python3 make_pack.py <output_dir>
Needs: Pillow
"""
import json
import math
import os
import random
import shutil
import sys
import zipfile

from PIL import Image, ImageDraw, ImageFont

OUT = sys.argv[1] if len(sys.argv) > 1 else "pack"
NS = "glitchmace"
ROOT = os.path.join(OUT, "assets", NS)
TEX = os.path.join(ROOT, "textures", "item")
MOD = os.path.join(ROOT, "models", "item")
ITM = os.path.join(ROOT, "items")
for d in (TEX, MOD, ITM):
    os.makedirs(d, exist_ok=True)


# --------------------------------------------------------------------------
# helpers
# --------------------------------------------------------------------------
def hexc(h, a=255):
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), a)


def shade(c, f):
    return (max(0, min(255, int(c[0] * f))), max(0, min(255, int(c[1] * f))),
            max(0, min(255, int(c[2] * f))), c[3])


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        json.dump(obj, f, indent=2)


def save_strip(name, frames, times, folder=TEX):
    """Stack frames vertically into an animated texture + .mcmeta."""
    w, h = frames[0].size
    strip = Image.new("RGBA", (w, h * len(frames)), (0, 0, 0, 0))
    for i, fr in enumerate(frames):
        strip.paste(fr, (0, i * h))
    strip.save(os.path.join(folder, name + ".png"))
    anim = {"animation": {"interpolate": False, "width": w, "height": h,
                          "frames": [{"index": i, "time": t} for i, t in enumerate(times)]}}
    write_json(os.path.join(folder, name + ".png.mcmeta"), anim)


GLITCH_COLORS = [(0, 255, 255, 255), (255, 0, 255, 255), (255, 255, 255, 255),
                 (40, 80, 255, 255), (150, 40, 255, 255)]


def glitch(img, rnd, power, split=True, scan=True, missing=False):
    """Apply a glitch pass to an RGBA image. power in 0..1"""
    w, h = img.size
    px = img.load()
    out = img.copy()

    # horizontal band displacement
    bands = int(1 + power * 6)
    for _ in range(bands):
        y0 = rnd.randrange(0, h)
        bh = rnd.randint(1, max(1, int(h * 0.18 * (0.4 + power))))
        dx = rnd.randint(-int(w * 0.3 * power) - 1, int(w * 0.3 * power) + 1)
        band = img.crop((0, y0, w, min(h, y0 + bh)))
        out.paste((0, 0, 0, 0), (0, y0, w, min(h, y0 + bh)))
        out.paste(band, (dx, y0), band)
        if dx > 0:
            out.paste(band, (dx - w, y0), band)
        else:
            out.paste(band, (dx + w, y0), band)

    # rgb channel split
    if split and power > 0.25:
        r, g, b, a = out.split()
        s = max(1, int(w * 0.04 * power))
        r = Image.merge("L", (r,)).transform(r.size, Image.AFFINE, (1, 0, s, 0, 1, 0))
        b = Image.merge("L", (b,)).transform(b.size, Image.AFFINE, (1, 0, -s, 0, 1, 0))
        a2 = Image.eval(a, lambda v: v)
        out = Image.merge("RGBA", (r, g, b, a2))

    # noisy pixels
    op = out.load()
    for _ in range(int(w * h * 0.03 * power)):
        x, y = rnd.randrange(w), rnd.randrange(h)
        if op[x, y][3] > 0:
            op[x, y] = rnd.choice(GLITCH_COLORS)

    # solid corrupted blocks
    for _ in range(int(power * 3)):
        bw, bh = rnd.randint(2, max(3, w // 6)), rnd.randint(1, max(2, h // 8))
        x0, y0 = rnd.randrange(w), rnd.randrange(h)
        col = rnd.choice(GLITCH_COLORS)
        for x in range(x0, min(w, x0 + bw)):
            for y in range(y0, min(h, y0 + bh)):
                if op[x, y][3] > 0:
                    op[x, y] = col

    # 'missing texture' magenta/black checker
    if missing and power > 0.3:
        cs = max(2, w // 16)
        x0, y0 = rnd.randrange(w - cs * 2), rnd.randrange(h - cs * 2)
        for i in range(2):
            for j in range(2):
                col = (255, 0, 255, 255) if (i + j) % 2 == 0 else (0, 0, 0, 255)
                for x in range(x0 + i * cs, x0 + (i + 1) * cs):
                    for y in range(y0 + j * cs, y0 + (j + 1) * cs):
                        if op[x, y][3] > 0:
                            op[x, y] = col

    # scanlines
    if scan and power > 0.5:
        for y in range(0, h, 2):
            for x in range(w):
                p = op[x, y]
                if p[3] > 0:
                    op[x, y] = shade(p, 0.7)
    return out


def anim_schedule(rnd, n):
    """Per frame (power, time): mostly calm with sudden glitch bursts."""
    seq = []
    for i in range(n):
        if i % 5 == 0:
            seq.append((0.0, rnd.randint(6, 14)))
        else:
            seq.append((rnd.uniform(0.35, 1.0), rnd.randint(1, 3)))
    return seq


# --------------------------------------------------------------------------
# Glitch Mace sprites (32x32)
# --------------------------------------------------------------------------
def mace_base(pal):
    S = 32
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    dark, mid, light, accent, glow = pal
    # handle (diagonal from bottom-left to head)
    d.line([(3, 29), (19, 13)], fill=shade(dark, 0.6), width=4)
    d.line([(3, 29), (19, 13)], fill=mid, width=2)
    d.line([(4, 28), (18, 14)], fill=light, width=1)
    # grip rings
    for t in (0.15, 0.32):
        x = 3 + (19 - 3) * t
        y = 29 - (29 - 13) * t
        d.rectangle([x - 2, y - 2, x + 2, y + 2], outline=accent)
    # pommel
    d.ellipse([0, 26, 6, 32], fill=accent, outline=dark)
    # head
    cx, cy, r = 23, 9, 7
    spikes = []
    for k in range(10):
        a = k * (2 * math.pi / 10)
        spikes.append((cx + math.cos(a) * (r + 3), cy + math.sin(a) * (r + 3)))
        spikes.append((cx + math.cos(a + math.pi / 10) * (r - 1),
                       cy + math.sin(a + math.pi / 10) * (r - 1)))
    d.polygon(spikes, fill=shade(dark, 0.7), outline=dark)
    d.ellipse([cx - r + 1, cy - r + 1, cx + r - 1, cy + r - 1], fill=mid, outline=dark)
    d.ellipse([cx - r + 3, cy - r + 3, cx + r - 4, cy + r - 4], fill=light)
    d.ellipse([cx - 2, cy - 2, cx + 2, cy + 2], fill=glow)
    # circuit lines on the head
    d.line([(cx - 5, cy + 2), (cx - 1, cy + 2), (cx - 1, cy + 5)], fill=glow)
    d.line([(cx + 5, cy - 2), (cx + 1, cy - 2), (cx + 1, cy - 5)], fill=glow)
    return im


def make_mace(name, pal, seed, missing):
    rnd = random.Random(seed)
    base = mace_base(pal)
    frames, times = [], []
    for power, t in anim_schedule(rnd, 24):
        frames.append(glitch(base, rnd, power, missing=missing) if power > 0 else base.copy())
        times.append(t)
    save_strip(name, frames, times)


make_mace("glitch_mace",
          (hexc("0b0f2e"), hexc("2342b8"), hexc("6fa8ff"), hexc("7a2cff"), hexc("00f0ff")), 11, False)
make_mace("glitch_mace_corrupted",
          (hexc("12001f"), hexc("5b1aa8"), hexc("c46bff"), hexc("ff1fb4"), hexc("ffffff")), 12, True)

# --------------------------------------------------------------------------
# Glitched Fragments (8 shapes, 32x32 each)
# --------------------------------------------------------------------------
FRAG_COLORS = ["3B6BFF", "7A3BFF", "FF3BD4", "3BFFF0", "3BFF7A", "FFB13B", "FF3B3B", "FFFFFF"]


def fragment_base(n, col):
    S = 32
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    rnd = random.Random(100 + n)
    c = hexc(col)
    cx, cy = 16, 16
    sides = 5 + n % 4
    pts = []
    for k in range(sides):
        a = k * 2 * math.pi / sides + rnd.uniform(-0.25, 0.25) + n
        rad = rnd.uniform(8, 14)
        pts.append((cx + math.cos(a) * rad, cy + math.sin(a) * rad))
    d.polygon(pts, fill=shade(c, 0.55), outline=hexc("05020f"))
    # facets
    for i in range(len(pts)):
        tri = [(cx, cy), pts[i], pts[(i + 1) % len(pts)]]
        f = 0.7 + 0.6 * ((i * 37 + n * 11) % 10) / 10
        d.polygon(tri, fill=shade(c, f))
    d.polygon(pts, outline=hexc("05020f"))
    # core spark
    d.ellipse([cx - 2, cy - 2, cx + 2, cy + 2], fill=(255, 255, 255, 255))
    # roman-ish tally marks so each shard is readable
    for i in range(n if n < 5 else 5):
        d.line([(4 + i * 2, 27), (4 + i * 2, 30)], fill=(255, 255, 255, 200))
    return im


for n in range(1, 9):
    rnd = random.Random(500 + n)
    base = fragment_base(n, FRAG_COLORS[n - 1])
    frames, times = [], []
    for power, t in anim_schedule(rnd, 20):
        frames.append(glitch(base, rnd, power, missing=(n % 2 == 0)) if power > 0 else base.copy())
        times.append(t)
    save_strip("fragment_%d" % n, frames, times)

# --------------------------------------------------------------------------
# Glitching altar pedestals (16x16 tile, animated)
# --------------------------------------------------------------------------
def pedestal_tile(col, seed):
    rnd = random.Random(seed)
    S = 16
    c = hexc(col)
    im = Image.new("RGBA", (S, S), shade(c, 0.12))
    px = im.load()
    for y in range(S):
        for x in range(S):
            v = rnd.random()
            if v < 0.25:
                px[x, y] = shade(c, 0.2)
            elif v < 0.30:
                px[x, y] = shade(c, 0.45)
    d = ImageDraw.Draw(im)
    # circuit traces
    for _ in range(4):
        x, y = rnd.randrange(S), rnd.randrange(S)
        for _ in range(3):
            nx = max(0, min(S - 1, x + rnd.choice([-6, -4, 0, 4, 6])))
            ny = max(0, min(S - 1, y + rnd.choice([-6, -4, 0, 4, 6])))
            d.line([(x, y), (nx, y), (nx, ny)], fill=shade(c, 0.9))
            x, y = nx, ny
    d.rectangle([0, 0, S - 1, S - 1], outline=shade(c, 0.35))
    return im


ALTAR_COLORS = FRAG_COLORS + ["B06BFF"]  # 9th = forge
for i, col in enumerate(ALTAR_COLORS):
    name = "altar_%d" % (i + 1) if i < 8 else "altar_forge"
    rnd = random.Random(900 + i)
    base = pedestal_tile(col, 700 + i)
    frames, times = [], []
    for power, t in anim_schedule(rnd, 16):
        fr = glitch(base, rnd, power, scan=False) if power > 0 else base.copy()
        frames.append(fr)
        times.append(t)
    save_strip(name, frames, times)

# --------------------------------------------------------------------------
# Blue screen (sky screen), 128x72 frames, four stages
# --------------------------------------------------------------------------
W, H = 128, 72
try:
    FONT = ImageFont.load_default(size=7)
    FONT_BIG = ImageFont.load_default(size=26)
except TypeError:
    FONT = ImageFont.load_default()
    FONT_BIG = FONT

BSOD = (0, 90, 200, 255)
LINES = ["A problem has been detected and",
         "reality has been shut down to",
         "prevent damage to your world.",
         "",
         "BLUE_SCREEN_OF_THE_WORLD",
         "",
         "STOP: 0x000000F8 (0xDEAD, 0xGLITCH)",
         "Collecting data for crash dump..."]


def bsod_clean(rnd, corrupt=0.0):
    im = Image.new("RGBA", (W, H), BSOD)
    d = ImageDraw.Draw(im)
    d.text((8, 4), ":(", fill=(255, 255, 255, 255), font=FONT_BIG)
    y = 34
    for ln in LINES:
        txt = ln
        if corrupt > 0:
            txt = "".join(c if rnd.random() > corrupt * 0.6 else rnd.choice("#@%&01?/\\|") for c in ln)
        d.text((8, y), txt, fill=(255, 255, 255, 255), font=FONT)
        y += 4 if ln == "" else 8
    return im


def stage_frames(stage, count, seed):
    rnd = random.Random(seed)
    frames, times = [], []
    for i in range(count):
        if stage == 1:
            fr = bsod_clean(rnd)
            if i % 4 == 3:
                fr = glitch(fr, rnd, 0.25, split=False, scan=False)
            t = 4
        elif stage == 2:
            fr = bsod_clean(rnd, 0.2)
            fr = glitch(fr, rnd, rnd.uniform(0.3, 0.7))
            if rnd.random() < 0.15:
                fr = Image.new("RGBA", (W, H), (0, 0, 0, 255))
            t = rnd.randint(1, 3)
        elif stage == 3:
            fr = bsod_clean(rnd, 0.7)
            fr = glitch(fr, rnd, rnd.uniform(0.8, 1.0), missing=True)
            fr = glitch(fr, rnd, 0.6)
            t = rnd.randint(1, 2)
        else:  # stage 4: the screen breaks apart (cracks, holes)
            fr = bsod_clean(rnd, 1.0)
            fr = glitch(fr, rnd, 1.0, missing=True)
            d = ImageDraw.Draw(fr)
            for _ in range(6):
                x, y = rnd.randrange(W), rnd.randrange(H)
                pts = [(x, y)]
                for _ in range(8):
                    x += rnd.randint(-14, 14)
                    y += rnd.randint(-10, 10)
                    pts.append((x, y))
                d.line(pts, fill=(0, 0, 0, 0), width=2)
            holes = int(i * 2 + 2)
            for _ in range(holes):
                x, y = rnd.randrange(W - 12), rnd.randrange(H - 8)
                d.rectangle([x, y, x + rnd.randint(4, 16), y + rnd.randint(3, 10)], fill=(0, 0, 0, 0))
            t = 2
        frames.append(fr)
        times.append(t)
    return frames, times


for s in range(1, 5):
    fr, tm = stage_frames(s, 16, 4000 + s)
    save_strip("blue_screen_%d" % s, fr, tm)

# --------------------------------------------------------------------------
# Models + item definitions
# --------------------------------------------------------------------------
def model_item(name, parent, tex):
    write_json(os.path.join(MOD, name + ".json"),
               {"parent": parent, "textures": {"layer0": "%s:item/%s" % (NS, tex)}})


def item_def(name):
    write_json(os.path.join(ITM, name + ".json"),
               {"model": {"type": "minecraft:model", "model": "%s:item/%s" % (NS, name)}})


# mace models (vanilla mace hold pose)
for nm in ("glitch_mace", "glitch_mace_corrupted"):
    model_item(nm, "minecraft:item/handheld_mace", nm)
    item_def(nm)

for n in range(1, 9):
    nm = "fragment_%d" % n
    model_item(nm, "minecraft:item/generated", nm)
    item_def(nm)


def cube(f, t, tex="#0"):
    face = {"uv": [0, 0, 16, 16], "texture": tex}
    return {"from": f, "to": t, "faces": {k: dict(face) for k in ("north", "south", "east", "west", "up", "down")}}


SLOTS = [(2, 2, 5), (12, 2, 5), (2, 12, 5), (12, 12, 5), (7, 2, 3), (7, 12, 3), (2, 7, 3), (12, 7, 3)]
SLOT_ORDER = [0, 3, 1, 2, 4, 5, 6, 7]


def pedestal(n, forge=False):
    els = [cube([1, 0, 1], [15, 2, 15]),
           cube([3, 2, 3], [13, 4, 13]),
           cube([5, 4, 5], [11, 12, 11]),
           cube([2, 12, 2], [14, 14, 14])]
    count = 8 if forge else n
    for k in range(count):
        sx, sz, sh = SLOTS[SLOT_ORDER[k]]
        sh = sh + (3 if forge else 0)
        els.append(cube([sx, 14, sz], [sx + 2, 14 + sh, sz + 2]))
    if forge:
        els.append(cube([6, 17, 6], [10, 21, 10]))
        els.append(cube([0, 0, 0], [16, 1, 16]))
    return els


for n in range(1, 9):
    nm = "altar_%d" % n
    write_json(os.path.join(MOD, nm + ".json"),
               {"textures": {"0": "%s:item/%s" % (NS, nm), "particle": "%s:item/%s" % (NS, nm)},
                "elements": pedestal(n)})
    item_def(nm)
write_json(os.path.join(MOD, "altar_forge.json"),
           {"textures": {"0": "%s:item/altar_forge" % NS, "particle": "%s:item/altar_forge" % NS},
            "elements": pedestal(8, True)})
item_def("altar_forge")

# blue screen plane (16 x 9, double sided, centred)
for s in range(1, 5):
    nm = "blue_screen_%d" % s
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    write_json(os.path.join(MOD, nm + ".json"),
               {"textures": {"0": "%s:item/%s" % (NS, nm), "particle": "%s:item/%s" % (NS, nm)},
                "elements": [{"from": [0, 3.5, 7.9], "to": [16, 12.5, 8.1],
                              "faces": {"north": {"uv": [16, 0, 0, 16], "texture": "#0"},
                                        "south": {"uv": [0, 0, 16, 16], "texture": "#0"}}}]})
    item_def(nm)

# --------------------------------------------------------------------------
# pack.mcmeta + icon + zip
# --------------------------------------------------------------------------
write_json(os.path.join(OUT, "pack.mcmeta"),
           {"pack": {"description": "§9Glitch Mace §8| §5The Last of the Final Glitch",
                     "min_format": 75, "max_format": 1000}})
ic = Image.new("RGBA", (64, 64), (0, 0, 30, 255))
ic.paste(Image.open(os.path.join(TEX, "glitch_mace.png")).crop((0, 0, 32, 32)).resize((64, 64), Image.NEAREST),
         (0, 0), Image.open(os.path.join(TEX, "glitch_mace.png")).crop((0, 0, 32, 32)).resize((64, 64), Image.NEAREST))
ic.save(os.path.join(OUT, "pack.png"))

zip_path = OUT.rstrip("/") + ".zip"
with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
    for folder, _, files in os.walk(OUT):
        for f in files:
            full = os.path.join(folder, f)
            z.write(full, os.path.relpath(full, OUT))
print("wrote", zip_path)

#!/usr/bin/env python3
"""Draws Evilify's logo and its (intentionally awful) album covers."""
import os, math, random
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(__file__), "..")
ART = os.path.join(ROOT, "www", "art")
RES = os.path.join(ROOT, "android", "res")
RED = (227, 22, 44)
BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
SERIF = "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf"
random.seed(13)

def font(size, path=BOLD): return ImageFont.truetype(path, size)

# ------------------------------------------------------------------ logo
def logo(size, bg=None):
    S = size * 4  # supersample
    im = Image.new("RGBA", (S, S), bg or (0, 0, 0, 0)); d = ImageDraw.Draw(im)
    c = S / 2; r = S * 0.36
    # horns
    for sx in (-1, 1):
        base_x = c + sx * r * 0.55
        d.polygon([(base_x - sx * r * 0.28, c - r * 0.72), (base_x + sx * r * 0.22, c - r * 0.9),
                   (base_x + sx * r * 0.42, c - r * 1.32)], fill=RED)
    # tail
    pts = [(c + r * 0.6 + t * r * 0.5, c + r * 0.75 + math.sin(t * 3.2) * r * 0.18) for t in [i / 30 for i in range(31)]]
    d.line(pts, fill=RED, width=int(S * 0.035))
    tx, ty = pts[-1]
    d.polygon([(tx - S * .03, ty - S * .05), (tx + S * .07, ty), (tx - S * .03, ty + S * .05)], fill=RED)
    d.ellipse([c - r, c - r, c + r, c + r], fill=RED)
    # three zigzag "sound waves", drooping into a frown
    for i, (w, y, th) in enumerate([(0.62, -0.30, .085), (0.50, 0.02, .07), (0.38, 0.30, .055)]):
        n = 9; pts = []
        for k in range(n + 1):
            x = c - r * w + (2 * r * w) * k / n
            droop = (abs(k - n / 2) / (n / 2)) ** 2 * r * 0.16
            zig = (r * 0.045) * (1 if k % 2 else -1)
            pts.append((x, c + y * r + droop + zig))
        d.line(pts, fill=(0, 0, 0), width=int(r * th), joint="curve")
    return im.resize((size, size), Image.LANCZOS)

# ------------------------------------------------------------------ covers
def wobbly(d, box, fill, outline=(0, 0, 0), width=6):
    x0, y0, x1, y1 = box
    j = lambda v: v + random.randint(-6, 6)
    d.polygon([(j(x0), j(y0)), (j(x1), j(y0)), (j(x1), j(y1)), (j(x0), j(y1))], fill=fill, outline=outline, width=width)

def text(d, xy, s, size, fill=(0, 0, 0), path=BOLD, angle_hint=None):
    d.text(xy, s, font=font(size, path), fill=fill)

def cover(name, bg, title, artist, draw_fn, title_fill=(0, 0, 0)):
    im = Image.new("RGB", (512, 512), bg); d = ImageDraw.Draw(im)
    draw_fn(d)
    # wrap title
    words, lines, cur = title.split(), [], ""
    for w in words:
        if len(cur + " " + w) > 14 and cur: lines.append(cur); cur = w
        else: cur = (cur + " " + w).strip()
    lines.append(cur)
    y = 22
    for ln in lines:
        text(d, (24 + random.randint(-4, 4), y), ln, 44, title_fill); y += 50
    text(d, (24, 470), artist, 22, title_fill)
    im.save(os.path.join(ART, name + ".png"))

def draw_omg(d):
    # a face, mouth wide open. Drawn with a mouse. During an earthquake.
    d.ellipse([110, 170, 410, 470], fill=(255, 214, 160), outline=(0, 0, 0), width=6)
    d.ellipse([180, 250, 230, 300], fill="white", outline="black", width=5)
    d.ellipse([290, 245, 345, 300], fill="white", outline="black", width=5)
    d.ellipse([197, 268, 213, 284], fill="black"); d.ellipse([310, 262, 326, 278], fill="black")
    d.ellipse([215, 340, 305, 440], fill=(90, 0, 0), outline="black", width=6)
    for x in (150, 360):
        d.line([(x, 180), (x - 30 if x < 200 else x + 30, 120)], fill="black", width=6)
    text(d, (330, 380), "!!!", 70, RED)

def draw_toaster(d):
    wobbly(d, (130, 250, 380, 430), (190, 190, 200))
    d.rectangle([180, 240, 230, 260], fill="black"); d.rectangle([280, 240, 330, 260], fill="black")
    d.line([(380, 320), (410, 320)], fill="black", width=10)
    for i in range(6):  # tears
        x = 200 + i * 22; d.ellipse([x, 330 + i * 9, x + 12, 352 + i * 9], fill=(80, 160, 255))
    d.ellipse([190, 290, 215, 315], fill="black"); d.ellipse([295, 290, 320, 315], fill="black")
    text(d, (40, 400), "goodbye", 26, (120, 60, 0))

def draw_recorder(d):
    d.line([(120, 460), (400, 180)], fill=(245, 240, 220), width=36)
    for k in range(6):
        x, y = 160 + k * 38, 420 - k * 38; d.ellipse([x - 8, y - 8, x + 8, y + 8], fill="black")
    for k in range(5):
        d.text((380 + k * 16, 150 - k * 22), "~", font=font(48), fill=RED)
    text(d, (30, 330), "LIVE", 40, (0, 0, 0))

def draw_microwave(d):
    wobbly(d, (90, 200, 430, 430), (230, 230, 230))
    d.rectangle([115, 225, 330, 405], fill=(30, 30, 30), outline="black", width=4)
    d.ellipse([170, 300, 270, 340], fill=(250, 200, 80))
    for k in range(3): d.rectangle([350, 240 + k * 50, 410, 275 + k * 50], fill=(60, 220, 60), outline="black", width=3)
    text(d, (350, 395), "0:00", 20, (0, 150, 0))
    text(d, (40, 445), "BEEP", 30, RED)

def draw_lego(d):
    wobbly(d, (150, 280, 370, 420), RED)
    for k in range(4):
        x = 170 + k * 50; d.ellipse([x, 255, x + 36, 290], fill=RED, outline="black", width=5)
    d.polygon([(80, 470), (60, 360), (120, 330), (150, 470)], fill=(255, 214, 160), outline="black", width=5)  # foot
    for k in range(8):
        a = k * math.pi / 4; d.line([(105, 330), (105 + 60 * math.cos(a), 330 + 60 * math.sin(a))], fill=(255, 230, 0), width=5)

def draw_aux(d):
    d.ellipse([150, 200, 350, 400], fill=(255, 214, 160), outline="black", width=6)
    d.rectangle([140, 180, 360, 230], fill=(0, 90, 255), outline="black", width=5)  # backwards cap
    d.rectangle([90, 200, 160, 225], fill=(0, 90, 255), outline="black", width=5)
    d.line([(200, 340), (300, 330)], fill="black", width=6)
    d.rectangle([185, 270, 235, 300], fill="black"); d.rectangle([265, 270, 315, 300], fill="black")  # shades
    d.line([(350, 380), (470, 470)], fill="black", width=8)
    text(d, (330, 300), "fire?", 30, RED)

def draw_wifi(d):
    for k, r in enumerate((180, 130, 80)):
        d.arc([256 - r, 380 - r, 256 + r, 380 + r], 220, 320, fill=(0, 0, 0), width=22)
    d.ellipse([240, 365, 272, 397], fill="black")
    text(d, (60, 420), "Bxx74??1", 36, (90, 50, 160), SERIF)

def draw_jingle(d):
    lg = logo(300); d._image.paste(lg, (106, 150), lg)
    text(d, (60, 440), "ONLY 1 SOUL/MO", 28, "white")

if __name__ == "__main__":
    os.makedirs(ART, exist_ok=True)
    cover("oh_my_god", (255, 230, 0), "Oh My God I Can't Believe This", "Gregory & The Disbelievers", draw_omg)
    cover("toaster", (250, 170, 90), "My Toaster Left Me", "Hank Crumbs", draw_toaster)
    cover("recorder", (140, 220, 255), "The Bus Is Late", "Mr. Dobbins' 3rd Grade", draw_recorder)
    cover("microwave", (30, 220, 120), "Is It Done Yet (Drop Mix)", "DJ Defrost", draw_microwave)
    cover("lego", (40, 0, 80), "I Stepped On A Lego", "Brick Ballad Machine", draw_lego, title_fill=(255, 255, 255))
    cover("aux", (255, 120, 200), "My Turn On The Aux", "Lil Bedtime", draw_aux)
    cover("wifi", (230, 220, 255), "The WiFi Password", "Grandma Feat. Nobody", draw_wifi)
    cover("jingle", (20, 20, 20), "Evilify Premium Jingle", "Evilify Corporate", draw_jingle, title_fill=RED)
    logo(512).save(os.path.join(ART, "logo.png"))
    logo(512, (18, 18, 18, 255)).save(os.path.join(ART, "icon.png"))
    for dens, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        os.makedirs(os.path.join(RES, f"mipmap-{dens}"), exist_ok=True)
        ic = Image.new("RGBA", (px, px), (0, 0, 0, 0))
        dd = ImageDraw.Draw(ic); dd.ellipse([0, 0, px - 1, px - 1], fill=(18, 18, 18))
        lg = logo(int(px * 0.9)); off = (px - lg.width) // 2; ic.paste(lg, (off, off + px // 20), lg)
        ic.save(os.path.join(RES, f"mipmap-{dens}", "ic_launcher.png"))
    print("art done")

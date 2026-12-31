#!/usr/bin/env python3
"""Jeyboard icon: a complete keyboard colored as M's head.

M-yellow keyboard body, pink cat ears (black inner) + pink headphone band
and ear cups, happy closed eyes, cream keys, light-pink spacebar with a
pink pig nose. Drawn supersampled with PIL, clean at small sizes.

Outputs:
  ~/workspace/your_files/jeyboard-icon.png          1024, dark background
  app/src/main/res/drawable-nodpi/m_icon.png        512, dark background
  app/src/main/res/drawable-xxxhdpi/ic_launcher_foreground.png  432 transparent
"""
from PIL import Image, ImageDraw, ImageFilter

S = 2048  # supersample canvas, design coordinates are in 1024 space
K = S / 1024.0

YELLOW_TOP = (255, 224, 130)
YELLOW_BOT = (250, 205, 92)
PINK = (244, 143, 177)
PINK_DARK = (232, 106, 150)
PINK_LIGHT = (251, 213, 225)   # belly / spacebar
NOSE = (247, 168, 192)
NOSE_DOT = (214, 92, 130)
BLACK = (38, 34, 40)
CREAM = (255, 252, 245)
KEY_SHADOW = (226, 183, 84)
BG = (16, 18, 28)


def xy(*vals):
    return [v * K for v in vals]


def rounded(d, box, radius, fill):
    d.rounded_rectangle(xy(*box), radius=radius * K, fill=fill)


def draw_keyboard(d, img):
    # headphone band first, cat ears (pink, black inner) over it
    d.arc(xy(150, 150, 874, 560), start=180, end=360, fill=PINK, width=int(34 * K))
    for cx, flip in ((250, 1), (774, -1)):
        ear = [(cx - 105 * flip, 330), (cx - 72 * flip, 132), (cx + 92 * flip, 256)]
        d.polygon(xy(*[c for p in ear for c in p]), fill=PINK)
        inner = [(cx - 60 * flip, 294), (cx - 46 * flip, 186), (cx + 46 * flip, 252)]
        d.polygon(xy(*[c for p in inner for c in p]), fill=BLACK)
    # keyboard body with vertical gradient
    body = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    bd = ImageDraw.Draw(body)
    for y in range(int(268 * K), int(892 * K)):
        t = (y / K - 268) / (892 - 268)
        col = tuple(int(YELLOW_TOP[i] + (YELLOW_BOT[i] - YELLOW_TOP[i]) * t) for i in range(3))
        bd.line([(96 * K, y), (928 * K, y)], fill=col + (255,))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle(xy(96, 268, 928, 892), radius=110 * K, fill=255)
    img.paste(body, (0, 0), mask)
    d = ImageDraw.Draw(img)
    # ear cups
    for box in ((52, 452, 168, 668), (856, 452, 972, 668)):
        rounded(d, box, 56, PINK)
        x0, y0, x1, y1 = box
        rounded(d, (x0 + 26, y0 + 26, x1 - 26, y1 - 26), 40, PINK_DARK)
    # happy closed eyes + cheeks
    for cx in (338, 686):
        d.arc(xy(cx - 58, 356, cx + 58, 452), start=200, end=340, fill=BLACK, width=int(17 * K))
    cheek = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    cd = ImageDraw.Draw(cheek)
    for cx in (252, 772):
        cd.ellipse(xy(cx - 56, 442, cx + 56, 518), fill=(244, 150, 160, 110))
    img.alpha_composite(cheek.filter(ImageFilter.GaussianBlur(18 * K)))
    d = ImageDraw.Draw(img)
    # key rows
    def key(box, fill=CREAM):
        x0, y0, x1, y1 = box
        rounded(d, (x0, y0 + 7, x1, y1 + 7), 26, KEY_SHADOW)
        rounded(d, box, 26, fill)
    for row, (y0, y1, n, x_start, x_end) in enumerate([
        (528, 618, 7, 168, 856),
        (644, 734, 6, 208, 816),
    ]):
        gap = 18
        w = (x_end - x_start - gap * (n - 1)) / n
        for i in range(n):
            x = x_start + i * (w + gap)
            key((x, y0, x + w, y1))
    # bottom row: side keys + pink spacebar with pig nose
    key((168, 760, 288, 850))
    key((736, 760, 856, 850))
    key((312, 760, 712, 850), fill=PINK_LIGHT)
    d.ellipse(xy(452, 772, 572, 838), fill=NOSE)
    for cx in (492, 532):
        d.ellipse(xy(cx - 13, 792, cx + 13, 820), fill=NOSE_DOT)
    return img


def render(size, background, scale=1.0):
    img = Image.new("RGBA", (S, S), background + (255,) if background else (0, 0, 0, 0))
    kb = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    draw_keyboard(ImageDraw.Draw(kb), kb)
    if scale != 1.0:
        small = kb.resize((int(S * scale), int(S * scale)), Image.LANCZOS)
        off = (S - small.width) // 2
        img.alpha_composite(small, (off, off))
    else:
        img.alpha_composite(kb)
    return img.resize((size, size), Image.LANCZOS)


if __name__ == "__main__":
    import os
    root = os.path.expanduser("~/workspace/jeyboard")
    render(1024, BG).convert("RGB").save(
        os.path.expanduser("~/workspace/your_files/jeyboard-icon.png"))
    # in-app / toolbar icon: transparent so it sits on any theme color
    render(512, None, scale=0.98).save(
        os.path.join(root, "app/src/main/res/drawable-nodpi/m_icon.png"))
    # adaptive-icon foreground: transparent, inside the safe zone
    render(432, None, scale=0.80).save(
        os.path.join(root, "app/src/main/res/drawable-xxxhdpi/ic_launcher_foreground.png"))
    print("icon written")

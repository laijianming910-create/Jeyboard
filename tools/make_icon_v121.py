#!/usr/bin/env python3
"""Jeyboard 1.2.1 icon: same M half-body artwork, but the J (left hand)
and M (right hand) letters redrawn much bigger, bolder and high-contrast
(deep pink fill, white + dark outline) so they are unmistakable at
launcher small size. The cream letters on yellow were too low-contrast.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

HOME = Path.home()
SRC = HOME / "workspace/jeyboard/tools/icon-gen/jeyboard-icon-120.png"  # 1.2.0 artwork
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"


def letter_layer(ch: str, size: int, angle: float) -> Image.Image:
    pad = 60
    font = ImageFont.truetype(FONT, size)
    tmp = Image.new("RGBA", (size + pad * 2, size + pad * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(tmp)
    # dark outer outline, then white inner outline, then deep-pink fill
    d.text((pad, pad), ch, font=font, fill=(216, 27, 96, 255),
           stroke_width=26, stroke_fill=(40, 8, 24, 255))
    d.text((pad, pad), ch, font=font, fill=(216, 27, 96, 255),
           stroke_width=13, stroke_fill=(255, 255, 255, 255))
    bbox = tmp.getchannel("A").getbbox()
    tmp = tmp.crop(bbox)
    return tmp.rotate(angle, expand=True, resample=Image.BICUBIC)


def main() -> None:
    icon = Image.open(SRC).convert("RGB")
    assert icon.size == (1024, 1024)
    # J over the left hand, M over the right hand; larger than the
    # original cream letters and tilted like held signs.
    j = letter_layer("J", 360, 7)
    m = letter_layer("M", 330, -7)
    icon.paste(j, (215 - j.width // 2, 645 - j.height // 2), j)
    icon.paste(m, (805 - m.width // 2, 645 - m.height // 2), m)

    out_png = HOME / "workspace/your_files/jeyboard-icon.png"
    icon.save(out_png)

    res = HOME / "workspace/jeyboard/app/src/main/res"
    # toolbar + main-app header icon
    icon.resize((512, 512), Image.LANCZOS).save(
        res / "drawable-nodpi/m_icon.webp", quality=92)
    # adaptive-icon foreground: artwork inside the 112..912 safe zone
    fg = Image.new("RGBA", (1024, 1024), (0, 0, 0, 0))
    fg.paste(icon.resize((800, 800), Image.LANCZOS), (112, 112))
    fg.save(res / "drawable-xxxhdpi/ic_launcher_foreground.webp", quality=92)

    small = icon.resize((96, 96), Image.LANCZOS)
    small.save("/tmp/jeyboard-icon-96.png")
    print("icon written:", out_png, "J layer", j.size, "M layer", m.size)


if __name__ == "__main__":
    main()

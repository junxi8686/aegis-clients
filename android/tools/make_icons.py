"""Generate legacy launcher icons (square + round) for ChatUI.

Same approach as HelloDemo/tools/make_icons.py: plain Pillow, no external assets.
"""
from pathlib import Path

from PIL import Image, ImageDraw

RES = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "res"
SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

BG = (0, 106, 103, 255)
FG = (255, 255, 255, 255)
DOT = (0, 106, 103, 255)


def draw_icon(size: int, round_shape: bool) -> Image.Image:
    s = size
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    if round_shape:
        d.ellipse([0, 0, s - 1, s - 1], fill=BG)
    else:
        d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * 0.24), fill=BG)

    # speech bubble
    left, top, right, bottom = s * 0.22, s * 0.24, s * 0.78, s * 0.62
    d.rounded_rectangle([left, top, right, bottom], radius=int(s * 0.10), fill=FG)
    # tail
    d.polygon(
        [(s * 0.30, bottom - s * 0.02), (s * 0.44, bottom - s * 0.02), (s * 0.33, bottom + s * 0.10)],
        fill=FG,
    )
    # three dots
    r = s * 0.045
    for cx in (0.38, 0.50, 0.62):
        d.ellipse([s * cx - r, s * 0.43 - r, s * cx + r, s * 0.43 + r], fill=BG)
    return img


def main() -> None:
    for density, size in SIZES.items():
        out = RES / f"mipmap-{density}"
        out.mkdir(parents=True, exist_ok=True)
        draw_icon(size, False).save(out / "ic_launcher.png")
        draw_icon(size, True).save(out / "ic_launcher_round.png")
        print(f"wrote {out} ({size}px)")


if __name__ == "__main__":
    main()

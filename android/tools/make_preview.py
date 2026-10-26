"""Compose the 11 UI screenshots into one preview grid (for chatting / docs)."""
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app" / "screenshots"
OUT = ROOT / "preview-grid.png"

# Curated 12 for the 4x3 grid; the rest stay available in app/screenshots.
NAMES = [
    "01-servers",
    "02-add-server",
    "03-verify",
    "04-login",
    "06-recovery",
    "07-home",
    "08-contacts",
    "09-me",
    "10-settings",
    "11-chat",
    "12-archive",
    "13-edit-profile",
    "14-admin",
    "23-other-accounts",
    "21-add-friend",
    "25-friend-profile",
]

COLS = 4
CELL_W = 280
GAP = 12
MARGIN = 24
BG = (24, 26, 27)


def main() -> None:
    files = [SRC / f"{name}.png" for name in NAMES if (SRC / f"{name}.png").exists()]
    if not files:
        raise SystemExit(f"no screenshots in {SRC}")

    images = [Image.open(f).convert("RGB") for f in files]
    ratio = images[0].height / images[0].width
    cell_h = int(CELL_W * ratio)
    rows = (len(images) + COLS - 1) // COLS

    width = MARGIN * 2 + COLS * CELL_W + (COLS - 1) * GAP
    height = MARGIN * 2 + rows * cell_h + (rows - 1) * GAP

    canvas = Image.new("RGB", (width, height), BG)
    for index, image in enumerate(images):
        row, col = divmod(index, COLS)
        x = MARGIN + col * (CELL_W + GAP)
        y = MARGIN + row * (cell_h + GAP)
        canvas.paste(image.resize((CELL_W, cell_h), Image.LANCZOS), (x, y))

    canvas.save(OUT)
    print(f"{OUT} {width}x{height} from {len(images)} screens")


if __name__ == "__main__":
    main()



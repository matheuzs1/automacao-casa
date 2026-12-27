"""Puts a night-sky card behind the transparent widget captures, so the picker's light page doesn't hide them."""
import glob
import sys

from PIL import Image, ImageDraw

TOP, BOTTOM = (24, 18, 62), (122, 52, 128)
MARGIN, RADIUS = 36, 72

for path in glob.glob(sys.argv[1] + "/preview_*.png"):
    widget = Image.open(path).convert("RGBA")
    w, h = widget.width + 2 * MARGIN, widget.height + 2 * MARGIN
    sky = Image.new("RGB", (1, h))
    for y in range(h):
        sky.putpixel((0, y), tuple(round(a + (b - a) * y / h) for a, b in zip(TOP, BOTTOM)))
    card = sky.resize((w, h)).convert("RGBA")
    card.alpha_composite(widget, (MARGIN, MARGIN))
    mask = Image.new("L", (w * 2, h * 2))
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, w * 2 - 1, h * 2 - 1), RADIUS * 2, fill=255)
    card.putalpha(mask.resize((w, h)))
    card.save(path, optimize=True)

"""Renders the app icon (AC unit + airflow on a blue squircle) to a multi-size .ico."""
import sys
from PIL import Image, ImageDraw

S = 1024  # supersampled canvas


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(len(a)))


def render():
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))

    # Vertical gradient clipped to a rounded square.
    grad = Image.new("RGBA", (S, S))
    top, bottom = (92, 190, 255, 255), (24, 104, 226, 255)
    gd = ImageDraw.Draw(grad)
    for y in range(S):
        gd.line([(0, y), (S, y)], fill=lerp(top, bottom, y / S))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([40, 40, S - 40, S - 40], radius=230, fill=255)
    img.paste(grad, (0, 0), mask)

    d = ImageDraw.Draw(img)
    # AC body.
    d.rounded_rectangle([190, 250, 834, 500], radius=70, fill=(255, 255, 255, 255))
    # Air outlet slot.
    d.rounded_rectangle([270, 430, 754, 458], radius=14, fill=(24, 104, 226, 200))
    # Status LED.
    d.ellipse([720, 312, 760, 352], fill=(92, 190, 255, 255))

    # Airflow: three soft waves, stroked by stamping discs for smooth round edges.
    import math
    r = 24
    for x in (340, 512, 684):
        for k in range(0, 401):
            t = k / 400
            y = 565 + t * 250
            dx = 30 * math.sin(t * math.pi * 2)
            d.ellipse([x + dx - r, y - r, x + dx + r, y + r], fill=(255, 255, 255, 235))
    return img


def main(out_ico, out_png):
    big = render()
    sizes = [16, 20, 24, 32, 40, 48, 64, 96, 128, 256]
    frames = [big.resize((s, s), Image.LANCZOS) for s in sizes]
    frames[-1].save(out_ico, format="ICO", sizes=[(s, s) for s in sizes], append_images=frames[:-1])
    big.resize((256, 256), Image.LANCZOS).save(out_png)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])

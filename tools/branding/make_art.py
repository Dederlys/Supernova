"""Draws the Supernova launcher art (banner and app icon) with Pillow only.

Usage: python make_art.py <output directory>
Writes launcher_banner.jpg, app_icon.png, ic_launcher_background.png and
ic_launcher_foreground.png. The drawing is deterministic (fixed seed).
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

FONT = "C:/Windows/Fonts/bahnschrift.ttf"
SPACE_TOP = (9, 8, 28)
SPACE_BOTTOM = (30, 14, 58)


def space(width, height, seed):
    """Dark vertical gradient with a field of small stars."""
    img = Image.new("RGB", (width, height))
    draw = ImageDraw.Draw(img)
    for y in range(height):
        t = y / max(1, height - 1)
        draw.line(
            [(0, y), (width, y)],
            fill=tuple(round(a + (b - a) * t) for a, b in zip(SPACE_TOP, SPACE_BOTTOM)),
        )
    rng = random.Random(seed)
    for _ in range(width * height // 2600):
        x, y = rng.randrange(width), rng.randrange(height)
        level = rng.randint(90, 255)
        radius = rng.choice((0, 0, 0, 1))
        draw.ellipse(
            [x - radius, y - radius, x + radius, y + radius],
            fill=(level, level, min(255, level + 20)),
        )
    return img


def burst(size, seed):
    """An exploding star on black, to be added (screen) over a background."""
    layer = Image.new("RGB", (size, size))
    draw = ImageDraw.Draw(layer)
    c = size / 2
    rng = random.Random(seed)

    # Outer shell: a soft ring of gas
    ring = Image.new("RGB", (size, size))
    rd = ImageDraw.Draw(ring)
    r = size * 0.30
    rd.ellipse([c - r, c - r, c + r, c + r], outline=(255, 96, 60), width=max(2, size // 60))
    r = size * 0.36
    rd.ellipse([c - r, c - r, c + r, c + r], outline=(150, 70, 220), width=max(2, size // 90))
    ring = ring.filter(ImageFilter.GaussianBlur(size / 45))

    # Rays
    for i in range(64):
        angle = rng.uniform(0, math.tau)
        length = size * rng.uniform(0.18, 0.48)
        width = max(1, round(size / 300 * rng.uniform(0.6, 2.2)))
        tint = rng.choice(((255, 214, 150), (255, 150, 90), (255, 240, 210), (200, 140, 255)))
        draw.line(
            [(c, c), (c + math.cos(angle) * length, c + math.sin(angle) * length)],
            fill=tint,
            width=width,
        )
    # Four long spikes
    for k in range(4):
        angle = math.pi / 4 + k * math.pi / 2
        length = size * 0.5
        draw.line(
            [(c, c), (c + math.cos(angle) * length, c + math.sin(angle) * length)],
            fill=(255, 235, 200),
            width=max(2, size // 150),
        )
    rays = layer.filter(ImageFilter.GaussianBlur(size / 220))
    glow = layer.filter(ImageFilter.GaussianBlur(size / 28))

    # Core: stacked discs from orange to white
    core = Image.new("RGB", (size, size))
    cd = ImageDraw.Draw(core)
    for radius, colour in (
        (0.20, (120, 40, 30)),
        (0.15, (220, 90, 40)),
        (0.105, (255, 170, 70)),
        (0.07, (255, 225, 150)),
        (0.04, (255, 255, 245)),
    ):
        r = size * radius
        cd.ellipse([c - r, c - r, c + r, c + r], fill=colour)
    core = core.filter(ImageFilter.GaussianBlur(size / 38))

    out = ImageChops.screen(ring, glow)
    out = ImageChops.screen(out, rays)
    return ImageChops.screen(out, core)


def paste_screen(background, layer, centre):
    """Adds a black-backed layer over the background, centred at a point."""
    canvas = Image.new("RGB", background.size)
    canvas.paste(layer, (round(centre[0] - layer.width / 2), round(centre[1] - layer.height / 2)))
    return ImageChops.screen(background, canvas)


def title(img, text, centre, height, tracking):
    """Letter-spaced title with a soft glow behind it."""
    font = ImageFont.truetype(FONT, height)
    try:
        font.set_variation_by_name("Bold")
    except (OSError, ValueError):
        pass
    widths = [font.getlength(ch) for ch in text]
    total = sum(widths) + tracking * (len(text) - 1)
    x = centre[0] - total / 2
    y = centre[1]

    glow = Image.new("RGB", img.size)
    gd = ImageDraw.Draw(glow)
    xi = x
    for ch, w in zip(text, widths):
        gd.text((xi, y), ch, font=font, fill=(255, 120, 60), anchor="lm")
        xi += w + tracking
    img = ImageChops.screen(img, glow.filter(ImageFilter.GaussianBlur(height / 5)))

    draw = ImageDraw.Draw(img)
    xi = x
    for ch, w in zip(text, widths):
        draw.text((xi + 2, y + 3), ch, font=font, fill=(40, 12, 30), anchor="lm")
        draw.text((xi, y), ch, font=font, fill=(255, 244, 228), anchor="lm")
        xi += w + tracking
    return img


def main(out_dir):
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)

    # Banner shown at the top of the home screen (same size as the one it replaces)
    banner = space(1080, 537, seed=7)
    banner = paste_screen(banner, burst(620, seed=11), (250, 250))
    banner = title(banner, "SUPERNOVA", (690, 250), 92, 10)
    banner.save(out / "launcher_banner.jpg", quality=90)

    # Adaptive icon: full-bleed background, and a foreground kept inside the safe zone
    background = space(1080, 1080, seed=3)
    background.save(out / "ic_launcher_background.png")

    star = burst(700, seed=11)
    alpha = star.convert("L").point(lambda v: min(255, round(v * 1.6)))
    foreground = Image.new("RGBA", (1080, 1080), (0, 0, 0, 0))
    star_rgba = star.convert("RGBA")
    star_rgba.putalpha(alpha)
    foreground.paste(star_rgba, (190, 190), star_rgba)
    foreground.save(out / "ic_launcher_foreground.png")

    # Legacy square icon
    icon = paste_screen(space(512, 512, seed=3), burst(470, seed=11), (256, 256))
    icon.save(out / "app_icon.png")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ".")

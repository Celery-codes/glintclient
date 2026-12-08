"""Draws the Glint cape textures and writes catalog.json.

Each cape is a vanilla 64x32 cape texture. Animated capes are a vertical strip of
frames (64 x 32*frames); the mod and the launcher show one frame at a time. Layout of
one frame (same as Minecraft's cape textures):

    top (1,0)-(10,0)   bottom (11,0)-(20,0)
    left (0,1..16)  outer face (1..10, 1..16)  right (11, 1..16)  inner face (12..21, 1..16)

Run with `python scripts/make-capes.py` from the `capes` folder. No dependencies.
"""
import json
import math
import os
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "public", "capes")
CATALOG = os.path.join(HERE, "..", "catalog.json")

# Brand colors from branding/tokens.json.
ACCENT = (0xF2, 0xC1, 0x4E)
ACCENT_HOVER = (0xF7, 0xD2, 0x7A)
BG = (0x0C, 0x10, 0x18)
SURFACE = (0x12, 0x18, 0x24)
RAISED = (0x1A, 0x22, 0x31)
BORDER = (0x27, 0x31, 0x42)
MUTED = (0x93, 0xA0, 0xB5)
SUCCESS = (0x5F, 0xD0, 0x8A)
WARNING = (0xF0, 0x93, 0x4B)
DANGER = (0xF0, 0x70, 0x6A)


def png(width, height, pixels):
    """Encode RGBA rows (list of rows of (r,g,b,a)) as a PNG."""
    raw = bytearray()
    for row in pixels:
        raw.append(0)
        for r, g, b, a in row:
            raw += bytes((r, g, b, a))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + chunk(b"IEND", b"")
    )


def mix(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


class Frame:
    """One 64x32 cape frame, drawn through the face helpers."""

    def __init__(self):
        self.px = [[(0, 0, 0, 0) for _ in range(64)] for _ in range(32)]

    def set(self, x, y, rgb):
        self.px[y][x] = (*rgb, 255)

    def fill(self, x0, y0, w, h, rgb):
        for y in range(y0, y0 + h):
            for x in range(x0, x0 + w):
                self.set(x, y, rgb)

    def outer(self, x, y, rgb):
        """Pixel on the face you see on a player's back; x 0..9, y 0..15."""
        self.set(1 + x, 1 + y, rgb)

    def inner(self, x, y, rgb):
        self.set(12 + x, 1 + y, rgb)

    def edges(self, rgb):
        self.fill(1, 0, 20, 1, rgb)      # top and bottom strips
        self.fill(0, 1, 1, 16, rgb)      # left
        self.fill(11, 1, 1, 16, rgb)     # right


def cape_glint(frames):
    """Navy with the Glint sparkle, which twinkles."""
    out = []
    for f in range(frames):
        t = f / frames
        fr = Frame()
        fr.edges(BORDER)
        for y in range(16):
            for x in range(10):
                fr.outer(x, y, mix(SURFACE, RAISED, y / 15))
                fr.inner(x, y, mix(BG, SURFACE, y / 15))
        # Border line around the outer face.
        for x in range(10):
            fr.outer(x, 0, BORDER)
            fr.outer(x, 15, BORDER)
        for y in range(16):
            fr.outer(0, y, BORDER)
            fr.outer(9, y, BORDER)
        # The sparkle: a cross whose arms breathe between 1 and 3 pixels.
        pulse = (math.sin(t * 2 * math.pi) + 1) / 2
        arm = 1 + round(pulse * 2)
        cx, cy = 4, 7
        core = mix(ACCENT, ACCENT_HOVER, pulse)
        for d in range(-arm, arm + 1):
            shade = mix(core, SURFACE, abs(d) / (arm + 1) * 0.8)
            fr.outer(cx + d, cy, shade)
            fr.outer(cx, cy + d, shade)
        fr.outer(cx + 1, cy, mix(core, SURFACE, 1 / (arm + 1) * 0.8))
        # Two small stars that take turns.
        if pulse > 0.5:
            fr.outer(7, 3, ACCENT)
        else:
            fr.outer(2, 12, ACCENT)
        out.append(fr)
    return out


def cape_ember(frames):
    """Dark red with embers drifting upward."""
    out = []
    dark = (0x2A, 0x0B, 0x0B)
    glow = (0x7A, 0x1E, 0x12)
    embers = [(1, 0.0), (4, 0.35), (7, 0.6), (2, 0.8), (8, 0.15), (5, 0.9)]
    for f in range(frames):
        t = f / frames
        fr = Frame()
        fr.edges(dark)
        for y in range(16):
            for x in range(10):
                fr.outer(x, y, mix(glow, dark, y / 15))
                fr.inner(x, y, mix(dark, BG, y / 15))
        for x, phase in embers:
            # Each ember rises over the loop, fading as it goes.
            p = (t + phase) % 1.0
            y = 15 - int(p * 15)
            heat = 1 - p
            fr.outer(x, y, mix(DANGER, WARNING, heat))
            if y + 1 <= 15:
                fr.outer(x, y + 1, mix(glow, DANGER, heat * 0.6))
        out.append(fr)
    return out


def cape_aurora(frames):
    """Bands of green and blue drifting like the northern lights."""
    out = []
    sky = (0x0B, 0x14, 0x22)
    blue = (0x4F, 0xB3, 0xE8)
    for f in range(frames):
        t = f / frames
        fr = Frame()
        fr.edges(sky)
        for y in range(16):
            for x in range(10):
                wave = math.sin((x / 10 + t) * 2 * math.pi) * 2.5 + math.sin((x / 5 - t) * 2 * math.pi)
                center = 6 + wave
                dist = abs(y - center)
                strength = max(0.0, 1 - dist / 4)
                tint = mix(SUCCESS, blue, (x + f) % 10 / 10)
                fr.outer(x, y, mix(sky, tint, strength * 0.9))
                fr.inner(x, y, mix(sky, BG, y / 15))
        # A few stars.
        for sx, sy in ((1, 13), (8, 12), (5, 14)):
            fr.outer(sx, sy, MUTED)
        out.append(fr)
    return out


def cape_slate():
    """Plain and quiet: gray-blue with one gold stripe."""
    fr = Frame()
    fr.edges(BORDER)
    for y in range(16):
        for x in range(10):
            fr.outer(x, y, mix(RAISED, BORDER, y / 15))
            fr.inner(x, y, mix(SURFACE, BG, y / 15))
    for y in range(16):
        x = 9 - y * 10 // 16
        fr.outer(x, y, ACCENT)
        if x + 1 <= 9:
            fr.outer(x + 1, y, mix(ACCENT, RAISED, 0.5))
    return [fr]


CAPES = [
    ("glint", "Glint", 150, lambda: cape_glint(12)),
    ("ember", "Ember", 100, lambda: cape_ember(16)),
    ("aurora", "Aurora", 120, lambda: cape_aurora(16)),
    ("slate", "Slate", 0, cape_slate),
]


def main():
    os.makedirs(OUT, exist_ok=True)
    catalog = []
    for cape_id, name, frame_ms, draw in CAPES:
        frames = draw()
        rows = []
        for fr in frames:
            rows.extend(fr.px)
        with open(os.path.join(OUT, f"{cape_id}.png"), "wb") as f:
            f.write(png(64, 32 * len(frames), rows))
        catalog.append(
            {
                "id": cape_id,
                "name": name,
                "frames": len(frames),
                "frame_ms": frame_ms if len(frames) > 1 else 0,
                "file": f"capes/{cape_id}.png",
            }
        )
        print(f"{cape_id}: {len(frames)} frame(s)")
    with open(CATALOG, "w", encoding="utf-8", newline="\n") as f:
        json.dump({"capes": catalog}, f, indent=2)
        f.write("\n")


if __name__ == "__main__":
    main()

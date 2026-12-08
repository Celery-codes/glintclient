# Makes what the mod's smooth text is drawn from. Needs fontTools (pip install fonttools).
#
#   python tools/make-fonts.py <path to Archivo[wdth,wght].ttf>
#
# (the variable font is in Google Fonts' repository under ofl/archivo). It writes, under
# src/client/resources/assets/glintclient:
#
#   font/archivo-expanded-bold.ttf   the launcher's heading face: Archivo at width 125, weight 700
#
# Ordinary text is not made here: it is Inter (font/inter-medium.ttf, and inter-semibold.ttf
# for the bolder face), copied as they are from Inter's release (github.com/rsms/inter,
# extras/ttf). The user asked for SF Pro, which Apple does not license for this; Inter is
# the free face drawn closest to it.
#   font/text_N.json, wide_N.json, head_N.json, bold_N.json   for N = 1..8 screen pixels per GUI pixel
#   ui/wordmark.txt                  the outline of "Glint" in the heading face
#
# Why a font per N: the game draws text from pictures of the letters and does not smooth
# them when it shrinks or stretches them. A letter is only clean when its picture was
# made for exactly the number of screen pixels it covers, so there is one set per scale.
import os
import sys

from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "..", "src", "client", "resources", "assets", "glintclient")
SCALES = range(1, 9)
# name -> (font file, size in GUI pixels)
FACES = {
    "text": ("inter-medium.ttf", 9.0),
    "wide": ("archivo-expanded-bold.ttf", 9.0),
    "head": ("archivo-expanded-bold.ttf", 14.0),
    # The text face, bolder: for buttons on the list screens and ones too narrow for the wide face.
    "bold": ("inter-semibold.ttf", 9.0),
    # The other text face the menu's Font setting offers: Figtree Medium and SemiBold, copied
    # as they are from Figtree's repository (github.com/erikdkennedy/figtree, fonts/ttf).
    "figtree_text": ("figtree-medium.ttf", 9.0),
    "figtree_bold": ("figtree-semibold.ttf", 9.0),
}
# The launcher sets its headings a little tight.
TRACKING = -0.012


def main():
    variable = TTFont(sys.argv[1])
    wide = instantiateVariableFont(variable, {"wght": 700, "wdth": 125}, static=True)
    wide.save(os.path.join(ASSETS, "font", "archivo-expanded-bold.ttf"))

    for name, (file, size) in FACES.items():
        for scale in SCALES:
            with open(os.path.join(ASSETS, "font", f"{name}_{scale}.json"), "w", newline="\n") as out:
                out.write(
                    "{\n\t\"providers\": [\n"
                    "\t\t{\n"
                    "\t\t\t\"type\": \"ttf\",\n"
                    f"\t\t\t\"file\": \"glintclient:{file}\",\n"
                    f"\t\t\t\"size\": {size},\n"
                    f"\t\t\t\"oversample\": {float(scale)},\n"
                    "\t\t\t\"shift\": [0.0, 0.0]\n"
                    "\t\t},\n"
                    "\t\t{\n\t\t\t\"type\": \"reference\",\n\t\t\t\"id\": \"minecraft:default\"\n\t\t}\n"
                    "\t]\n}\n"
                )

    wordmark(wide)


def flatten(pen_value, steps=10):
    """A glyph's recorded outline as closed runs of points; curves become short lines."""
    contours = []
    points = []
    at = (0, 0)
    for kind, args in pen_value:
        if kind == "moveTo":
            points = [args[0]]
            at = args[0]
        elif kind == "lineTo":
            points.append(args[0])
            at = args[0]
        elif kind == "qCurveTo":
            # TrueType: a run of off-curve points, with the on-curve points between them implied.
            controls = list(args[:-1])
            end = args[-1]
            start = at
            for i, control in enumerate(controls):
                if i + 1 < len(controls):
                    following = controls[i + 1]
                    to = ((control[0] + following[0]) / 2, (control[1] + following[1]) / 2)
                else:
                    to = end
                for step in range(1, steps + 1):
                    t = step / steps
                    u = 1 - t
                    points.append((u * u * start[0] + 2 * u * t * control[0] + t * t * to[0],
                                   u * u * start[1] + 2 * u * t * control[1] + t * t * to[1]))
                start = to
            at = end
        elif kind in ("closePath", "endPath"):
            if len(points) > 2:
                contours.append(points)
            points = []
        else:
            raise ValueError(kind)
    return contours


def wordmark(font):
    glyphs = font.getGlyphSet()
    cmap = font.getBestCmap()
    cap = font["OS/2"].sCapHeight
    em = font["head"].unitsPerEm
    x = 0.0
    contours = []
    for letter in "Glint":
        name = cmap[ord(letter)]
        pen = DecomposingRecordingPen(glyphs)
        glyphs[name].draw(pen)
        for contour in flatten(pen.value):
            # In cap heights, from the top of the capitals down.
            contours.append([((x + px) / cap, (cap - py) / cap) for px, py in contour])
        x += font["hmtx"][name][0] + TRACKING * em
    left = min(px for contour in contours for px, _ in contour)
    right = max(px for contour in contours for px, _ in contour)
    top = min(py for contour in contours for _, py in contour)
    bottom = max(py for contour in contours for _, py in contour)
    with open(os.path.join(ASSETS, "ui", "wordmark.txt"), "w", newline="\n") as out:
        # The box the letters fill: left, top, right, bottom.
        out.write(f"{left:.4f} {top:.4f} {right:.4f} {bottom:.4f}\n")
        for contour in contours:
            out.write(" ".join(f"{px:.4f},{py:.4f}" for px, py in contour) + "\n")
    print(f"wordmark: {len(contours)} outlines, box {left:.3f} {top:.3f} {right:.3f} {bottom:.3f}")


main()

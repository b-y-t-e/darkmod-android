#!/usr/bin/env python3
"""Makes the app's icon and the pictures of its first screen from the game's own art, because that screen is shown before the game files are there.

usage: python tools/art.py D:\\Games\\TheDarkMod      (needs Pillow; the results are in the repository, so this is only for changing them)
"""
import io, sys, zipfile
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw, ImageEnhance, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/app/src/main/res/drawable-nodpi"
if len(sys.argv) != 2: sys.exit(__doc__)
pack = zipfile.ZipFile(Path(sys.argv[1]) / "tdm_gui01.pk4")
art = lambda name: Image.open(io.BytesIO(pack.read(f"dds/guis/assets/{name}.dds"))).convert("RGBA")
S = 432			# an adaptive icon: 108 units, of which launchers show the 72 in the middle


def disc(size, edge=0):
    m = Image.new("L", (size * 4, size * 4))
    ImageDraw.Draw(m).ellipse((edge * 4, edge * 4, (size - edge) * 4 - 1, (size - edge) * 4 - 1), fill=255)
    return m.resize((size, size), Image.LANCZOS)


# the clock of the game's title picture, with light behind it
size = 296
clock = art("splash/launch_5x4").convert("RGB").crop((357, 335, 657, 700)).resize((size, size), Image.LANCZOS)
clock = ImageEnhance.Brightness(ImageEnhance.Color(clock).enhance(0.95)).enhance(2.1)
light = Image.radial_gradient("L").resize((size, size)).point(lambda v: max(0, 255 - int(v * 1.35)))
glow = Image.composite(Image.new("RGB", (size, size), (246, 176, 74)), Image.new("RGB", (size, size), (120, 44, 14)), light)
inside = Image.new("L", (size, size))
inside.paste(disc(size - 58), (29, 29))
dark = clock.convert("L").point(lambda v: 255 - min(255, v * 3))		# the gaps between the wheels
clock = Image.composite(glow, clock, ImageChops.multiply(inside, dark).filter(ImageFilter.GaussianBlur(0.6)))

back = ImageEnhance.Brightness(art("mainmenu/background_empty").convert("RGB").crop((150, 150, 870, 870)).resize((S, S), Image.LANCZOS)).enhance(1.25)
halo = Image.new("L", (S, S))
at = (S - size) // 2
halo.paste(disc(size), (at, at))
back = Image.composite(Image.new("RGB", (S, S), (170, 62, 16)), back, halo.filter(ImageFilter.GaussianBlur(16)).point(lambda v: int(v * 0.8)))
back.paste(clock, (at, at), disc(size, 2))
back.save(RES / "icon_back.webp", quality=92)

# the thief
thief = art("mainmenu/sidefigure1")
body = thief.crop((60, 60, 420, 700))
clean = body.split()[3].point(lambda v: 255 if v > 200 else int(v * 1.2) if v > 90 else 0)
for box in ((193, 0, 360, 135), (199, 0, 360, 185), (235, 0, 360, 262)): ImageDraw.Draw(clean).rectangle(box, fill=0)		# the bow, too thin for an icon
ImageDraw.Draw(clean).polygon(((234, 262), (300, 345), (300, 420), (360, 420), (360, 0), (234, 0)), fill=0)
body.putalpha(clean)
k = 0.72
body = body.resize((int(body.width * k), int(body.height * k)), Image.LANCZOS)
rgb = ImageEnhance.Contrast(ImageEnhance.Brightness(body.convert("RGB")).enhance(1.35)).enhance(1.2)
body = Image.merge("RGBA", (*rgb.split(), body.split()[3]))
front = Image.new("RGBA", (S, S))
place = (S // 2 - 98, 124)
front.paste(body, place, body)
shade = Image.new("RGBA", (S, S), (20, 6, 2, 255))
shade.putalpha(front.split()[3].filter(ImageFilter.GaussianBlur(7)).point(lambda v: int(v * 0.75)))
shade.alpha_composite(front)
shade.save(RES / "icon_front.webp", quality=92)
flat = Image.new("RGBA", (S, S), "white")
flat.putalpha(front.split()[3])
flat.resize((216, 216), Image.LANCZOS).save(RES / "icon_mono.webp", quality=90)

icon = Image.alpha_composite(back.convert("RGBA"), shade).crop((72, 72, 360, 360))
corners = Image.new("L", (1152, 1152))
ImageDraw.Draw(corners).rounded_rectangle((0, 0, 1151, 1151), 250, fill=255)
icon.putalpha(corners.resize((288, 288), Image.LANCZOS))
icon.resize((192, 192), Image.LANCZOS).save(ROOT / "site/icon.png")

# the first screen
art("mainmenu/background_empty").convert("RGB").resize((768, 768), Image.LANCZOS).save(RES / "setup_back.webp", quality=80)
whole = art("mainmenu/sidefigure1").crop((60, 0, 420, 690))
whole.putalpha(whole.split()[3].point(lambda v: v if v > 90 else 0))
fade = Image.linear_gradient("L").resize((whole.width, 160)).transpose(Image.FLIP_TOP_BOTTOM)
full = Image.new("L", whole.size, 255)
full.paste(fade, (0, whole.height - 160))
whole.putalpha(ImageChops.multiply(whole.split()[3], full))
rgb = ImageEnhance.Brightness(whole.convert("RGB")).enhance(1.2)
Image.merge("RGBA", (*rgb.split(), whole.split()[3])).save(RES / "setup_thief.webp", quality=85)
sheet = art("mainmenu/oldparchment_backdrop6").rotate(90, expand=True)
sheet.crop(sheet.split()[3].point(lambda v: 255 if v > 128 else 0).getbbox()).save(RES / "setup_parchment.webp", quality=85)
# only the ink of the title, so that it lies on any parchment
title = art("mainmenu/parchment_mainmenu").convert("L").crop((100, 396, 985, 555))
ink = title.point(lambda v: max(0, min(255, int((95 - v) * 3.6))))
word = Image.new("RGBA", title.size, (24, 14, 8, 255))
word.putalpha(ink)
word.crop(ink.point(lambda v: 255 if v > 120 else 0).getbbox()).save(RES / "setup_title.webp", quality=90)

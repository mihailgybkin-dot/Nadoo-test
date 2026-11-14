from PIL import Image
from collections import Counter
from pathlib import Path

src = Path(
    r"C:\Users\i5-8250U\.cursor\projects\d-1-NADOO\assets"
    r"\c__Users_i5-8250U_AppData_Roaming_Cursor_User_workspaceStorage_"
    r"30f6183d8e901f3dd3b139f28660dda4_images_rustore_icon-f350f6cd-72d1-4658-9b06-4f5794a21aa3.png"
)
im = Image.open(src).convert("RGBA")
print("size", im.size)
cnt = Counter()
for px in im.getdata():
    if px[3] < 200:
        continue
    cnt[(px[0], px[1], px[2])] += 1
print("top", cnt.most_common(8))
bg = None
for (rgb, n) in cnt.most_common(20):
    if max(rgb) - min(rgb) > 20 and rgb[1] > 120:
        bg = rgb
        break
if bg is None:
    bg = cnt.most_common(1)[0][0]
hex_bg = "#{:02x}{:02x}{:02x}".format(*bg)
print("BG", hex_bg, bg)

res = Path(r"d:\МИША\1ПРОЕКТ NADOO\aidd_solve_help\7_Frontend\android\app\src\main\res")
brand = Path(r"d:\МИША\1ПРОЕКТ NADOO\aidd_solve_help\7_Frontend\frontend\public\brand")
brand.mkdir(parents=True, exist_ok=True)
im.save(brand / "app-icon.png")

sizes = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}
fg_sizes = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}

w, h = im.size
for folder, size in sizes.items():
    out_dir = res / folder
    out_dir.mkdir(parents=True, exist_ok=True)
    scaled = im.resize((size, size), Image.Resampling.LANCZOS)
    canvas = Image.new("RGBA", (size, size), bg + (255,))
    canvas.alpha_composite(scaled)
    canvas.save(out_dir / "ic_launcher.png")
    canvas.save(out_dir / "ic_launcher_round.png")
    print("wrote", folder, size)

alpha = Image.new("L", (w, h), 0)
pix = im.load()
ap = alpha.load()
for y in range(h):
    for x in range(w):
        r, g, b, a = pix[x, y]
        if a > 180 and r < 60 and g < 60 and b < 60:
            ap[x, y] = 255
glyph = Image.new("RGBA", (w, h), (0, 0, 0, 0))
glyph.putalpha(alpha)
bbox = glyph.getbbox()
glyph = glyph.crop(bbox) if bbox else glyph

for folder, size in fg_sizes.items():
    out_dir = res / folder
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    target = int(size * 0.52)
    g = glyph.copy()
    g.thumbnail((target, target), Image.Resampling.LANCZOS)
    x = (size - g.size[0]) // 2
    y = (size - g.size[1]) // 2
    canvas.paste(g, (x, y), g)
    canvas.save(out_dir / "ic_launcher_foreground.png")
    print("fg", folder, size)

drawable = res / "drawable"
drawable.mkdir(parents=True, exist_ok=True)
splash_mark = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
g = glyph.copy()
g.thumbnail((280, 280), Image.Resampling.LANCZOS)
splash_mark.paste(g, ((512 - g.size[0]) // 2, (512 - g.size[1]) // 2), g)
splash_mark.save(drawable / "nadoo_mark.png")
splash_mark.save(brand / "nadoo-mark.png")

(Path(r"d:\МИША\1ПРОЕКТ NADOO\aidd_solve_help\7_Frontend\android") / "_icon_bg_hex.txt").write_text(hex_bg, encoding="utf-8")
print("DONE", hex_bg)

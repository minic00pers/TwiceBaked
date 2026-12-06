import sys
from PIL import Image, ImageDraw, ImageFilter, ImageChops
src, out = sys.argv[1], sys.argv[2]
im = Image.open(src).convert("RGB")
# The whole potato (right half of the photo), with a white margin around it.
im = im.crop((1800, 380, 4300, 1850))
w, h = im.size
px = im.load()
mask = Image.new("L", (w, h), 0)
mp = mask.load()
for y in range(h):
    for x in range(w):
        r, g, b = px[x, y]
        hi = max(r, g, b); sat = (hi - min(r, g, b)) / max(hi, 1)
        if (hi > 70 and sat < 0.25) or (70 < hi < 125 and sat < 0.5):
            mp[x, y] = 255
# Background = light pixels connected to the border (keeps light spots inside the potato).
for seed in [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1), (w // 2, 0), (w // 2, h - 1)]:
    if mask.getpixel(seed) == 255:
        ImageDraw.floodfill(mask, seed, 128)
alpha = mask.point(lambda v: 0 if v == 128 else 255)
# The contact shadow under the potato is brownish like the skin's darker parts. Clear it
# column by column from the bottom up, stopping at the first real skin pixel or the dark
# contact line.
ap = alpha.load()
for x in range(w):
    for y in range(h - 1, -1, -1):
        r, g, b = px[x, y]
        hi = max(r, g, b); sat = (hi - min(r, g, b)) / max(hi, 1)
        if hi < 65 or (hi >= 135 and sat >= 0.3):
            break
        ap[x, y] = 0
# What's left of the shadow are thin slivers along the bottom edge. A morphological opening
# (erode, then dilate) on the lower middle of the potato removes them; the sprouts at the
# ends are outside that region and keep their detail.
small = alpha.resize((w // 4, h // 4))
opened = small.filter(ImageFilter.MinFilter(45)).filter(ImageFilter.MaxFilter(45)).resize((w, h))
region = Image.new("L", (w, h), 0)
ImageDraw.Draw(region).rectangle((w * 0.12, h * 0.55, w * 0.82, h), fill=255)
alpha = Image.composite(ImageChops.darker(alpha, opened), alpha, region)
alpha = alpha.filter(ImageFilter.MinFilter(5)).filter(ImageFilter.GaussianBlur(2))
im.putalpha(alpha)
bbox = alpha.point(lambda v: 255 if v > 20 else 0).getbbox()
im = im.crop(bbox)
# Stand it up: the sprouting end (right) on top.
im = im.rotate(90, expand=True)
im.save(out)
print(im.size)

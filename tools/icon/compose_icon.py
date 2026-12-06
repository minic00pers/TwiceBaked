import sys
from PIL import Image, ImageDraw
cut = Image.open(sys.argv[1])
out_dir = sys.argv[2]
BG = (0x2B, 0x24, 0x33)
# Adaptive icon: 108dp canvas, launcher masks show the middle ~72dp. Potato height ~62% of canvas.
S = 432
fg = Image.new("RGBA", (S, S), (0, 0, 0, 0))
th = int(S * 0.68)
tw = int(cut.width * th / cut.height)
p = cut.resize((tw, th), Image.LANCZOS)
fg.alpha_composite(p, ((S - tw) // 2, (S - th) // 2))
fg.save(out_dir + "/fg_432.png")
# Preview: masked circle like a launcher.
prev = Image.new("RGBA", (S, S), BG + (255,))
prev.alpha_composite(fg)
m = Image.new("L", (S, S), 0)
ImageDraw.Draw(m).ellipse((S * 18 // 108, S * 18 // 108, S * 90 // 108, S * 90 // 108), fill=255)
prev.putalpha(m)
prev.crop((S * 18 // 108, S * 18 // 108, S * 90 // 108, S * 90 // 108)).save(out_dir + "/preview_circle.png")

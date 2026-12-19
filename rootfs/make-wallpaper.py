# Wallpaper biru berlapis lembut, gambar sendiri (bukan aset pihak lain).
import sys, math
from PIL import Image, ImageDraw, ImageFilter
W, H = 2560, 1600
img = Image.new("RGB", (W, H), (206, 224, 247))
d = ImageDraw.Draw(img)
blobs = [(520, 1250, 900, (36, 116, 224)), (1500, 1450, 780, (74, 160, 245)), (2200, 300, 820, (150, 198, 255)),
         (300, 200, 560, (182, 214, 250)), (1900, 1000, 520, (20, 90, 200)), (1200, 500, 420, (226, 238, 252))]
for x, y, r, c in blobs:
    d.ellipse((x - r, y - r, x + r, y + r), fill=c)
img = img.filter(ImageFilter.GaussianBlur(190))
img.save(sys.argv[1])

# Wallpaper berwarna lembut dari lingkaran buram, gaya kaca bening. Gambar sendiri, tanpa aset pihak lain.
import sys
from PIL import Image, ImageDraw, ImageFilter
W, H = 2560, 1600
img = Image.new("RGB", (W, H), (207, 227, 247))
d = ImageDraw.Draw(img)
for (x, y, r, c) in [(300, 1200, 760, (159, 143, 232)), (1500, 100, 700, (127, 214, 196)),
                     (2450, 1050, 680, (244, 165, 138)), (1800, 1650, 560, (242, 198, 222)),
                     (200, 120, 420, (182, 214, 245))]:
    d.ellipse((x - r, y - r, x + r, y + r), fill=c)
img = img.filter(ImageFilter.GaussianBlur(160))
img.save(sys.argv[1])

# Wallpaper MhyOs, gambar sendiri: pita cahaya lembut berlapis di atas gradasi.
# Pemakaian: python3 make-wallpaper.py <folder keluaran> [lebar tinggi]
import math
import os
import sys

import numpy as np
from PIL import Image, ImageFilter

OUT = sys.argv[1]
W = int(sys.argv[2]) if len(sys.argv) > 2 else 2560
H = int(sys.argv[3]) if len(sys.argv) > 3 else 1600
os.makedirs(OUT, exist_ok=True)

THEMES = {
    # nama: (atas, bawah, [(warna pita, tinggi dasar, amplitudo, frekuensi, fase, tebal, kekuatan)])
    'aurora': ((236, 243, 255), (168, 200, 252), [
        ((30, 100, 240), .74, .16, .55, .9, .20, .95), ((120, 90, 250), .86, .10, .75, 2.6, .14, .65),
        ((90, 170, 255), .60, .14, .62, 2.0, .12, .75), ((255, 255, 255), .57, .14, .62, 2.0, .02, .6)]),
    'senja': ((255, 240, 228), (248, 176, 160), [
        ((250, 90, 70), .74, .15, .58, 1.4, .20, .9), ((225, 60, 140), .87, .10, .8, 3.0, .13, .7),
        ((255, 180, 90), .60, .13, .64, 2.4, .12, .75), ((255, 255, 255), .575, .13, .64, 2.4, .02, .55)]),
    'laut': ((228, 249, 246), (130, 205, 210), [
        ((0, 130, 165), .74, .16, .52, 1.8, .20, .9), ((30, 90, 210), .87, .10, .78, .6, .13, .65),
        ((50, 200, 185), .60, .13, .6, 2.9, .12, .75), ((255, 255, 255), .575, .13, .6, 2.9, .02, .55)]),
    'malam': ((26, 30, 52), (8, 10, 22), [
        ((50, 80, 235), .74, .16, .55, .9, .20, .9), ((150, 70, 240), .86, .10, .75, 2.6, .14, .7),
        ((30, 170, 230), .60, .14, .62, 2.0, .12, .7), ((190, 205, 255), .57, .14, .62, 2.0, .016, .6)]),
}

ys, xs = np.mgrid[0:H, 0:W].astype(np.float32)
u = xs / W
v = ys / H
rng = np.random.default_rng(7)

for name, (top, bot, ribbons) in THEMES.items():
    top = np.array(top, np.float32)
    bot = np.array(bot, np.float32)
    t = (v * .85 + u * .15)[..., None]
    img = top * (1 - t) + bot * t
    for col, base, amp, freq, ph, thick, k in ribbons:
        col = np.array(col, np.float32)
        center = base + amp * np.sin(2 * math.pi * freq * u + ph) + .04 * np.sin(2 * math.pi * 3.1 * u + ph * 1.7)
        d = (v - center) / thick
        # pita bercahaya: inti lembut ditambah bayangan memanjang ke bawah
        glow = np.exp(-d * d) + .55 * np.exp(-np.maximum(d, 0) * .9) * (d > 0)
        a = (np.clip(glow, 0, 1) * k)[..., None]
        img = img * (1 - a) + col * a
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8))
    im = im.filter(ImageFilter.GaussianBlur(W / 900))
    arr = np.asarray(im).astype(np.float32)
    arr += rng.normal(0, 2.2, arr.shape[:2])[..., None]  # butiran halus supaya gradasi tidak bergaris
    im = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))
    im.save(os.path.join(OUT, 'mhyos-%s.jpg' % name), quality=90)
    im.resize((480, 300), Image.LANCZOS).save(os.path.join(OUT, 'mhyos-%s-kecil.jpg' % name), quality=85)
    print('wallpaper', name)

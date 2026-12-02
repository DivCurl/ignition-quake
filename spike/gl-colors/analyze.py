# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
"""Brightness numbers for the GL color comparison's screenshots (Pillow only):

  mean   mean luma (Rec. 601, 0-255) of the 3D view (the bottom quarter, with the weapon, left out)
  p10/p50/p90  luma percentiles
  sd     luma standard deviation (contrast)
  dark   share of pixels with luma < 16 (deep shadow)
  clip   share of pixels with a channel >= 250 (blown out)
  sat    mean HSV saturation (0-255)

Usage: python analyze.py a.png b.png ...
"""
import sys
from PIL import Image


def stats(path):
    im = Image.open(path).convert('RGB')
    w, h = im.size
    im = im.crop((0, 0, w, h * 3 // 4))
    px = list(im.getdata())
    luma = sorted(int(0.299 * r + 0.587 * g + 0.114 * b) for r, g, b in px)
    n = len(luma)
    mean = sum(luma) / n
    sd = (sum((v - mean) ** 2 for v in luma) / n) ** 0.5
    dark = sum(1 for v in luma if v < 16) / n
    clip = sum(1 for r, g, b in px if max(r, g, b) >= 250) / n
    sat = sum(s for _, s, _ in im.convert('HSV').getdata()) / n
    return mean, luma[n // 10], luma[n // 2], luma[n * 9 // 10], sd, dark, clip, sat


print(f"{'image':44} {'mean':>6} {'p10':>4} {'p50':>4} {'p90':>4} {'sd':>5} {'dark':>6} {'clip':>6} {'sat':>5}")
for f in sys.argv[1:]:
    m, p10, p50, p90, sd, dark, clip, sat = stats(f)
    name = f.replace('\\', '/').split('/')[-1]
    print(f"{name:44} {m:6.1f} {p10:4d} {p50:4d} {p90:4d} {sd:5.1f} {dark:6.1%} {clip:6.2%} {sat:5.1f}")

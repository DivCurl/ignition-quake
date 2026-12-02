# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
"""Finds viewpoints in a Quake map for the GL color comparison: the player's start, the lava and
slime pools (leaves by contents, merged by overlap), and light entities.

Usage: python bsp.py <pak0.pak> <map name, e.g. e1m1>
"""
import re
import struct
import sys


def pak_file(pak, name):
    data = open(pak, 'rb').read()
    _, off, ln = struct.unpack('<4sii', data[:12])
    for i in range(ln // 64):
        n, o, l = struct.unpack('<56sii', data[off + i * 64:off + i * 64 + 64])
        if n.split(b'\0')[0].decode() == name:
            return data[o:o + l]
    raise SystemExit(name + ' not in ' + pak)


bsp = pak_file(sys.argv[1], 'maps/%s.bsp' % sys.argv[2])
lumps = [struct.unpack('<ii', bsp[4 + i * 8:12 + i * 8]) for i in range(15)]
ents = bsp[lumps[0][0]:lumps[0][0] + lumps[0][1]].decode('latin-1')
for block in re.findall(r'\{([^}]*)\}', ents):
    kv = dict(re.findall(r'"([^"]*)"\s+"([^"]*)"', block))
    if kv.get('classname') in ('info_player_start',):
        print('start', kv.get('origin'), 'angle', kv.get('angle', '0'))
lo, ll = lumps[10]
names = {-3: 'water', -4: 'slime', -5: 'lava'}
boxes = []
for i in range(ll // 28):
    contents, _, mins, maxs = struct.unpack('<ii6h', bsp[lo + i * 28:lo + i * 28 + 20])[0], 0, None, None
    c, vis, *mm = struct.unpack('<ii6h', bsp[lo + i * 28:lo + i * 28 + 20])
    if c in names:
        boxes.append([names[c], list(mm[:3]), list(mm[3:])])
merged = []
for kind, mn, mx in boxes:
    for m in merged:
        if m[0] == kind and all(mn[k] <= m[2][k] + 8 and mx[k] >= m[1][k] - 8 for k in range(3)):
            m[1] = [min(m[1][k], mn[k]) for k in range(3)]
            m[2] = [max(m[2][k], mx[k]) for k in range(3)]
            break
    else:
        merged.append([kind, mn, mx])
for kind, mn, mx in sorted(merged, key=lambda b: -(b[2][0] - b[1][0]) * (b[2][1] - b[1][1])):
    print(kind, 'mins', mn, 'maxs', mx)

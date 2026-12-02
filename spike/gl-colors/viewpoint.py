# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
"""Console text that takes the player from a map's start to a viewpoint, the same frame in every
renderer: noclip moves along the start's own axes (forward, right, up), then turns and pitches to
look at a point. With host_framerate 0.02 a key held for N frames ("+x; W(N); -x") moves or turns
speed * 0.02 * (N - 0.5) (the first frame counts half).

Usage: python viewpoint.py name map "sx sy sz" start_yaw "ex ey ez" "lx ly lz"   (start origin,
eye position, point to look at); prints one scenes.txt line.
"""
import math
import sys

DT = 0.02
name, bspmap, start, syaw, eye, look = sys.argv[1:7]
sx, sy, sz = map(float, start.split())
ex, ey, ez = map(float, eye.split())
lx, ly, lz = map(float, look.split())
syaw = float(syaw)
ez -= 22  # the eye is 22 units over the player's origin


def hold(key, cvar, amount, frames=None):
    """Holds key long enough to cover amount at a speed of at most 300 per second."""
    if abs(amount) < 0.5:
        return ''
    n = frames or max(20, math.ceil(abs(amount) / (300 * DT)) + 1)
    speed = amount / (DT * (n - 0.5))
    return f'{cvar} {speed:.4f}; +{key}; W({n}); -{key}; W(3); '


a = math.radians(syaw)
dx, dy = ex - sx, ey - sy
fwd = dx * math.cos(a) + dy * math.sin(a)
right = dx * math.sin(a) - dy * math.cos(a)
text = ('host_framerate 0.02; map %s; W(100); notarget; noclip; god; W(2); ' % bspmap
        + hold('forward', 'cl_forwardspeed', fwd)
        + hold('moveright', 'cl_sidespeed', right)
        + hold('moveup', 'cl_upspeed', ez - sz))
want_yaw = math.degrees(math.atan2(ly - ey, lx - ex))
turn = (want_yaw - syaw + 180) % 360 - 180
pitch = math.degrees(math.atan2(ez + 22 - lz, math.hypot(lx - ex, ly - ey)))  # down is positive
text += hold('left', 'cl_yawspeed', turn, 50) + hold('lookdown', 'cl_pitchspeed', pitch, 50)
text += 'cl_forwardspeed 200; cl_sidespeed 350; cl_upspeed 200; cl_yawspeed 140; cl_pitchspeed 150; '
text += 'host_framerate 0.00001; W(5)'
print(f'{name}|{text}')

#!/usr/bin/env python3
"""Prototype render of the copper a GenCAD file contains but the app discards.

Draws $ROUTES LINE/ARC with their $TRACKS widths, per layer, plus the board
outline, so the missing-feature claim can be judged as a picture instead of a
count. Also reports arc sweep statistics, because GenCAD arcs are given as
start/end/centre and the direction is only implied - the native reader has to
pick a convention, and this says how much that choice matters.

  python tools/render_gencad_copper.py samples/"MS-V388 REV 5.0.cad" out.png
  python tools/render_gencad_copper.py <file> out.png --layer=TOP --window=x1,y1,x2,y2
"""
import math
import struct
import sys
import zlib
from collections import Counter, defaultdict


def tokens(line):
    out, i, n = [], 0, len(line)
    while i < n:
        c = line[i]
        if c.isspace():
            i += 1
            continue
        if c == '"':
            j = line.find('"', i + 1)
            if j < 0:
                out.append(line[i + 1:])
                break
            out.append(line[i + 1:j])
            i = j + 1
            continue
        j = i
        while j < n and not line[j].isspace():
            j += 1
        out.append(line[i:j])
        i = j
    return out


def f(t):
    try:
        return float(t)
    except ValueError:
        return 0.0


def read(path):
    section = None
    tracks = {}
    segs = []            # (x1,y1,x2,y2,width,layer)
    arcs = []            # (x1,y1,x2,y2,cx,cy,width,layer)
    outline = []         # (x1,y1,x2,y2)  board edge, outside any ARTWORK block
    outline_arcs = []
    artwork = []         # (x1,y1,x2,y2)  silkscreen / logos, inside ARTWORK
    artwork_arcs = []
    vias = []            # (x,y,padstack,layer)
    cur_net = cur_layer = None
    cur_w = 1.0
    sweep_hist = Counter()
    art_depth = 0

    with open(path, 'r', encoding='utf-8', errors='replace') as fh:
        for raw in fh:
            line = raw.strip()
            if not line:
                continue
            t = tokens(line)
            h = t[0]
            if h.startswith('$'):
                section = h
                continue

            if section == '$TRACKS' and h == 'TRACK' and len(t) >= 3:
                tracks[t[1]] = f(t[2])

            elif section == '$BOARD':
                # ARTWORK blocks hold the silkscreen/edge geometry; the grammar
                # nests LINE/ARC inside them, so track depth to know what is
                # really the board edge.
                if h == 'ARTWORK':
                    art_depth += 1
                elif h == 'LINE' and len(t) >= 5:
                    (artwork if art_depth else outline).append(
                        (f(t[1]), f(t[2]), f(t[3]), f(t[4])))
                elif h == 'ARC' and len(t) >= 7:
                    (artwork_arcs if art_depth else outline_arcs).append(
                        (f(t[1]), f(t[2]), f(t[3]), f(t[4]), f(t[5]), f(t[6])))

            elif section == '$ROUTES':
                if h == 'ROUTE' and len(t) >= 2:
                    cur_net, cur_w = t[1], 1.0
                elif h == 'TRACK' and len(t) >= 2:
                    cur_w = tracks.get(t[1], 1.0)
                elif h == 'LAYER' and len(t) >= 2:
                    cur_layer = t[1]
                elif h == 'LINE' and len(t) >= 5:
                    segs.append((f(t[1]), f(t[2]), f(t[3]), f(t[4]), cur_w, cur_layer))
                elif h == 'ARC' and len(t) >= 7:
                    x1, y1, x2, y2, cx, cy = (f(t[1]), f(t[2]), f(t[3]), f(t[4]), f(t[5]), f(t[6]))
                    arcs.append((x1, y1, x2, y2, cx, cy, cur_w, cur_layer))
                    r = math.hypot(x1 - cx, y1 - cy)
                    if r > 1e-9:
                        a1 = math.atan2(y1 - cy, x1 - cx)
                        a2 = math.atan2(y2 - cy, x2 - cx)
                        d = abs(math.degrees((a2 - a1) % (2 * math.pi)))
                        sweep_hist[round(min(d, 360 - d))] += 1
                elif h == 'VIA' and len(t) >= 5:
                    vias.append((f(t[2]), f(t[3]), t[1], t[4]))
    return (tracks, segs, arcs, outline, outline_arcs, artwork, artwork_arcs,
            vias, sweep_hist)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    flags = {a.split('=', 1)[0][2:]: (a.split('=', 1)[1] if '=' in a else True)
             for a in sys.argv[1:] if a.startswith('--')}
    path, out = args[0], args[1]
    (tracks, segs, arcs, outline, outline_arcs, artwork, artwork_arcs,
     vias, sweep_hist) = read(path)

    want_layer = flags.get('layer')
    if want_layer:
        segs = [s for s in segs if s[5] == want_layer]
        arcs = [a for a in arcs if a[7] == want_layer]

    W, H = 1400, 1000
    if 'size' in flags:
        W, H = (int(v) for v in flags['size'].split('x'))

    xs, ys = [], []
    for x1, y1, x2, y2, _, _ in segs:
        xs += [x1, x2]
        ys += [y1, y2]
    for x1, y1, x2, y2, cx, cy, _, _ in arcs:
        xs += [x1, x2, cx]
        ys += [y1, y2, cy]
    for x1, y1, x2, y2 in outline:
        xs += [x1, x2]
        ys += [y1, y2]
    for x1, y1, x2, y2 in artwork:
        xs += [x1, x2]
        ys += [y1, y2]
    if not xs:
        print('nothing to draw')
        return
    min_x, max_x, min_y, max_y = min(xs), max(xs), min(ys), max(ys)
    if 'window' in flags:
        min_x, min_y, max_x, max_y = (float(v) for v in flags['window'].split(','))

    bw, bh = max_x - min_x, max_y - min_y
    scale = min(W / bw, H / bh) * 0.96
    offx, offy = (W - bw * scale) / 2, (H - bh * scale) / 2

    def sx(x):
        return offx + (x - min_x) * scale

    def sy(y):
        return offy + (y - min_y) * scale

    buf = bytearray(W * H * 3)

    def blend(x, y, rgb):
        if 0 <= x < W and 0 <= y < H:
            i = (y * W + x) * 3
            buf[i] = rgb[0]
            buf[i + 1] = rgb[1]
            buf[i + 2] = rgb[2]

    def line(x0, y0, x1, y1, rgb):
        x0, y0, x1, y1 = int(x0), int(y0), int(x1), int(y1)
        dx, dy = x1 - x0, y1 - y0
        steps = max(abs(dx), abs(dy))
        if steps == 0:
            blend(x0, y0, rgb)
            return
        for i in range(steps + 1):
            blend(x0 + dx * i // steps, y0 + dy * i // steps, rgb)

    def thick(x0, y0, x1, y1, w_px, rgb):
        """Stroke with width, the way the real renderer must."""
        w_px = max(1, int(round(w_px)))
        if w_px == 1:
            line(x0, y0, x1, y1, rgb)
            return
        x0, y0, x1, y1 = int(x0), int(y0), int(x1), int(y1)
        dx, dy = x1 - x0, y1 - y0
        steps = max(abs(dx), abs(dy))
        if steps == 0:
            for a in range(-w_px // 2, w_px // 2 + 1):
                for b in range(-w_px // 2, w_px // 2 + 1):
                    blend(x0 + a, y0 + b, rgb)
            return
        ln = math.hypot(dx, dy) or 1.0
        nx, ny = dy / ln, -dx / ln          # unit normal
        half = (w_px - 1) / 2.0
        for i in range(steps + 1):
            px, py = x0 + dx * i / steps, y0 + dy * i / steps
            for k in range(w_px):
                off = -half + k
                blend(int(round(px + nx * off)), int(round(py + ny * off)), rgb)

    def arc_pts(x1, y1, x2, y2, cx, cy, steps=24):
        # GenCAD arcs sweep counter-clockwise from start to end. Verified on
        # this corpus by tools/gencad_arc_check.py: 11953 arcs are tangent to
        # their neighbours going CCW, 2667 going CW.
        r = math.hypot(x1 - cx, y1 - cy)
        a1 = math.atan2(y1 - cy, x1 - cx)
        a2 = math.atan2(y2 - cy, x2 - cx)
        d = (a2 - a1) % (2 * math.pi)
        if d < 1e-9:
            d = 2 * math.pi
        pts = []
        for i in range(steps + 1):
            a = a1 + d * i / steps
            pts.append((cx + r * math.cos(a), cy + r * math.sin(a)))
        return pts

    for x1, y1, x2, y2 in outline:
        line(sx(x1), sy(y1), sx(x2), sy(y2), (120, 120, 120))
    for a in outline_arcs:
        pts = arc_pts(*a[:6])
        for i in range(len(pts) - 1):
            line(sx(pts[i][0]), sy(pts[i][1]), sx(pts[i + 1][0]), sy(pts[i + 1][1]), (120, 120, 120))
    for x1, y1, x2, y2 in artwork:
        line(sx(x1), sy(y1), sx(x2), sy(y2), (55, 55, 55))
    for a in artwork_arcs:
        pts = arc_pts(*a[:6])
        for i in range(len(pts) - 1):
            line(sx(pts[i][0]), sy(pts[i][1]), sx(pts[i + 1][0]), sy(pts[i + 1][1]), (55, 55, 55))

    wide = 0
    for x1, y1, x2, y2, w, _ in segs:
        px = w * scale
        col = (255, 90, 60) if w > 2 else (150, 60, 90)
        if px > 1.4:
            wide += 1
            thick(sx(x1), sy(y1), sx(x2), sy(y2), px, col)
        else:
            line(sx(x1), sy(y1), sx(x2), sy(y2), col)
    for a in arcs:
        pts = arc_pts(*a[:6])
        col = (255, 90, 60) if a[6] > 2 else (150, 60, 90)
        for i in range(len(pts) - 1):
            line(sx(pts[i][0]), sy(pts[i][1]), sx(pts[i + 1][0]), sy(pts[i + 1][1]), col)
    for x, y, _, _ in vias:
        blend(int(sx(x)), int(sy(y)), (60, 200, 255))

    print(f'segments drawn : {len(segs)} lines, {len(arcs)} arcs, {len(vias)} vias')
    print(f'board edge     : {len(outline)} lines, {len(outline_arcs)} arcs outside ARTWORK')
    print(f'artwork        : {len(artwork)} lines, {len(artwork_arcs)} arcs inside ARTWORK blocks')
    print(f'  drawn with a visible width (>1.4 px): {wide}')
    print(f'  layers drawn : {want_layer or "ALL"}')
    print('arc sweep angles (degrees -> count), top 12:')
    for deg, c in sweep_hist.most_common(12):
        print(f'    {deg:4d}  {c}')
    print(f'  arcs within 1 degree of 180 (direction-agnostic): '
          f'{sum(c for d, c in sweep_hist.items() if abs(d - 180) <= 1)}')
    print(f'  arcs needing a direction decision (<170 deg)     : '
          f'{sum(c for d, c in sweep_hist.items() if d < 170)}')

    raw = b''.join(b'\x00' + buf[y * W * 3:(y + 1) * W * 3] for y in range(H))

    def chunk(tag, payload):
        c = struct.pack('>I', len(payload)) + tag + payload
        return c + struct.pack('>I', zlib.crc32(tag + payload) & 0xFFFFFFFF)

    png = b'\x89PNG\r\n\x1a\n'
    png += chunk(b'IHDR', struct.pack('>IIBBBBB', W, H, 8, 2, 0, 0, 0))
    png += chunk(b'IDAT', zlib.compress(raw, 6))
    png += chunk(b'IEND', b'')
    open(out, 'wb').write(png)
    print(f'wrote {out} ({W}x{H}, scale {scale:.4f})')


if __name__ == '__main__':
    main()

#!/usr/bin/env python3
"""Renders the exporter wire buffer to a PNG, as a data-level check.

Draws the same layers as BoardRenderer.kt (board outline segments, component
polygons, pins) with the same fit maths, so a broken screenshot can be
attributed to either the data or the Kotlin renderer.

Usage: tools/render_buffer.py out.bin out.png [--no-outline] [--no-parts] [--no-pins]
"""
import struct
import sys
import zlib


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    flags = set(sys.argv[1:])
    path, out = args[0], args[1]
    data = open(path, 'rb').read()
    pos = 0

    def i32():
        nonlocal pos
        v = struct.unpack_from('<i', data, pos)[0]
        pos += 4
        return v

    def f32():
        nonlocal pos
        v = struct.unpack_from('<f', data, pos)[0]
        pos += 4
        return v

    i32(); i32()
    ncomp, npins, nnets, npts, nsegs, pool = (i32() for _ in range(6))
    min_x, min_y, max_x, max_y = (i32() for _ in range(4))
    i32(); i32(); f32(); i32()

    comps = []
    for idx in range(ncomp):
        i32(); name = i32(); i32(); i32(); i32(); f = i32()
        for _ in range(4):
            i32()
        hull = i32()
        for _ in range(4):
            i32()
        cx, cy = f32(), f32(); f32(); f32()
        vals = [f32() for _ in range((8 if f & 4 else 0) + hull * 2)]
        comps.append((name, f, vals, cx, cy))

    pins = []
    for _ in range(npins):
        for _ in range(8):
            i32()
        x, y, d = f32(), f32(), f32()
        pins.append((x, y, d))

    for _ in range(nnets):  # nets table: 5 x int32 per net
        for _ in range(5):
            i32()

    pts = [(i32(), i32()) for _ in range(npts)]
    segs = [(i32(), i32(), i32(), i32()) for _ in range(nsegs)]

    W, H = 1080, 1600
    for a in sys.argv[1:]:
        if a.startswith('--size='):
            W, H = (int(v) for v in a.split('=', 1)[1].split('x'))
    win = None
    for a in sys.argv[1:]:
        if a.startswith('--window='):
            win = [float(v) for v in a.split('=', 1)[1].split(',')]

    if win:
        # Reproduce a device viewport: the window is the board-space rectangle
        # the canvas shows, so the PNG can be compared pixel-for-pixel.
        min_vx, min_vy, max_vx, max_vy = win
        bw, bh = max_vx - min_vx, max_vy - min_vy
        scale = min(W / bw, H / bh)
        offx = (W - bw * scale) / 2
        offy = (H - bh * scale) / 2

        def sx(x):
            return offx + (x - min_vx) * scale

        def sy(y):
            return offy + (y - min_vy) * scale

        in_win = lambda x, y: min_vx <= x <= max_vx and min_vy <= y <= max_vy
    else:
        bw, bh = max_x - min_x, max_y - min_y
        scale = min(W / bw, H / bh) * 0.94
        offx = (W - bw * scale) / 2
        offy = (H - bh * scale) / 2

        def sx(x):
            return offx + (x - min_x) * scale

        def sy(y):
            return offy + (y - min_y) * scale

        in_win = lambda x, y: True

    buf = bytearray(32) * (W * H * 3)  # black

    drawn = [10 ** 9, -10 ** 9, 10 ** 9, -10 ** 9, 0]  # minx, maxx, miny, maxy, clipped

    def blend(x, y, rgb):
        if x < drawn[0]: drawn[0] = x
        if x > drawn[1]: drawn[1] = x
        if y < drawn[2]: drawn[2] = y
        if y > drawn[3]: drawn[3] = y
        if 0 <= x < W and 0 <= y < H:
            i = (y * W + x) * 3
            buf[i] = rgb[0]; buf[i + 1] = rgb[1]; buf[i + 2] = rgb[2]
        else:
            drawn[4] += 1

    def line(x0, y0, x1, y1, rgb):
        x0, y0, x1, y1 = int(x0), int(y0), int(x1), int(y1)
        dx, dy = x1 - x0, y1 - y0
        steps = max(abs(dx), abs(dy))
        if steps == 0:
            blend(x0, y0, rgb)
            return
        for i in range(steps + 1):
            blend(x0 + dx * i // steps, y0 + dy * i // steps, rgb)

    def poly(points, rgb):
        for i in range(len(points)):
            ax, ay = points[i]
            bx, by = points[(i + 1) % len(points)]
            line(sx(ax), sy(ay), sx(bx), sy(by), rgb)

    if '--no-outline' not in flags:
        for x1, y1, x2, y2 in segs:
            if not (in_win(x1, y1) or in_win(x2, y2)):
                continue
            line(sx(x1), sy(y1), sx(x2), sy(y2), (90, 90, 90))
        for x, y in pts:
            if in_win(x, y):
                blend(int(sx(x)), int(sy(y)), (90, 90, 90))

    if '--no-parts' not in flags:
        for name, f, vals, cx, cy in comps:
            if f & 2:  # dummy
                continue
            box = [(vals[i], vals[i + 1]) for i in range(0, min(8, len(vals)), 2)]
            hull = [(vals[i], vals[i + 1]) for i in range(8, len(vals), 2)]
            probe = box if len(box) >= 3 else hull
            if probe and not any(in_win(px, py) for px, py in probe):
                continue
            if len(box) >= 3:
                poly(box, (240, 200, 90))
            if len(hull) >= 3:
                poly(hull, (90, 200, 240))

    if '--no-pins' not in flags:
        for x, y, d in pins:
            if not in_win(x, y):
                continue
            r = max(1, int(d * scale))
            if r <= 1:
                blend(int(sx(x)), int(sy(y)), (60, 220, 120))
            else:
                for dy in range(-r, r + 1):
                    for dx in range(-r, r + 1):
                        if dx * dx + dy * dy <= r * r:
                            blend(int(sx(x)) + dx, int(sy(y)) + dy, (60, 220, 120))

    if '--bbox' not in flags and not win:  # header bbox, red: everything must be inside this
        for a, b, c, dd in ((min_x, min_y, max_x, min_y), (max_x, min_y, max_x, max_y),
                            (max_x, max_y, min_x, max_y), (min_x, max_y, min_x, min_y)):
            line(sx(a), sy(b), sx(c), sy(dd), (255, 40, 40))

    print('drawn extent: x %d..%d, y %d..%d (%d samples outside the canvas)' %
          (drawn[0], drawn[1], drawn[2], drawn[3], drawn[4]))

    raw = b''.join(b'\x00' + buf[y * W * 3:(y + 1) * W * 3] for y in range(H))

    def chunk(tag, payload):
        c = struct.pack('>I', len(payload)) + tag + payload
        return c + struct.pack('>I', zlib.crc32(tag + payload) & 0xFFFFFFFF)

    png = b'\x89PNG\r\n\x1a\n'
    png += chunk(b'IHDR', struct.pack('>IIBBBBB', W, H, 8, 2, 0, 0, 0))
    png += chunk(b'IDAT', zlib.compress(raw, 6))
    png += chunk(b'IEND', b'')
    open(out, 'wb').write(png)
    print('wrote %s (%dx%d, scale %.4f, %d segs, %d comps, %d pins)' %
          (out, W, H, scale, len(segs), len(comps), len(pins)))


if __name__ == '__main__':
    main()

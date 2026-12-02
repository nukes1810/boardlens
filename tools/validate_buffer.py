#!/usr/bin/env python3
"""Checks the wire buffer written by the native exporter (tools/hosttest).

Mirrors app/src/main/java/com/openboardview/android/core/BoardDecoder.kt and
reports the extent of every geometry table, so a layout mismatch between the
exporter and the decoder shows up as garbage coordinates instead of stray
shapes on the phone.

Usage: tools/validate_buffer.py out.bin
"""
import struct
import sys

MAGIC = 0x4B42564F
VERSION = 1


def main(path):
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

    magic, version = i32(), i32()
    assert magic == MAGIC, 'bad magic 0x%08X' % magic
    assert version == VERSION, 'bad version %d' % version
    ncomp, npins, nnets, npts, nsegs, pool_size = (i32() for _ in range(6))
    min_x, min_y, max_x, max_y = (i32() for _ in range(4))
    i32(); i32()          # board width/height
    units_per_mm = f32()
    i32()                 # flags
    print('header: %d comps, %d pins, %d nets, %d outline pts, %d segs, pool %d' %
          (ncomp, npins, nnets, npts, nsegs, pool_size))
    print('header bbox: %d,%d .. %d,%d  units_per_mm=%.4f' % (min_x, min_y, max_x, max_y, units_per_mm))

    def bbox_of(vals, label):
        if not vals:
            print('%s: empty' % label)
            return
        xs = vals[0::2]
        ys = vals[1::2]
        print('%s: %d,%d .. %d,%d (%d values)' % (label, min(xs), min(ys), max(xs), max(ys), len(vals)))

    comp_poly = []
    poly_offsets = []
    hull_counts = []
    bad_poly = 0
    for _ in range(ncomp):
        i32(); i32(); i32(); i32(); i32(); flags = i32()
        for _ in range(4):
            i32()
        hull = i32()
        i32(); i32(); i32(); i32()
        cx, cy = f32(), f32()
        f32(); f32()
        has_outline = flags & 4
        has_hull = flags & 8
        floats = (8 if has_outline else 0) + hull * 2
        vals = [f32() for _ in range(floats)]
        poly_offsets.append(len(comp_poly))
        hull_counts.append(hull)
        comp_poly += vals
        if any(abs(v) > 1e6 for v in vals):
            bad_poly += 1
    bbox_of(comp_poly, 'comp polygons')
    print('components with absurd polygon values: %d' % bad_poly)

    pin_vals = []
    pin_diams = []
    for _ in range(npins):
        i32(); i32(); i32(); i32(); i32(); i32(); i32(); i32()
        x, y, d = f32(), f32(), f32()
        pin_vals += [x, y]
        pin_diams.append(d)
    bbox_of(pin_vals, 'pins')
    print('pin diameters: min=%.2f max=%.2f' % (min(pin_diams), max(pin_diams)))

    for _ in range(nnets):
        for _ in range(5):
            i32()

    pts = [i32() for _ in range(npts * 2)]
    bbox_of(pts, 'outline points')
    segs = [i32() for _ in range(nsegs * 4)]
    bbox_of(segs, 'outline segments')

    strings_start = pos
    pool = data[strings_start:strings_start + pool_size]
    print('string pool: %d bytes declared, %d bytes remaining in file' % (pool_size, len(data) - strings_start))
    sample = pool.split(b'\0')[:5]
    print('first strings:', [s.decode('utf-8', 'replace') for s in sample])
    if len(data) - strings_start != pool_size:
        print('!! trailing bytes: %d' % (len(data) - strings_start - pool_size))


if __name__ == '__main__':
    main(sys.argv[1])

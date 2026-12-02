#!/usr/bin/env python3
"""Exact mirror of BoardDecoder.kt: walks the exported buffer table by table.

Prints the byte offset of every table so a mismatch between the native
exporter and the Kotlin decoder is obvious.

Usage: tools/layout.py [buffer.bin]
"""
import struct
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "/tmp/msv388.bin"
data = open(path, "rb").read()
pos = 0


def i32():
    global pos
    v = struct.unpack_from("<i", data, pos)[0]
    pos += 4
    return v


def f32():
    global pos
    v = struct.unpack_from("<f", data, pos)[0]
    pos += 4
    return v


MAGIC = 0x4B42564F
magic = i32()
assert magic == MAGIC, "bad magic 0x%08X" % magic
version = i32()
ncomp, npins, nnets, npts, nsegs, poolsize = (i32() for _ in range(6))
min_x, min_y, max_x, max_y = (i32() for _ in range(4))
i32(); i32()
units_per_mm = f32()
i32()
print("header ends at %d  comp=%d pins=%d nets=%d pts=%d segs=%d pool=%d"
      % (pos, ncomp, npins, nnets, npts, nsegs, poolsize))

comp_start = pos
comps = []
for i in range(ncomp):
    start = pos
    idx = i32()
    name = i32()
    mfg = i32()
    pin_count = i32()
    ctype = i32()
    flags = i32()
    i32(); i32(); i32(); i32()          # p1/p2
    hull = i32()
    i32(); i32(); i32(); i32()          # centerpoint ints + omin
    cx, cy = f32(), f32()
    f32(); f32()                        # expanse + reserved
    nf = (8 if flags & 4 else 0) + hull * 2
    for _ in range(nf):
        f32()
    comps.append((idx, name, pin_count, flags, hull, start, pos))
    if idx != i:
        print("!! component %d has index field %d at offset %d" % (i, idx, start))
        print("   raw:", struct.unpack_from("<24i", data, start))
        sys.exit(1)
print("components: %d .. %d (%d bytes, %d hulls)"
      % (comp_start, pos, pos - comp_start, sum(1 for c in comps if c[4])))

pin_start = pos
for i in range(npins):
    idx = i32()
    i32(); i32(); i32(); i32(); i32(); i32(); i32()
    f32(); f32(); f32()
    if idx != i:
        print("!! pin %d has index field %d at offset %d" % (i, idx, pos - 44))
        sys.exit(1)
print("pins: %d .. %d (%d bytes)" % (pin_start, pos, pos - pin_start))

net_start = pos
for i in range(nnets):
    idx = i32()
    i32(); i32(); i32(); i32()
    if idx != i:
        print("!! net %d has index field %d at offset %d" % (i, idx, pos - 20))
        sys.exit(1)
print("nets: %d .. %d (%d bytes)" % (net_start, pos, pos - net_start))

pts_start = pos
for _ in range(npts * 2):
    i32()
print("outline points: %d .. %d" % (pts_start, pos))
segs_start = pos
for _ in range(nsegs * 4):
    i32()
print("outline segments: %d .. %d" % (segs_start, pos))
print("string pool: %d .. %d (declared %d, file %d)" % (pos, pos + poolsize, poolsize, len(data)))
if pos + poolsize != len(data):
    print("!! MISMATCH of %d bytes" % (len(data) - pos - poolsize))
else:
    print("OK: tables exactly fill the buffer")

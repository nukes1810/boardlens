#!/usr/bin/env python3
"""Inspect net names and pin->net assignment in an exported board buffer.

Layout is the one documented in BoardExporter.h and mirrored by BoardDecoder.kt
(and tools/layout.py, which validates the table offsets).

Usage: tools/netcheck.py [buffer.bin] [component-name-substring]
"""
import struct
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "/tmp/msv388.bin"
want = sys.argv[2] if len(sys.argv) > 2 else ""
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


assert i32() == 0x4B42564F, "bad magic"
i32()  # version
ncomp, npins, nnets, npts, nsegs, poolsize = (i32() for _ in range(6))
min_x, min_y, max_x, max_y = (i32() for _ in range(4))
i32(); i32()
units_per_mm = f32()
i32()
print("comp=%d pins=%d nets=%d pts=%d segs=%d pool=%d" %
      (ncomp, npins, nnets, npts, nsegs, poolsize))

HAS_OUTLINE = 4
comp_name, comp_flags, comp_pincount = [], [], []
for i in range(ncomp):
    if i32() != i:
        sys.exit("misaligned component %d at %d" % (i, pos - 4))
    comp_name.append(i32())
    i32()  # mfg
    comp_pincount.append(i32())
    i32()  # type
    fl = i32()
    comp_flags.append(fl)
    i32(); i32(); i32(); i32()   # p1/p2
    hull = i32()
    i32(); i32(); i32(); i32()   # centerpoint ints + omin
    f32(); f32(); f32(); f32()
    for _ in range((8 if fl & HAS_OUTLINE else 0) + hull * 2):
        f32()

pin_comp, pin_net, pin_name = [], [], []
for i in range(npins):
    if i32() != i:
        sys.exit("misaligned pin %d at %d" % (i, pos - 4))
    pin_comp.append(i32())
    pin_net.append(i32())
    i32()  # number
    pin_name.append(i32())
    i32()  # flags
    i32(); i32()             # 2 reserved
    f32(); f32(); f32()

net_name = []
for i in range(nnets):
    if i32() != i:
        sys.exit("misaligned net %d at %d" % (i, pos - 4))
    net_name.append(i32())
    i32(); i32(); i32()

for _ in range(npts * 2):
    i32()
for _ in range(nsegs * 4):
    i32()

pool = data[pos:pos + poolsize]
if pos + poolsize != len(data):
    print("WARNING: pool at %d size %d, file is %d" % (pos, poolsize, len(data)))


def s(off):
    if off < 0 or off >= len(pool):
        return "<bad %d>" % off
    end = pool.find(b"\0", off)
    return pool[off:end].decode("utf-8", "replace")


print("empty net names: %d / %d" % (sum(1 for n in net_name if not s(n)), nnets))
print("pins with net index out of range: %d" % sum(1 for n in pin_net if not 0 <= n < nnets))
print("pins with net == -1: %d" % sum(1 for n in pin_net if n < 0))
print("sample nets:", [s(n) for n in net_name[:8]])

targets = [i for i in range(ncomp) if want and want in s(comp_name[i])]
if not targets:
    targets = [max(range(ncomp), key=lambda i: comp_pincount[i])]
for c in targets:
    print("\ncomponent %d: name=%r pins=%d flags=%d" %
          (c, s(comp_name[c]), comp_pincount[c], comp_flags[c]))
    nets = {}
    for p in range(npins):
        if pin_comp[p] != c:
            continue
        nets.setdefault(pin_net[p], []).append(s(pin_name[p]))
    print("  distinct nets on this part: %d" % len(nets))
    for k, (net, names) in enumerate(sorted(nets.items())):
        nm = s(net_name[net]) if 0 <= net < nnets else "<invalid>"
        print("    net %d name=%r pins=%d e.g. %s" % (net, nm, len(names), names[:4]))
        if k >= 9:
            print("    ...")
            break

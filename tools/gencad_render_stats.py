#!/usr/bin/env python3
"""Second pass: what the renderer actually has to draw, and where the traps are.

  python tools/gencad_render_stats.py samples/"MS-V388 REV 5.0.cad"
"""
import sys
from collections import Counter, defaultdict
from math import hypot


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


def run(path):
    section = None
    shape_pins = defaultdict(list)     # shape -> [(pin, padstack, x, y, rot, mirror)]
    shape_of_pad = defaultdict(list)   # padstack -> geometry kinds
    comps = []
    cur_shape = None
    cur_comp = None

    # routes
    tracks = {}
    cur_net = cur_layer = None
    cur_width = None
    width_set_in_route = False
    no_track_directive = 0
    with_track = 0
    seg_total = 0
    seg_len = 0.0
    per_net_layer = defaultdict(set)
    net_via_layers = defaultdict(set)
    testpins = 0
    powerpins = 0
    holes = 0
    board_segments = 0
    rotations = Counter()
    mirrors = Counter()
    comp_layers = Counter()
    shape_use = Counter()

    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        for raw in fh:
            line = raw.strip()
            if not line:
                continue
            t = tokens(line)
            h = t[0]
            if h.startswith("$"):
                section = h
                if h == "$ROUTES":
                    cur_net = cur_layer = cur_width = None
                    width_set_in_route = False
                continue

            if section == "$TRACKS" and h == "TRACK" and len(t) >= 3:
                tracks[t[1]] = f(t[2])

            elif section == "$SHAPES" and h == "SHAPE" and len(t) >= 2:
                cur_shape = t[1]
            elif section == "$SHAPES" and h == "PIN" and cur_shape and len(t) >= 8:
                # PIN <name> <padstack> <x> <y> <layer> <rot> <mirror>
                shape_pins[cur_shape].append((t[1], t[2], f(t[3]), f(t[4]), f(t[6]), t[5]))
            elif section == "$SHAPES" and h == "PIN" and cur_shape:
                shape_pins[cur_shape].append((t[1], t[2] if len(t) > 2 else "?", 0, 0, 0, "?"))

            elif section == "$PADS" and h == "PAD" and len(t) >= 4:
                cur_shape = ("pad", t[1])
            elif section == "$PADS" and isinstance(cur_shape, tuple) and h in ("LINE", "ARC", "CIRCLE", "RECTANGLE"):
                shape_of_pad[cur_shape[1]].append(h)

            elif section == "$COMPONENTS" and h == "COMPONENT" and len(t) >= 2:
                cur_comp = {"name": t[1], "x": 0.0, "y": 0.0, "rot": 0.0, "layer": None, "shape": None}
                comps.append(cur_comp)
            elif section == "$COMPONENTS" and cur_comp:
                if h == "PLACE" and len(t) >= 3:
                    cur_comp["x"], cur_comp["y"] = f(t[1]), f(t[2])
                elif h == "ROTATION" and len(t) >= 2:
                    cur_comp["rot"] = f(t[1])
                elif h == "LAYER" and len(t) >= 2:
                    cur_comp["layer"] = t[1]
                elif h == "SHAPE" and len(t) >= 2:
                    cur_comp["shape"] = t[1]

            elif section == "$ROUTES":
                if h == "ROUTE":
                    cur_net, cur_width, width_set_in_route = t[1] if len(t) > 1 else "?", None, False
                elif h == "TRACK" and len(t) >= 2:
                    cur_width, width_set_in_route = tracks.get(t[1]), True
                elif h == "LAYER" and len(t) >= 2:
                    cur_layer = t[1]
                elif h == "LINE" and len(t) >= 5:
                    x1, y1, x2, y2 = f(t[1]), f(t[2]), f(t[3]), f(t[4])
                    seg_total += 1
                    seg_len += hypot(x2 - x1, y2 - y1)
                    if width_set_in_route:
                        with_track += 1
                    else:
                        no_track_directive += 1
                    if cur_net and cur_layer:
                        per_net_layer[cur_net].add(cur_layer)
                elif h == "ARC":
                    seg_total += 1
                    if not width_set_in_route:
                        no_track_directive += 1
                elif h == "VIA" and len(t) >= 5:
                    if cur_net:
                        net_via_layers[cur_net].add(t[4])

            elif section == "$TESTPINS" and h == "TESTPIN":
                testpins += 1
            elif section == "$POWERPINS" and h == "POWERPIN":
                powerpins += 1
            elif section == "$MECH" and h == "HOLE":
                holes += 1
            elif section == "$BOARD" and h in ("LINE", "ARC"):
                board_segments += 1

    for c in comps:
        rotations[c["rot"]] += 1
        comp_layers[c["layer"]] += 1
        if c["shape"]:
            shape_use[c["shape"]] += 1

    placed_pins = sum(len(shape_pins.get(c["shape"], [])) for c in comps if c["shape"])
    missing_shape = sum(1 for c in comps if not c["shape"] or c["shape"] not in shape_pins)

    print(f"file: {path}")
    print(f"unique footprints ($SHAPES)   : {len(shape_pins)}")
    print(f"pad geometry ($PADS)          : {len(shape_of_pad)} pads with real outlines")
    print(f"components                    : {len(comps)}")
    print(f"  -> total PLACED pins        : {placed_pins}   (this is what the renderer must draw)")
    print(f"  -> components w/o a shape   : {missing_shape}")
    print(f"  layers                      : {dict(comp_layers)}")
    print(f"  rotations (top 8)           : {rotations.most_common(8)}")
    print(f"  most reused footprints      : {shape_use.most_common(6)}")
    print()
    print(f"copper segments in $ROUTES    : {seg_total}")
    print(f"  total copper length         : {seg_len/1000*25.4:.0f} m of trace")
    print(f"  segments with explicit TRACK: {with_track}")
    print(f"  segments with NO TRACK (default width 1.0 = pour/thin): {no_track_directive}")
    print(f"  nets spanning >1 layer      : {sum(1 for v in per_net_layer.values() if len(v) > 1)}")
    print()
    print(f"board outline segments        : {board_segments}")
    print(f"mounting holes                : {holes}")
    print(f"testpins / powerpins          : {testpins} / {powerpins}")


if __name__ == "__main__":
    for p in sys.argv[1:]:
        run(p)
        print("=" * 72)

#!/usr/bin/env python3
"""Profile a GenCAD (.cad) board file: what is in it, and what the app throws away.

GenCAD is a text netlist+geometry format. The vendored OpenBoardView importer
keeps only components, pins, nets and vias; every routed copper segment in
$ROUTES is discarded. This script measures exactly what that costs, and records
the syntax variants a native reader has to handle.

  python tools/gencad_probe.py samples/"MS-V388 REV 5.0.cad"
"""
import sys
from collections import Counter, defaultdict


def tokens(line):
    """Split a GenCAD line, keeping "double quoted" runs as one token."""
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


def num(tok):
    try:
        return float(tok)
    except ValueError:
        return None


def probe(path):
    section = None
    tracks = {}                       # track name -> width (file units)
    layers_defined = []
    pad_geom = defaultdict(list)      # pad name -> geometry ops
    padstacks = {}                    # padstack -> [(pad, layer, rot, mirror)]
    shapes = defaultdict(lambda: {"pins": 0, "geom": Counter()})
    components = []                   # (name, place, rot, layer, shape)
    signals = {}                      # net -> node count
    cur_comp = None
    cur_shape = None
    cur_signal = None

    # $ROUTES state
    cur_net = None
    cur_layer = None
    cur_width = None
    copper = Counter()                # layer -> segment count
    copper_by_net = Counter()         # net -> segment count
    widths = Counter()                # width bucket -> segment count
    seg_kinds = Counter()             # LINE / ARC
    vias = Counter()                  # layer -> via count
    via_pads = Counter()              # padstack name -> count
    route_layers = Counter()          # LAYER directives seen inside ROUTE
    bbox = [1e30, 1e30, -1e30, -1e30]
    units_line = None
    section_lines = Counter()

    def grow(x, y):
        if x < bbox[0]:
            bbox[0] = x
        if y < bbox[1]:
            bbox[1] = y
        if x > bbox[2]:
            bbox[2] = x
        if y > bbox[3]:
            bbox[3] = y

    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        for raw in fh:
            line = raw.strip()
            if not line:
                continue
            t = tokens(line)
            head = t[0]
            if head.startswith("$"):
                section = head
                continue
            section_lines[section] += 1

            if section == "$HEADER" and head == "UNITS":
                units_line = line

            elif section == "$TRACKS" and head == "TRACK" and len(t) >= 3:
                tracks[t[1]] = num(t[2])

            elif section == "$LAYERS":
                if head in ("DEFINE", "LAYERSET") and len(t) >= 2:
                    layers_defined.append(t[1])

            elif section == "$PADS" and head == "PAD" and len(t) >= 4:
                cur_shape = ("pad", t[1])
                pad_geom[t[1]] = [f"drill={t[3]}"]
            elif section == "$PADS" and cur_shape and head in ("LINE", "ARC", "CIRCLE", "RECTANGLE"):
                pad_geom[cur_shape[1]].append(head)

            elif section == "$PADSTACKS" and head == "PADSTACK" and len(t) >= 3:
                cur_shape = ("padstack", t[1])
                padstacks[t[1]] = []
            elif section == "$PADSTACKS" and head == "PAD" and len(t) >= 6 and cur_shape:
                padstacks[cur_shape[1]].append((t[1], t[2], num(t[3]), t[4]))

            elif section == "$SHAPES" and head == "SHAPE" and len(t) >= 2:
                cur_shape = ("shape", t[1])
                shapes[t[1]]
            elif section == "$SHAPES" and cur_shape and cur_shape[0] == "shape":
                if head == "PIN":
                    shapes[cur_shape[1]]["pins"] += 1
                elif head in ("LINE", "ARC", "CIRCLE", "RECTANGLE"):
                    shapes[cur_shape[1]]["geom"][head] += 1

            elif section == "$COMPONENTS" and head == "COMPONENT" and len(t) >= 2:
                cur_comp = {"name": t[1], "place": (0.0, 0.0), "rot": 0.0,
                            "layer": None, "shape": None, "device": None}
                components.append(cur_comp)
            elif section == "$COMPONENTS" and cur_comp:
                if head == "PLACE" and len(t) >= 3:
                    cur_comp["place"] = (num(t[1]), num(t[2]))
                elif head == "ROTATION" and len(t) >= 2:
                    cur_comp["rot"] = num(t[1])
                elif head == "LAYER" and len(t) >= 2:
                    cur_comp["layer"] = t[1]
                elif head == "SHAPE" and len(t) >= 2:
                    cur_comp["shape"] = t[1]
                elif head == "DEVICE" and len(t) >= 2:
                    cur_comp["device"] = t[1]

            elif section == "$SIGNALS" and head == "SIGNAL" and len(t) >= 2:
                cur_signal = t[1]
                signals.setdefault(cur_signal, 0)
            elif section == "$SIGNALS" and head == "NODE" and cur_signal:
                signals[cur_signal] += 1

            elif section == "$ROUTES":
                if head == "ROUTE" and len(t) >= 2:
                    cur_net, cur_width = t[1], None
                elif head == "TRACK" and len(t) >= 2:
                    cur_width = tracks.get(t[1])
                elif head == "LAYER" and len(t) >= 2:
                    cur_layer = t[1]
                    route_layers[t[1]] += 1
                elif head == "LINE" and len(t) >= 5:
                    x1, y1, x2, y2 = num(t[1]), num(t[2]), num(t[3]), num(t[4])
                    if None not in (x1, y1, x2, y2):
                        copper[cur_layer] += 1
                        copper_by_net[cur_net] += 1
                        seg_kinds["LINE"] += 1
                        widths[round(cur_width or 0, 1)] += 1
                        grow(x1, y1)
                        grow(x2, y2)
                elif head == "ARC" and len(t) >= 7:
                    copper[cur_layer] += 1
                    copper_by_net[cur_net] += 1
                    seg_kinds["ARC"] += 1
                    widths[round(cur_width or 0, 1)] += 1
                elif head == "VIA" and len(t) >= 5:
                    # VIA <padstack> <x> <y> <layer> <drill> <name>
                    vias[t[4]] += 1
                    via_pads[t[1]] += 1
                    grow(num(t[2]) or 0.0, num(t[3]) or 0.0)

    print(f"file            : {path}")
    print(f"units           : {units_line}   (USER 1000 => 1000 units/inch => 1 unit = 1 mil)")
    print(f"bbox (file units): {bbox[0]:.0f},{bbox[1]:.0f} .. {bbox[2]:.0f},{bbox[3]:.0f}"
          f"  = {(bbox[2]-bbox[0])/1000*25.4:.1f} x {(bbox[3]-bbox[1])/1000*25.4:.1f} mm")
    print()
    print("lines per section")
    for sec, c in section_lines.most_common():
        print(f"  {c:8d}  {sec}")
    print()
    print(f"track widths defined : {len(tracks)}")
    print(f"layers defined       : {len(layers_defined)} {layers_defined[:14]}")
    print(f"pads                 : {len(pad_geom)}")
    print(f"padstacks            : {len(padstacks)}")
    print(f"shapes               : {len(shapes)}  "
          f"(total pins {sum(s['pins'] for s in shapes.values())}, "
          f"geom ops {sum(sum(s['geom'].values()) for s in shapes.values())})")
    print(f"components           : {len(components)}")
    print(f"signals (nets)       : {len(signals)}  (total nodes {sum(signals.values())})")
    print()
    total_copper = sum(copper.values())
    print(f"COPPER IN $ROUTES: {total_copper} segments  ({seg_kinds['LINE']} line, {seg_kinds['ARC']} arc)")
    print(f"  vias             : {sum(vias.values())}")
    print(f"  layers used      : {len(copper)}")
    for layer, c in copper.most_common():
        print(f"    {c:8d}  {layer}")
    print(f"  LAYER directives inside ROUTE: {sum(route_layers.values())}")
    print(f"  distinct track widths used   : {len(widths)}")
    for w, c in widths.most_common(12):
        print(f"    {c:8d}  width {w}")
    print(f"  nets with copper : {len(copper_by_net)}")
    print("  top nets by segment count:")
    for net, c in copper_by_net.most_common(12):
        print(f"    {c:8d}  {net}")
    print()
    print("WHAT THE CURRENT ENGINE KEEPS: components, pins, nets, outline, vias.")
    print(f"WHAT IT DISCARDS: {total_copper} copper segments, {len(shapes)} footprint shapes, "
          f"{len(pad_geom)} pad outlines, {len(padstacks)} padstacks, all layer info.")


if __name__ == "__main__":
    for p in sys.argv[1:]:
        probe(p)
        print("=" * 72)

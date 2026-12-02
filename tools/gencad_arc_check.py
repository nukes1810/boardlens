#!/usr/bin/env python3
"""Settles the GenCAD arc-direction question with data, not assumption.

An ARC in $ROUTES is start/end/centre, which describes two possible arcs.
Upstream OpenBoardView always sweeps counter-clockwise. This script walks each
ROUTE block in order and asks, for every arc, which sweep direction leaves the
arc tangent to the segment before it and the segment after it - the only thing
that makes a routed trace look continuous. Whatever wins here is the convention
the Kotlin reader has to implement.

  python tools/gencad_arc_check.py samples/"MS-V388 REV 5.0.cad"
"""
import math
import sys
from collections import Counter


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


def ang(dx, dy):
    return math.atan2(dy, dx)


def diff(a, b):
    """Signed smallest angle from a to b."""
    d = (b - a) % (2 * math.pi)
    if d > math.pi:
        d -= 2 * math.pi
    return d


def main(path):
    section = None
    block = []            # ordered items in the current ROUTE: ('L',x1,y1,x2,y2) / ('A',x1,y1,x2,y2,cx,cy)
    verdict = Counter()
    tangent_err = []
    degenerate = 0
    total_arcs = 0
    blocks = 0

    def flush():
        nonlocal blocks, total_arcs, degenerate
        if not block:
            return
        blocks += 1
        for i, item in enumerate(block):
            if item[0] != 'A':
                continue
            _, x1, y1, x2, y2, cx, cy = item
            r = math.hypot(x1 - cx, y1 - cy)
            if r < 1e-9:
                continue
            total_arcs += 1
            a1 = ang(x1 - cx, y1 - cy)
            a2 = ang(x2 - cx, y2 - cy)
            ccw = (a2 - a1) % (2 * math.pi)      # upstream: always CCW in [0,2pi)
            cw = ccw - 2 * math.pi               # the other way round
            minor = ccw if ccw <= math.pi else ccw - 2 * math.pi

            # incoming direction at the arc start, from whatever precedes it
            prev_dir = None
            if i > 0:
                p = block[i - 1]
                if p[0] == 'L':
                    prev_dir = ang(p[3] - p[1], p[4] - p[2])
                elif p[0] == 'A':
                    prev_dir = p[1] + math.copysign(math.pi / 2, 1)  # unused precision
            next_dir = None
            if i + 1 < len(block) and block[i + 1][0] == 'L':
                q = block[i + 1]
                next_dir = ang(q[3] - q[1], q[4] - q[2])

            # tangent of an arc at its start, for a given signed sweep
            def start_tangent(sweep):
                return a1 + math.copysign(math.pi / 2, sweep)

            def end_tangent(sweep):
                return a2 + math.copysign(math.pi / 2, sweep)

            score = {}
            for name, sweep in (('ccw', ccw), ('cw', cw), ('minor', minor)):
                if abs(sweep) < 1e-9:
                    score[name] = None
                    continue
                err = 0.0
                n = 0
                if prev_dir is not None:
                    err += abs(diff(start_tangent(sweep), prev_dir))
                    n += 1
                if next_dir is not None:
                    err += abs(diff(next_dir, end_tangent(sweep)))
                    n += 1
                score[name] = math.degrees(err / n) if n else None

            ok = {k: v for k, v in score.items() if v is not None and v < 20.0}
            if not ok:
                verdict['no direction is tangent (pad/standalone arc)'] += 1
                continue
            best = min(ok, key=ok.get)
            verdict[f'{best} is tangent'] += 1
            if best in ('ccw', 'cw'):
                tangent_err.append(ok[best])
            if score['minor'] is not None and score['minor'] > 20 and ok.get(best, 99) < 5:
                degenerate += 1

        block.clear()

    with open(path, 'r', encoding='utf-8', errors='replace') as fh:
        for raw in fh:
            line = raw.strip()
            if not line:
                continue
            t = tokens(line)
            h = t[0]
            if h.startswith('$'):
                section = h
                flush()
                continue
            if section != '$ROUTES':
                continue
            if h == 'ROUTE':
                flush()
            elif h == 'LINE' and len(t) >= 5:
                block.append(('L', f(t[1]), f(t[2]), f(t[3]), f(t[4])))
            elif h == 'ARC' and len(t) >= 7:
                block.append(('A', f(t[1]), f(t[2]), f(t[3]), f(t[4]), f(t[5]), f(t[6])))
    flush()

    print(f'file        : {path}')
    print(f'route blocks: {blocks}')
    print(f'arcs tested : {total_arcs}')
    for k, c in verdict.most_common():
        print(f'  {c:7d}  {k}')
    if tangent_err:
        tangent_err.sort()
        print(f'  tangent error where a direction was decided: '
              f'median {tangent_err[len(tangent_err)//2]:.3f} deg, '
              f'p95 {tangent_err[int(len(tangent_err)*0.95)]:.3f} deg, '
              f'max {tangent_err[-1]:.2f} deg')
    print(f'  arcs where "minor arc" is wrong but ccw/cw is right: {degenerate}')


if __name__ == '__main__':
    for p in sys.argv[1:]:
        main(p)
        print('=' * 72)

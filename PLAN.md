# OpenBoardView Android — porting plan

Goal: a board-viewer for Android that is **as capable as OpenBoardView** and **as
readable and touch-friendly as Trace / BoardView Reader**.

## What OpenBoardView actually contains (upstream `src/openboardview/`)

| Area | Files | Port? |
|---|---|---|
| Board model | `Board.h/.cpp`, `BRDBoard.h/.cpp` | yes — this is the contract everything else uses |
| Format parsers | `FileFormats/BRDFileBase`, `BRDFile`, `BRD2File`, `BDVFile`, `BVRFile`, `BVR3File`, `FZFile`, `GenCADFile`, `ADFile`, `ASCFile`, `CSTFile`, `CAEFile`, `XZZPCBFile` | yes, in priority order (see milestones) |
| Geometry helpers | `vectorhulls.cpp` (irregular part outlines) | yes |
| Lists / search | `NetList`, `PartList`, `Searcher`, `SpellCorrector` | ported in Kotlin instead |
| Themes | `GUI/ColorScheme.cpp` | ported to Kotlin (Compose theme + board palette) |
| Annotations | `Annotations.cpp` (SQLite-backed) | Kotlin + Room |
| Rendering + UI | `BoardView.cpp` (108 KB), `main_opengl.cpp`, `Renderers/*`, ImGui, SDL2 | **no** — replaced by a Compose renderer |
| Desktop plumbing | `win32.cpp`, `unix.cpp`, `osx.mm`, `PDFBridge/*`, `history.cpp`, `confparse` | no |

Decision: **port the C++ parser + board model unchanged** (format parity, and
upstream bug fixes stay mergeable), and **rewrite everything above the model in
Kotlin/Compose**. ImGui/SDL2 does not belong on Android.

## Target architecture

```
app/src/main/cpp/
  openboardview/            upstream C++ core (model + parsers + hulls)
  brd_jni.cpp               JNI: bytes in  ->  flat binary buffer out
app/src/main/kotlin/com/openboardview/android/
  model/                    BoardModel, Component, Pin, Net, Layer  (decoded from the native buffer)
  native/                   BoardNative (loader), BoardDecoder (binary wire format)
  render/                   BoardCanvas (Compose Canvas), Viewport (pan/zoom/rotate/mirror), Palette
  viewmodel/                BoardViewModel, ViewState (viewport + selection + search)
  ui/                       BoardScreen, ComponentListSheet, NetListSheet, SearchBar, InspectorPanel
  data/                     RecentFiles (DataStore), Annotations (Room)
```

### Wire format (native → Kotlin)
One `ByteBuffer` per board, little-endian, decoded once off the main thread:
header (counts + bbox + units-per-mm) → component table → pin table → net table →
board outline → string pool. Kotlin builds `Array`-backed immutable lists, so all
later rendering is allocation-free.

The name columns (`compName`, `compMfg`, `pinNumber`, `pinName`, `netName`) hold
**byte offsets into the string pool**, because upstream stores `char *` pointers
into it. `BoardDecoder` builds an offset → index map while reading the pool and
rewrites those columns to indices; treating the offsets as array indices silently
produced empty names (and out-of-range ones fell back to `strings[0]`).
`tools/layout.py` walks the same tables and asserts they exactly fill the buffer.

The flag words also carry the board side, and the two layouts are deliberately
different because the flag bits differ: component/net flags use bits 0-4
(`kCompFlag*`) with `EBoardSide` at bits 6-7, while pin flags use bits 0-2 for
`Pin::type` (values 0..4, so the mask is `0x7`), bit 3 for
`kPinFlagDummyComp` and bits 4-5 for the side. Packing the side at bit 4 made
`kCompFlagHasBox` set side bit 0, which reported 3704 of 3816 parts as
bottom-side and culled them from the top view; the pin type in bit 0 likewise
collided with the dummy-component flag.

### Rendering
Compose `Canvas` first (correct labels, insets, easy hit-testing, no GL boilerplate).
Keep a `Renderer` interface so an OpenGL ES / `DrawScope`-batched backend can replace
it if a board exceeds what Canvas can draw at 60 fps. Culling by viewport bbox is
mandatory from day one — phone boards have 20k–80k pins.

## Feature parity map

| OpenBoardView feature | Android equivalent |
|---|---|
| pan / zoom / fit (`x`, numpad 5) | drag, pinch, double-tap to fit, "Fit" button |
| rotate / mirror / flip (`R`, `,`, space) | on-screen rotate / mirror / side-toggle buttons |
| part list (`K`), net list (`L`) | bottom sheets: Components / Nets, with natural sort |
| search (`/`, Ctrl-F) + autocomplete | top search bar, fuzzy match, jump-to-result |
| pin hover tooltip | tap a part/pin → inspector card |
| net highlight + halo | tap a net → highlight all pins + ratsnest lines |
| layer / side view | layer chips (Top / Bottom / inner), dim non-active layers |
| annotations | long-press → pin a note, persisted per board in Room |
| recent files | recents list with persisted SAF URI permissions |
| part value + footprint display | component inspector: ref, value, footprint, part, pin count |
| measurement | measure tool: tap two pads → distance in mm (needs units-per-mm) |

## Milestones

1. **M1 — Real parse, static view.** Port `Board.h`, `BRDFileBase`, `BRDFile`
   (classic `.brd`). Compose screen: fit-to-screen board outline + parts + pins.
   Exit criteria: a real `.brd` renders and pans/zooms smoothly.
2. **M2 — Interaction + lists.** Viewport state in `ViewModel` (survives rotation),
   tap-to-select part, pin inspector, component list sheet, search with jump-to.
3. **M3 — Nets.** Net table, net list sheet, net highlight + ratsnest overlay,
   pin-level highlight halo.
4. **M4 — Format breadth.** `BRD2File`, `BDVFile`, `FZFile`, `BVRFile`/`BVR3File`,
   `GenCADFile` (`.cad`), `ADFile` (`.asc`/Altium). Content sniffing, not just extension.
5. **M5 — Repair workflow polish.** Layers/side toggle, measure tool, annotations,
   recent files, theme presets (green/copper/blue XRay), export screenshot,
   keyboard + mouse support for tablets/desktop.

## Current status (as of the GenCAD bring-up)

- **M1 done.** Upstream `Board`/`BRDFile`/`GenCADFile` (+ vendored `mpc`) build into
  `libopenboardview.so` for arm64-v8a and x86_64; `brd_jni.cpp` sniffs the format and
  exports one buffer. Verified end-to-end on `MS-V388 REV 5.0(1).cad` (GenCAD 1.4):
  3816 parts / 27836 pins / 3003 nets / 16130 outline segments, bbox
  `-1463,-231 .. 6920,4217` mil, renders at fit with pan, pinch and double-tap-to-fit.
- **M2 mostly done.** Tap-to-select, pin/part inspector and the Parts/Nets sheet with
  search exist; *jump-to-result* (zoom the viewport onto a searched part/net) is missing.
- **M3 partial.** Net table + net sheet exist; the ratsnest overlay is still a
  daisy-chain line rather than a minimum spanning tree.
- **M4 started early.** `GenCADFile` was pulled forward because the first real sample
  was a `.cad` file. `BRD2File`, `BDVFile`, `FZFile`, `BVRFile`/`BVR3File`, `ADFile`
  are still to port.
- **Perf.** Frames are now under 60 ms while panning/zooming: the viewport caches the
  rotation sine/cosine (it used to be recomputed per point, ~200k trig calls a frame)
  and a gesture renders a *compact* frame — no part fills, no labels — with the full
  frame restored when the finger lifts. The first frame after a load still costs
  ~80-500 ms on the emulator; `hitTest` is an O(pins) scan and wants a spatial grid.
- **Labels.** Part designators scale with the part box (`labelSizeFor`) instead of
  upstream's fixed 10 px, spill outside the outline once the part is large enough on
  screen not to collide, and are queued and drawn after the pads so copper cannot
  cover them. The selected part's label always draws at >= 18 px with a halo.

## Risks / open questions

- **Units per mm** varies by format; needed for the measure tool and sane label sizes.
- **Encrypted formats** (some `.brd`/`.fz` variants need DES keys) — upstream has
  `Crypto/des.c`; deferred, and needs a key-entry UI if we ever support it.
- **License**: upstream is Expat (MIT-style). Keep `LICENSE` and copyright headers
  in every ported C++ file.
- **Very large boards**: may force the OpenGL ES backend earlier than M5.

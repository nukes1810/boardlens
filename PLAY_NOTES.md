# Play Store listing — paste-ready

Everything below is ready to paste into Play Console → Store listing.

## Identity

- **App name (30 max):** `BoardLens`
- **Package:** `com.boardlens.viewer` (fixed once uploaded — never change it)
- **Category:** Tools
- **Tags:** boardview, pcb, repair, schematics-free
- **Default email contact:** whatever is on your GitHub (add one in Console → App information)

## Short description (80 max — this one is 74)

```
GenCAD and .brd boardview viewer with routed copper, nets and measurements
```

## Full description

```
BoardLens opens boardview files on your phone and shows you the board the way
it is actually built: parts with their real pad outlines, pins, nets — and the
routed copper and copper pours on both outer layers. The copper is the point:
you can follow a track to see which pad is C16's left pin, or where a net
actually goes, without a schematic.

FORMATS
• GenCAD (.cad, .gcn) — full reader written for this app: components, pins,
  nets, vias, board outline and every track and arc, including the copper the
  desktop viewers throw away.
• PowerPCB (.brd, .ftd, .fzd) — via the OpenBoardView core.

ON THE BOARD
• Pinch to zoom, drag to pan, double-tap to fit. Rotate, mirror, top / bottom
  / both sides.
• Tap a part to inspect it. When your fingertip covers several pads at once,
  BoardLens numbers them and lets you pick the right one.
• Search all parts and nets and jump straight to them; highlight a net to see
  its copper, its ratsnest, or both.
• Measure mode snaps to pad edges and gives you distance, ΔX/ΔY, angle and
  pad-to-pad gap — in millimetres or mils.

SETTINGS THAT STICK
Canvas theme, part-label size, measurement units and keep-screen-on are saved
and applied the moment you change them. New to boardviews? The menu has a
"How to use" sheet that walks through every gesture and control.

PRIVACY
No account, no ads, no analytics, no internet permission. Files are processed
on your device and never leave it.

BoardLens is not affiliated with OpenBoardView; parts of it are built from
OpenBoardView under its MIT licence.
```

## App Content answers (Console → App content)

- **Privacy policy:** https://nukes1810.github.io/boardlens/privacy.html
- **Ads:** No
- **Data safety:** Collect nothing · Share nothing · Not encrypted in transit (nothing is transmitted) · Deletion not applicable (nothing is stored)
- **Target audience:** 18+ only is safest (repair tool), which also simplifies the content rating form
- **Content rating:** fill the questionnaire — all "no" answers, it rates Everyone/12+
- **App access:** No restricted features, no sign-in
- **News app:** No

## Upload

1. Console → your app → **Production** (or Closed testing first) → Create release
2. Upload `app/build/outputs/bundle/release/app-release.aab`
3. Play App Signing: enroll now — Play holds the real signing key, your `keys/boardlens.jks` is only the upload key. **Back up `boardlens.jks` + `keystore.properties` somewhere safe; losing both means losing the listing.**

## Screenshots (in `play-listing/` on this PC, at least 2 required)

Take/pick from the captured ones; phone screenshots, no fake chrome.

## Pricing

Pricing & distribution → set your price (one-time purchase). Availability: your country list.

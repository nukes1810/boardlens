# BoardLens

A boardview viewer for Android. It opens a GenCAD (`.cad`, `.gcn`) or PowerPCB
(`.brd`, `.ftd`, `.fzd`) file and draws the board: parts with their real pad
outlines, pins, nets, and — unlike Trace or OpenBoardView — **the routed copper
and the copper pours**, on both outer layers, at interactive frame rates.

The copper is the reason the app exists. A boardview that shows you where a
track actually runs answers "which pad is C16's left pin" and "where does this
net go" without a schematic.

## Download

The latest APK is on the [releases page](https://github.com/nukes1810/boardlens/releases/latest) —
direct link: [app-release.apk](https://github.com/nukes1810/boardlens/releases/download/v1.0.0/app-release.apk).
Download it on your phone, open it, and allow installing from unknown sources
when Android asks. Requires Android 8.0 or newer, on arm64 or x86_64.

The release APK is signed with the same upload key the Play Store build uses,
so installing BoardLens from Play later updates this install rather than
conflicting with it. A Play Store listing is on the way; until then this APK
is the official build. If the app earns its keep on your bench, a Play
purchase or a [sponsorship](https://github.com/sponsors/nukes1810) is how to
say so.

## What it does

- **GenCAD `.cad`** — read by a Kotlin parser written for this app
  (`core/GenCadParser.kt`). It keeps components, pins, nets, vias, board outline
  and every `TRACK`/`ARC` in `$ROUTES`, tessellating arcs and resolving pad
  geometry from `$PADS`/`$PADSTACKS`. A 10 MB board parses in about a second on
  a Pixel and keeps the routed copper that the upstream reader threw away.
- **PowerPCB `.brd`** — read by the vendored OpenBoardView core over JNI.
- **Rendering** — Canvas with a retained-mode renderer: spatial grid culling for
  pins and tracks, copper batched by quantised screen stroke width, level-of-
  detail that drops sub-pixel geometry and pour outlines during a gesture.
- **Interaction** — pinch zoom, drag pan, double-tap to fit, rotate, mirror,
  top/bottom/both sides, toggle pins / copper / pours, tap a part to inspect it,
  search parts and nets and jump to them, highlight a net.
- **Microscope camera** — a live feed docked to any edge of the board
  (`ui/CameraPanel.kt`), from a USB microscope camera (UVC shows up as a
  `LENS_FACING_EXTERNAL` camera on Android 12+) or the phone's own rear
  camera. Rotate and mirror the image to line it up with the board, hold it
  still while probing, overlay an alignment crosshair, take a snapshot to
  `Pictures/BoardLens` and record video to `Movies/BoardLens`.

## Building

Open the folder in Android Studio and let Gradle sync, or from a terminal:

```
gradlew assembleDebug
gradlew testDebugUnitTest
```

Required SDK packages: Android SDK Platform 37.1, Build-Tools 36.0.0,
NDK 30.0.16248370, CMake 3.31.6. minSdk 26, arm64-v8a and x86_64.

AGP 9 uses **built-in Kotlin** — do not add `org.jetbrains.kotlin.android`;
only the Compose compiler plugin is applied separately.

### Testing against a corpus of real boards

The parser tests run on a synthetic board by default. Point them at a folder of
real boardviews to survey them:

```
gradlew testDebugUnitTest "-Dobv.corpus=C:\path\to\boards"
```

`GenCadCorpusTest` parses every `.cad` file in that folder and reports counts,
parse time, copper coverage and any unresolved `$TRACKS` names per board. The
boards themselves are not in the repository.

## Layout

| Path | What lives there |
|---|---|
| `app/src/main/java/com/boardlens/viewer/core/` | board model, GenCAD reader, `.brd` buffer decoder, spatial grid |
| `app/src/main/java/com/boardlens/viewer/render/` | viewport, Canvas renderer, palette |
| `app/src/main/java/com/boardlens/viewer/ui/` | Compose screens: board, inspector, parts/nets, settings, about, licences |
| `app/src/main/cpp/` | JNI bridge plus the vendored OpenBoardView core (`.brd` only) |
| `tools/` | host harness and Python reference tools used to check the parser |

## Release builds

`assembleRelease` runs R8 and strips native debug symbols; the APK is about
2 MB against 15 MB for debug. The JNI bridge is kept explicitly in
`app/proguard-rules.pro` — renaming `BoardNative` breaks every symbol the `.so`
registers, and the failure is a crash on first board open.

Signing reads `keystore.properties` in the project root (git-ignored):

```
storeFile=C:/keys/boardlens.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

Without it the release output is unsigned, which is what you want for an AAB
that Play re-signs with App Signing. To install a minified release on a phone
and prove R8 left the JNI bridge alone, build with
`-Pobv.signReleaseWithDebug`; never upload that APK.

## Publishing on Google Play

Play wants an **AAB**, not an APK, and it must be signed by an upload key you
keep forever.

1. Create the upload key once (Android Studio ships a JDK, so `keytool` is there):

   ```
   "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair \
       -v -keystore %USERPROFILE%\keys\boardlens.jks -alias upload \
       -keyalg RSA -keysize 2048 -validity 10000
   ```

   Back this file up. Losing it means losing the app listing.
2. Put the credentials in `keystore.properties` in the project root (git-ignored,
   see the format above).
3. Build the bundle:

   ```
   gradlew bundleRelease
   ```

   The output is `app/build/outputs/bundle/release/app-release.aab`. If
   `keystore.properties` is missing the bundle is unsigned and Play rejects it.
4. Play Console checklist: create the app, upload the AAB to internal testing,
   then fill in **App content** — privacy policy URL, data safety form (this app
   collects nothing and has no network permission), content rating, and the
   store listing (name, short/long description, icon, at least two screenshots).

The name "OpenBoardView" belongs to the upstream project, which is why this app
is called BoardLens and uses its own `applicationId` (`com.boardlens.viewer`).

## Licence status

BoardLens's own code is proprietary — Copyright (c) 2026 nukes1810, all rights
reserved, see `LICENSE` at the root of this repository. The vendored
OpenBoardView core is MIT (`app/src/main/cpp/openboardview_upstream_LICENSE`),
`utf8.h` is public domain, and the rest is Apache-2.0 AndroidX. There is no
copyleft in the tree, so no source release is required. The full notices ship
in `app/src/main/res/raw/notice.txt` and are shown in app under
**More options > Open source licences**.

# OpenWaterballoonDrop3

A clean-room Android port and Macromedia Director 6 (`.dcr`) asset loader for **Waterballoon Drop 3** (*3D Joe / Shockwave.com*, 1999–2001).

> [!IMPORTANT]
> **Surprise finding from binary inspection:** *Waterballoon Drop 3* is **not** an Adobe Flash (`.swf`) game. The canonical Shockwave.com release (`waterballoon3.dcr`, `495,470` bytes, Director version `1223` / Director 6.0) is a self-contained **Macromedia Director / Shockwave** movie (`RIFX`/`FGDM`). Only 3 tiny Shockwave.com leaderboard buttons (`submitScore`, `viewScore`, `playAgain`) used `Flash Asset.x32`; 100% of gameplay, sprites, levels, and audio live natively in Director 6 bitmaps, `RTE2` text masks, SWA (MP3) sounds, `Main Activity DB`, and 52 Lingo scripts.

## Why a native clean-room Android rebuild (BYOA)

We evaluated three concrete paths to Android (full comparison in [docs/porting-analysis.md](docs/porting-analysis.md)):

| Approach | Verdict | Why |
| --- | --- | --- |
| **Ruffle (Flash emulator)** | Not applicable | `waterballoon3.dcr` is Director Shockwave (`FGDM`), not Flash (`FWS`/`CWS`). |
| **ScummVM on Android** | Blocked | ScummVM's Director engine targets D3–D4 (preliminary D5) and does not yet support Director 6 (`0x4c7`) Afterburner `.dcr` movies. |
| **DirPlayer (`dirplayer-rs`) in WebView/WASM** | Fragile | Targets desktop WASM and newer D8+/MX Shockwave titles; desktop keyboard controls (`Arrows`/`Shift`/`Down`/`Space`) and dead 1999 `RetrieveAllScores.asp` / `PostScore.asp` HTTP calls need custom wrappers. |
| **Native Android Kotlin Engine + On-Device `.dcr` Loader** | **Chosen** | Loads **your own `waterballoon3.dcr`** directly on the phone (SHA-256 verified), decodes all 305 bitmaps, 51 `RTE2` text masks, 1 custom `CLUT` palette, `Main Activity DB` (all 10 levels), and 25 SWA/MP3 sounds natively, runs a faithful 15 FPS / 60-tick simulation of all 18 target types, and adds responsive Android touch + gamepad + keyboard controls and offline high scores. |

## Quick start

### 1. Inspect and verify your own `waterballoon3.dcr` (Python 3.10+, zero external dependencies)

```sh
python3 tools/wbd3_dcr.py inspect /path/to/waterballoon3.dcr
python3 tools/wbd3_dcr.py verify  /path/to/waterballoon3.dcr
# Optional: unpack bitmaps, RTE2 labels, and MP3 sounds outside Git
python3 tools/wbd3_dcr.py extract /path/to/waterballoon3.dcr /tmp/wbd3-extracted
```

### 2. Run tests and build the Android APK

Requires JDK 17+ and Android SDK (API 34) for `:app:assembleDebug` (pure JVM engine & DCR loader tests run with JDK 17 alone):

```sh
# Python clean-room parser & database tests
python3 -m unittest discover -s tests

# Kotlin DCR loader + gameplay engine unit tests (no Android emulator needed)
cd android
./gradlew :core:test

# Build debug Android APK
./gradlew :app:assembleDebug
```

Install `android/app/build/outputs/apk/debug/app-debug.apk` on your Android device, launch **OpenWaterballoonDrop3**, and tap **Select waterballoon3.dcr** to import your own copy once via Android's document picker.

## Controls on Android

Original Shockwave.com controls (`LEFT`/`RIGHT`, `SHIFT` sprint, `DOWN` duck, `SPACE` drop) are faithfully preserved and adapted for mobile:

- **Touch Arcade Overlay (default):** Left/Right movement pad, **SPRINT** toggle/hold, **DUCK** button (for dodging the passing biplane!), and large **DROP** button — plus direct tap-to-click on original Title, Rules (`Rules0`–`Rules13`), Level Tally, and Game Over buttons.
- **Rooftop Drag Mode (optional HUD toggle):** Drag your finger horizontally to move Joe directly along the rooftop while tapping **DROP** or **DUCK** with your other thumb.
- **Hardware Keyboard / Gamepad:** Left/Right arrows (or D-pad), Shift / L1 (Sprint), Down arrow / B (Duck), Space / A (Drop).

## What is here

- [docs/porting-analysis.md](docs/porting-analysis.md): detailed comparison of Ruffle, ScummVM, DirPlayer, and native Kotlin clean-room porting
- [docs/formats.md](docs/formats.md): byte-level specification of Director 6 `RIFX`/`FGDM`, `BITD` (1/8/16-bit RLE), `CLUT`, `RTE2`, `STXT`, `VWSC`, `VWLB`, and SWA/MP3 chunks
- [docs/mechanics.md](docs/mechanics.md): complete specification of gameplay loops, physics, 10 levels, 18 targets, hazards, sprite Z-order, and audio triggers
- [data/known-files.json](data/known-files.json): sizes, SHA-256, and Wayback SHA-1 hashes of `waterballoon3.dcr`
- [tools/wbd3_dcr.py](tools/wbd3_dcr.py): clean-room Python Director 6 `.dcr` parser, verifier, extractor, and stage compositor
- [tests/test_dcr_parser.py](tests/test_dcr_parser.py): synthetic clean-room unit tests (plus optional verification against a local `WBD3_DCR`)
- [android/core](android/core): pure Kotlin JVM library — Director 6 `.dcr` loader, `Main Activity DB` parser, complete gameplay engine, and JUnit tests
- [android/app](android/app): native Android app (minSdk 24, targetSdk 34) — SAF `.dcr` importer, `Bitmap`/`SoundPool` asset cache, `SurfaceView` renderer, touch controls, and local high-score persistence

## No game files

This repository contains **no copyrighted game files**, no extracted bitmaps, no audio clips, and no decompiled Lingo source. Bring your own `waterballoon3.dcr`. Please do not upload copyrighted assets to issues or pull requests.

## Credits

- **Andrei Kiralv**: project lead
- **Vespera (Antigravity, Google DeepMind)**: Director 6 binary analysis, porting architecture, Python `.dcr` parser/verifier, and native Android Kotlin port

## Licence

Apache License 2.0 with an [attribution addendum](LICENSE-ADDENDUM.md). See [NOTICE](NOTICE).

This project is not affiliated with or endorsed by 3D Joe, Shockwave.com, Macromedia, or Adobe. All trademarks belong to their respective owners.

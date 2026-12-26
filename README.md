# OpenWaterballoonDrop3

A clean-room Android port and Macromedia Director 5, 6 & 7 (`.dcr`) asset loader for 3D Joe's **Waterballoon Drop collection** — **Waterballoon Drop 1** (`3DJROOF.dcr`, March 1997), **Waterballoon Drop 2** (`wbd2.dcr`, 1998), **Waterballoon Drop 3** (`waterballoon3.dcr`, 1999), and **Waterballoon Drop 4** (`wbd4.dcr`, 2000).

> [!NOTE]
> **Verified on real Android hardware.** Sideloaded APK tested on a physical Android phone with the retail `waterballoon3.dcr` (`495,470` bytes) — native Director bitmap/RTE2 rendering, audio playback, touch controls, and gameplay loop confirmed working. `v0.3.0` expands the engine across all four classic Shockwave entries (**WBD 1, 2, 3 & 4**), including the original 1997 Director 5.0 *The 3D Joe Game* (`3DJROOF.dcr`), with a 4-game launcher hub, dedicated **GAMES** switcher chip, customizable touch controls, haptics, and pause menu.

> [!IMPORTANT]
> **Surprise finding from binary inspection:** None of the classic *Waterballoon Drop* titles are Adobe Flash (`.swf`) games. All four canonical releases are self-contained **Macromedia Director / Shockwave** movies (`.dcr`):
> - **Waterballoon Drop 1 ("The 3D Joe Game")** (`3DJROOF.dcr`, `295,977` bytes, archived March 10, 1997): Director 5.0 (`RIFX`/`FGDM`, `384×264 @ 15 FPS`, 5 levels, 130 bitmaps using Director 5 `System - Win` palette `-101`, 25 `RTE2` alpha masks, 9 Macintosh `snd ` Format 2 uncompressed PCM sounds).
> - **Waterballoon Drop 2** (`wbd2.dcr`, `311,453` bytes): Director 7.0 (`XFIR`/`MDGF`, `384×264 @ 15 FPS`, 5 levels, 192 bitmaps, 14 SWA/MP3 sounds, 44 `XMED` texts, 2 embedded GIFs).
> - **Waterballoon Drop 3** (`waterballoon3.dcr`, `495,470` bytes): Director 6.0 (`RIFX`/`FGDM`, `384×264 @ 15 FPS`, 10 levels, 303 bitmaps, 51 `RTE2` alpha masks, 25 SWA/MP3 sounds).
> - **Waterballoon Drop 4** (`wbd4.dcr`, `1,088,942` bytes): Director 7.0 (`XFIR`/`MDGF`, `500×330 @ 15 FPS`, 6 levels including the 2×-score X-Files Bonus Round, 492 bitmaps, 24 SWA/MP3 sounds in a secondary `sounds` CastLib, 57 `XMED` texts, 8 embedded GIFs).

## Why a native clean-room Android rebuild (BYOA)

We evaluated three concrete paths to Android (full comparison in [docs/porting-analysis.md](docs/porting-analysis.md)):

| Approach | Verdict | Why |
| --- | --- | --- |
| **Ruffle (Flash emulator)** | Not applicable | All three `.dcr` files are Director Shockwave (`RIFX`/`FGDM` & `XFIR`/`MDGF`), not Flash (`FWS`/`CWS`). |
| **ScummVM on Android** | Blocked | ScummVM's Director engine targets D3–D4 (preliminary D5) and does not yet support Director 6/7 Afterburner `.dcr` movies. |
| **DirPlayer (`dirplayer-rs`) in WebView/WASM** | Fragile | Targets desktop WASM and newer D8+/MX Shockwave titles; desktop keyboard controls (`Arrows`/`Shift`/`Down`/`Space`) and dead 1999 `RetrieveAllScores.asp` / `PostScore.asp` HTTP calls need custom wrappers. |
| **Native Android Kotlin Engine + On-Device `.dcr` Loader** | **Chosen** | Loads **your own `wbd2.dcr`, `waterballoon3.dcr`, and/or `wbd4.dcr`** directly on the phone (SHA-256 verified and auto-detected), decodes 1/8/16/32-bit `BITD` sprites, `CLUT` palettes, `RTE2` text masks, Director 7 `XMED` texts & embedded `GIF89a` splashes, multi-cast SWA/MP3 sounds, and `Main Activity DB` natively, runs a faithful 15 FPS / 60-tick simulation for all three games, and adds responsive Android touch + gamepad + keyboard controls, haptics, and per-game offline high scores. |

## Quick start

### 1. Inspect and verify your own `.dcr` files (Python 3.10+, zero external dependencies)

```sh
python3 tools/wbd3_dcr.py inspect /path/to/3DJROOF.dcr
python3 tools/wbd3_dcr.py verify  /path/to/3DJROOF.dcr
python3 tools/wbd3_dcr.py verify  /path/to/wbd2.dcr
python3 tools/wbd3_dcr.py verify  /path/to/waterballoon3.dcr
python3 tools/wbd3_dcr.py verify  /path/to/wbd4.dcr
# Optional: unpack bitmaps, RTE2 labels, embedded GIFs, and WAV/MP3 sounds outside Git
python3 tools/wbd3_dcr.py extract /path/to/3DJROOF.dcr /tmp/wbd1-extracted --render-frames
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

Prebuilt debug/release APKs and `SHA256SUMS.txt` are also published on [GitHub Releases](https://github.com/CodaLilitari/OpenWaterballoonDrop3/releases) on every `v*` tag.

Install the APK on your Android device, launch **OpenWaterballoonDrop**, and tap any of the four cards on the launcher hub (**Waterballoon Drop 1, 2, 3, or 4**) to import `3DJROOF.dcr`, `wbd2.dcr`, `waterballoon3.dcr`, and/or `wbd4.dcr` via Android's document picker. You can store all four games simultaneously and switch anytime via the green **GAMES** button in the top-left corner.

## Controls on Android

Original Shockwave controls (`LEFT`/`RIGHT`, `SHIFT` sprint, `DOWN` duck in WBD3/4, `SPACE` drop) are faithfully preserved and adapted for mobile:

- **Touch Arcade Overlay (default):** Left/Right movement pad, **RUN** (sprint) toggle/hold, **DUCK** button (automatically hidden in WBD2 where there is no biplane/ducking), and large **DROP** button — plus direct tap-to-click on original Title, Rules, Level Tally, and Game Over buttons.
- **Rooftop Drag Mode (`PAD` / `DRAG` toggle):** Drag your finger horizontally to move along the rooftop while tapping **DROP** or **DUCK** with your other thumb.
- **Pause, Options, Haptics & Trilogy Switcher:** Tap **PAUSE** / **MENU** (or press Android Back / `Esc` / `P`) to freeze gameplay, restart the level, switch between WBD 2 / 3 / 4, or return to the main menu. Tap **OPTS** to tune button size (`Small` / `Normal` / `Large`), button opacity (`Subtle` / `Normal` / `Solid`), haptic feedback (`On` / `Off`), and sound effects.
- **Hardware Keyboard / Gamepad:** Left/Right arrows (or D-pad), Shift / L1 (Sprint), Down arrow / B (Duck), Space / A (Drop), Esc / P / Start (Pause).

## What is here

- The recomp.board manifests list the original file and SHA-1 for [Waterballoon Drop 1](.recomp-4.json), [Waterballoon Drop 2](.recomp-2.json), [Waterballoon Drop 3](.recomp.json) and [Waterballoon Drop 4](.recomp-3.json).
- [docs/porting-analysis.md](docs/porting-analysis.md): detailed comparison of Ruffle, ScummVM, DirPlayer, and native Kotlin clean-room porting
- [docs/formats.md](docs/formats.md): byte-level specification of Director 6 (`RIFX`/`FGDM`) and Director 7 (`XFIR`/`MDGF`), multi-cast `CAS*`, `BITD` (1/8/16/32-bit), `CLUT`, `RTE2`, `XMED` text & `GIF89a`, `STXT`, `VWSC` (24 & 48-byte records), `VWLB`, and SWA/MP3 chunks
- [docs/mechanics.md](docs/mechanics.md): complete specification of gameplay loops, physics, levels, targets, hazards, sprite Z-order, and audio triggers across Waterballoon Drop 2, 3, and 4
- [data/known-files.json](data/known-files.json): sizes, SHA-256, and Wayback SHA-1 hashes of `wbd2.dcr`, `waterballoon3.dcr`, and `wbd4.dcr`
- [tools/wbd3_dcr.py](tools/wbd3_dcr.py): clean-room Python Director 6/7 `.dcr` parser, verifier, extractor, and stage compositor
- [tests/test_dcr_parser.py](tests/test_dcr_parser.py): synthetic clean-room unit tests (plus optional verification against local `WBD2_DCR`, `WBD3_DCR`, `WBD4_DCR`)
- [android/core](android/core): pure Kotlin JVM library — Director 6/7 `.dcr` loader, `Main Activity DB` parser, unified WBD 2/3/4 gameplay engine, and JUnit tests
- [android/app](android/app): native Android app (minSdk 24, targetSdk 34) — multi-game SAF `.dcr` importer & switcher, `Bitmap`/`GIF`/`SoundPool` asset cache, `SurfaceView` renderer with `flipH` & `blend`, customizable touch controls, haptics, and per-game local high-score persistence

## No game files

This repository contains **no copyrighted game files**, no extracted bitmaps, no audio clips, and no decompiled Lingo source. Bring your own `wbd2.dcr`, `waterballoon3.dcr`, and/or `wbd4.dcr`. Please do not upload copyrighted assets to issues or pull requests.

## Credits

- **Andrei Kiralv**: project lead
- **Vespera (Antigravity, Google DeepMind)**: Director 6 & 7 binary analysis, porting architecture, Python `.dcr` parser/verifier, and native Android Kotlin trilogy port

## Licence

Apache License 2.0 with an [attribution addendum](LICENSE-ADDENDUM.md). See [NOTICE](NOTICE).

This project is not affiliated with or endorsed by 3D Joe, Shockwave.com, Macromedia, or Adobe. All trademarks belong to their respective owners.

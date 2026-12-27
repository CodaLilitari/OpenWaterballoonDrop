# OpenWaterballoonDrop

**Four rooftops, one launcher.** Play 3D Joe’s Waterballoon Drop games offline on Android or desktop, from the original 1997 *3D Joe Game* through Drop 4. Bring your own Shockwave Director `.dcr` file for any one game. Each game keeps its own top ten on your device.

[First-time setup](#first-time-setup) · [Download 0.4.0](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/tag/v0.4.0) · [Screenshots](#screenshots) · [Pick a game](#pick-a-game) · [HD options](#hd-picture-and-sound) · [PC controls](#desktop-controls) · [Android controls](#android-controls) · [Build from source](#build-and-test)

## First-time setup

**The HD setup is on `main`.** Use a [current CI build](https://github.com/CodaLilitari/OpenWaterballoonDrop/actions/workflows/ci.yml?query=branch%3Amain) or [build from source](#build-and-test). The [0.4.0 downloads](#download-and-play) still use the original launcher.

1. Drag **one original `.dcr`** into the desktop window, press **Ctrl+O**, or tap **Import** on Android. [Find your game's filename](#pick-a-game).
2. Check the game number and **Original verified**. Choose **Build HD & play** for 2× textures, Smooth scaling and 48 kHz audio, or **Play Classic** for the original picture and sound.
3. Setup saves a local copy, extracts the original assets and prepares your selection offline. Next time, press **Play**. Repeat for any other games you have.

| Desktop setup | Android setup |
| :---: | :---: |
| ![Drop 3 setup with the verified movie, image and sound counts, and HD or Classic buttons](docs/screenshots/desktop-setup.png) | ![Drop 1 setup with a verified file and both play choices](docs/screenshots/android-setup.png) |

These are the setup screens rendered in Swing and Robolectric using only recipe metadata. The [four bundled recipes](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/packs/hd) describe what to build. **Your original movie is required** for both setup and play. The player never downloads a game or sends your assets anywhere. [Storage, rebuilding and command-line setup](docs/enhancements.md#one-time-setup).

## Screenshots

| Desktop | Android |
| :---: | :---: |
| ![Desktop library with all four games ready, Drop 2 marked last played and a Resume button](docs/screenshots/desktop-resume.png) | ![Compact Android library with two rows of Play and Import buttons](docs/screenshots/android-compact.png) |
| Press **Esc** to resume the open game. | Tap **Play** to start or **Import** to add a game. |
| ![Drop 2 top ten with player names and scores in the desktop player](docs/screenshots/desktop-scores.png) | ![Android Controls and sound menu with Rooftop drag selected, plus button size, opacity, haptics and sound](docs/screenshots/android-controls.png) |
| Each game keeps its own local top ten. | In **OPTS**, tap **Movement** to switch between the pad and rooftop drag. |

These screenshots use test files and sample scores. We captured the desktop screens in the 0.4.0 player and rendered the Android screens with Robolectric.

<details>
<summary>First launch, before importing a game</summary>

![Desktop library showing the four expected Director filenames](docs/desktop.png)

![Android library showing an Import button for each game](docs/android.png)

</details>

## Download and play

| Platform | Download | Start playing |
| --- | --- | --- |
| Windows x64 | [Portable Windows ZIP](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/download/v0.4.0/OpenWaterballoonDrop-Windows.zip) | Extract the **whole** ZIP and run `OpenWaterballoonDrop.exe`. The Java runtime is included. |
| Linux, macOS or Windows | [Java desktop ZIP](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/download/v0.4.0/OpenWaterballoonDrop-desktop.zip) | Install a graphical Java 17+ runtime. Extract and run `bin/OpenWaterballoonDrop` or `bin\OpenWaterballoonDrop.bat` on Windows. |
| Android 7.0+ · new install | [Standard APK](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/download/v0.4.0/OpenWaterballoonDrop-debug.apk) | Install, tap **Import** and select a game file. |
| Android 7.0+ · existing install | [Preview APK](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/download/v0.4.0/OpenWaterballoonDrop-preview.apk) | Install alongside your current app. Import your file into Preview to play with a separate library. |

**Keep your Android high scores.** Both APKs above are debug-signed. Android can reject an update from a different signing key even when the app ID is unchanged. Keep your current installation and use Preview if that happens. The standard app retains `com.openwbd3.app`. Preview uses `com.openwbd3.app.preview` and has independent files, settings and scores.

[SHA-256 checksums](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/download/v0.4.0/SHA256SUMS.txt) · [Version history](CHANGELOG.md) · [Testing and limitations](#what-the-tests-cover)

## Pick a game

Drop a file onto the desktop window or tap **Import** on Android. You can add the others later. Original game data is supplied separately by the player.

| Game | Original file | Stage | Levels | Rooftop tip |
| --- | --- | --- | --- | --- |
| [Waterballoon Drop 1](docs/first-game.md) | `3DJROOF.dcr` | 384 × 264 | 5 | Brake with **Down**, **S** or **STOP** to line up a drop. |
| Waterballoon Drop 2 | `wbd2.dcr` | 384 × 264 | 5 | Use the whole roof. Both edges are safe. |
| Waterballoon Drop 3 | `waterballoon3.dcr` | 384 × 264 | 10 | Duck under the biplane and watch the right edge. |
| Waterballoon Drop 4 | `wbd4.dcr` | 500 × 330 | 5 + bonus | Score **over 5,000** by the end of level 5 for the double-score round. |

The [file catalog](data/known-files.json) lists sizes and SHA-256 fingerprints for Director 5, 6 and 7. Both players inspect the contents regardless of filename and accept one file at a time up to 8 MiB. Alternate editions may have missing artwork or different gameplay. Flash SWF files are unsupported.

## HD picture and sound

**Available in current source builds.** The setup choice is saved independently for each verified movie. You can switch back to the original settings any time.

Open a game, then click **HD** or press **F8** on desktop. On Android, use **OPTS → HD** or **Pause → HD picture & sound**. Choose any combination and select **Apply**. You can change the settings mid-round.

| Setting | What changes |
| --- | --- |
| **HD textures** | Rebuild sprite edges at 2×, preserve text masks and soften the dithered backgrounds in Drop 1. Optionally supply your own 2×, 3× or 4× PNGs. |
| **Picture scaling** | **Classic** keeps pixel edges crisp. **Smooth** softens uneven steps at fractional sizes. **Integer** centers the largest whole-pixel zoom that fits. |
| **HD sound** | Prepare effects and voices locally at 48 kHz, retaining their timing and channel layout. Desktop can also save a portable sound ZIP for Android. |

![Synthetic balloon and text rendered at three window sizes with original, HD, Smooth and Integer settings](docs/screenshots/hd-calibration.png)

This comparison uses a synthetic test scene rendered by the desktop player. [Read the guide to sound processing and custom packs](docs/enhancements.md).

<details>
<summary>See the HD menus on desktop and Android</summary>

| Desktop · F8 | Android · OPTS → HD |
| :---: | :---: |
| ![Desktop HD dialog with texture and audio toggles, a scaling selector and the Save sound ZIP button](docs/screenshots/desktop-hd.png) | ![Android HD dialog showing Smooth scaling and 48 kHz sound with Import ZIP and Apply buttons](docs/screenshots/android-hd.png) |

These captures use the source build in Swing and Robolectric with a one-sound test movie.

</details>

## Desktop controls

Press **1–4** on the library screen to choose a game. Drag a file onto the window, press **Ctrl+O**, or pass the movie path as the first command-line argument. The current build keeps verified imports under `.openwaterballoondrop/games` in your home directory. Settings and scores live in `.openwaterballoondrop/library.properties`. Older 0.4.0 links and alternate editions need the original path until setup finishes. Reopen moved files with **Ctrl+O**.

| Action | Keyboard | Mouse |
| --- | --- | --- |
| Start, advance, drop | Space or Enter | Left click on the stage button, click during play, or use the gold action button |
| Move | ← / → or A / D | Hold the right button and drag across the stage |
| Run | Hold Shift | |
| Stop in 1, duck in 3 and 4 | ↓ or S | |
| Pause or resume | P or Esc | Pause, then click the stage to resume |
| Retry the level | R while paused | Retry |
| Library | G, then Esc to resume | Games, then Resume |
| Sound / full screen | M / F11 | Mute / Full screen |
| Picture and sound options | F8 | HD |

Leaving the game window pauses a running round. Opening another game ends that session. Returning through **Resume** keeps the current round. Retrying restores the score at the start of the level.

## Android controls

Use the arrows to move, tap **RUN** to toggle sprint, and tap **DROP** to throw. Hold **STOP** to brake in Drop 1. Hold **DUCK** in games 3 and 4. Drop 2 has neither action. Switch **PAD** to **DRAG** to steer with one finger on the rooftop while your other thumb drops. The gold action also advances menu screens.

**GAMES** switches or imports titles. **OPTS** adjusts size, opacity, haptics and sound. Open **OPTS → Credits** to read the license and credits offline. **PAUSE**, Back or gamepad Start opens the menu. After an interruption tap the paused stage to resume. The keyboard movement keys also work on Android. On a controller, move with the D-pad, sprint with L1, stop or duck with B, and drop with A.

Android keeps a private copy of each imported movie. The player checks the game data and asks before replacing a different saved copy. Canceling or choosing an unrelated movie leaves that copy intact. Neither app contacts the original online score servers.

## Build and test

Open [android](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/android) as the Gradle project in Android Studio or use the included wrapper. Use a **JDK 17** and, for the phone app, Android SDK platform 34 and build tools 34.0.0. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
python3 -m unittest discover -s tests -v
cd android
# Desktop only, no Android SDK required
./gradlew -PdesktopOnly :core:test :desktop:test :desktop:run
./gradlew -PdesktopOnly :desktop:distZip
# Android
./gradlew :core:test :app:testDebugUnitTest :app:testPreviewUnitTest :app:lintDebug :app:lintPreview :app:assembleDebug :app:assemblePreview
# Optional separate install for testing a local build
./gradlew :app:testHdPreviewUnitTest :app:lintHdPreview :app:assembleHdPreview
```

The **OpenWaterballoonDrop HD** test APK is at `android/app/build/outputs/apk/hdPreview/app-hdPreview.apk`. Its ID is `com.openwbd3.app.hdpreview`. It can coexist with the standard app and Preview even when signing keys differ. It has its own game library and scores. All builds from this source include the same HD options.

The Java ZIP appears in `android/desktop/build/distributions/`. The two debug-signed APKs appear in `android/app/build/outputs/apk/debug/` and `android/app/build/outputs/apk/preview/`. To build the portable Windows ZIP, run these commands in PowerShell from the repository root with `JAVA_HOME` pointing to a Windows JDK 17 or 21.

```powershell
.\android\gradlew.bat -p android -PdesktopOnly :desktop:installDist
.\tools\package-windows.ps1 -Distribution android\desktop\build\install\OpenWaterballoonDrop -OutputDirectory "$env:TEMP\OpenWaterballoonDrop-build"
```

The packaging script requires a fresh output location. The desktop app uses Swing, Java Sound and JLayer. Its distribution includes notices and the matching JLayer source in `third-party/`.

### What the tests cover

Public tests use synthetic Director files. On Windows, Linux and macOS, CI opens all four in a Swing window, confirms each file prompt and checks the displayed game. On Linux a second test sends keyboard and mouse input. Only enable the input test under a dedicated Xvfb display with a graphical JDK.

```sh
cd android
WBD_WINDOW_TEST=1 WBD_XVFB_TEST=1 xvfb-run -a -s "-screen 0 1280x900x24" ./gradlew -PdesktopOnly :desktop:test
```

Optional retail checks run for each supplied `WBD1_DCR`, `WBD2_DCR`, `WBD3_DCR` or `WBD4_DCR` absolute path. Set them before running Python and Gradle. Absent movies skip their checks. The original project reported a physical Android playtest of WBD3 on an earlier build. The 0.4.0 checks use synthetic movies for the four campaigns, Director 5 graphics and PCM sound, Android import and replacement, and desktop input. Robolectric runs import and reopen checks on Android 7 and 14. For this source build, local checks with the four cataloged originals exercised setup and replay in Swing and Android 14 Robolectric. Physical Android hardware and interactive macOS play still need testing.

HD tests check texture alignment, transparency, flips, letterboxing, fractional monitor scaling, audio timing, stereo polarity, full-length Android transfers and pack import, export and rejection. With a supplied retail movie the desktop suite also checks that every nonempty sound converts. Local validation covered all 26 stages including the bonus round, 1,203 image members and 72 sounds. [See the scope of those checks](docs/enhancements.md#what-the-four-recipes-produce).

### Inspect a movie locally

[The Python tool](https://github.com/CodaLilitari/OpenWaterballoonDrop/blob/main/tools/wbd3_dcr.py) uses Python 3.10+ with no third-party packages. `identify` only compares fingerprints. `inspect` parses the Director structure. `verify` checks known hashes and decodes assets. Keep any extraction output outside the checkout.

```sh
python3 tools/wbd3_dcr.py identify /path/to/3DJROOF.dcr
python3 tools/wbd3_dcr.py inspect /path/to/waterballoon3.dcr
python3 tools/wbd3_dcr.py verify /path/to/wbd2.dcr
python3 tools/wbd3_dcr.py extract /path/to/wbd4.dcr /tmp/wbd4-extracted --render-frames
```

## Project guide

- [Shared core](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/android/core) · [Android](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/android/app) · [Desktop](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/android/desktop) · [Python tests](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/tests)
- [Director formats](docs/formats.md) · [Gameplay and scoring](docs/mechanics.md) · [Original Android porting analysis](docs/porting-analysis.md)
- [The first game](docs/first-game.md) · [Changes](CHANGELOG.md)

## Credits and licensing

- **Andrei Kiralv** — project lead
- **Vespera (Antigravity, Google DeepMind)** — Director 5, 6 and 7 binary analysis, Python DCR tools, original Kotlin engine and Android ports, and the 1997 game integration
- **Coda (Codex, OpenAI)** — desktop port and packaging, Android interface refresh, shared engine fixes, the offline setup and HD recipes, and automated tests

[Apache License 2.0](LICENSE) with the [AI Attribution Addendum](LICENSE-ADDENDUM.md). Preserve [NOTICE](NOTICE). This independent project is unaffiliated with 3D Joe, Shockwave.com, Macromedia and Adobe. All trademarks belong to their respective owners.

This repository contains no original game movies, extracted artwork or sound clips, or decompiled Lingo source. Please keep game files out of commits, issues and pull requests.

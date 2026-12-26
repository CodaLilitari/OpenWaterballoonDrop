# OpenWaterballoonDrop3

Play **Waterballoon Drop 2, 3 and 4** offline on Android or PC using your own Shockwave Director movies. One Kotlin engine runs all three games at 15 frames per second. Each app keeps a separate top ten for each game.

![PC library with three numbered water balloons above a skyline](docs/desktop.png)

## Play

Start with **one** game file. You can add the others later. The [releases page](https://github.com/CodaLilitari/OpenWaterballoonDrop3/releases) lists the available packages for each version. Desktop support starts with the 0.3.0 source.

| Game | Original file | Stage | Levels |
| --- | --- | --- | --- |
| Waterballoon Drop 2 | `wbd2.dcr` | 384 × 264 | 5 |
| Waterballoon Drop 3 | `waterballoon3.dcr` | 384 × 264 | 10 |
| Waterballoon Drop 4 | `wbd4.dcr` | 500 × 330 | 5 plus a double-score bonus for scoring over 5,000 |

- **Windows x64** — Extract the entire `OpenWaterballoonDrop-Windows.zip` and run `OpenWaterballoonDrop.exe`. Keep the adjacent `app` and `runtime` folders. No Java installation is needed.
- **Other desktops** — Extract `OpenWaterballoonDrop-desktop.zip`. With a graphical Java 17+ runtime, run `bin/OpenWaterballoonDrop` on Linux or macOS, or `bin\OpenWaterballoonDrop.bat` on Windows.
- **Android 7.0+** — Install a signed APK and tap **Import**. Use the system document picker to choose the movie. The Android package ID remains `com.openwbd3.app`. Android requires matching signing keys for an in-place update. Uninstalling erases local game copies and scores.

The games use Director 6/7, not Flash SWFs. The [known file list](data/known-files.json) includes the release sizes and SHA-256 fingerprints. The loader can also recognize some related editions by their content. Unverified editions may have different layouts or missing features. The possible [first game](docs/first-game.md) is still under investigation.

### Desktop controls

Drop a file onto the window, press **Ctrl+O**, or pass the movie path as the first command-line argument. Your library remembers the original location. Reopen moved files with **Ctrl+O**. Paths, mute preference and scores live in `.openwaterballoondrop/library.properties` in your home directory.

| Action | Keyboard | Mouse |
| --- | --- | --- |
| Start, advance, drop | Space or Enter | Left click on the stage button, click during play, or use the gold action button |
| Move | ← / → or A / D | Hold the right button and drag across the stage |
| Run | Hold Shift | |
| Duck in 3 and 4 | ↓ or S | |
| Pause or resume | P or Esc | Pause, then click the stage to resume |
| Retry the level | R while paused | Retry |
| Library | G, then Esc to resume | Games, then Resume |
| Sound / full screen | M / F11 | Mute / Full screen |

Leaving the game window pauses a running round. Opening another game ends that session. Returning through **Resume** keeps the current round. Retrying restores the score at the start of the level.

### Android controls

![Android library rendered with Robolectric at 800 by 400](docs/android.png)

Use the arrows to move, tap **RUN** to toggle sprint, and tap **DROP** to throw. Hold **DUCK** in games 3 and 4. Switch **PAD** to **DRAG** to steer with one finger on the rooftop while your other thumb drops. The gold action also advances menu screens.

**GAMES** switches or imports titles. **OPTS** adjusts size, opacity, haptics and sound. **PAUSE**, Back or gamepad Start opens the menu. After an interruption tap the paused stage to resume. The keyboard movement keys also work on Android. On a controller use the D-pad, L1, B and A for movement, sprint, duck and drop.

Android keeps a private copy of each imported movie. An import must parse and contain playable levels before it replaces a saved copy. Neither app contacts the original online score servers.

## Build and test

The Gradle root is still [android](android) to preserve the original wrapper and Android Studio workflow. Use a **JDK 17** and, for the phone app, Android SDK platform 34 and build tools 34.0.0. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
python3 -m unittest discover -s tests -v
cd android
# Desktop only, no Android SDK required
./gradlew -PdesktopOnly :core:test :desktop:test :desktop:run
./gradlew -PdesktopOnly :desktop:distZip
# Android
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The Java ZIP appears in `android/desktop/build/distributions/`. The signed debug APK appears in `android/app/build/outputs/apk/debug/`. To build the portable Windows ZIP, run these commands in PowerShell from the repository root with `JAVA_HOME` pointing to a Windows JDK 17.

```powershell
.\android\gradlew.bat -p android -PdesktopOnly :desktop:installDist
.\tools\package-windows.ps1 -Distribution android\desktop\build\install\OpenWaterballoonDrop -OutputDirectory "$env:TEMP\OpenWaterballoonDrop-build"
```

The packaging script requires a fresh output location. The desktop app uses Swing, Java Sound and JLayer. Its distribution includes notices and the matching JLayer source in `third-party/`.

### What the tests cover

The shared engine, decoder, desktop renderer and Android UI tests use synthetic fixtures. Linux CI also drives a real Swing window on an isolated display. Run that test only under a dedicated Xvfb display with a graphical JDK.

```sh
cd android
WBD_XVFB_TEST=1 xvfb-run -a -s "-screen 0 1280x900x24" ./gradlew -PdesktopOnly :desktop:test
```

Optional retail checks run for each supplied `WBD2_DCR`, `WBD3_DCR` or `WBD4_DCR` absolute path. Set them before running Python and Gradle. Absent movies skip their checks. The original project reported a physical Android playtest of WBD3 on an earlier build. Synthetic checks only cover the paths they exercise.

### Inspect a movie locally

[The Python tool](tools/wbd3_dcr.py) uses Python 3.10+ with no third-party packages. `identify` only compares fingerprints. `inspect` parses the Director structure. `verify` checks known hashes and decodes assets. Keep any extraction output outside the checkout.

```sh
python3 tools/wbd3_dcr.py identify /path/to/movie.dcr
python3 tools/wbd3_dcr.py inspect /path/to/waterballoon3.dcr
python3 tools/wbd3_dcr.py verify /path/to/wbd2.dcr
python3 tools/wbd3_dcr.py extract /path/to/wbd4.dcr /tmp/wbd4-extracted --render-frames
```

## Project guide

- [Shared core](android/core) · [Android](android/app) · [Desktop](android/desktop) · [Python tests](tests)
- [Director formats](docs/formats.md) · [Gameplay and scoring](docs/mechanics.md) · [Original Android porting analysis](docs/porting-analysis.md)
- [First-game research](docs/first-game.md) · [Changes](CHANGELOG.md)

## Credits and licensing

- **Andrei Kiralv** — project lead
- **Vespera (Antigravity, Google DeepMind)** — Director 6 and 7 binary analysis, porting architecture, Python DCR parser and verifier, and the original native Kotlin Android trilogy port
- **Coda (Codex, OpenAI)** — desktop port and packaging, Android interface refresh, shared engine fixes and automated tests

Apache License 2.0 with the [attribution addendum](LICENSE-ADDENDUM.md). Preserve [NOTICE](NOTICE). This independent project is unaffiliated with 3D Joe, Shockwave.com, Macromedia and Adobe. All trademarks belong to their respective owners.

This repository contains no original game movies, extracted artwork or sound clips, or decompiled Lingo source. Please keep game files out of commits, issues and pull requests.

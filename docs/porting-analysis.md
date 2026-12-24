# Android Porting Analysis: Waterballoon Drop 3

## 1. Format Verification (Not Flash)

Early-2000s browser arcade games are commonly remembered as "Flash", and 3D Joe did publish later franchise entries (*Water Balloon Drop Jungle Fever* and *Water Balloon Drop Hit 'n Strip*) as Adobe Flash `.swf` files. However, primary archival evidence from Flashpoint Archive (`5010aa12-85aa-4912-8870-05358226749e`), the Wayback Machine (`2001–2010`), and Shockwave.com's `console.txt` confirms that **Waterballoon Drop 3** is a **Macromedia Director 6.0 / Shockwave** movie:

- **File:** `waterballoon3.dcr` (`495,470` bytes, `SHA-256: 2ce532c96ac7f11594150c041a221a42953e2b2edc4f9a7e1f9358ae5e2e26e7`)
- **Container:** Big-endian `RIFX` / `FGDM` (Afterburner compressed Director 6.0, `dir_ver = 0x4c7 / 1223`)
- **Stage:** `384 × 264` at `15 FPS` (`60` ticks/sec Director clock)
- **Self-contained:** No external `.cct` casts or secondary `.dcr` movies are fetched. Only Shockwave.com's dead 1999 high-score CGI endpoints (`RetrieveAllScores.asp` and `PostScore.asp`) used network calls.
- **Flash Xtra usage:** `XTRl` lists `Flash Asset.x32`, referenced by only three `XMED` members (`submitScore`, `viewScore`, `playAgain` on Frame 52 `WBDPlug`). Gameplay uses zero Flash assets.

## 2. Candidate Porting Paths to Android

### Option A: Flash Emulators (Ruffle / Adobe AIR / SWF-to-APK)
- **Status:** Incompatible.
- **Reason:** `waterballoon3.dcr` is a Macromedia Director Afterburner movie (`FGDM`), not a Flash `FWS`/`CWS` binary. (This is also why Flash archive sites attempting to launch `waterballoon-drop-3.dcr` under Ruffle fail.)

### Option B: ScummVM on Android
- **Status:** Blocked by engine version coverage.
- **Reason:** ScummVM has a mature Android port and a Macromedia Director engine, but its Director engine targets Director 3–4 with preliminary Director 5 support. Director 6 (`1223`) Afterburner `.dcr` movies, D6 score streams (`framesVersion = 11`, 24-byte channels), SWA/MP3 audio compression, and D6 OOP Parent Scripts are not yet supported.

### Option C: DirPlayer (`dirplayer-rs`) via WebView / WASM
- **Status:** Possible for desktop prototyping, weak fit for a polished Android port.
- **Reasons:**
  1. `dirplayer-rs` focuses on desktop WASM and newer Director 8+/MX Shockwave games (e.g. Habbo Hotel, LEGO Junkbot); Director 6 quirks (`RTE2` 4-bit rich-text masks, D6 `VWSC` 24-byte sprite records, `SWA` sound chunks) risk rendering or audio regressions.
  2. The original game relies on simultaneous keyboard inputs (`LEFT`/`RIGHT` + `SHIFT` + `DOWN` + `SPACEBAR`) and calls `getNetText("RetrieveAllScores.asp")` after every game over, which hangs or fails offline without patching the movie.
  3. Packaging a generic WASM VM inside an Android WebView adds latency, memory overhead, and awkward virtual keyboard hacks for a game whose entire gameplay logic is only ~1,400 lines of clean OOP Lingo.

### Option D: Native Clean-Room Android Rebuild + On-Device `.dcr` Loader (Selected)
- **Status:** Best fidelity, best Android UX, clean legal separation.
- **Architecture:**
  1. **Zero game data in Git:** The repository ships only clean-room code, specs, and tests. Players supply their own `waterballoon3.dcr` via Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT`), verified against the known SHA-256.
  2. **Pure-Kotlin Director 6 `.dcr` Loader (`android/core`):** Parses `RIFX`/`FGDM`, `ABMP`, `ILS`, `CAS*`, `KEY*`, `CASt`, `CLUT` (`bkg-awng.pct Palette`), `BITD` (1-bit, 8-bit PackBits RLE, and 16-bit split-plane RGB555 RLE), `RTE1`/`RTE2` (4-bit alpha-masked rich text), `STXT` (`Main Activity DB`), `VWSC`/`VWLB` (score channels & labels), and `snd ` (strips the 40-byte Macromedia SWA header to feed native MPEG-2 Layer III frames directly to Android `SoundPool`).
  3. **Faithful Clean-Room Engine (`android/core`):** Reimplements the exact 15 FPS / 60-tick simulation loop, sprite registration points, Director Background-Transparent ink (`ink = 36`, index 0 transparent), exact collision rectangles, 10 data-driven levels loaded from the file's own `Main Activity DB`, all 18 target types, airplane/truck hazards, tally screens, and all 14 rules screens.
  4. **Native Android Front-End (`android/app`):** Fullscreen landscape `SurfaceView` with nearest-neighbor aspect-correct scaling of the `384 × 264` stage, multi-touch arcade controls + optional direct rooftop drag, hardware keyboard/gamepad support, and persistent offline Top-10 high scores (`SharedPreferences`).

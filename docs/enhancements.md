# HD picture and sound

Open any game in a build that includes the HD menu. Everything here runs locally. The player reads your original Director movie and leaves it intact.

## One-time setup

Open one of your original Director `.dcr` files from the library. The player identifies the game by its contents, checks its byte length and SHA-256 against the [catalog](../data/known-files.json) and checks the counts against the [bundled recipe](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/main/packs/hd). A filename alone cannot pass verification. An unrecognized edition may still run through the existing compatibility path, without a verified recipe.

- **Build HD & play** extracts the original media, creates the full texture and sound pack, checks it with the same reader used for custom packs and starts with Smooth scaling.
- **Play Classic** extracts the original media and starts without a pack, with HD textures and sound turned off. It does not erase previously built files.
- **Back** returns to the previous screen without installing the selection. Setup uses the bytes that passed verification even if a document provider changes the file while the screen is open.

Both choices work offline. The versioned recipes contain identifiers, expected counts and filter names. They contain no game media, executable scripts, URLs or model weights. Each launch still opens a local copy of the movie for gameplay, timing and the original art and sound. A pack alone cannot start a game.

### What the four recipes produce

| Movie | Original image members | 2× PNGs including both bitmap inks | 48 kHz WAVs |
| --- | ---: | ---: | ---: |
| Drop 1 · `3DJROOF.dcr` | 155 | 285 | 9 |
| Drop 2 · `wbd2.dcr` | 194 | 386 | 14 |
| Drop 3 · `waterballoon3.dcr` | 354 | 657 | 25 |
| Drop 4 · `wbd4.dcr` | 500 | 992 | 24 |
| **Total** | **1,203** | **2,320** | **72** |

Local checks with all four cataloged movies verified the two ink variants, image dimensions and registration, and sound counts, rate, channels and duration. Automated desktop play exercised the 26 stages, including Drop 4's bonus round. The Android 14 checks used Robolectric with native graphics for setup and replay. These checks do not measure subjective sound quality, real phone latency or interactive macOS play.

### Where the files go

Desktop uses `~/.openwaterballoondrop/games/<game>-v1-<sha256>/` by default. Android stores the movie and media in app-private files excluded from backup and device transfer. Keep your own originals safe before removing the app. All four desktop installs together used about 22 MiB in local testing. Leave extra space for temporary files during setup.

- `originals.zip` contains native-size PNGs, original embedded GIFs where present, original MP3 or PCM in WAV, and `registration.tsv` with image sizes and registration points.
- `hd.zip` contains the 2× PNGs, 48 kHz PCM WAVs and exact movie fingerprint. The ZIP stays private. Only the text recipes belong in source control.
- The desktop player keeps the matching `.dcr` beside the ZIPs. Android keeps its copy in the existing game slot. Both check the saved movie against the original fingerprint on subsequent launches. If that copy changes, import your original again.

Open the original again with **Ctrl+O** or **Import a .dcr file** to repeat setup, recreate a damaged pack or change the initial selection. A normal launch reuses your saved choice. Choosing HD during setup selects the newly built pack for that game. Importing a custom ZIP later changes the active selection.

### Optional command-line setup

In the extracted Windows player folder, these two commands install Drop 3 into a chosen library, then open that library. Omit `--library` and its path from both commands for the default location.

```powershell
.\OpenWaterballoonDrop.exe --library "D:\Games\My Rooftops" --setup-hd "D:\Originals\waterballoon3.dcr"
.\OpenWaterballoonDrop.exe --library "D:\Games\My Rooftops"
```

On Linux or macOS use `bin/OpenWaterballoonDrop`. In the Java package on Windows use `.\bin\OpenWaterballoonDrop.bat`. Use `--setup-classic` instead of `--setup-hd` for original picture and sound. Run setup once per movie and keep the library outside the checkout.

## Change settings while playing

| Desktop | Android |
| --- | --- |
| ![Desktop Picture and sound dialog with both enhancements on and Smooth selected](screenshots/desktop-hd.png) | ![Android HD dialog with texture, scaling and sound controls](screenshots/android-hd.png) |
| Press **F8** or click **HD**. | Open **OPTS → HD** or **Pause → HD picture & sound**. Tap a row to cycle through its choices. |

The captures use a one-sound test movie in Swing and Robolectric. Your sound count depends on the movie.

## Pick a picture

Try **HD textures** with **Smooth** on a phone or a window that changes size. If you like sharp pixels, try **Integer**. For the original appearance, turn **HD textures** off and choose **Classic**. Select **Apply**. The player remembers your choices for each verified movie. Your score, timer and position carry over.

![The same synthetic test frame drawn at different zoom levels](screenshots/hd-calibration.png)

- **HD textures** uses the active pack, or doubles missing artwork on first use. The filter compares neighboring colors to soften stair steps along sprite edges. It recognizes the transparent background as a single color. It preserves the coverage of each letter in Director text masks. Drop 1’s HD recipe also blends the dense color dots on the awning, building and sky. This pass is limited to those three background members. Characters, lettering and the native extraction bypass it. The player caches the results and reuses them across frames.
- **Classic** fills the available stage area with nearest-neighbor scaling. With HD textures enabled, a sprite that must shrink gets filtered to avoid dropping thin details.
- **Smooth** blends neighboring pixels at the final display size. The player draws the score, menus and controls separately. Transparent edges blend against the scene.
- **Integer** uses whole multiples of the game's original resolution, counting physical pixels on high-DPI desktop displays. It centers the stage and leaves margins. If even 1× is too large, the whole scene scales down to fit.

All three modes preserve the stage proportions. Replacement art retains the original registration point, flip, size overrides and blend. Mouse and touch input use the same stage bounds as the renderer.

## Turn on HD sound

**HD sound** reads the prepared clips from the pack and processes any missing nonempty sound members locally. This includes unused clips and Drop 4's separate sound library. The regular mute setting still works. Turn HD sound off to hear the originals.

The player decodes Macintosh PCM and Shockwave Audio MP3. It uses a 64-tap windowed-sinc filter to convert to 48 kHz signed 16-bit PCM. It rounds the clip length to the nearest output frame and preserves mono or stereo. On low-rate material with enough upper-midrange energy, a quiet layer of synthesized harmonics extends the high frequencies. That layer is capped at 5% of the source RMS level. It cannot recover detail lost during recording or compression. There is no neural model, network service or per-clip loudness boost. A shared peak guard applies the same reduction to both channels when needed.

The menu reports the number of prepared clips. The player skips empty slots. If it cannot enhance an effect, it falls back to the original playback path where possible. The buffer limit is 4 MiB of PCM per effect and 24 MiB per game. For a faster startup on a slower device, turn off HD sound or bring a precomputed sound pack.

### Take the effects to another device

1. On desktop, open **HD → Save sound ZIP** and choose a new filename. This converts the movie's original sounds even if you have a pack attached. The player checks that every nonempty effect converted and reads the ZIP back before saving.
2. Copy the ZIP to the other device. Open the **same edition** of the game there.
3. On Android choose **Import ZIP**. On desktop choose **Choose ZIP → Apply**. Import turns on the options represented in the pack. The supplied WAV files play directly, without a second enhancement pass.

You can also run the desktop exporter without opening a window. From the extracted Java distribution on Linux or macOS, use a new output path.

```sh
bin/OpenWaterballoonDrop --export-hd-sounds "/games/wbd4.dcr" "/packs/drop4-sounds.zip"
```

In Windows PowerShell, from the portable Windows folder, use the executable. In the Java distribution use `.\bin\OpenWaterballoonDrop.bat` instead.

```powershell
.\OpenWaterballoonDrop.exe --export-hd-sounds "D:\Games\wbd4.dcr" "D:\Packs\drop4-sounds.zip"
```

## Build a custom pack

Each movie edition takes one ZIP. A new import replaces the previous selection for that edition. You can put art, audio or both in the ZIP. Missing entries use the built-in enhancement for each enabled option. Disabling an option keeps the pack available for later.

Desktop remembers the ZIP path. Keep the file in place or choose it again after moving it. Android stores a private copy. **Detach** clears the selection. Android also removes its private copy of a custom import. Locally generated packs stay on disk. Your source ZIP and original movie stay intact.

### Find the filenames

From the [source checkout](https://github.com/CodaLilitari/OpenWaterballoonDrop), run the Python 3.10+ tool against your own file. These examples use a separate work directory outside the checkout.

```sh
python3 tools/wbd3_dcr.py hd-catalog /games/wbd4.dcr > /work/drop4-catalog.json
```

The JSON lists each entry's exact path. Bitmap records give the original width, height and registration point. Sound records identify the cast and member. A secondary cast uses a longer numeric key. Always use the listed filename, even for an unnamed sound.

### Prepare the folder

Use only the entries you want to replace. The numbers below illustrate the layout. Check your own catalog for the correct IDs.

```text
my-pack/
  textures/
    7.png
    7-opaque.png
  sounds/
    200001.wav
```

- **PNG artwork** must be exactly 2×, 3× or 4× the native size on both axes. For example, a 26 × 47 source accepts a 78 × 141 PNG. Keep the original padding and use real alpha for transparency. A regular PNG supplies both transparent and opaque draws. A second `-opaque.png` overrides just the opaque draws of a bitmap. A label or GIF takes a single PNG.
- **WAV audio** must be 48 kHz, 16-bit, uncompressed PCM, with the same channel count as the source. The player accepts a difference of at most one output frame in length. For an exact starting point, unpack a desktop sound export and use its filenames and durations. Preserve the time before the hit and the decay at the end.
- **Limits** are 4,096 pixels per dimension, 4,194,304 pixels and 8 MiB per PNG, and 67,108,864 texture pixels in total. Larger original sprites remain at native size when automatic doubling would exceed the pixel budget. A ZIP must fit within 24 MiB, both compressed and for the expanded media, with at most 1,024 entries including the marker and any directory entries.

### Pack and load

```sh
python3 tools/wbd3_dcr.py hd-pack /games/wbd4.dcr /work/my-pack /work/drop4-hd.zip
```

The tool reads the two media folders and writes a new ZIP with `movie.sha256` at its root. This marker must contain the original movie's lowercase SHA-256 digest. It identifies the edition. It does not authenticate the pack author. Choose packs from a trusted source. Keep the ZIP and any extracted game material out of the repository.

The tool checks names, dimensions, WAV format and sizes. The player also decodes the images, checks audio duration and channels against your movie, and rejects invalid packs before switching. If you get an edition mismatch, rebuild from the correct source file. If you get an audio length error, compare the WAV with the corresponding sound export.

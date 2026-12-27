# HD picture and sound

Open any game in a build that includes the HD menu. Everything here runs locally. The player reads your original Director movie and leaves it intact.

| Desktop | Android |
| --- | --- |
| ![Desktop Picture and sound dialog with both enhancements on and Smooth selected](screenshots/desktop-hd.png) | ![Android HD dialog with texture, scaling and sound controls](screenshots/android-hd.png) |
| Press **F8** or click **HD**. | Open **OPTS → HD** or **Pause → HD picture & sound**. Tap a row to cycle through its choices. |

The captures use a one-sound test movie in Swing and Robolectric. Your sound count depends on the movie.

## Pick a picture

Try **HD textures** with **Smooth** on a phone or a window that changes size. If you like sharp pixels, try **Integer**. For the original appearance, turn **HD textures** off and choose **Classic**. Select **Apply**. The options persist across games. Your score, timer and position carry over.

![The same synthetic test frame drawn at different zoom levels](screenshots/hd-calibration.png)

- **HD textures** doubles artwork on first use. The filter compares neighboring colors to soften stair steps along sprite edges. It recognizes the transparent background as a single color. It preserves the coverage of each letter in Director text masks. The player caches the results and reuses them across frames.
- **Classic** fills the available stage area with nearest-neighbor scaling. With HD textures enabled, a sprite that must shrink gets filtered to avoid dropping thin details.
- **Smooth** blends neighboring pixels at the final display size. The player draws the score, menus and controls separately. Transparent edges blend against the scene.
- **Integer** uses whole multiples of the game's original resolution, counting physical pixels on high-DPI desktop displays. It centers the stage and leaves margins. If even 1× is too large, the whole scene scales down to fit.

All three modes preserve the stage proportions. Replacement art retains the original registration point, flip, size overrides and blend. Mouse and touch input use the same stage bounds as the renderer.

## Turn on HD sound

**HD sound** prepares all supported, nonempty sound members when you apply it or open a movie. This includes unused clips and Drop 4's separate sound library. The regular mute setting still works. Turn HD sound off to hear the originals.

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

Desktop remembers the ZIP path. Keep the file in place or choose it again after moving it. Android stores a private copy. **Detach** removes the association on desktop or that private copy on Android. Your source ZIP and original movie stay intact.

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

# Waterballoon Drop binary formats

Sections 1–8 describe `waterballoon3.dcr`, whose multi-byte integers are **big-endian** (`RIFX`). Section 9 covers the Director 7 files for Drops 2 and 4. Section 10 describes the Director 5 file for Drop 1.

## 1. Afterburner Container (`RIFX` / `FGDM`)

| Offset | Field | Value in `waterballoon3.dcr` |
| --- | --- | --- |
| `0x00` | `magic` | `RIFX` |
| `0x04` | `total_len` | `495462` (`filesize - 8`) |
| `0x08` | `codec` | `FGDM` (Afterburner movie) |

Followed by top-level chunks `{ tag[4], varint(len), payload[len] }`, where `varint` is big-endian base-128 (MSB `0x80` = continuation bit):

1. **`Fver`** (`5` bytes): `version = 0x500`, `imap_ver = 1`, `dir_ver = 0x4c7` (`1223` = Macromedia Director 6.0).
2. **`Fcdr`** (`164` bytes, zlib-compressed): 2 compression GUIDs:
   - `[0]` `ac99e90400700b360000080007377a34`: Macromedia ziplib (standard zlib deflate).
   - `[1]` `7204a889afd011cfa22200a02453444c`: SWA Decompressor Xtra (Shockwave Audio / MP3).
3. **`ABMP`** (`6,954` bytes): `varint(comp_type=0)`, `varint(uncomp_len=14722)`, then zlib stream containing `varint(unk1)`, `varint(unk2)`, `varint(resource_count=1052)`, followed by 1,052 entries:
   - `(rid, offset, comp_size, uncomp_size, comp_type, tag[4])`
   - Entries with `offset == 0xFFFFFFFF` live inside the **Initial Load Segment** (`ILS `, `rid = 2`).
   - Other entries live at `fgei_data_start + offset`.
4. **`FGEI`**: `tag = "FGEI"`, `varint(0)`, followed immediately by raw segment data (`488,313` bytes).
5. **`ILS `** (`rid = 2`): zlib-compressed concatenation of `{ varint(rid), raw_bytes[uncomp_size] }`.

## 2. Movie Config (`DRCF`, `rid = 359`)

- `len = 84`, `fileVersion = 1223`, `directorVersion = 1223`
- `stageRect = (left=384, top=303, right=768, bottom=567)` → **`384 × 264`**
- `minMember = 1`, `maxMember = 694`
- `frameRate = 15` FPS (at byte offset `54`)

## 3. Cast Index (`CAS*`, `rid = 14`) and Resource Links (`KEY*`, `rid = 3`)

- **`CAS*`**: Array of `694` big-endian `u32` resource IDs (`member_number` is 1-based; `0` = empty slot; `465` occupied).
- **`KEY*`**: 12-byte header `(entrySize:u16, entrySize2:u16, capacity:u32, usedCount:u32)` followed by `usedCount` 12-byte records `(childRid:u32, ownerCastRid:u32, fourcc[4])`. Maps each `CASt` resource ID to its payload chunks (`BITD`, `CLUT`, `STXT`, `RTE0`, `RTE1`, `RTE2`, `snd `, `XMED`, `cupt`).

## 4. Cast Member Header (`CASt`)

Director 5+ big-endian layout:
- `u32 type` (`1`=Bitmap, `3`=Text Field, `4`=Palette, `6`=Sound, `8`=Shape, `11`=Script, `12`=RichText, `15`=Xtra)
- `u32 infoLen` (contains property list; string entry index `1` holds Pascal-encoded member name in `mac_roman`)
- `u32 specificDataLen`
- `u8 info[infoLen]`
- `u8 specificData[specificDataLen]`

## 5. Bitmaps (`BITD`) and Palette (`CLUT`)

### `CASt` Bitmap `specificData` (`22` or `28` bytes)
- `0..2`: `pitch_and_flags` (`pitch = val & 0x7FFF`; row stride in bytes, always even)
- `2..10`: `initialRect` (`top:i16, left:i16, bottom:i16, right:i16`) → `width = right - left`, `height = bottom - top`
- `18..22`: `regPoint` (`regY:i16, regX:i16`) → relative registration point is `(regX - left, regY - top)`. A sprite drawn at stage `(locH, locV)` has top-left `(locH - (regX - left), locV - (regY - top))`.
- `22..24` (if `specLen >= 24`): `bitsPerPixel` (`1`, `8`, or `16`; default `1` if `specLen == 22`)
- `26..28` (if `specLen >= 28`): `paletteId` (`316` = internal `CLUT` `bkg-awng.pct Palette`; `-101` = 16-bit direct RGB555; `433` = unused progress bar)

### `CLUT` (`rid = 837`, member `#316`)
- `1,536` bytes = `256` entries of `(r:u16, g:u16, b:u16)` where the upper byte (`val >> 8`) gives 8-bit RGB.
- Index `0` (`#FFFFFF`) acts as the transparent key for Director ink `36` (`Background Transparent`), which is used for all gameplay actors, targets, projectiles, and overlays.

### `BITD` Pixel Encoding
- If `len(bitd) == pitch * height`, pixel data is uncompressed.
- Otherwise, PackBits RLE:
  - Read signed byte `n`:
    - `n >= 0`: copy next `n + 1` literal bytes.
    - `-127 <= n <= -1`: repeat next 1 byte `1 - n` times.
    - `n == -128`: no-op.
- **8-bit (`287` bitmaps):** `pitch` bytes per scanline; pixel `(x, y)` is `raw[y * pitch + x]` indexed into `CLUT` `#316`.
- **16-bit (`15` bitmaps — `LBoundGreenMan1..6`, `RBoundGreenMan1..6`, `nsplash02`):** Director 6 Mac big-endian **split-plane** layout per scanline! Each row of `pitch` bytes (`pitch == width * 2` or rounded to even) stores the `pitch / 2` **high bytes** first, followed by the `pitch / 2` **low bytes**; pixel `x` is `u16 = (hi[x] << 8) | lo[x]`, formatted as big-endian `xRRRRRGGGGGBBBBB` (5-5-5 RGB, `0x7FFF` = white transparent key for ink `36`).
- **1-bit (`3` bitmaps):** MSB-first monochrome bits, `pitch` bytes per row.

## 6. Rich Text (`RTE1` and `RTE2`)

Used for `51` pre-rendered text labels (HUD labels `Score:`, `Ammo:`, `Timer:`, tally labels, high-score headers, and all 14 `Rules0`–`Rules13` screens).
- **`RTE1`**: Raw `mac_roman` plain text (with `\r` line breaks).
- **`RTE2`**: Pre-rendered anti-aliased alpha bitmap:
  - `u16 width`, `u16 height`, `u16 bpp` (`4` in all 51 members)
  - Followed by `height` scanlines of `(alpha:u8, runLen:u8)` byte pairs:
    - `(0x00, 0x00)` terminates the current scanline.
    - Otherwise emits `runLen` pixels with 4-bit coverage `alpha` (`0..15`, mapped to 8-bit alpha `alpha * 17`).
  - Foreground RGB color is stored in the `CASt` RichText `specificData` (`34` bytes: `rect(top,left,bottom,right)` at `0..8`, RGB color at `25..28` or RGB16 at `28..34`).

## 7. Sound Effects (`snd `, SWA / MP3)

All `25` active sound chunks use compression type `[1]` (SWA):
- Bytes `0..39` (`40` bytes): Macromedia Shockwave Audio header (`00 02 00 00 00 01 80 51 ...`).
- Bytes `40..end`: Standard **MPEG-2 Layer III (`0xFF 0xF3`)** raw MP3 bitstream (22.05 kHz mono). Stripping the 40-byte header yields a valid `.mp3` stream playable directly by Android's `SoundPool` / `MediaCodec` and desktop decoders.
- `6` additional `snd ` chunks are 0-byte placeholders (`ct = 0`, `uncomp_size = 0`).

## 8. Score (`VWSC`, `rid = 9`) and Frame Labels (`VWLB`, `rid = 11`)

- **`VWLB`**: `u16 count`, `(count + 1)` pairs of `(frameNum:u16, strOffset:u16)`, followed by concatenated label strings (`28` labels from Frame 3 `LDn` to Frame 148 `authoring`).
- **`VWSC`**: Director 6 (`framesVersion = 11`, `24`-byte channel records) and Director 7 (`48`-byte channel records) delta-encoded stream across `6` header channels + sprite channels (`sprite N` is channel `N + 5`).
  - The first 20 bytes of each sprite record match across D6 and D7: `(spriteType:u8, ink:u8, foreColor:u8, backColor:u8, castLib:u16, memberNum:u16, ..., locV:i16, locH:i16, height:u16, width:u16)`.

## 9. Director 7 Extensions (`wbd2.dcr` and `wbd4.dcr`)

Both **Waterballoon Drop 2** (`311,453` bytes) and **Waterballoon Drop 4** (`1,088,942` bytes) are **Director 7.0 (`dirVersion = 1406`)** Afterburner movies authored on Windows:

| Feature | Director 6 (`waterballoon3.dcr`) | Director 7 (`wbd2.dcr` / `wbd4.dcr`) |
| --- | --- | --- |
| Container & Endianness | Big-endian `RIFX` / `FGDM` | Little-endian `XFIR` / `MDGF` (4-char chunk & `ABMP` / `KEY*` tags stored reversed on disk; `CASt`, `DRCF`, `VWLB`, `VWSC`, `CAS*` remain big-endian) |
| Stage | `384 × 264 @ 15 FPS` | WBD2: `384 × 264 @ 15 FPS`; WBD4: `500 × 330 @ 15 FPS` |
| Multiple Cast Libraries | Single internal `CAS*` | `MCsL` + `KEY*` links multiple `CAS*` chunks (`owner = 1024` for CastLib 1; in WBD4, CastLib 2 `"sounds"` holds all 24 SWA/MP3 sounds under a separate `CAS*` owner `132096`) |
| Stripped `KEY*` Entries | None | `KEY*` may reference stripped authoring chunks (such as `Thum`) absent from `ABMP`; loaders must verify `rid in entries` before reading |
| Bitmap `bpp` & 32-bit `BITD` | `spec[22..24]` big-endian `u16` (`1`, `8`, `16`) | `spec[22]` holds flags and `spec[23]` holds `bpp` (`1`, `8`, `16`, or `32`). 32-bit scanlines store 4 planar channels (`A`, `R`, `G`, `B`, each `pitch / 4` bytes wide) |
| Text & Embedded GIFs (`type = 15`, `XMED`) | `RTE1`/`RTE2` (`type = 12`) | Director 7 `TextXtra` (`XMED`) embeds plain text inside section `\x030002...\x00<hexlen>,<text>`. Animated GIF Xtra members store raw `GIF87a`/`GIF89a` bytes directly in `XMED` (center-registered on stage, used for WBD4's `SplashFull` and `GameOver` screens) |

## 10. Director 5.0 Differences (`3DJROOF.dcr`, Waterballoon Drop 1)

The original March 1997 release (`3DJROOF.dcr`, `295,977` bytes) is a **Macromedia Director 5.0 (`dirVersion = 1217`)** big-endian `RIFX`/`FGDM` movie:

- **Config chunk:** Named `VWCF` (80 bytes) instead of `DRCF`; shares the same stage rect (`384 × 264`) and frame rate (`15` FPS at byte `54`).
- **System palette (`paletteId = -101`):** Contains no embedded `CLUT` chunk; all 8-bit bitmaps reference Director 5's built-in `System - Win` (`-101`) 256-color palette (index `0` = white `#FFFFFF`, index `255` = black `#000000`, reversed Windows 20 static colors + 6×6×6 cube).
- **Score (`VWSC`, `framesVersion = 7`):** Omits the D6/D7 outer sub-stream offset table. The 20-byte header `(size:u32, hdrSz=20:u32, framesCount:u32, framesVersion=7:u16, recSz=24:u16, numChans=50:u16, unk:u16)` is immediately followed by delta-encoded frames across `2` header channels + `48` sprite channels (`sprite N` is channel `N + 1`). Within each 24-byte sprite record: `stype = rec[0]`, `ink = rec[1] & 0x3F`, `castLib = u16(rec[2..4])`, `memberNum = u16(rec[4..6])`, `fg = rec[10]`, `bg = rec[11]`, and `(locV, locH, h, w)` at `rec[12..20]`.
- **Audio (`snd `, `compType = 0`):** All `9` sound effects are zlib-compressed **Macintosh Format 2 `snd `** resources using `extSoundHeader` (`encode = 0xFF`, 64-byte header at offset `14`), containing 22,050 Hz mono 8-bit unsigned PCM samples wrapped directly into standard 44-byte RIFF `WAVE` headers at load time.

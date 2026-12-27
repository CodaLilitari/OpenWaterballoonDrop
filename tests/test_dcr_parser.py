"""Clean-room unit tests for tools/wbd3_dcr.py.

Synthetic tests require no game files. WBD1_DCR through WBD4_DCR enable
additional checks against individual retail archives.
"""

from __future__ import annotations

import base64
import io
import json
import os
import struct
import sys
import tempfile
import unittest
import wave
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))

import wbd3_dcr  # noqa: E402


def _encode_varint(val: int) -> bytes:
    if val == 0:
        return b"\x00"
    parts = [val & 0x7F]
    val >>= 7
    while val:
        parts.append((val & 0x7F) | 0x80)
        val >>= 7
    return bytes(reversed(parts))


def _mac_sound(stereo: bool) -> bytes:
    channels, bits = (2, 16) if stereo else (1, 8)
    header = bytearray(78)
    struct.pack_into(">HHHHHI", header, 0, 2, 0, 1, 0x8051, 0, 14)
    struct.pack_into(">IIIIIBBI", header, 14, 0, channels, 22050 << 16, 0, 0, 255, 60, 8)
    struct.pack_into(">H", header, 62, bits)
    return bytes(header) + bytes(range(8 * channels * (bits // 8)))


def _director5_score() -> bytes:
    def sprite(x, y):
        return struct.pack(">BBHH4xBBhhHH4x", 1, 36, 1, 2, 22, 33, y, x, 2, 2)

    def delta(offset, data):
        return struct.pack(">HH", len(data), offset) + data

    def frame(data=b""):
        return struct.pack(">H", len(data) + 2) + data

    # The second labeled frame changes only x on channel 1, then adds channel 9.
    stream = (frame() * 9 + frame(delta(48, sprite(14, 39))) + frame() * 16 +
              frame(delta(62, struct.pack(">h", 123)) + delta(240, sprite(280, 100))))
    return struct.pack(">IIIHHHH", 20 + len(stream), 20, 27, 7, 24, 50, 0) + stream


def _build_synthetic_dcr(version: int = 1223, stereo: bool = False) -> bytes:
    """Build a minimal Director 5 or 6 RIFX/FGDM archive."""
    director5 = version == 1217

    def make_cast(ctype: int, name: str, spec: bytes) -> bytes:
        # Build Director 5+ info property table with string index 1 = Pascal name
        pascal = bytes([len(name)]) + name.encode("mac_roman")
        offs = [0, 0, len(pascal)]
        info = bytearray(32)
        struct.pack_into(">I", info, 0, 32)
        info.extend(struct.pack(">H", 2))
        for o in offs:
            info.extend(struct.pack(">I", o))
        info.extend(pascal)
        return struct.pack(">III", ctype, len(info), len(spec)) + bytes(info) + spec

    # Palette (#1): index 0 white, index 1 red, index 2 blue
    clut = bytearray(256 * 6)
    struct.pack_into(">HHH", clut, 0, 0xFFFF, 0xFFFF, 0xFFFF)
    struct.pack_into(">HHH", clut, 6, 0xFFFF, 0x0000, 0x0000)
    struct.pack_into(">HHH", clut, 12, 0x0000, 0x0000, 0xFFFF)

    # 8-bit 2x2 bitmap (#2): row0=[0, 1], row1=[2, 1], PackBits encoded
    bm_spec = struct.pack(">Hhhhh", 2, 0, 0, 2, 2) + bytes(8) + struct.pack(">hhHHh", 1, 1, 8, 0, -101 if director5 else 1)
    bm_bitd = bytes([1, 0, 255, 1, 255, 0] if director5 else [1, 0, 1, 1, 2, 1])  # two 2-byte literal runs

    # 16-bit split-plane 2x1 bitmap (#3): pixel0=white(0x7FFF), pixel1=pure red(0x7C00)
    bm16_spec = struct.pack(">Hhhhh", 4, 0, 0, 1, 2) + bytes(8) + struct.pack(">hhHHh", 0, 0, 16, 0, -101)
    bm16_bitd = bytes([0x7F, 0x7C, 0xFF, 0x00])  # hi=[0x7F,0x7C], lo=[0xFF,0x00]

    # RichText (#4): 4x2 RTE2 alpha mask
    rt_spec = bytearray(34)
    rt_spec[25:28] = bytes([0xFF, 0xFF, 0x99])
    rte1 = b"Hi"
    rte2 = struct.pack(">HHH", 4, 2, 4) + bytes([0x00, 0x01, 0x0F, 0x02, 0x00, 0x00, 0x0F, 0x04, 0x00, 0x00])

    # Main Activity DB (#5)
    db_txt = (
        "--Synthetic DB\r~\r"
        "1,#FRAME\rStartScreen\r"
        "#BUTTON,#STANDARD,10,10,50,30,bu-st1,30,20,#NORMAL,#NEWGAME,0,#RETURN\rTitle\r~\r"
        "10,#ROOFBOMBER\rRoofBomber1\r"
        "#BUTTON,#STANDARD,-1,-1,0,0,dot,-1000,-1,#INACTIVE,#NOTHING,0,#NONE\rLevel 1\r"
        "2,#EGG,60\r#Cab,4\r#WINDOWGUY,2\r^\r"
    ).encode("mac_roman")
    stxt = struct.pack(">III", 12, len(db_txt), 0) + db_txt

    # Sound (#6): 40-byte SWA header + fake MP3 sync frame
    swa = bytes(40) + b"\xff\xf3\x40\xc4\x00\x11\x22\x33"

    # VWCF (Director 5) or DRCF (Director 6), 384x264 at 15 fps.
    drcf = bytearray(80 if director5 else 84)
    struct.pack_into(">HHhhhh", drcf, 0, len(drcf), version, 0, 0, 264, 384)
    struct.pack_into(">H", drcf, 36, version)
    struct.pack_into(">H", drcf, 54, 15)

    # VWLB
    vwlb = struct.pack(">HHHHHHH", 2, 10, 0, 27, 11, 0, 22) + b"StartScreenRoofBomber1"

    # Cast IDs: 10..15 for members 1..6
    cas = struct.pack(">6I", 10, 11, 12, 13, 14, 15)
    key_recs = [
        (20, 10, b"CLUT"),
        (21, 11, b"BITD"),
        (22, 12, b"BITD"),
        (23, 13, b"RTE1"),
        (24, 13, b"RTE2"),
        (25, 14, b"STXT"),
        (26, 15, b"snd "),
    ]
    key = struct.pack(">HHII", 12, 12, len(key_recs), len(key_recs)) + b"".join(
        struct.pack(">II4s", s, c, t) for s, c, t in key_recs
    )

    chunks = [
        (101, "KEY*", key, 0),
        (100, "CAS*", cas, 0),
        (102, "VWLB", vwlb, 0),
        (103, "VWCF" if director5 else "DRCF", bytes(drcf), 0),
        (10, "CASt", make_cast(4, "TestPal", b""), 0),
        (11, "CASt", make_cast(1, "Spr8", bm_spec), 0),
        (12, "CASt", make_cast(1, "Spr16", bm16_spec), 0),
        (13, "CASt", make_cast(12, "Lbl", bytes(rt_spec)), 0),
        (14, "CASt", make_cast(3, "Main Activity DB", b""), 0),
        (15, "CASt", make_cast(6, "Splat", b""), 0),
        (20, "CLUT", bytes(clut), 0),
        (21, "BITD", bm_bitd, 0),
        (22, "BITD", bm16_bitd, 0),
        (23, "RTE1", rte1, 0),
        (24, "RTE2", rte2, 0),
        (25, "STXT", stxt, 0),
        (26, "snd ", _mac_sound(stereo), 0) if director5 else (26, "snd ", swa, 1),
    ]
    if director5:
        chunks.append((104, "VWSC", _director5_score(), 0))

    fgei_body = bytearray()
    abmp_entries = bytearray()
    for rid, tag, payload, ctype in chunks:
        comp = zlib.compress(payload) if ctype == 0 else payload
        off = len(fgei_body)
        fgei_body.extend(comp)
        abmp_entries.extend(_encode_varint(rid))
        abmp_entries.extend(_encode_varint(off))
        abmp_entries.extend(_encode_varint(len(comp)))
        abmp_entries.extend(_encode_varint(len(payload)))
        abmp_entries.extend(_encode_varint(ctype))
        abmp_entries.extend(tag.encode("latin1"))

    abmp_uncomp = _encode_varint(0) + _encode_varint(0) + _encode_varint(len(chunks)) + bytes(abmp_entries)
    abmp_comp = _encode_varint(0) + _encode_varint(len(abmp_uncomp)) + zlib.compress(abmp_uncomp)
    fver = _encode_varint(0x500) + _encode_varint(1) + _encode_varint(version)

    body = (
        b"FGDM"
        + b"Fver" + _encode_varint(len(fver)) + fver
        + b"ABMP" + _encode_varint(len(abmp_comp)) + abmp_comp
        + b"FGEI" + _encode_varint(0) + bytes(fgei_body)
    )
    return struct.pack(">4sI", b"RIFX", len(body)) + body


class TestDcrParser(unittest.TestCase):
    def test_hd_catalog_binds_replacements_to_the_exact_movie(self) -> None:
        arc = wbd3_dcr.DcrArchive(_build_synthetic_dcr(1217))
        catalog = wbd3_dcr.hd_catalog(arc)
        self.assertEqual(catalog["textures"]["textures/2.png"]["width"], 2)
        self.assertEqual(catalog["textures"]["textures/4.png"]["kind"], "label")
        self.assertEqual(catalog["sounds"]["sounds/6.wav"]["member"], 6)
        arc.sounds[200003] = wbd3_dcr.SoundInfo(3, "", 1001, 0, 8, 0, 2)
        arc.sounds[200004] = wbd3_dcr.SoundInfo(4, "", 1002, 1, 200, 0, 2)
        self.assertEqual({"sounds/6.wav", "sounds/200004.wav"}, set(wbd3_dcr.hd_catalog(arc)["sounds"]))
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "textures").mkdir()
            image = root / "textures/2.png"
            image.write_bytes(wbd3_dcr.encode_png_rgba(4, 4, b"\xff\x88\x11\xff" * 16))
            dest = root / "example.zip"
            self.assertEqual(1, wbd3_dcr.make_hd_pack(arc, root, dest))
            with zipfile.ZipFile(dest) as pack:
                self.assertEqual(pack.read("movie.sha256").decode(), arc.sha256)
                self.assertEqual(pack.read("textures/2.png"), image.read_bytes())
            with self.assertRaises(FileExistsError):
                wbd3_dcr.make_hd_pack(arc, root, dest)
            image.write_bytes(wbd3_dcr.encode_png_rgba(4, 3, b"\0" * 48))
            with self.assertRaises(ValueError):
                wbd3_dcr.make_hd_pack(arc, root, root / "bad.zip")
            self.assertFalse((root / "bad.zip").exists())

    def test_hd_pack_validates_wav_and_preserves_input_identity(self) -> None:
        arc = wbd3_dcr.DcrArchive(_build_synthetic_dcr(1217))
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "sounds").mkdir()
            sound = root / "sounds/6.wav"
            first = root / "first.zip"
            second = root / "second.zip"
            for rate in (22050, 48000):
                with wave.open(str(sound), "wb") as out:
                    out.setparams((1, 2, rate, 0, "NONE", "NONE"))
                    out.writeframes(b"\0\0" * 9)
                if rate == 22050:
                    with self.assertRaisesRegex(ValueError, "48 kHz"):
                        wbd3_dcr.make_hd_pack(arc, root, first)
                    self.assertFalse(first.exists())
            marker = root / "movie.sha256"
            marker.write_text("f" * 64)
            with self.assertRaisesRegex(ValueError, "different movie"):
                wbd3_dcr.make_hd_pack(arc, root, first)
            marker.write_text(arc.sha256)
            for dest in (first, second):
                self.assertEqual(1, wbd3_dcr.make_hd_pack(arc, root, dest))
            self.assertEqual(first.read_bytes(), second.read_bytes())
            with zipfile.ZipFile(first) as pack:
                self.assertEqual(pack.read("sounds/6.wav"), sound.read_bytes())

    def test_catalog_matches_all_four_manifests_and_verified_hashes(self) -> None:
        catalog = json.loads((ROOT / "data/known-files.json").read_text(encoding="utf-8"))
        titles = catalog["supported_titles"]
        self.assertEqual({entry["sha256"]: (entry["game_id"], entry["size_bytes"]) for entry in titles},
                         wbd3_dcr.KNOWN_HASHES)
        self.assertEqual([entry["game_id"] for entry in titles], ["wbd1", "wbd2", "wbd3", "wbd4"])
        manifests = [json.loads(path.read_text(encoding="utf-8")) for path in ROOT.glob(".recomp*.json")]
        self.assertEqual({entry["original"]["sha1"] for entry in manifests},
                         {base64.b32decode(entry["sha1_base32_wayback"]).hex() for entry in titles})

    def test_identification_uses_full_digest_and_size(self) -> None:
        from unittest.mock import patch
        data = _build_synthetic_dcr(1217)
        result = wbd3_dcr.identify(data)
        self.assertIsNone(result["verified_game"])
        for size in (len(data), len(data) + 1):
            with patch.dict(wbd3_dcr.KNOWN_HASHES, {result["sha256"]: ("wbd1", size)}):
                self.assertEqual(wbd3_dcr.identify(data)["verified_game"], "wbd1" if size == len(data) else None)

    def test_director5_score_and_system_palette(self) -> None:
        arc = wbd3_dcr.DcrArchive(_build_synthetic_dcr(1217))
        self.assertEqual(arc.detect_game_id(), "wbd1")
        self.assertEqual(arc.frame_sprites[10][0].loc_h, 14)
        self.assertEqual([(s.channel, s.member_num, s.loc_h, s.loc_v) for s in arc.frame_sprites[27]],
                         [(1, 2, 123, 39), (9, 2, 280, 100)])
        self.assertEqual(arc.decode_bitmap_rgba(2, True)[2][:8], bytes.fromhex("ffffff00000000ff"))
        self.assertNotEqual(wbd3_dcr.DcrArchive(_build_synthetic_dcr(0)).detect_game_id(), "wbd1")

    def test_director5_pcm_mono_and_stereo(self) -> None:
        for stereo in (False, True):
            arc = wbd3_dcr.DcrArchive(_build_synthetic_dcr(1217, stereo))
            fmt, audio = arc.extract_sound_audio(6)
            self.assertEqual(fmt, "wav")
            with wave.open(io.BytesIO(audio)) as wav:
                self.assertEqual((wav.getframerate(), wav.getnframes()), (22050, 8))
                self.assertEqual(wav.getnchannels(), 2 if stereo else 1)
                self.assertEqual(wav.getsampwidth(), 2 if stereo else 1)
                expected = bytes(i ^ 1 for i in range(32)) if stereo else bytes(range(8))
                self.assertEqual(wav.readframes(8), expected)

    def test_synthetic_dcr_end_to_end(self) -> None:
        arc = wbd3_dcr.DcrArchive(_build_synthetic_dcr())
        self.assertEqual(arc.dir_version, 1223)
        self.assertEqual((arc.stage_width, arc.stage_height, arc.frame_rate), (384, 264, 15))
        self.assertEqual(arc.labels, {"StartScreen": 10, "RoofBomber1": 27})

        # 8-bit bitmap with ink=36 background transparency
        w, h, rgba = arc.decode_bitmap_rgba(2, transparent_bg=True)
        self.assertEqual((w, h), (2, 2))
        self.assertEqual(rgba[0:4], bytes([255, 255, 255, 0]))    # idx 0 transparent
        self.assertEqual(rgba[4:8], bytes([255, 0, 0, 255]))      # idx 1 red
        self.assertEqual(rgba[8:12], bytes([0, 0, 255, 255]))     # idx 2 blue
        self.assertEqual(rgba[12:16], bytes([255, 0, 0, 255]))    # idx 1 red

        # 16-bit split-plane RGB555 bitmap
        w16, h16, rgba16 = arc.decode_bitmap_rgba(3, transparent_bg=True)
        self.assertEqual((w16, h16), (2, 1))
        self.assertEqual(rgba16[0:4], bytes([255, 255, 255, 0]))  # 0x7FFF transparent
        self.assertEqual(rgba16[4:8], bytes([255, 0, 0, 255]))    # 0x7C00 red

        # 4-bit RTE2 alpha bitmap
        rw, rh, rrgba = arc.decode_richtext_rgba(4)
        self.assertEqual((rw, rh), (4, 2))
        self.assertEqual(rrgba[3], 0)
        self.assertEqual(rrgba[4:8], bytes([255, 255, 153, 255]))

        # SWA -> MP3 stripping
        mp3 = arc.extract_sound_mp3(6)
        self.assertTrue(mp3.startswith(b"\xff\xf3\x40\xc4"))

        # Main Activity DB parsing
        acts, levels = arc.parse_activity_db()
        self.assertIn(1, acts)
        self.assertEqual(len(levels), 1)
        self.assertEqual(levels[0].projectile_type, "EGG")
        self.assertEqual(levels[0].time_limit_sec, 60)
        self.assertEqual([(w.target_type, w.difficulty) for w in levels[0].waves], [("Cab", 4), ("WINDOWGUY", 2)])

    def test_xmed_text_extraction(self) -> None:
        raw = b"\x00\x01\x030002extra\x00a,Hello WBD4\x00"
        self.assertEqual(wbd3_dcr.extract_xmed_text(raw), "Hello WBD4")

    def test_optional_retail_wbd1_dcr(self) -> None:
        dcr_path = os.environ.get("WBD1_DCR")
        if not dcr_path:
            self.skipTest("Set WBD1_DCR=/path/to/3DJROOF.dcr to verify retail WBD1 archive")
        self.assertEqual(wbd3_dcr.identify(Path(dcr_path).read_bytes())["verified_game"], "wbd1")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)

    def test_optional_retail_dcr(self) -> None:
        dcr_path = os.environ.get("WBD3_DCR")
        if not dcr_path:
            self.skipTest("Set WBD3_DCR=/path/to/waterballoon3.dcr to verify retail archive")
        self.assertEqual(wbd3_dcr.identify(Path(dcr_path).read_bytes())["verified_game"], "wbd3")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)

    def test_optional_retail_wbd2_dcr(self) -> None:
        dcr_path = os.environ.get("WBD2_DCR")
        if not dcr_path:
            self.skipTest("Set WBD2_DCR=/path/to/wbd2.dcr to verify retail WBD2 archive")
        self.assertEqual(wbd3_dcr.identify(Path(dcr_path).read_bytes())["verified_game"], "wbd2")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)

    def test_optional_retail_wbd4_dcr(self) -> None:
        dcr_path = os.environ.get("WBD4_DCR")
        if not dcr_path:
            self.skipTest("Set WBD4_DCR=/path/to/wbd4.dcr to verify retail WBD4 archive")
        self.assertEqual(wbd3_dcr.identify(Path(dcr_path).read_bytes())["verified_game"], "wbd4")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)


if __name__ == "__main__":
    unittest.main()

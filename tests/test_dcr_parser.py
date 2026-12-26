"""Clean-room unit tests for tools/wbd3_dcr.py.

Synthetic tests run anywhere with zero copyrighted game files. If WBD3_DCR is
set in the environment, an additional test verifies the full retail archive.
"""

from __future__ import annotations

import json
import os
import struct
import sys
import unittest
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


def _build_synthetic_dcr() -> bytes:
    """Build a minimal valid Director 6 RIFX/FGDM archive with CLUT, BITD,
    RTE2, STXT (Main Activity DB), snd (SWA+MP3), DRCF, and VWLB."""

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
    bm_spec = struct.pack(">Hhhhh", 2, 0, 0, 2, 2) + bytes(8) + struct.pack(">hhHHh", 1, 1, 8, 0, 1)
    bm_bitd = bytes([1, 0, 1, 1, 2, 1])  # two 2-byte literal runs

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

    # DRCF (84 bytes, 384x264 @ 15fps)
    drcf = bytearray(84)
    struct.pack_into(">HHhhhh", drcf, 0, 84, 1223, 0, 0, 264, 384)
    struct.pack_into(">H", drcf, 36, 1223)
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
        (103, "DRCF", bytes(drcf), 0),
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
        (26, "snd ", swa, 1),
    ]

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
    fver = _encode_varint(0x500) + _encode_varint(1) + _encode_varint(1223)

    body = (
        b"FGDM"
        + b"Fver" + _encode_varint(len(fver)) + fver
        + b"ABMP" + _encode_varint(len(abmp_comp)) + abmp_comp
        + b"FGEI" + _encode_varint(0) + bytes(fgei_body)
    )
    return struct.pack(">4sI", b"RIFX", len(body)) + body


class TestDcrParser(unittest.TestCase):
    def test_identification_distinguishes_research_from_supported_titles(self) -> None:
        result = wbd3_dcr.identify(_build_synthetic_dcr())
        self.assertIsNone(result["verified_game"])
        self.assertIsNone(result["research_candidate"])
        catalog = json.loads((ROOT / "data/known-files.json").read_text(encoding="utf-8"))
        self.assertEqual({entry["sha256"]: (entry["game_id"], entry["size_bytes"])
                          for entry in catalog["supported_titles"]}, wbd3_dcr.KNOWN_HASHES)
        # Substitute the digest of synthetic data into a private copy of the index.
        from unittest.mock import patch
        catalog["research_candidates"][0]["sha1_base32_wayback"] = result["sha1_base32_wayback"]
        with patch.object(Path, "read_text", return_value=json.dumps(catalog)):
            match = wbd3_dcr.identify(_build_synthetic_dcr())
        self.assertEqual(match["research_candidate"]["filename"], "3DJROOF.dcr")
        self.assertIsNone(match["verified_game"])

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

    def test_optional_retail_dcr(self) -> None:
        dcr_path = os.environ.get("WBD3_DCR")
        if not dcr_path:
            self.skipTest("Set WBD3_DCR=/path/to/waterballoon3.dcr to verify retail archive")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)

    def test_optional_retail_wbd2_dcr(self) -> None:
        dcr_path = os.environ.get("WBD2_DCR")
        if not dcr_path:
            self.skipTest("Set WBD2_DCR=/path/to/wbd2.dcr to verify retail WBD2 archive")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)

    def test_optional_retail_wbd4_dcr(self) -> None:
        dcr_path = os.environ.get("WBD4_DCR")
        if not dcr_path:
            self.skipTest("Set WBD4_DCR=/path/to/wbd4.dcr to verify retail WBD4 archive")
        self.assertEqual(wbd3_dcr.cmd_verify(dcr_path), 0)


if __name__ == "__main__":
    unittest.main()

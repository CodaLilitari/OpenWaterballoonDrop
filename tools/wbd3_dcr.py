#!/usr/bin/env python3
"""Clean-room Macromedia Director 5, 6 & 7 (.dcr) parser, verifier, and extractor
for OpenWaterballoonDrop (Waterballoon Drop 1, 2, 3, and 4).

Supports big-endian RIFX/FGDM (Director 5 WBD1 & Director 6 WBD3) and little-endian
XFIR/MDGF (Director 7 WBD2 & WBD4), multi-cast libraries (MCsL), Director 5
System-Win (-101) palette, 1/8/16/32-bit BITD sprites, RTE2 4-bit alpha text masks,
Director 7 XMED styled text and embedded GIF89a splashes, Macintosh snd PCM -> WAV,
and SWA/MP3 audio streams.
Zero external dependencies (Python 3.10+ stdlib only).
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import io
import json
import os
import re
import struct
import sys
import wave
import zipfile
import zlib
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Tuple

KNOWN_HASHES = {
    "5bef5b3781b51426643893e855e390bf49fd220a7300b986afa35d8438af2913": ("wbd1", 295977),
    "afc74206e00e4c117c8bcfa263588dd2a06d4e156f846b05bdc00547489a2cae": ("wbd2", 311453),
    "2ce532c96ac7f11594150c041a221a42953e2b2edc4f9a7e1f9358ae5e2e26e7": ("wbd3", 495470),
    "825f200d495031aeb034e6afb3b7694a17ff44a1e7ab81b23d2109cea2fcedce": ("wbd4", 1088942),
}
KNOWN_SHA256 = "2ce532c96ac7f11594150c041a221a42953e2b2edc4f9a7e1f9358ae5e2e26e7"
KNOWN_SIZE = 495470

# Standard Macromedia Director 5 "System - Win" 256-color palette (paletteId -101/-102)
_WIN_SYS_PAL_HEX = (
    "ffffff00ffffff00ff0000ffffff0000ff00ff0000808080a0a0a4fffbf0333333996600336633003399cc00ff880000"
    "ffcc66ff99ccddddddff9900ff66ffff66ccff6699ff6666ff6633ff6600ff33ffff33ccff3399ff3366ff3333ff3300"
    "ff00ccff0099ff0066ff0033ccffffccffccccff99ccff66ccff33ccff00ccccffcccccccccc99cccc66cccc33cccc00"
    "cc99ffcc99cccc9999cc9966cc9933cc9900cc66ffcc66cccc6699cc6666cc6633cc6600cc33ffcc33cccc3399cc3366"
    "cc3333cc3300d408ffcc00cccc0099cc0066cc0033cc000099ffff99ffcc99ff9999ff6699ff3399ff0099ccff99cccc"
    "99cc9999cc6699cc3399cc009999ff9999cc9999999999669999339999009966ff9966cc996699996666996633a16600"
    "9933ff9933cc9933999933669933339933009900ff9900cc99009999006699003399000066ffff66ffcc66ff9966ff66"
    "66ff3366ff0066ccff66cccc66cc9966cc6666cc3366cc006699ff6699cc6699996699666699336699006666ff6666cc"
    "6666996666666666336666006633ff6633cc6633996633666633336633006600ff6600cc660099660066660033660000"
    "33ffff33ffcc33ff9933ff6633ff3333ff0033ccff33cccc33cc9933cc6633cc3333cc003399ff3399cc339999339966"
    "3399333399003366ff3366cc336699336666336e333366003333ff3333cc33339933336633333b3333003300ff3300cc"
    "33009933006633003333000000ffcc00ff9900ff6600ff3300ccff00cccc00cc9900cc6600cc3300cc000099ff0099cc"
    "0099990099660099330099000066ff0066cc0066990066660066330066000033ff0033cc0033a1003366003333003300"
    "0000cc000099000066000033ee0000dd0000aa000090000077000055000044000022000011000000ee0000dd0000aa00"
    "0088000077000055000044000022000011000000ee0000dd0000aa000088000077000055000044000022000011222230"
    "ff9999ffccff99d4ff99d499ffff99f0f0f0a6c8f0c0dcc0c0c0c0008080800080000080808000008000800000000000"
)
WIN_SYSTEM_PALETTE: List[Tuple[int, int, int]] = [
    (int(_WIN_SYS_PAL_HEX[i : i + 2], 16), int(_WIN_SYS_PAL_HEX[i + 2 : i + 4], 16), int(_WIN_SYS_PAL_HEX[i + 4 : i + 6], 16))
    for i in range(0, len(_WIN_SYS_PAL_HEX), 6)
]


def _mac_system_palette() -> List[Tuple[int, int, int]]:
    pal: List[Tuple[int, int, int]] = []
    steps = (255, 204, 153, 102, 51, 0)
    for r in steps:
        for g in steps:
            for b in steps:
                pal.append((r, g, b))
    while len(pal) < 255:
        v = max(0, 255 - (len(pal) - 216) * 6)
        pal.append((v, v, v))
    pal.append((0, 0, 0))
    return pal[:256]


MAC_SYSTEM_PALETTE = _mac_system_palette()


def read_varint(buf: bytes, pos: int) -> Tuple[int, int]:
    val = 0
    while True:
        b = buf[pos]
        pos += 1
        val = (val << 7) | (b & 0x7F)
        if not (b & 0x80):
            return val, pos


def decode_packbits(src: bytes, expected_len: int) -> bytes:
    if len(src) == expected_len:
        return src
    out = bytearray()
    i = 0
    n_src = len(src)
    while i < n_src and len(out) < expected_len:
        ctrl = src[i]
        i += 1
        if ctrl >= 128:
            ctrl -= 256
        if ctrl >= 0:
            count = ctrl + 1
            out.extend(src[i : i + count])
            i += count
        elif ctrl != -128:
            count = 1 - ctrl
            if i < n_src:
                out.extend(bytes([src[i]]) * count)
            i += 1
    if len(out) < expected_len:
        out.extend(bytes(expected_len - len(out)))
    return bytes(out[:expected_len])


def encode_png_rgba(width: int, height: int, rgba: bytes) -> bytes:
    assert len(rgba) == width * height * 4
    stride = width * 4
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        raw.extend(rgba[y * stride : (y + 1) * stride])

    def chunk(tag: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(tag + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(bytes(raw), 6))
        + chunk(b"IEND", b"")
    )


def extract_xmed_text(raw: bytes) -> Optional[str]:
    """Extract UTF/MacRoman plain text from a Director 7 TextXtra XMED chunk."""
    marker = b"\x030002"
    idx = raw.find(marker)
    if idx < 0:
        return None
    zero = raw.find(b"\x00", idx + len(marker))
    if zero < 0 or zero + 2 >= len(raw):
        return None
    comma = raw.find(b",", zero + 1, zero + 16)
    if comma < 0:
        return None
    try:
        hex_len = int(raw[zero + 1 : comma].decode("ascii"), 16)
    except ValueError:
        return None
    start = comma + 1
    if start + hex_len > len(raw):
        return None
    return raw[start : start + hex_len].decode("mac_roman", errors="replace").replace("\r", "\n")


@dataclass
class ResourceEntry:
    rid: int
    offset: int
    comp_size: int
    uncomp_size: int
    comp_type: int
    tag: str


@dataclass
class BitmapInfo:
    member_num: int
    name: str
    width: int
    height: int
    reg_x: int
    reg_y: int
    bpp: int
    pitch: int
    palette_id: int
    bitd_rid: int


@dataclass
class RichTextInfo:
    member_num: int
    name: str
    text: str
    width: int
    height: int
    bpp: int
    fg_rgb: Tuple[int, int, int]
    rte2_rid: int


@dataclass
class SoundInfo:
    member_num: int
    name: str
    snd_rid: int
    comp_type: int
    comp_size: int
    uncomp_size: int
    cast_lib: int = 1

    @property
    def is_placeholder(self) -> bool:
        return self.uncomp_size == 0 and (self.comp_type == 0 or self.comp_size == 0)


@dataclass
class ScoreSprite:
    channel: int
    sprite_type: int
    ink: int
    fg: int
    bg: int
    member_num: int
    loc_h: int
    loc_v: int
    width: int
    height: int


@dataclass
class LevelWave:
    target_type: str
    difficulty: int


@dataclass
class LevelDef:
    activity_id: int
    title: str
    max_targets: int
    projectile_type: str
    time_limit_sec: int
    waves: List[LevelWave] = field(default_factory=list)


@dataclass
class ButtonDef:
    left: int
    top: int
    right: int
    bottom: int
    cast_name: str
    loc_h: int
    loc_v: int
    state: str
    event_code: str
    event_arg: int
    key_equiv: str


@dataclass
class ActivityDef:
    activity_id: int
    kind: str
    frame_label: str
    buttons: List[ButtonDef]
    title: str
    body_lines: List[str]


class DcrArchive:
    """Clean-room reader for Macromedia Director 6 & 7 Afterburner (.dcr) files."""

    def __init__(self, data: bytes):
        self.data = data
        self.sha256 = hashlib.sha256(data).hexdigest()
        self.size = len(data)
        self.little_endian = False
        self.dir_version = 0
        self.stage_width = 384
        self.stage_height = 264
        self.frame_rate = 15
        self.compression_types: List[Tuple[str, str]] = []
        self.entries: Dict[int, ResourceEntry] = {}
        self.fgei_start: int = 0
        self.ils_chunks: Dict[int, bytes] = {}
        self.member_to_cast: Dict[int, int] = {}
        self.key_map: Dict[Tuple[int, str], int] = {}
        self.member_names: Dict[int, str] = {}
        self.member_types: Dict[int, int] = {}
        self.name_to_member: Dict[str, int] = {}
        self.palettes: Dict[int, List[Tuple[int, int, int]]] = {}
        self.bitmaps: Dict[int, BitmapInfo] = {}
        self.richtexts: Dict[int, RichTextInfo] = {}
        self.xmed_texts: Dict[int, str] = {}
        self.embedded_gifs: Dict[int, bytes] = {}
        self.texts: Dict[int, str] = {}
        self.sounds: Dict[int, SoundInfo] = {}
        self.sound_name_to_key: Dict[str, int] = {}
        self.labels: Dict[str, int] = {}
        self.frame_sprites: Dict[int, List[ScoreSprite]] = {}
        self._parse()

    @classmethod
    def from_file(cls, path: str | Path) -> "DcrArchive":
        return cls(Path(path).read_bytes())

    def _rtag(self, buf: bytes, pos: int) -> str:
        t = buf[pos : pos + 4]
        return (t[::-1] if self.little_endian else t).decode("latin1")

    def _parse(self) -> None:
        if len(self.data) < 12:
            raise ValueError("File too small to be a Director DCR archive")
        magic = self.data[:4]
        if magic == b"RIFX":
            self.little_endian = False
        elif magic == b"XFIR":
            self.little_endian = True
        else:
            raise ValueError(f"Expected RIFX or XFIR Director archive, got {magic!r}")
        codec = self._rtag(self.data, 8)
        if codec != "FGDM":
            raise ValueError(f"Expected FGDM Afterburner movie, got {codec!r}")

        endian = "<" if self.little_endian else ">"
        pos = 12
        top_chunks: Dict[str, bytes] = {}
        while pos + 4 <= len(self.data):
            tag = self._rtag(self.data, pos)
            pos += 4
            clen, pos = read_varint(self.data, pos)
            if tag == "FGEI":
                self.fgei_start = pos
                break
            top_chunks[tag] = self.data[pos : pos + clen]
            pos += clen

        if "Fver" in top_chunks:
            fver = top_chunks["Fver"]
            p0 = 0
            ver, p0 = read_varint(fver, p0)
            if ver >= 0x401 and p0 < len(fver):
                _imap_ver, p0 = read_varint(fver, p0)
                self.dir_version, p0 = read_varint(fver, p0)

        if "Fcdr" in top_chunks:
            fcdr = zlib.decompress(top_chunks["Fcdr"])
            cnt = struct.unpack(endian + "H", fcdr[:2])[0]
            cpos = 2
            guids = []
            for _ in range(cnt):
                guids.append(fcdr[cpos : cpos + 16].hex())
                cpos += 16
            for g in guids:
                end = fcdr.index(b"\x00", cpos)
                desc = fcdr[cpos:end].decode("latin1", errors="replace")
                cpos = end + 1
                self.compression_types.append((g, desc))

        abmp_raw = top_chunks["ABMP"]
        p0 = 0
        _comp_type, p0 = read_varint(abmp_raw, p0)
        _uncomp_len, p0 = read_varint(abmp_raw, p0)
        abmp = zlib.decompress(abmp_raw[p0:])
        p0 = 0
        _u1, p0 = read_varint(abmp, p0)
        _u2, p0 = read_varint(abmp, p0)
        res_count, p0 = read_varint(abmp, p0)
        for _ in range(res_count):
            rid, p0 = read_varint(abmp, p0)
            offset, p0 = read_varint(abmp, p0)
            comp_sz, p0 = read_varint(abmp, p0)
            uncomp_sz, p0 = read_varint(abmp, p0)
            ctype, p0 = read_varint(abmp, p0)
            rtag = self._rtag(abmp, p0)
            p0 += 4
            self.entries[rid] = ResourceEntry(rid, offset, comp_sz, uncomp_sz, ctype, rtag)

        ils_ent = next((e for e in self.entries.values() if e.tag == "ILS "), None)
        if ils_ent is not None:
            raw_ils = self.data[self.fgei_start + ils_ent.offset : self.fgei_start + ils_ent.offset + ils_ent.comp_size]
            ils = zlib.decompress(raw_ils)
            p0 = 0
            while p0 < len(ils):
                rid, p0 = read_varint(ils, p0)
                usz = self.entries[rid].uncomp_size
                self.ils_chunks[rid] = ils[p0 : p0 + usz]
                p0 += usz

        self._parse_drcf()
        self._parse_key_and_casts()
        self._parse_labels()
        self._parse_score()

    def get_chunk(self, rid: int) -> bytes:
        ent = self.entries[rid]
        if ent.offset == 0xFFFFFFFF:
            return self.ils_chunks[rid]
        raw = self.data[self.fgei_start + ent.offset : self.fgei_start + ent.offset + ent.comp_size]
        if ent.comp_type == 0 and ent.comp_size != ent.uncomp_size:
            return zlib.decompress(raw)
        return raw

    def _find_first(self, tag: str) -> Optional[int]:
        for rid, ent in self.entries.items():
            if ent.tag == tag:
                return rid
        return None

    def _parse_drcf(self) -> None:
        rid = self._find_first("DRCF")
        if rid is None:
            return
        b = self.get_chunk(rid)
        if len(b) >= 56:
            _sz, _ver, top, left, bottom, right = struct.unpack(">HHhhhh", b[:12])
            self.stage_width = right - left
            self.stage_height = bottom - top
            self.frame_rate = struct.unpack(">H", b[54:56])[0]

    def _parse_key_and_casts(self) -> None:
        endian = "<" if self.little_endian else ">"
        key_rid = self._find_first("KEY*")
        cas_owners: Dict[int, int] = {}
        if key_rid is not None:
            kb = self.get_chunk(key_rid)
            entry_sz, _e2, _cap, used = struct.unpack(endian + "HHII", kb[:12])
            for i in range(used):
                off = 12 + i * entry_sz
                sec_id, cast_id = struct.unpack(endian + "II", kb[off : off + 8])
                tag = self._rtag(kb, off + 8)
                self.key_map[(cast_id, tag)] = sec_id
                if tag == "CAS*":
                    cas_owners[cast_id] = sec_id

        # Primary Internal cast is owner 1024 when present, else first CAS*
        all_cas = [rid for rid, ent in self.entries.items() if ent.tag == "CAS*"]
        if not all_cas:
            return
        primary_cas = cas_owners.get(1024, all_cas[0])
        secondary_casts = [r for r in all_cas if r != primary_cas]

        # Parse primary Internal cast (castLib 1)
        self._load_cast_table(primary_cas, cast_lib=1, primary=True)
        # Parse any extra internal casts (e.g. WBD4 castLib 2 "sounds")
        for idx, sec_cas in enumerate(secondary_casts, start=2):
            self._load_cast_table(sec_cas, cast_lib=idx, primary=False)

    def _load_cast_table(self, cas_rid: int, cast_lib: int, primary: bool) -> None:
        cb = self.get_chunk(cas_rid)
        for i in range(len(cb) // 4):
            crid = struct.unpack(">I", cb[i * 4 : i * 4 + 4])[0]
            if crid == 0 or crid not in self.entries:
                continue
            mnum = i + 1
            if primary:
                self.member_to_cast[mnum] = crid
            raw = self.get_chunk(crid)
            if len(raw) < 12:
                continue
            ctype, info_len, spec_len = struct.unpack(">III", raw[:12])
            info = raw[12 : 12 + info_len]
            spec = raw[12 + info_len : 12 + info_len + spec_len]
            name = self._parse_cast_name(info)

            if primary:
                self.member_types[mnum] = ctype
                self.member_names[mnum] = name
                if name and name.lower() not in self.name_to_member:
                    self.name_to_member[name.lower()] = mnum

            if ctype == 6:  # Sound (may live in primary OR secondary castLib!)
                snd_rid = self.key_map.get((crid, "snd "))
                if snd_rid is not None and snd_rid in self.entries:
                    ent = self.entries[snd_rid]
                    skey = mnum if primary else (cast_lib * 100000 + mnum)
                    self.sounds[skey] = SoundInfo(
                        member_num=mnum,
                        name=name,
                        snd_rid=snd_rid,
                        comp_type=ent.comp_type,
                        comp_size=ent.comp_size,
                        uncomp_size=ent.uncomp_size,
                        cast_lib=cast_lib,
                    )
                    if name and not self.sounds[skey].is_placeholder:
                        self.sound_name_to_key[name.lower()] = skey
                continue

            if not primary:
                continue

            if ctype == 4:  # CLUT
                clut_rid = self.key_map.get((crid, "CLUT"))
                if clut_rid is not None and clut_rid in self.entries:
                    clut_b = self.get_chunk(clut_rid)
                    pal: List[Tuple[int, int, int]] = []
                    for idx in range(len(clut_b) // 6):
                        r, g, b = struct.unpack(">HHH", clut_b[idx * 6 : idx * 6 + 6])
                        pal.append((r >> 8, g >> 8, b >> 8))
                    self.palettes[mnum] = pal
            elif ctype == 1:  # Bitmap
                bitd_rid = self.key_map.get((crid, "BITD"))
                if bitd_rid is not None and bitd_rid in self.entries and spec_len >= 22:
                    pitch_raw, top, left, bottom, right = struct.unpack(">Hhhhh", spec[:10])
                    reg_y, reg_x = struct.unpack(">hh", spec[18:22])
                    bpp = (spec[23] if spec_len >= 24 else 1)
                    if bpp == 0:
                        bpp = 1
                    pal_id = struct.unpack(">h", spec[26:28])[0] if spec_len >= 28 else 0
                    self.bitmaps[mnum] = BitmapInfo(
                        member_num=mnum,
                        name=name,
                        width=right - left,
                        height=bottom - top,
                        reg_x=reg_x - left,
                        reg_y=reg_y - top,
                        bpp=bpp,
                        pitch=pitch_raw & 0x7FFF,
                        palette_id=pal_id,
                        bitd_rid=bitd_rid,
                    )
            elif ctype == 3:  # Text field (STXT)
                stxt_rid = self.key_map.get((crid, "STXT"))
                if stxt_rid is not None and stxt_rid in self.entries:
                    sb = self.get_chunk(stxt_rid)
                    if len(sb) >= 12:
                        hdr_len, txt_len, _fmt_len = struct.unpack(">III", sb[:12])
                        if hdr_len + txt_len <= len(sb):
                            self.texts[mnum] = sb[hdr_len : hdr_len + txt_len].decode("mac_roman", errors="replace")
            elif ctype == 12:  # Director 6 RichText (RTE1 + RTE2)
                r1_rid = self.key_map.get((crid, "RTE1"))
                r2_rid = self.key_map.get((crid, "RTE2"))
                txt = self.get_chunk(r1_rid).decode("mac_roman", errors="replace") if (r1_rid and r1_rid in self.entries) else ""
                fg_rgb = (spec[25], spec[26], spec[27]) if spec_len >= 28 else (255, 255, 153)
                if r2_rid is not None and r2_rid in self.entries:
                    r2 = self.get_chunk(r2_rid)
                    if len(r2) >= 6:
                        w, h, bpp = struct.unpack(">HHH", r2[:6])
                        self.richtexts[mnum] = RichTextInfo(mnum, name, txt, w, h, bpp, fg_rgb, r2_rid)
            elif ctype == 15:  # Director 7 Xtra (TextXtra XMED or embedded GIF89a)
                xrid = self.key_map.get((crid, "XMED"))
                if xrid is not None and xrid in self.entries:
                    xb = self.get_chunk(xrid)
                    if xb.startswith(b"GIF87a") or xb.startswith(b"GIF89a"):
                        self.embedded_gifs[mnum] = xb
                    else:
                        extracted = extract_xmed_text(xb)
                        if extracted is not None:
                            self.xmed_texts[mnum] = extracted

    @staticmethod
    def _parse_cast_name(info: bytes) -> str:
        if len(info) < 20:
            return ""
        data_off = struct.unpack(">I", info[:4])[0]
        if data_off + 2 > len(info):
            return ""
        cnt = struct.unpack(">H", info[data_off : data_off + 2])[0]
        if cnt < 2 or data_off + 2 + (cnt + 1) * 4 > len(info):
            return ""
        offs = [struct.unpack(">I", info[data_off + 2 + j * 4 : data_off + 6 + j * 4])[0] for j in range(cnt + 1)]
        base_off = data_off + 2 + (cnt + 1) * 4
        if offs[2] > offs[1] and base_off + offs[2] <= len(info):
            raw = info[base_off + offs[1] : base_off + offs[2]]
            if raw:
                return raw[1 : 1 + raw[0]].decode("mac_roman", errors="replace")
        return ""

    def _parse_labels(self) -> None:
        rid = self._find_first("VWLB")
        if rid is None:
            return
        b = self.get_chunk(rid)
        cnt = struct.unpack(">H", b[:2])[0]
        p_tbl = 2
        p_str = 2 + (cnt + 1) * 4
        recs = [struct.unpack(">HH", b[p_tbl + i * 4 : p_tbl + (i + 1) * 4]) for i in range(cnt + 1)]
        for i in range(cnt):
            frame, soff = recs[i]
            _, eoff = recs[i + 1]
            self.labels[b[p_str + soff : p_str + eoff].decode("latin1", errors="replace")] = frame

    def _parse_score(self) -> None:
        rid = self._find_first("VWSC")
        if rid is None:
            return
        vwsc = self.get_chunk(rid)
        if len(vwsc) < 20:
            return
        labeled_frames = set(self.labels.values())
        # Director 5 VWSC stores frames directly starting at offset 20 (framesVersion == 7)
        d5_hdr_sz = struct.unpack(">I", vwsc[4:8])[0]
        d5_fver = struct.unpack(">H", vwsc[12:14])[0]
        if d5_hdr_sz == 20 and d5_fver == 7:
            _sz, s0_hdr_sz, _fc, _fver, rec_sz, num_chans = struct.unpack(">IIIHHH", vwsc[:18])
            s0 = vwsc
            first_ch = 2
            d5_layout = True
        else:
            if len(vwsc) < 24:
                return
            _total_sz, _hdr_type, _off_off, ent_cnt, _ec1, _eds = struct.unpack(">IiIIII", vwsc[:24])
            offs = [struct.unpack(">I", vwsc[24 + i * 4 : 28 + i * 4])[0] for i in range(ent_cnt + 1)]
            data_base = 24 + (ent_cnt + 1) * 4
            s0 = vwsc[data_base + offs[0] : data_base + offs[1]]
            if len(s0) < 18:
                return
            _actual_sz, s0_hdr_sz, _fc, _fver, rec_sz, num_chans = struct.unpack(">IIIHHH", s0[:18])
            first_ch = 6
            d5_layout = False

        buf = bytearray(rec_sz * (num_chans + 12))
        p1 = s0_hdr_sz
        fnum = 0
        while p1 + 2 <= len(s0):
            flen = struct.unpack(">H", s0[p1 : p1 + 2])[0]
            if flen == 0:
                break
            fend = p1 + flen
            p1 += 2
            fnum += 1
            while p1 + 4 <= fend:
                dlen, doff = struct.unpack(">HH", s0[p1 : p1 + 4])
                p1 += 4
                if doff + dlen <= len(buf):
                    buf[doff : doff + dlen] = s0[p1 : p1 + dlen]
                p1 += dlen
            p1 = fend
            if fnum in labeled_frames:
                sprites: List[ScoreSprite] = []
                for ch in range(first_ch, num_chans):
                    rec = buf[ch * rec_sz : (ch + 1) * rec_sz]
                    if not any(rec):
                        continue
                    if d5_layout:
                        stype, ink = rec[0], rec[1] & 0x3F
                        _clib, mnum = struct.unpack(">HH", rec[2:6])
                        fg, bg = rec[10], rec[11]
                        loc_v, loc_h, h, w = struct.unpack(">hhHH", rec[12:20])
                        if mnum != 0:
                            sprites.append(ScoreSprite(ch - 1, stype, ink, fg, bg, mnum, loc_h, loc_v, w, h))
                    else:
                        stype, ink, fg, bg, _clib, mnum, _u8, _u10, loc_v, loc_h, h, w = struct.unpack(
                            ">BBBBHHHHhhHH", rec[:20]
                        )
                        if mnum != 0:
                            sprites.append(ScoreSprite(ch - 5, stype, ink & 0x3F, fg, bg, mnum, loc_h, loc_v, w, h))
                self.frame_sprites[fnum] = sprites

    def decode_bitmap_rgba(self, member_num: int, transparent_bg: bool = False) -> Tuple[int, int, bytes]:
        info = self.bitmaps[member_num]
        raw = decode_packbits(self.get_chunk(info.bitd_rid), info.pitch * info.height)
        w, h = info.width, info.height
        rgba = bytearray(w * h * 4)

        if info.bpp == 8:
            default_pal = WIN_SYSTEM_PALETTE if info.palette_id in (-101, -102) else MAC_SYSTEM_PALETTE
            pal = self.palettes.get(info.palette_id, default_pal)
            for y in range(h):
                row_off = y * info.pitch
                dst_off = y * w * 4
                for x in range(w):
                    idx = raw[row_off + x]
                    r, g, b = pal[idx] if idx < len(pal) else (0, 0, 0)
                    a = 0 if (transparent_bg and idx == 0) else 255
                    rgba[dst_off + x * 4 : dst_off + x * 4 + 4] = bytes((r, g, b, a))
        elif info.bpp == 16:
            half = info.pitch // 2
            for y in range(h):
                row = raw[y * info.pitch : (y + 1) * info.pitch]
                dst_off = y * w * 4
                for x in range(w):
                    px = ((row[x] << 8) | row[half + x]) & 0x7FFF
                    r = ((px >> 10) & 0x1F) * 255 // 31
                    g = ((px >> 5) & 0x1F) * 255 // 31
                    b = (px & 0x1F) * 255 // 31
                    a = 0 if (transparent_bg and px == 0x7FFF) else 255
                    rgba[dst_off + x * 4 : dst_off + x * 4 + 4] = bytes((r, g, b, a))
        elif info.bpp == 32:
            q = info.pitch // 4
            for y in range(h):
                row = raw[y * info.pitch : (y + 1) * info.pitch]
                dst_off = y * w * 4
                for x in range(w):
                    r = row[q + x]
                    g = row[2 * q + x]
                    b = row[3 * q + x]
                    a = 0 if (transparent_bg and r == 255 and g == 255 and b == 255) else 255
                    rgba[dst_off + x * 4 : dst_off + x * 4 + 4] = bytes((r, g, b, a))
        elif info.bpp == 1:
            for y in range(h):
                row_off = y * info.pitch
                dst_off = y * w * 4
                for x in range(w):
                    bit = (raw[row_off + (x >> 3)] >> (7 - (x & 7))) & 1
                    if bit:
                        rgba[dst_off + x * 4 : dst_off + x * 4 + 4] = b"\x00\x00\x00\xff"
                    else:
                        a = 0 if transparent_bg else 255
                        rgba[dst_off + x * 4 : dst_off + x * 4 + 4] = bytes((255, 255, 255, a))
        else:
            raise ValueError(f"Unsupported bitmap depth {info.bpp} for member #{member_num}")

        return w, h, bytes(rgba)

    def decode_richtext_rgba(self, member_num: int, fg_override: Optional[Tuple[int, int, int]] = None) -> Tuple[int, int, bytes]:
        rt = self.richtexts[member_num]
        r2 = self.get_chunk(rt.rte2_rid)
        w, h, _bpp = struct.unpack(">HHH", r2[:6])
        fr, fg, fb = fg_override if fg_override is not None else rt.fg_rgb
        rgba = bytearray(w * h * 4)
        pos = 6
        for y in range(h):
            x = 0
            while pos + 2 <= len(r2):
                val = r2[pos]
                cnt = r2[pos + 1]
                pos += 2
                if val == 0 and cnt == 0:
                    break
                alpha = min(255, val * 17)
                if alpha > 0:
                    for _ in range(cnt):
                        if x < w:
                            off = (y * w + x) * 4
                            rgba[off : off + 4] = bytes((fr, fg, fb, alpha))
                        x += 1
                else:
                    x += cnt
        return w, h, bytes(rgba)

    def extract_sound_audio(self, sound_key: int) -> Tuple[str, bytes]:
        sinfo = self.sounds[sound_key]
        raw = self.get_chunk(sinfo.snd_rid)
        if not raw:
            return "mp3", b""
        if sinfo.comp_type == 1:
            for i in range(min(128, len(raw) - 1)):
                if raw[i] == 0xFF and (raw[i + 1] & 0xE0) == 0xE0:
                    return "mp3", raw[i:]
            return "mp3", raw
        # Director 5 Macintosh snd Format 2 PCM -> standard RIFF WAV
        if len(raw) >= 36 and struct.unpack(">H", raw[:2])[0] == 2:
            p2 = struct.unpack(">I", raw[10:14])[0]
            if p2 + 22 <= len(raw):
                _sptr, nch_or_len, srate_fix, _ls, _le, enc, _bf = struct.unpack(">IIIIIBB", raw[p2 : p2 + 22])
                srate = (srate_fix >> 16) or 22050
                if enc == 0xFF and p2 + 64 <= len(raw):
                    nch = max(1, min(2, nch_or_len))
                    num_frames = struct.unpack(">I", raw[p2 + 22 : p2 + 26])[0]
                    bits = struct.unpack(">H", raw[p2 + 48 : p2 + 50])[0] or 8
                    pcm = raw[p2 + 64 : p2 + 64 + num_frames * nch * (bits // 8)]
                else:
                    nch, bits = 1, 8
                    pcm = raw[p2 + 22 : p2 + 22 + nch_or_len]
                if bits == 16:
                    # Convert big-endian 16-bit signed PCM to little-endian for WAV
                    swapped = bytearray(len(pcm))
                    swapped[0::2] = pcm[1::2]
                    swapped[1::2] = pcm[0::2]
                    pcm = bytes(swapped)
                byte_rate = srate * nch * (bits // 8)
                block_align = nch * (bits // 8)
                wav_hdr = struct.pack(
                    "<4sI4s4sIHHIIHH4sI",
                    b"RIFF", 36 + len(pcm), b"WAVE",
                    b"fmt ", 16, 1, nch, srate, byte_rate, block_align, bits,
                    b"data", len(pcm),
                )
                return "wav", wav_hdr + pcm
        for i in range(min(128, len(raw) - 1)):
            if raw[i] == 0xFF and (raw[i + 1] & 0xE0) == 0xE0:
                return "mp3", raw[i:]
        return "bin", raw

    def extract_sound_mp3(self, sound_key: int) -> bytes:
        return self.extract_sound_audio(sound_key)[1]

    def detect_game_id(self) -> str:
        if self.sha256 in KNOWN_HASHES:
            return KNOWN_HASHES[self.sha256][0]
        if 1 <= self.dir_version <= 1220 or "bg-build.pict" in self.name_to_member:
            return "wbd1"
        if self.stage_width >= 500 or "main activity db bonus round version" in self.name_to_member:
            return "wbd4"
        if "newgame button1" in self.name_to_member and "lbndplane1" not in self.name_to_member:
            return "wbd2"
        return "wbd3"

    def parse_activity_db(self) -> Tuple[Dict[int, ActivityDef], List[LevelDef]]:
        for candidate in ("main activity db bonus round version", "main activity db", "main activity db no bonus version"):
            mnum = self.name_to_member.get(candidate)
            if mnum is not None and mnum in self.texts:
                return parse_main_activity_db(self.texts[mnum])
        raise ValueError("Main Activity DB STXT cast member not found")

    def composite_frame_rgba(self, frame_label: str) -> bytes:
        if frame_label not in self.labels:
            raise KeyError(f"Unknown frame label {frame_label!r}")
        fnum = self.labels[frame_label]
        w, h = self.stage_width, self.stage_height
        canvas = bytearray(w * h * 4)
        for i in range(0, len(canvas), 4):
            canvas[i : i + 4] = b"\x00\x00\x00\xff"

        for sp in self.frame_sprites.get(fnum, []):
            if sp.loc_h < -500 or sp.loc_v < -500:
                continue
            transparent = sp.ink in (8, 36)
            if sp.member_num in self.bitmaps:
                bm = self.bitmaps[sp.member_num]
                sw, sh, src = self.decode_bitmap_rgba(sp.member_num, transparent_bg=transparent)
                x0 = sp.loc_h - bm.reg_x
                y0 = sp.loc_v - bm.reg_y
            elif sp.member_num in self.richtexts:
                sw, sh, src = self.decode_richtext_rgba(sp.member_num)
                x0 = sp.loc_h
                y0 = sp.loc_v
            else:
                continue
            _alpha_blit(canvas, w, h, src, sw, sh, x0, y0)
        return bytes(canvas)


def _alpha_blit(dst: bytearray, dw: int, dh: int, src: bytes, sw: int, sh: int, x0: int, y0: int) -> None:
    for sy in range(sh):
        dy = y0 + sy
        if dy < 0 or dy >= dh:
            continue
        for sx in range(sw):
            dx = x0 + sx
            if dx < 0 or dx >= dw:
                continue
            soff = (sy * sw + sx) * 4
            sa = src[soff + 3]
            if sa == 0:
                continue
            doff = (dy * dw + dx) * 4
            if sa == 255:
                dst[doff : doff + 4] = src[soff : soff + 4]
            else:
                inv = 255 - sa
                dst[doff] = (src[soff] * sa + dst[doff] * inv) // 255
                dst[doff + 1] = (src[soff + 1] * sa + dst[doff + 1] * inv) // 255
                dst[doff + 2] = (src[soff + 2] * sa + dst[doff + 2] * inv) // 255
                dst[doff + 3] = 255


def parse_main_activity_db(raw_text: str) -> Tuple[Dict[int, ActivityDef], List[LevelDef]]:
    lines = [ln.strip() for ln in raw_text.replace("\r\n", "\n").replace("\r", "\n").split("\n")]
    idx = 0
    while idx < len(lines) and not lines[idx].startswith("~"):
        idx += 1

    activities: Dict[int, ActivityDef] = {}
    levels: List[LevelDef] = []

    while idx < len(lines):
        if lines[idx].startswith("^"):
            break
        if not lines[idx].startswith("~"):
            idx += 1
            continue
        idx += 1
        if idx >= len(lines):
            break
        header_parts = [p.strip() for p in lines[idx].split(",")]
        act_id = int(header_parts[0])
        kind = header_parts[1].lstrip("#").upper()
        idx += 1

        spec_lines: List[str] = []
        while idx < len(lines) and not lines[idx].upper().startswith("#BUTTON"):
            spec_lines.append(lines[idx])
            idx += 1
        frame_label = spec_lines[0] if spec_lines else ""

        buttons: List[ButtonDef] = []
        while idx < len(lines) and lines[idx].upper().startswith("#BUTTON"):
            parts = [p.strip() for p in lines[idx].split(",")]
            if len(parts) >= 13:
                buttons.append(
                    ButtonDef(
                        left=int(parts[2]),
                        top=int(parts[3]),
                        right=int(parts[4]),
                        bottom=int(parts[5]),
                        cast_name=parts[6],
                        loc_h=int(parts[7]),
                        loc_v=int(parts[8]),
                        state=parts[9].lstrip("#").upper(),
                        event_code=parts[10].lstrip("#"),
                        event_arg=int(parts[11]) if re.fullmatch(r"-?\d+", parts[11]) else 0,
                        key_equiv=parts[12].lstrip("#").upper(),
                    )
                )
            idx += 1

        title = lines[idx] if idx < len(lines) else ""
        idx += 1

        body: List[str] = []
        while idx < len(lines) and not lines[idx].startswith("~") and not lines[idx].startswith("^"):
            if lines[idx]:
                body.append(lines[idx])
            idx += 1

        act = ActivityDef(act_id, kind, frame_label, buttons, title, body)
        if act_id not in activities:
            activities[act_id] = act

        if kind == "ROOFBOMBER" and body:
            meta = [p.strip() for p in body[0].split(",")]
            waves: List[LevelWave] = []
            for wline in body[1:]:
                wp = [p.strip() for p in wline.split(",")]
                if len(wp) >= 2:
                    waves.append(LevelWave(wp[0].lstrip("#"), int(wp[1])))
            levels.append(
                LevelDef(
                    activity_id=act_id,
                    title=title,
                    max_targets=int(meta[0]),
                    projectile_type=meta[1].lstrip("#").upper(),
                    time_limit_sec=int(meta[2]),
                    waves=waves,
                )
            )

    return activities, levels


def identify(data: bytes) -> dict:
    """Compare fingerprints without parsing or executing a Director movie."""
    sha256 = hashlib.sha256(data).hexdigest()
    # CDX records use base32 SHA-1. This is a historical index key only.
    digest = base64.b32encode(hashlib.sha1(data, usedforsecurity=False).digest()).decode("ascii")
    known = KNOWN_HASHES.get(sha256)
    return {
        "size_bytes": len(data),
        "sha256": sha256,
        "sha1_base32_wayback": digest,
        "verified_game": known[0] if known and known[1] == len(data) else None,
    }


def hd_catalog(arc: DcrArchive) -> dict:
    """Names and native geometry only. Secondary cast libraries use the player's full sound key."""
    textures = {}
    for kind, members in (("bitmap", arc.bitmaps), ("label", arc.richtexts), ("gif", arc.embedded_gifs)):
        for key, info in sorted(members.items()):
            w, h = struct.unpack_from("<HH", info, 6) if kind == "gif" else (info.width, info.height)
            if w > 0 and h > 0:
                item = dict(name=arc.member_names.get(key, ""), kind=kind, width=w, height=h)
                if kind == "bitmap":
                    item.update(reg_x=info.reg_x, reg_y=info.reg_y)
                textures[f"textures/{key}.png"] = item
    sounds = {f"sounds/{key}.wav": dict(name=spec.name, cast=spec.cast_lib, member=spec.member_num)
              for key, spec in sorted(arc.sounds.items()) if not spec.is_placeholder}
    return {"movie.sha256": arc.sha256, "textures": textures, "sounds": sounds}


def make_hd_pack(arc: DcrArchive, folder: Path, output: Path) -> int:
    """Bundle only numbered user replacements. The player checks actual decodes and sample counts."""
    catalog = hd_catalog(arc)
    files = {}
    pixels = 0
    total = 0
    if output.exists():
        raise FileExistsError(f"Choose a new ZIP filename. {output} already exists.")
    for kind in ("textures", "sounds"):
        source = folder / kind
        if not source.exists():
            continue
        if not source.is_dir() or source.resolve().parent != folder.resolve() or source.is_symlink():
            raise ValueError(f"Expected a local {kind} folder")
        for path in sorted(source.iterdir()):
            if path.is_symlink() or not path.is_file() or path.resolve().parent != source.resolve():
                raise ValueError(f"Expected a regular file in {kind}")
            name = f"{kind}/{path.name}"
            key = name.removesuffix("-opaque.png") + ".png" if name.endswith("-opaque.png") else name
            spec = catalog[kind].get(key)
            if not spec or (key != name and spec["kind"] != "bitmap"):
                raise ValueError(f"Unknown replacement {name}. Check hd-catalog for this movie.")
            size = path.stat().st_size
            total += size
            if not 0 < size <= 8 * 1024**2 or total > 24 * 1024**2 or len(files) >= 1023:
                raise ValueError(f"Pack size or entry limit exceeded at {name}")
            with path.open("rb") as stream:
                data = stream.read(size + 1)
            if len(data) != size:
                raise ValueError(f"Source changed during packing at {name}")
            if kind == "textures":
                if not data.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR") or len(data) < 45:
                    raise ValueError(f"Invalid PNG header in {name}")
                w, h = struct.unpack_from(">II", data, 16)
                pixels += w * h
                if (max(w, h) > 4096 or w * h > 4194304 or pixels > 67108864 or
                        not any((w, h) == (s * spec["width"], s * spec["height"]) for s in (2, 3, 4))):
                    raise ValueError(f"Invalid HD texture dimensions for {name}")
            else:
                try:
                    with wave.open(io.BytesIO(data), "rb") as wav:
                        channels = wav.getnchannels()
                        frames = wav.getnframes()
                        valid = (size <= 4 * 1024**2 + 65536 and struct.unpack_from("<I", data, 4)[0] == size - 8
                                 and wav.getframerate() == 48000 and wav.getsampwidth() == 2 and channels in (1, 2)
                                 and 0 < frames * channels * 2 <= 4 * 1024**2
                                 and len(wav.readframes(frames)) == frames * channels * 2)
                except (EOFError, wave.Error, struct.error):
                    valid = False
                if not valid:
                    raise ValueError(f"Expected a 48 kHz 16-bit PCM WAV for {name}")
            files[name] = data
    if not files:
        raise ValueError("Add numbered artwork to textures/ or 48 kHz WAVs to sounds/ first.")
    marker = folder / "movie.sha256"
    if marker.is_symlink() or (marker.exists() and (not marker.is_file() or marker.stat().st_size > 68 or
                                                   marker.read_bytes().strip() != arc.sha256.encode("ascii"))):
        raise ValueError("The existing marker belongs to a different movie.")
    # ZipInfo fixes timestamps, so packaging the same files twice yields the same archive.
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as pack:
        pack.writestr(zipfile.ZipInfo("movie.sha256"), arc.sha256)
        for name, data in files.items():
            pack.writestr(zipfile.ZipInfo(name), data, compress_type=zipfile.ZIP_DEFLATED)
    if buffer.tell() > 24 * 1024**2:
        raise ValueError("Compressed pack exceeds 24 MiB.")
    with output.open("xb") as stream:
        stream.write(buffer.getbuffer())
    return len(files)


def cmd_inspect(dcr_path: str) -> int:
    arc = DcrArchive.from_file(dcr_path)
    activities, levels = arc.parse_activity_db()
    known = KNOWN_HASHES.get(arc.sha256)
    summary = {
        "file": str(dcr_path),
        "detected_game": arc.detect_game_id(),
        "size_bytes": arc.size,
        "sha256": arc.sha256,
        "matches_known_retail": known is not None and known[1] == arc.size,
        "endian": "little (XFIR)" if arc.little_endian else "big (RIFX)",
        "director_version": arc.dir_version,
        "stage": f"{arc.stage_width}x{arc.stage_height}",
        "frame_rate_fps": arc.frame_rate,
        "abmp_resources": len(arc.entries),
        "bitmaps": len(arc.bitmaps),
        "palettes": len(arc.palettes),
        "richtexts_rte2": len(arc.richtexts),
        "xmed_texts": len(arc.xmed_texts),
        "embedded_gifs": len(arc.embedded_gifs),
        "text_fields": len(arc.texts),
        "sounds": len(arc.sounds),
        "frame_labels": len(arc.labels),
        "activities": len(activities),
        "levels": [
            {
                "level": i + 1,
                "activity_id": lv.activity_id,
                "ammo_type": lv.projectile_type,
                "max_targets": lv.max_targets,
                "time_limit_sec": lv.time_limit_sec,
                "waves": len(lv.waves),
            }
            for i, lv in enumerate(levels)
        ],
    }
    print(json.dumps(summary, indent=2))
    return 0


def cmd_verify(dcr_path: str) -> int:
    arc = DcrArchive.from_file(dcr_path)
    game = arc.detect_game_id()
    errors: List[str] = []
    known = KNOWN_HASHES.get(arc.sha256)
    if known is None:
        errors.append(f"Unrecognized SHA-256: {arc.sha256}")

    bm_ok = 0
    for mnum in sorted(arc.bitmaps):
        w, h, rgba = arc.decode_bitmap_rgba(mnum, transparent_bg=True)
        if w <= 0 or h <= 0 or len(rgba) != w * h * 4:
            errors.append(f"Bitmap #{mnum} invalid dimensions {w}x{h}")
        bm_ok += 1

    rt_ok = 0
    for mnum in sorted(arc.richtexts):
        w, h, rgba = arc.decode_richtext_rgba(mnum)
        if len(rgba) != w * h * 4:
            errors.append(f"RichText #{mnum} invalid dimensions {w}x{h}")
        rt_ok += 1

    snd_ok = 0
    for skey in sorted(arc.sounds):
        if arc.sounds[skey].is_placeholder:
            continue
        fmt, audio = arc.extract_sound_audio(skey)
        if fmt == "mp3":
            if len(audio) < 4 or audio[0] != 0xFF or (audio[1] & 0xE0) != 0xE0:
                errors.append(f"Sound #{skey} ({arc.sounds[skey].name!r}) missing MPEG sync header")
        elif fmt == "wav":
            if len(audio) <= 44 or audio[:4] != b"RIFF" or audio[8:12] != b"WAVE":
                errors.append(f"Sound #{skey} ({arc.sounds[skey].name!r}) invalid RIFF WAVE")
        else:
            errors.append(f"Sound #{skey} ({arc.sounds[skey].name!r}) unsupported audio format {fmt!r}")
        snd_ok += 1

    activities, levels = arc.parse_activity_db()
    expected_levels = {"wbd1": 5, "wbd2": 5, "wbd3": 10, "wbd4": 6}.get(game, 1)
    if len(levels) != expected_levels:
        errors.append(f"Expected {expected_levels} levels for {game}, got {len(levels)}")

    print(
        f"Checked {game.upper()} ({dcr_path}): bitmaps={bm_ok}, rte2={rt_ok}, "
        f"xmed_texts={len(arc.xmed_texts)}, gifs={len(arc.embedded_gifs)}, "
        f"sounds={snd_ok}, activities={len(activities)}, levels={len(levels)}"
    )
    if errors:
        for e in errors:
            print("ERROR:", e, file=sys.stderr)
        return 1
    print("ALL CHECKS PASSED")
    return 0


def cmd_extract(dcr_path: str, out_dir: str, render_frames: bool = False) -> int:
    arc = DcrArchive.from_file(dcr_path)
    out = Path(out_dir)
    (out / "bitmaps").mkdir(parents=True, exist_ok=True)
    (out / "richtext").mkdir(parents=True, exist_ok=True)
    (out / "sounds").mkdir(parents=True, exist_ok=True)
    if arc.embedded_gifs:
        (out / "gifs").mkdir(parents=True, exist_ok=True)

    for mnum, info in sorted(arc.bitmaps.items()):
        w, h, rgba = arc.decode_bitmap_rgba(mnum, transparent_bg=(info.name.lower() != "background"))
        safe = re.sub(r"[^a-zA-Z0-9._-]+", "_", info.name).strip("_") or "unnamed"
        (out / "bitmaps" / f"{mnum:03d}_{safe}.png").write_bytes(encode_png_rgba(w, h, rgba))

    for mnum, info in sorted(arc.richtexts.items()):
        w, h, rgba = arc.decode_richtext_rgba(mnum)
        if w > 0 and h > 0:
            (out / "richtext" / f"{mnum:03d}.png").write_bytes(encode_png_rgba(w, h, rgba))

    for mnum, gbytes in sorted(arc.embedded_gifs.items()):
        (out / "gifs" / f"{mnum:03d}.gif").write_bytes(gbytes)

    for skey, info in sorted(arc.sounds.items()):
        if info.is_placeholder:
            continue
        fmt, audio = arc.extract_sound_audio(skey)
        safe = re.sub(r"[^a-zA-Z0-9._-]+", "_", info.name).strip("_") or "sound"
        (out / "sounds" / f"{info.member_num:03d}_{safe}.{fmt}").write_bytes(audio)

    if render_frames:
        (out / "frames").mkdir(parents=True, exist_ok=True)
        for lbl in ("SplashScreen", "SplashFull", "StartScreen", "RoofBomber1", "RoofTally", "GameOver", "Rules0", "Rules1"):
            if lbl in arc.labels:
                rgba = arc.composite_frame_rgba(lbl)
                (out / "frames" / f"{lbl}.png").write_bytes(encode_png_rgba(arc.stage_width, arc.stage_height, rgba))

    print(
        f"Extracted {len(arc.bitmaps)} bitmaps, {len(arc.richtexts)} richtexts, "
        f"{len(arc.embedded_gifs)} GIFs, {len(arc.sounds)} MP3 sounds to {out}"
    )
    return 0


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="OpenWaterballoonDrop Director 5/6/7 (.dcr) tool")
    sub = parser.add_subparsers(dest="cmd", required=True)
    p_id = sub.add_parser("identify", help="Match local files against known editions of all four games")
    p_id.add_argument("dcr")
    p_ins = sub.add_parser("inspect", help="Print a JSON summary of a Waterballoon Drop .dcr file")
    p_ins.add_argument("dcr")
    p_cat = sub.add_parser("hd-catalog", help="List replacement names and native dimensions as JSON")
    p_cat.add_argument("dcr")
    p_pack = sub.add_parser("hd-pack", help="Build a new optional ZIP from your textures/ and sounds/ folders")
    p_pack.add_argument("dcr")
    p_pack.add_argument("folder", type=Path)
    p_pack.add_argument("output", type=Path)
    p_ver = sub.add_parser("verify", help="Verify hash and decode bitmaps, text, WAV and MP3 sounds")
    p_ver.add_argument("dcr")
    p_ext = sub.add_parser("extract", help="Extract decoded PNGs, GIFs, WAVs and MP3s outside Git")
    p_ext.add_argument("dcr")
    p_ext.add_argument("out_dir")
    p_ext.add_argument("--render-frames", action="store_true", help="Also composite key stage screens to PNG")

    args = parser.parse_args(argv)
    if args.cmd == "identify":
        print(json.dumps(identify(Path(args.dcr).read_bytes()), indent=2))
        return 0
    if args.cmd == "inspect":
        return cmd_inspect(args.dcr)
    if args.cmd == "hd-catalog":
        print(json.dumps(hd_catalog(DcrArchive.from_file(args.dcr)), indent=2))
        return 0
    if args.cmd == "hd-pack":
        try:
            count = make_hd_pack(DcrArchive.from_file(args.dcr), args.folder, args.output)
        except (OSError, ValueError) as e:
            parser.error(str(e))
        print(f"Packed {count} replacements in {args.output}")
        return 0
    if args.cmd == "verify":
        return cmd_verify(args.dcr)
    if args.cmd == "extract":
        return cmd_extract(args.dcr, args.out_dir, render_frames=args.render_frames)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())

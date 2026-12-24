package com.openwbd3.core.dcr

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.zip.Inflater

data class ResourceEntry(
    val rid: Int,
    val offset: Long,
    val compSize: Int,
    val uncompSize: Int,
    val compType: Int,
    val tag: String,
)

data class BitmapInfo(
    val memberNum: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val regX: Int,
    val regY: Int,
    val bpp: Int,
    val pitch: Int,
    val paletteId: Int,
    val bitdRid: Int,
)

data class RichTextInfo(
    val memberNum: Int,
    val name: String,
    val text: String,
    val width: Int,
    val height: Int,
    val bpp: Int,
    val fgRgb: Int,
    val rte2Rid: Int,
)

data class SoundInfo(
    val memberNum: Int,
    val name: String,
    val sndRid: Int,
    val compType: Int,
    val compSize: Int,
    val uncompSize: Int,
)

data class ScoreSprite(
    val channel: Int,
    val spriteType: Int,
    val ink: Int,
    val fg: Int,
    val bg: Int,
    val memberNum: Int,
    val locH: Int,
    val locV: Int,
    val width: Int,
    val height: Int,
)

data class DecodedImage(
    val width: Int,
    val height: Int,
    val argb: IntArray,
)

/**
 * Clean-room Macromedia Director 6 Afterburner (.dcr) archive parser.
 * Zero Android dependencies so the entire parser and asset decoder are unit-tested on JVM.
 */
class DcrArchive(private val data: ByteArray) {
    val size: Int = data.size
    val sha256: String = computeSha256(data)

    var dirVersion: Int = 0
        private set
    var stageWidth: Int = 384
        private set
    var stageHeight: Int = 264
        private set
    var frameRate: Int = 15
        private set

    val entries: Map<Int, ResourceEntry> get() = _entries
    val memberToCast: Map<Int, Int> get() = _memberToCast
    val memberNames: Map<Int, String> get() = _memberNames
    val memberTypes: Map<Int, Int> get() = _memberTypes
    val nameToMember: Map<String, Int> get() = _nameToMember
    val palettes: Map<Int, IntArray> get() = _palettes
    val bitmaps: Map<Int, BitmapInfo> get() = _bitmaps
    val richTexts: Map<Int, RichTextInfo> get() = _richTexts
    val texts: Map<Int, String> get() = _texts
    val sounds: Map<Int, SoundInfo> get() = _sounds
    val labels: Map<String, Int> get() = _labels
    val frameSprites: Map<Int, List<ScoreSprite>> get() = _frameSprites

    private var fgeiStart: Int = 0
    private val _entries = LinkedHashMap<Int, ResourceEntry>()
    private val ilsChunks = HashMap<Int, ByteArray>()
    private val keyMap = HashMap<Pair<Int, String>, Int>()
    private val _memberToCast = LinkedHashMap<Int, Int>()
    private val _memberNames = HashMap<Int, String>()
    private val _memberTypes = HashMap<Int, Int>()
    private val _nameToMember = HashMap<String, Int>()
    private val _palettes = HashMap<Int, IntArray>()
    private val _bitmaps = LinkedHashMap<Int, BitmapInfo>()
    private val _richTexts = LinkedHashMap<Int, RichTextInfo>()
    private val _texts = LinkedHashMap<Int, String>()
    private val _sounds = LinkedHashMap<Int, SoundInfo>()
    private val _labels = LinkedHashMap<String, Int>()
    private val _frameSprites = HashMap<Int, List<ScoreSprite>>()

    init {
        parse()
    }

    fun memberNumberByName(name: String): Int? = _nameToMember[name.lowercase()]

    fun getChunk(rid: Int): ByteArray {
        val ent = _entries[rid] ?: error("Missing resource id $rid")
        if (ent.offset == 0xFFFFFFFFL) {
            return ilsChunks[rid] ?: error("Missing ILS chunk $rid")
        }
        val start = fgeiStart + ent.offset.toInt()
        val raw = data.copyOfRange(start, start + ent.compSize)
        return if (ent.compType == 0 && ent.compSize != ent.uncompSize) {
            zlibInflate(raw)
        } else {
            raw
        }
    }

    fun decodeBitmapArgb(memberNum: Int, transparentBg: Boolean): DecodedImage {
        val info = _bitmaps[memberNum] ?: error("Bitmap member #$memberNum not found")
        val raw = decodePackBits(getChunk(info.bitdRid), info.pitch * info.height)
        val w = info.width
        val h = info.height
        val out = IntArray(w * h)

        when (info.bpp) {
            8 -> {
                val pal = _palettes[info.paletteId] ?: MAC_SYSTEM_PALETTE
                for (y in 0 until h) {
                    val rowOff = y * info.pitch
                    val dstRow = y * w
                    for (x in 0 until w) {
                        val idx = raw[rowOff + x].toInt() and 0xFF
                        val rgb = if (idx < pal.size) pal[idx] else 0
                        out[dstRow + x] = if (transparentBg && idx == 0) {
                            rgb and 0x00FFFFFF
                        } else {
                            (0xFF shl 24) or (rgb and 0x00FFFFFF)
                        }
                    }
                }
            }
            16 -> {
                val half = info.pitch / 2
                for (y in 0 until h) {
                    val rowOff = y * info.pitch
                    val dstRow = y * w
                    for (x in 0 until w) {
                        val hi = raw[rowOff + x].toInt() and 0xFF
                        val lo = raw[rowOff + half + x].toInt() and 0xFF
                        val px = ((hi shl 8) or lo) and 0x7FFF
                        val r = ((px ushr 10) and 0x1F) * 255 / 31
                        val g = ((px ushr 5) and 0x1F) * 255 / 31
                        val b = (px and 0x1F) * 255 / 31
                        val rgb = (r shl 16) or (g shl 8) or b
                        out[dstRow + x] = if (transparentBg && px == 0x7FFF) {
                            rgb
                        } else {
                            (0xFF shl 24) or rgb
                        }
                    }
                }
            }
            1 -> {
                for (y in 0 until h) {
                    val rowOff = y * info.pitch
                    val dstRow = y * w
                    for (x in 0 until w) {
                        val bit = (raw[rowOff + (x ushr 3)].toInt() ushr (7 - (x and 7))) and 1
                        out[dstRow + x] = if (bit != 0) {
                            0xFF000000.toInt()
                        } else if (transparentBg) {
                            0x00FFFFFF
                        } else {
                            0xFFFFFFFF.toInt()
                        }
                    }
                }
            }
            else -> error("Unsupported bitmap depth ${info.bpp} for member #$memberNum")
        }
        return DecodedImage(w, h, out)
    }

    fun decodeRichTextArgb(memberNum: Int, fgOverrideRgb: Int? = null): DecodedImage {
        val rt = _richTexts[memberNum] ?: error("RichText member #$memberNum not found")
        val r2 = getChunk(rt.rte2Rid)
        val bb = ByteBuffer.wrap(r2).order(ByteOrder.BIG_ENDIAN)
        val w = bb.short.toInt() and 0xFFFF
        val h = bb.short.toInt() and 0xFFFF
        bb.short // bpp (4)
        val rgb = (fgOverrideRgb ?: rt.fgRgb) and 0x00FFFFFF
        val out = IntArray(w * h)
        var pos = 6
        for (y in 0 until h) {
            var x = 0
            while (pos + 2 <= r2.size) {
                val v = r2[pos].toInt() and 0xFF
                val cnt = r2[pos + 1].toInt() and 0xFF
                pos += 2
                if (v == 0 && cnt == 0) break
                val alpha = minOf(255, v * 17)
                if (alpha > 0) {
                    val argb = (alpha shl 24) or rgb
                    for (k in 0 until cnt) {
                        if (x < w) out[y * w + x] = argb
                        x++
                    }
                } else {
                    x += cnt
                }
            }
        }
        return DecodedImage(w, h, out)
    }

    fun extractSoundMp3(memberNum: Int): ByteArray {
        val sinfo = _sounds[memberNum] ?: return ByteArray(0)
        val raw = getChunk(sinfo.sndRid)
        if (raw.isEmpty()) return ByteArray(0)
        val limit = minOf(128, raw.size - 1)
        for (i in 0 until limit) {
            if ((raw[i].toInt() and 0xFF) == 0xFF && (raw[i + 1].toInt() and 0xE0) == 0xE0) {
                return raw.copyOfRange(i, raw.size)
            }
        }
        return raw
    }

    private fun parse() {
        require(data.size >= 12) { "File too small to be a Director .dcr archive" }
        val magic = String(data, 0, 4, Charsets.ISO_8859_1)
        val codec = String(data, 8, 4, Charsets.ISO_8859_1)
        require(magic == "RIFX" && codec == "FGDM") {
            "Expected big-endian RIFX/FGDM Afterburner movie, got $magic/$codec"
        }

        val topChunks = HashMap<String, ByteArray>()
        val posRef = IntArray(1) { 12 }
        while (posRef[0] + 4 <= data.size) {
            val tag = String(data, posRef[0], 4, Charsets.ISO_8859_1)
            posRef[0] += 4
            val clen = readVarint(data, posRef).toInt()
            if (tag == "FGEI") {
                fgeiStart = posRef[0]
                break
            }
            topChunks[tag] = data.copyOfRange(posRef[0], posRef[0] + clen)
            posRef[0] += clen
        }

        topChunks["Fver"]?.let { fver ->
            val p = IntArray(1) { 0 }
            val v = readVarint(fver, p).toInt()
            if (v >= 0x401 && p[0] < fver.size) {
                readVarint(fver, p) // imapVer
                dirVersion = readVarint(fver, p).toInt()
            }
        }

        val abmpRaw = topChunks["ABMP"] ?: error("Missing ABMP chunk")
        val pAbmp = IntArray(1) { 0 }
        readVarint(abmpRaw, pAbmp) // compType
        readVarint(abmpRaw, pAbmp) // uncompLen
        val abmp = zlibInflate(abmpRaw.copyOfRange(pAbmp[0], abmpRaw.size))
        val pRes = IntArray(1) { 0 }
        readVarint(abmp, pRes)
        readVarint(abmp, pRes)
        val resCount = readVarint(abmp, pRes).toInt()
        for (i in 0 until resCount) {
            val rid = readVarint(abmp, pRes).toInt()
            val offset = readVarint(abmp, pRes)
            val compSz = readVarint(abmp, pRes).toInt()
            val uncompSz = readVarint(abmp, pRes).toInt()
            val ctype = readVarint(abmp, pRes).toInt()
            val tag = String(abmp, pRes[0], 4, Charsets.ISO_8859_1)
            pRes[0] += 4
            _entries[rid] = ResourceEntry(rid, offset, compSz, uncompSz, ctype, tag)
        }

        val ilsEnt = _entries.values.firstOrNull { it.tag == "ILS " }
        if (ilsEnt != null) {
            val s = fgeiStart + ilsEnt.offset.toInt()
            val ils = zlibInflate(data.copyOfRange(s, s + ilsEnt.compSize))
            val pIls = IntArray(1) { 0 }
            while (pIls[0] < ils.size) {
                val rid = readVarint(ils, pIls).toInt()
                val usz = _entries[rid]?.uncompSize ?: error("Unknown ILS rid $rid")
                ilsChunks[rid] = ils.copyOfRange(pIls[0], pIls[0] + usz)
                pIls[0] += usz
            }
        }

        parseDrcf()
        parseKeyAndCast()
        parseLabels()
        parseScore()
    }

    private fun findFirst(tag: String): Int? = _entries.values.firstOrNull { it.tag == tag }?.rid

    private fun parseDrcf() {
        val rid = findFirst("DRCF") ?: return
        val b = getChunk(rid)
        if (b.size >= 56) {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN)
            bb.short; bb.short
            val top = bb.short.toInt()
            val left = bb.short.toInt()
            val bottom = bb.short.toInt()
            val right = bb.short.toInt()
            stageWidth = right - left
            stageHeight = bottom - top
            frameRate = bb.getShort(54).toInt() and 0xFFFF
        }
    }

    private fun parseKeyAndCast() {
        findFirst("KEY*")?.let { keyRid ->
            val kb = getChunk(keyRid)
            val bb = ByteBuffer.wrap(kb).order(ByteOrder.BIG_ENDIAN)
            val entrySz = bb.short.toInt() and 0xFFFF
            bb.short
            bb.int
            val used = bb.int
            for (i in 0 until used) {
                val off = 12 + i * entrySz
                val secId = bb.getInt(off)
                val castId = bb.getInt(off + 4)
                val tag = String(kb, off + 8, 4, Charsets.ISO_8859_1)
                keyMap[castId to tag] = secId
            }
        }

        val casRid = findFirst("CAS*") ?: return
        val cb = getChunk(casRid)
        val cbb = ByteBuffer.wrap(cb).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until cb.size / 4) {
            val crid = cbb.getInt(i * 4)
            if (crid != 0) _memberToCast[i + 1] = crid
        }

        val macRoman = runCatching { Charset.forName("MacRoman") }.getOrElse { Charsets.ISO_8859_1 }

        for ((mnum, crid) in _memberToCast) {
            val raw = getChunk(crid)
            if (raw.size < 12) continue
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            val ctype = bb.int
            val infoLen = bb.int
            val specLen = bb.int
            val info = raw.copyOfRange(12, 12 + infoLen)
            val spec = raw.copyOfRange(12 + infoLen, 12 + infoLen + specLen)
            val name = parseCastName(info, macRoman)
            _memberTypes[mnum] = ctype
            _memberNames[mnum] = name
            if (name.isNotEmpty() && !_nameToMember.containsKey(name.lowercase())) {
                _nameToMember[name.lowercase()] = mnum
            }

            when (ctype) {
                4 -> {
                    val clutRid = keyMap[crid to "CLUT"] ?: continue
                    val clut = getChunk(clutRid)
                    val pbb = ByteBuffer.wrap(clut).order(ByteOrder.BIG_ENDIAN)
                    val count = clut.size / 6
                    val pal = IntArray(count)
                    for (idx in 0 until count) {
                        val r = (pbb.short.toInt() and 0xFFFF) ushr 8
                        val g = (pbb.short.toInt() and 0xFFFF) ushr 8
                        val b = (pbb.short.toInt() and 0xFFFF) ushr 8
                        pal[idx] = (r shl 16) or (g shl 8) or b
                    }
                    _palettes[mnum] = pal
                }
                1 -> {
                    val bitdRid = keyMap[crid to "BITD"] ?: continue
                    if (specLen >= 22) {
                        val sbb = ByteBuffer.wrap(spec).order(ByteOrder.BIG_ENDIAN)
                        val pitchRaw = sbb.short.toInt() and 0xFFFF
                        val top = sbb.short.toInt()
                        val left = sbb.short.toInt()
                        val bottom = sbb.short.toInt()
                        val right = sbb.short.toInt()
                        val regY = sbb.getShort(18).toInt()
                        val regX = sbb.getShort(20).toInt()
                        val bpp = if (specLen >= 24) sbb.getShort(22).toInt() and 0xFFFF else 1
                        val palId = if (specLen >= 28) sbb.getShort(26).toInt() else 0
                        _bitmaps[mnum] = BitmapInfo(
                            memberNum = mnum,
                            name = name,
                            width = right - left,
                            height = bottom - top,
                            regX = regX - left,
                            regY = regY - top,
                            bpp = bpp,
                            pitch = pitchRaw and 0x7FFF,
                            paletteId = palId,
                            bitdRid = bitdRid,
                        )
                    }
                }
                3 -> {
                    val stxtRid = keyMap[crid to "STXT"] ?: continue
                    val sb = getChunk(stxtRid)
                    if (sb.size >= 12) {
                        val sbb = ByteBuffer.wrap(sb).order(ByteOrder.BIG_ENDIAN)
                        val hdrLen = sbb.int
                        val txtLen = sbb.int
                        if (hdrLen >= 0 && txtLen >= 0 && hdrLen.toLong() + txtLen.toLong() <= sb.size.toLong()) {
                            _texts[mnum] = String(sb, hdrLen, txtLen, macRoman)
                        }
                    }
                }
                12 -> {
                    val r1Rid = keyMap[crid to "RTE1"]
                    val r2Rid = keyMap[crid to "RTE2"] ?: continue
                    val txt = if (r1Rid != null) String(getChunk(r1Rid), macRoman) else ""
                    val fgRgb = if (specLen >= 28) {
                        ((spec[25].toInt() and 0xFF) shl 16) or
                            ((spec[26].toInt() and 0xFF) shl 8) or
                            (spec[27].toInt() and 0xFF)
                    } else {
                        0xFFFF99
                    }
                    val r2 = getChunk(r2Rid)
                    if (r2.size >= 6) {
                        val rbb = ByteBuffer.wrap(r2).order(ByteOrder.BIG_ENDIAN)
                        val w = rbb.short.toInt() and 0xFFFF
                        val h = rbb.short.toInt() and 0xFFFF
                        val bpp = rbb.short.toInt() and 0xFFFF
                        _richTexts[mnum] = RichTextInfo(mnum, name, txt, w, h, bpp, fgRgb, r2Rid)
                    }
                }
                6 -> {
                    val sndRid = keyMap[crid to "snd "] ?: continue
                    val ent = _entries[sndRid] ?: continue
                    _sounds[mnum] = SoundInfo(mnum, name, sndRid, ent.compType, ent.compSize, ent.uncompSize)
                }
            }
        }
    }

    private fun parseCastName(info: ByteArray, charset: Charset): String {
        if (info.size < 20) return ""
        val bb = ByteBuffer.wrap(info).order(ByteOrder.BIG_ENDIAN)
        val dataOff = bb.getInt(0)
        if (dataOff < 0 || dataOff + 2 > info.size) return ""
        val cnt = bb.getShort(dataOff).toInt() and 0xFFFF
        val baseOff = dataOff + 2 + (cnt + 1) * 4
        if (cnt < 2 || baseOff > info.size) return ""
        val off1 = bb.getInt(dataOff + 2 + 4)
        val off2 = bb.getInt(dataOff + 2 + 8)
        if (off2 > off1 && baseOff + off2 <= info.size) {
            val slen = info[baseOff + off1].toInt() and 0xFF
            if (baseOff + off1 + 1 + slen <= info.size) {
                return String(info, baseOff + off1 + 1, slen, charset)
            }
        }
        return ""
    }

    private fun parseLabels() {
        val rid = findFirst("VWLB") ?: return
        val b = getChunk(rid)
        if (b.size < 2) return
        val bb = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN)
        val cnt = bb.short.toInt() and 0xFFFF
        val pStr = 2 + (cnt + 1) * 4
        val frames = IntArray(cnt + 1)
        val offs = IntArray(cnt + 1)
        for (i in 0..cnt) {
            frames[i] = bb.short.toInt() and 0xFFFF
            offs[i] = bb.short.toInt() and 0xFFFF
        }
        for (i in 0 until cnt) {
            val s = pStr + offs[i]
            val e = pStr + offs[i + 1]
            if (s <= e && e <= b.size) {
                _labels[String(b, s, e - s, Charsets.ISO_8859_1)] = frames[i]
            }
        }
    }

    private fun parseScore() {
        val rid = findFirst("VWSC") ?: return
        val vwsc = getChunk(rid)
        if (vwsc.size < 24) return
        val bb = ByteBuffer.wrap(vwsc).order(ByteOrder.BIG_ENDIAN)
        val entCnt = bb.getInt(12)
        val dataBase = 24 + (entCnt + 1) * 4
        val s0Off = bb.getInt(24)
        val s1Off = bb.getInt(28)
        val s0 = vwsc.copyOfRange(dataBase + s0Off, dataBase + s1Off)
        if (s0.size < 18) return
        val sbb = ByteBuffer.wrap(s0).order(ByteOrder.BIG_ENDIAN)
        val hdrSz = sbb.getInt(4)
        val recSz = sbb.getShort(14).toInt() and 0xFFFF
        val numChans = sbb.getShort(16).toInt() and 0xFFFF

        val buf = ByteArray(recSz * (numChans + 12))
        val labeled = _labels.values.toHashSet()
        var p1 = hdrSz
        var fnum = 0
        while (p1 + 2 <= s0.size) {
            val flen = sbb.getShort(p1).toInt() and 0xFFFF
            if (flen == 0) break
            val fend = p1 + flen
            p1 += 2
            fnum++
            while (p1 + 4 <= fend) {
                val dlen = sbb.getShort(p1).toInt() and 0xFFFF
                val doff = sbb.getShort(p1 + 2).toInt() and 0xFFFF
                p1 += 4
                if (doff + dlen <= buf.size && p1 + dlen <= s0.size) {
                    System.arraycopy(s0, p1, buf, doff, dlen)
                }
                p1 += dlen
            }
            p1 = fend
            if (fnum in labeled) {
                val list = ArrayList<ScoreSprite>()
                val bbuf = ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN)
                for (ch in 6 until numChans) {
                    val base = ch * recSz
                    var nonZero = false
                    for (k in 0 until recSz) if (buf[base + k].toInt() != 0) { nonZero = true; break }
                    if (!nonZero) continue
                    val stype = buf[base].toInt() and 0xFF
                    val ink = buf[base + 1].toInt() and 0x3F
                    val fg = buf[base + 2].toInt() and 0xFF
                    val bg = buf[base + 3].toInt() and 0xFF
                    val mnum = bbuf.getShort(base + 6).toInt() and 0xFFFF
                    val locV = bbuf.getShort(base + 12).toInt()
                    val locH = bbuf.getShort(base + 14).toInt()
                    val h = bbuf.getShort(base + 16).toInt() and 0xFFFF
                    val w = bbuf.getShort(base + 18).toInt() and 0xFFFF
                    if (mnum != 0) {
                        list.add(ScoreSprite(ch - 5, stype, ink, fg, bg, mnum, locH, locV, w, h))
                    }
                }
                _frameSprites[fnum] = list
            }
        }
    }

    companion object {
        const val KNOWN_RETAIL_SHA256 = "2ce532c96ac7f11594150c041a221a42953e2b2edc4f9a7e1f9358ae5e2e26e7"
        const val KNOWN_RETAIL_SIZE = 495470

        private val MAC_SYSTEM_PALETTE: IntArray = IntArray(256).apply {
            val steps = intArrayOf(255, 204, 153, 102, 51, 0)
            var idx = 0
            for (r in steps) for (g in steps) for (b in steps) {
                this[idx++] = (r shl 16) or (g shl 8) or b
            }
            while (idx < 255) {
                val v = maxOf(0, 255 - (idx - 216) * 6)
                this[idx++] = (v shl 16) or (v shl 8) or v
            }
            this[255] = 0
        }

        fun readVarint(buf: ByteArray, posRef: IntArray): Long {
            var value = 0L
            while (true) {
                val b = buf[posRef[0]++].toInt() and 0xFF
                value = (value shl 7) or (b and 0x7F).toLong()
                if ((b and 0x80) == 0) return value
            }
        }

        fun zlibInflate(compressed: ByteArray): ByteArray {
            val inflater = Inflater()
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(compressed.size * 2)
            val tmp = ByteArray(4096)
            try {
                while (!inflater.finished()) {
                    val count = inflater.inflate(tmp)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(tmp, 0, count)
                    }
                }
            } finally {
                inflater.end()
            }
            return out.toByteArray()
        }

        fun decodePackBits(src: ByteArray, expectedLen: Int): ByteArray {
            if (src.size == expectedLen) return src
            val out = ByteArray(expectedLen)
            var s = 0
            var d = 0
            while (s < src.size && d < expectedLen) {
                val ctrl = src[s++].toInt()
                if (ctrl >= 0) {
                    val count = minOf(ctrl + 1, minOf(src.size - s, expectedLen - d))
                    System.arraycopy(src, s, out, d, count)
                    s += ctrl + 1
                    d += count
                } else if (ctrl != -128) {
                    val count = minOf(1 - ctrl, expectedLen - d)
                    val value = if (s < src.size) src[s++] else 0
                    for (k in 0 until count) out[d++] = value
                }
            }
            return out
        }

        fun computeSha256(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) sb.append(String.format("%02x", b.toInt() and 0xFF))
            return sb.toString()
        }
    }
}

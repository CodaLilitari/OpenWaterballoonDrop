package com.openwbd3.core.dcr

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.zip.Inflater

enum class GameVariant(val id: String, val displayName: String, val defaultFilename: String) {
    WBD1("wbd1", "Waterballoon Drop 1", "3DJROOF.dcr"),
    WBD2("wbd2", "Waterballoon Drop 2", "wbd2.dcr"),
    WBD3("wbd3", "Waterballoon Drop 3", "waterballoon3.dcr"),
    WBD4("wbd4", "Waterballoon Drop 4", "wbd4.dcr"),
}

data class ExtractedSound(
    val format: String, // "mp3", "wav" or "bin" for unsupported data
    val bytes: ByteArray,
)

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
    val key: Int,
    val memberNum: Int,
    val name: String,
    val sndRid: Int,
    val compType: Int,
    val compSize: Int,
    val uncompSize: Int,
    val castLib: Int = 1,
) {
    // Even an empty zlib resource has a header and trailer. SWA uses its stored stream size.
    val isPlaceholder get() = uncompSize == 0 && (compType == 0 || compSize == 0)
}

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
 * Clean-room Macromedia Director 5, 6 and 7 Afterburner (.dcr) archive parser.
 * Supports big-endian RIFX/FGDM (Director 5 and 6) and little-endian XFIR/MDGF (Director 7),
 * multi-cast libraries (MCsL), 1/8/16/32-bit BITD sprites, RTE2 text masks,
 * Director 7 XMED styled text + embedded GIF89a splashes, Macintosh PCM and SWA/MP3 audio.
 */
class DcrArchive(private val data: ByteArray) {
    val size: Int = data.size
    val sha256: String = computeSha256(data)

    var littleEndian: Boolean = false
        private set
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
    val xmedTexts: Map<Int, String> get() = _xmedTexts
    val embeddedGifs: Map<Int, ByteArray> get() = _embeddedGifs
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
    private val _xmedTexts = LinkedHashMap<Int, String>()
    private val _embeddedGifs = LinkedHashMap<Int, ByteArray>()
    private val _texts = LinkedHashMap<Int, String>()
    private val _sounds = LinkedHashMap<Int, SoundInfo>()
    private val _soundNameToKey = HashMap<String, Int>()
    private val _labels = LinkedHashMap<String, Int>()
    private val _frameSprites = HashMap<Int, List<ScoreSprite>>()

    init {
        parse()
    }

    fun memberNumberByName(name: String): Int? = _nameToMember[name.lowercase()]

    fun soundKeyByName(name: String): Int? = _soundNameToKey[name.lowercase()]

    fun detectGameVariant(): GameVariant {
        when (sha256) {
            KNOWN_WBD1_SHA256 -> return GameVariant.WBD1
            KNOWN_WBD2_SHA256 -> return GameVariant.WBD2
            KNOWN_RETAIL_SHA256 -> return GameVariant.WBD3
            KNOWN_WBD4_SHA256 -> return GameVariant.WBD4
        }
        if ((dirVersion in 1..1220) || _nameToMember.containsKey("bg-build.pict")) {
            return GameVariant.WBD1
        }
        if (stageWidth >= 500 || _nameToMember.containsKey("main activity db bonus round version")) {
            return GameVariant.WBD4
        }
        if (_nameToMember.containsKey("newgame button1") && !_nameToMember.containsKey("lbndplane1")) {
            return GameVariant.WBD2
        }
        return GameVariant.WBD3
    }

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
                val defaultPal = if (info.paletteId == -101 || info.paletteId == -102) WIN_SYSTEM_PALETTE else MAC_SYSTEM_PALETTE
                val pal = _palettes[info.paletteId] ?: defaultPal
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
            32 -> {
                val q = info.pitch / 4
                for (y in 0 until h) {
                    val rowOff = y * info.pitch
                    val dstRow = y * w
                    for (x in 0 until w) {
                        val r = raw[rowOff + q + x].toInt() and 0xFF
                        val g = raw[rowOff + 2 * q + x].toInt() and 0xFF
                        val b = raw[rowOff + 3 * q + x].toInt() and 0xFF
                        val rgb = (r shl 16) or (g shl 8) or b
                        out[dstRow + x] = if (transparentBg && rgb == 0xFFFFFF) {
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
        bb.short // bpp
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

    fun extractSoundAudio(soundKey: Int): ExtractedSound {
        val sinfo = _sounds[soundKey] ?: return ExtractedSound("mp3", ByteArray(0))
        val raw = getChunk(sinfo.sndRid)
        if (raw.isEmpty()) return ExtractedSound("mp3", ByteArray(0))

        if (sinfo.compType == 1) {
            val limit = minOf(128, raw.size - 1)
            for (i in 0 until limit) {
                if ((raw[i].toInt() and 0xFF) == 0xFF && (raw[i + 1].toInt() and 0xE0) == 0xE0) {
                    return ExtractedSound("mp3", raw.copyOfRange(i, raw.size))
                }
            }
            return ExtractedSound("mp3", raw)
        }

        // Director 5 Macintosh snd Format 2 PCM -> standard RIFF WAV
        if (raw.size >= 36 && ((raw[0].toInt() and 0xFF) == 0) && ((raw[1].toInt() and 0xFF) == 2)) {
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            val p2 = bb.getInt(10)
            if (p2 >= 0 && p2 + 22 <= raw.size) {
                val nchOrLen = bb.getInt(p2 + 4)
                val srate = (bb.getInt(p2 + 8) ushr 16).let { if (it > 0) it else 22050 }
                val enc = raw[p2 + 20].toInt() and 0xFF
                val nch: Int
                val bits: Int
                var pcm: ByteArray
                if (enc == 0xFF && p2 + 64 <= raw.size) {
                    nch = nchOrLen.coerceIn(1, 2)
                    val numFrames = bb.getInt(p2 + 22)
                    bits = (bb.getShort(p2 + 48).toInt() and 0xFFFF).let { if (it == 16) 16 else 8 }
                    val byteLen = minOf(numFrames * nch * (bits / 8), raw.size - (p2 + 64))
                    pcm = raw.copyOfRange(p2 + 64, p2 + 64 + byteLen.coerceAtLeast(0))
                } else {
                    nch = 1
                    bits = 8
                    val byteLen = minOf(nchOrLen, raw.size - (p2 + 22))
                    pcm = raw.copyOfRange(p2 + 22, p2 + 22 + byteLen.coerceAtLeast(0))
                }
                if (bits == 16) {
                    val swapped = ByteArray(pcm.size)
                    var i = 0
                    while (i + 1 < pcm.size) {
                        swapped[i] = pcm[i + 1]
                        swapped[i + 1] = pcm[i]
                        i += 2
                    }
                    pcm = swapped
                }
                return ExtractedSound("wav", wrapPcmAsWav(pcm, srate, nch, bits))
            }
        }

        val limit = minOf(128, raw.size - 1)
        for (i in 0 until limit) {
            if ((raw[i].toInt() and 0xFF) == 0xFF && (raw[i + 1].toInt() and 0xE0) == 0xE0) {
                return ExtractedSound("mp3", raw.copyOfRange(i, raw.size))
            }
        }
        return ExtractedSound("bin", raw)
    }

    fun extractSoundMp3(soundKey: Int): ByteArray = extractSoundAudio(soundKey).bytes

    private fun readTag(buf: ByteArray, pos: Int): String {
        val chars = CharArray(4)
        if (littleEndian) {
            chars[0] = (buf[pos + 3].toInt() and 0xFF).toChar()
            chars[1] = (buf[pos + 2].toInt() and 0xFF).toChar()
            chars[2] = (buf[pos + 1].toInt() and 0xFF).toChar()
            chars[3] = (buf[pos].toInt() and 0xFF).toChar()
        } else {
            chars[0] = (buf[pos].toInt() and 0xFF).toChar()
            chars[1] = (buf[pos + 1].toInt() and 0xFF).toChar()
            chars[2] = (buf[pos + 2].toInt() and 0xFF).toChar()
            chars[3] = (buf[pos + 3].toInt() and 0xFF).toChar()
        }
        return String(chars)
    }

    private fun parse() {
        require(data.size >= 12) { "File too small to be a Director .dcr archive" }
        val magic = String(data, 0, 4, Charsets.ISO_8859_1)
        littleEndian = when (magic) {
            "RIFX" -> false
            "XFIR" -> true
            else -> throw IllegalArgumentException("Expected RIFX or XFIR Director archive, got $magic")
        }
        val codec = readTag(data, 8)
        require(codec == "FGDM") { "Expected FGDM Afterburner movie, got $codec" }

        val topChunks = HashMap<String, ByteArray>()
        val posRef = IntArray(1) { 12 }
        while (posRef[0] + 4 <= data.size) {
            val tag = readTag(data, posRef[0])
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
                readVarint(fver, p)
                dirVersion = readVarint(fver, p).toInt()
            }
        }

        val abmpRaw = topChunks["ABMP"] ?: error("Missing ABMP chunk")
        val pAbmp = IntArray(1) { 0 }
        readVarint(abmpRaw, pAbmp)
        readVarint(abmpRaw, pAbmp)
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
            val tag = readTag(abmp, pRes[0])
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
        parseKeyAndCasts()
        parseLabels()
        parseScore()
    }

    private fun findFirst(tag: String): Int? = _entries.values.firstOrNull { it.tag == tag }?.rid

    private fun parseDrcf() {
        val rid = findFirst("DRCF") ?: findFirst("VWCF") ?: return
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

    private fun parseKeyAndCasts() {
        val fileOrder = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val casOwners = HashMap<Int, Int>()
        findFirst("KEY*")?.let { keyRid ->
            val kb = getChunk(keyRid)
            val bb = ByteBuffer.wrap(kb).order(fileOrder)
            val entrySz = bb.short.toInt() and 0xFFFF
            bb.short
            bb.int
            val used = bb.int
            for (i in 0 until used) {
                val off = 12 + i * entrySz
                val secId = bb.getInt(off)
                val castId = bb.getInt(off + 4)
                val tag = readTag(kb, off + 8)
                keyMap[castId to tag] = secId
                if (tag == "CAS*") casOwners[castId] = secId
            }
        }

        val allCas = _entries.values.filter { it.tag == "CAS*" }.map { it.rid }
        if (allCas.isEmpty()) return
        val primaryCas = casOwners[1024] ?: allCas.first()
        val secondaryCasts = allCas.filter { it != primaryCas }
        val macRoman = runCatching { Charset.forName("MacRoman") }.getOrElse { Charsets.ISO_8859_1 }

        loadCastTable(primaryCas, castLib = 1, primary = true, macRoman = macRoman)
        secondaryCasts.forEachIndexed { idx, casRid ->
            loadCastTable(casRid, castLib = idx + 2, primary = false, macRoman = macRoman)
        }
    }

    private fun loadCastTable(casRid: Int, castLib: Int, primary: Boolean, macRoman: Charset) {
        val cb = getChunk(casRid)
        val cbb = ByteBuffer.wrap(cb).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until cb.size / 4) {
            val crid = cbb.getInt(i * 4)
            if (crid == 0 || !_entries.containsKey(crid)) continue
            val mnum = i + 1
            if (primary) _memberToCast[mnum] = crid

            val raw = getChunk(crid)
            if (raw.size < 12) continue
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            val ctype = bb.int
            val infoLen = bb.int
            val specLen = bb.int
            val info = raw.copyOfRange(12, 12 + infoLen)
            val spec = raw.copyOfRange(12 + infoLen, 12 + infoLen + specLen)
            val name = parseCastName(info, macRoman)

            if (primary) {
                _memberTypes[mnum] = ctype
                _memberNames[mnum] = name
                if (name.isNotEmpty() && !_nameToMember.containsKey(name.lowercase())) {
                    _nameToMember[name.lowercase()] = mnum
                }
            }

            if (ctype == 6) {
                val sndRid = keyMap[crid to "snd "] ?: continue
                val ent = _entries[sndRid] ?: continue
                val key = if (primary) mnum else (castLib * 100_000 + mnum)
                _sounds[key] = SoundInfo(key, mnum, name, sndRid, ent.compType, ent.compSize, ent.uncompSize, castLib)
                if (name.isNotEmpty() && !_sounds.getValue(key).isPlaceholder) _soundNameToKey[name.lowercase()] = key
                continue
            }

            if (!primary) continue

            when (ctype) {
                4 -> {
                    val clutRid = keyMap[crid to "CLUT"] ?: continue
                    if (!_entries.containsKey(clutRid)) continue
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
                    if (!_entries.containsKey(bitdRid) || specLen < 22) continue
                    val sbb = ByteBuffer.wrap(spec).order(ByteOrder.BIG_ENDIAN)
                    val pitchRaw = sbb.short.toInt() and 0xFFFF
                    val top = sbb.short.toInt()
                    val left = sbb.short.toInt()
                    val bottom = sbb.short.toInt()
                    val right = sbb.short.toInt()
                    val regY = sbb.getShort(18).toInt()
                    val regX = sbb.getShort(20).toInt()
                    val rawBpp = if (specLen >= 24) (spec[23].toInt() and 0xFF) else 1
                    val bpp = if (rawBpp == 0) 1 else rawBpp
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
                3 -> {
                    val stxtRid = keyMap[crid to "STXT"] ?: continue
                    if (!_entries.containsKey(stxtRid)) continue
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
                    if (!_entries.containsKey(r2Rid)) continue
                    val txt = if (r1Rid != null && _entries.containsKey(r1Rid)) String(getChunk(r1Rid), macRoman) else ""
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
                15 -> {
                    val xrid = keyMap[crid to "XMED"] ?: continue
                    if (!_entries.containsKey(xrid)) continue
                    val xb = getChunk(xrid)
                    if (isGifHeader(xb)) {
                        _embeddedGifs[mnum] = xb
                    } else {
                        extractXmedText(xb, macRoman)?.let { _xmedTexts[mnum] = it }
                    }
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
        if (vwsc.size < 20) return
        val bb = ByteBuffer.wrap(vwsc).order(ByteOrder.BIG_ENDIAN)
        val d5HdrSz = bb.getInt(4)
        val d5Fver = bb.getShort(12).toInt() and 0xFFFF
        val s0: ByteArray
        val d5Layout: Boolean
        val firstCh: Int
        if (d5HdrSz == 20 && d5Fver == 7) {
            s0 = vwsc
            d5Layout = true
            firstCh = 2
        } else {
            if (vwsc.size < 24) return
            val entCnt = bb.getInt(12)
            val dataBase = 24 + (entCnt + 1) * 4
            val s0Off = bb.getInt(24)
            val s1Off = bb.getInt(28)
            s0 = vwsc.copyOfRange(dataBase + s0Off, dataBase + s1Off)
            d5Layout = false
            firstCh = 6
        }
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
                for (ch in firstCh until numChans) {
                    val base = ch * recSz
                    var nonZero = false
                    for (k in 0 until recSz) if (buf[base + k].toInt() != 0) { nonZero = true; break }
                    if (!nonZero) continue
                    val stype = buf[base].toInt() and 0xFF
                    val ink = buf[base + 1].toInt() and 0x3F
                    val fg: Int
                    val bg: Int
                    val mnum: Int
                    val spriteNum: Int
                    if (d5Layout) {
                        mnum = bbuf.getShort(base + 4).toInt() and 0xFFFF
                        fg = buf[base + 10].toInt() and 0xFF
                        bg = buf[base + 11].toInt() and 0xFF
                        spriteNum = ch - 1
                    } else {
                        fg = buf[base + 2].toInt() and 0xFF
                        bg = buf[base + 3].toInt() and 0xFF
                        mnum = bbuf.getShort(base + 6).toInt() and 0xFFFF
                        spriteNum = ch - 5
                    }
                    val locV = bbuf.getShort(base + 12).toInt()
                    val locH = bbuf.getShort(base + 14).toInt()
                    val h = bbuf.getShort(base + 16).toInt() and 0xFFFF
                    val w = bbuf.getShort(base + 18).toInt() and 0xFFFF
                    if (mnum != 0) {
                        list.add(ScoreSprite(spriteNum, stype, ink, fg, bg, mnum, locH, locV, w, h))
                    }
                }
                _frameSprites[fnum] = list
            }
        }
    }

    companion object {
        const val KNOWN_WBD1_SHA256 = "5bef5b3781b51426643893e855e390bf49fd220a7300b986afa35d8438af2913"
        const val KNOWN_WBD2_SHA256 = "afc74206e00e4c117c8bcfa263588dd2a06d4e156f846b05bdc00547489a2cae"
        const val KNOWN_RETAIL_SHA256 = "2ce532c96ac7f11594150c041a221a42953e2b2edc4f9a7e1f9358ae5e2e26e7"
        const val KNOWN_WBD4_SHA256 = "825f200d495031aeb034e6afb3b7694a17ff44a1e7ab81b23d2109cea2fcedce"
        const val KNOWN_RETAIL_SIZE = 495470

        val KNOWN_RETAIL_HASHES = setOf(KNOWN_WBD1_SHA256, KNOWN_WBD2_SHA256, KNOWN_RETAIL_SHA256, KNOWN_WBD4_SHA256)

        private const val WIN_SYS_PAL_HEX =
            "ffffff00ffffff00ff0000ffffff0000ff00ff0000808080a0a0a4fffbf0333333996600336633003399cc00ff880000" +
                "ffcc66ff99ccddddddff9900ff66ffff66ccff6699ff6666ff6633ff6600ff33ffff33ccff3399ff3366ff3333ff3300" +
                "ff00ccff0099ff0066ff0033ccffffccffccccff99ccff66ccff33ccff00ccccffcccccccccc99cccc66cccc33cccc00" +
                "cc99ffcc99cccc9999cc9966cc9933cc9900cc66ffcc66cccc6699cc6666cc6633cc6600cc33ffcc33cccc3399cc3366" +
                "cc3333cc3300d408ffcc00cccc0099cc0066cc0033cc000099ffff99ffcc99ff9999ff6699ff3399ff0099ccff99cccc" +
                "99cc9999cc6699cc3399cc009999ff9999cc9999999999669999339999009966ff9966cc996699996666996633a16600" +
                "9933ff9933cc9933999933669933339933009900ff9900cc99009999006699003399000066ffff66ffcc66ff9966ff66" +
                "66ff3366ff0066ccff66cccc66cc9966cc6666cc3366cc006699ff6699cc6699996699666699336699006666ff6666cc" +
                "6666996666666666336666006633ff6633cc6633996633666633336633006600ff6600cc660099660066660033660000" +
                "33ffff33ffcc33ff9933ff6633ff3333ff0033ccff33cccc33cc9933cc6633cc3333cc003399ff3399cc339999339966" +
                "3399333399003366ff3366cc336699336666336e333366003333ff3333cc33339933336633333b3333003300ff3300cc" +
                "33009933006633003333000000ffcc00ff9900ff6600ff3300ccff00cccc00cc9900cc6600cc3300cc000099ff0099cc" +
                "0099990099660099330099000066ff0066cc0066990066660066330066000033ff0033cc0033a1003366003333003300" +
                "0000cc000099000066000033ee0000dd0000aa000090000077000055000044000022000011000000ee0000dd0000aa00" +
                "0088000077000055000044000022000011000000ee0000dd0000aa000088000077000055000044000022000011222230" +
                "ff9999ffccff99d4ff99d499ffff99f0f0f0a6c8f0c0dcc0c0c0c0008080800080000080808000008000800000000000"

        private val WIN_SYSTEM_PALETTE: IntArray = IntArray(256) { i ->
            WIN_SYS_PAL_HEX.substring(i * 6, i * 6 + 6).toInt(16)
        }

        internal fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val bb = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray(Charsets.ISO_8859_1))
            bb.putInt(36 + pcm.size)
            bb.put("WAVE".toByteArray(Charsets.ISO_8859_1))
            bb.put("fmt ".toByteArray(Charsets.ISO_8859_1))
            bb.putInt(16)
            bb.putShort(1)
            bb.putShort(channels.toShort())
            bb.putInt(sampleRate)
            bb.putInt(byteRate)
            bb.putShort(blockAlign.toShort())
            bb.putShort(bitsPerSample.toShort())
            bb.put("data".toByteArray(Charsets.ISO_8859_1))
            bb.putInt(pcm.size)
            bb.put(pcm)
            return bb.array()
        }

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

        private fun isGifHeader(b: ByteArray): Boolean {
            if (b.size < 6) return false
            val hdr = String(b, 0, 6, Charsets.ISO_8859_1)
            return hdr == "GIF87a" || hdr == "GIF89a"
        }

        fun extractXmedText(raw: ByteArray, charset: Charset): String? {
            val needle = byteArrayOf(0x03, '0'.code.toByte(), '0'.code.toByte(), '0'.code.toByte(), '2'.code.toByte())
            var idx = -1
            outer@ for (i in 0..raw.size - needle.size) {
                for (j in needle.indices) {
                    if (raw[i + j] != needle[j]) continue@outer
                }
                idx = i
                break
            }
            if (idx < 0) return null
            var zero = idx + needle.size
            while (zero < raw.size && raw[zero].toInt() != 0) zero++
            if (zero + 2 >= raw.size) return null
            var comma = zero + 1
            val limit = minOf(raw.size, zero + 16)
            while (comma < limit && raw[comma] != ','.code.toByte()) comma++
            if (comma >= limit) return null
            val hexStr = String(raw, zero + 1, comma - (zero + 1), Charsets.ISO_8859_1)
            val len = hexStr.toIntOrNull(16) ?: return null
            val start = comma + 1
            if (len < 0 || start + len > raw.size) return null
            return String(raw, start, len, charset).replace('\r', '\n')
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

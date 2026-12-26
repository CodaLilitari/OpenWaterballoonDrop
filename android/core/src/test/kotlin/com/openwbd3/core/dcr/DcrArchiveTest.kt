package com.openwbd3.core.dcr

import com.openwbd3.core.db.ActivityDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

class DcrArchiveTest {
    @Test
    fun parsesSyntheticDirector6Archive() {
        val bytes = SyntheticDcrBuilder.build()
        val arc = DcrArchive(bytes)

        assertEquals(1223, arc.dirVersion)
        assertEquals(384, arc.stageWidth)
        assertEquals(264, arc.stageHeight)
        assertEquals(15, arc.frameRate)
        assertEquals(mapOf("StartScreen" to 10, "RoofBomber1" to 27), arc.labels)

        val img8 = arc.decodeBitmapArgb(2, transparentBg = true)
        assertEquals(2, img8.width)
        assertEquals(2, img8.height)
        assertEquals(0x00FFFFFF, img8.argb[0])
        assertEquals(0xFFFF0000.toInt(), img8.argb[1])
        assertEquals(0xFF0000FF.toInt(), img8.argb[2])

        val img16 = arc.decodeBitmapArgb(3, transparentBg = true)
        assertEquals(2, img16.width)
        assertEquals(1, img16.height)
        assertEquals(0x00FFFFFF, img16.argb[0])
        assertEquals(0xFFFF0000.toInt(), img16.argb[1])

        val rt = arc.decodeRichTextArgb(4)
        assertEquals(4, rt.width)
        assertEquals(2, rt.height)
        assertEquals(0, rt.argb[0] ushr 24)
        assertEquals(0xFFFFFF99.toInt(), rt.argb[1])

        val mp3 = arc.extractSoundMp3(6)
        assertTrue(mp3.size >= 4)
        assertEquals(0xFF, mp3[0].toInt() and 0xFF)
        assertEquals(0xF3, mp3[1].toInt() and 0xFF)

        val dbMem = arc.memberNumberByName("Main Activity DB")!!
        val db = ActivityDatabase.parse(arc.texts[dbMem]!!)
        assertEquals(1, db.levels.size)
        assertEquals("EGG", db.levels[0].projectileType)
        assertEquals(60, db.levels[0].timeLimitSec)
    }

    @Test
    fun parsesSyntheticDirector7Xfir32BitXmedAndGif() {
        val bytes = SyntheticDcrBuilder.buildDirector7Xfir()
        val arc = DcrArchive(bytes)

        assertTrue(arc.littleEndian)
        assertEquals(1406, arc.dirVersion)
        assertEquals(500, arc.stageWidth)
        assertEquals(330, arc.stageHeight)
        assertEquals(GameVariant.WBD4, arc.detectGameVariant())

        // 32-bit planar ARGB bitmap (2x1: pixel0 = pure white transparent under ink=36, pixel1 = pure green)
        val img32 = arc.decodeBitmapArgb(1, transparentBg = true)
        assertEquals(2, img32.width)
        assertEquals(1, img32.height)
        assertEquals(0x00FFFFFF, img32.argb[0])
        assertEquals(0xFF00FF00.toInt(), img32.argb[1])

        // Director 7 XMED styled text extraction
        assertEquals("Hello WBD4", arc.xmedTexts[2])

        // Director 7 embedded GIF89a splash detection
        val gif = arc.embeddedGifs[3]
        assertNotNull(gif)
        assertTrue(String(gif!!, 0, 6, Charsets.ISO_8859_1) == "GIF89a")
    }

    @Test
    fun verifiesOptionalRetailWbd1DcrIfPresent() {
        val path = System.getenv("WBD1_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
        assertEquals(DcrArchive.KNOWN_WBD1_SHA256, arc.sha256)
        assertEquals(GameVariant.WBD1, arc.detectGameVariant())
        assertFalse(arc.littleEndian)
        assertEquals(1217, arc.dirVersion)
        assertEquals(384, arc.stageWidth)
        assertEquals(264, arc.stageHeight)
        assertEquals(15, arc.frameRate)
        assertEquals(130, arc.bitmaps.size)
        assertEquals(25, arc.richTexts.size)
        assertEquals(9, arc.sounds.size)
        assertTrue(arc.frameSprites.containsKey(arc.labels["RoofBomber1"]!!))
        for (m in arc.bitmaps.keys) {
            val img = arc.decodeBitmapArgb(m, transparentBg = true)
            assertTrue(img.width > 0 && img.height > 0)
        }
        for (m in arc.richTexts.keys) {
            val rt = arc.decodeRichTextArgb(m)
            assertEquals(rt.width * rt.height, rt.argb.size)
        }
        for (skey in arc.sounds.keys) {
            val snd = arc.extractSoundAudio(skey)
            assertEquals("wav", snd.format)
            assertTrue(snd.bytes.size > 44)
            assertEquals("RIFF", String(snd.bytes, 0, 4, Charsets.ISO_8859_1))
            assertEquals("WAVE", String(snd.bytes, 8, 4, Charsets.ISO_8859_1))
        }
    }

    @Test
    fun verifiesOptionalRetailDcrIfPresent() {
        val path = System.getenv("WBD3_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
        assertEquals(DcrArchive.KNOWN_RETAIL_SHA256, arc.sha256)
        assertEquals(GameVariant.WBD3, arc.detectGameVariant())
        assertFalse(arc.littleEndian)
        assertEquals(384, arc.stageWidth)
        assertEquals(264, arc.stageHeight)
        assertEquals(15, arc.frameRate)
        assertEquals(303, arc.bitmaps.size)
        assertEquals(51, arc.richTexts.size)
        assertEquals(25, arc.sounds.size)
        for (m in arc.bitmaps.keys) {
            val img = arc.decodeBitmapArgb(m, transparentBg = true)
            assertTrue(img.width > 0 && img.height > 0)
        }
        for (m in arc.richTexts.keys) {
            val rt = arc.decodeRichTextArgb(m)
            assertEquals(rt.width * rt.height, rt.argb.size)
        }
        for (m in arc.sounds.keys) {
            val mp3 = arc.extractSoundMp3(m)
            assertTrue(mp3.size > 4 && (mp3[0].toInt() and 0xFF) == 0xFF && (mp3[1].toInt() and 0xE0) == 0xE0)
        }
    }

    @Test
    fun verifiesOptionalRetailWbd2DcrIfPresent() {
        val path = System.getenv("WBD2_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
        assertEquals(DcrArchive.KNOWN_WBD2_SHA256, arc.sha256)
        assertEquals(GameVariant.WBD2, arc.detectGameVariant())
        assertTrue(arc.littleEndian)
        assertEquals(384, arc.stageWidth)
        assertEquals(264, arc.stageHeight)
        assertEquals(15, arc.frameRate)
        assertEquals(192, arc.bitmaps.size)
        assertEquals(44, arc.xmedTexts.size)
        assertEquals(2, arc.embeddedGifs.size)
        assertEquals(14, arc.sounds.size)
        for (m in arc.bitmaps.keys) {
            val img = arc.decodeBitmapArgb(m, transparentBg = true)
            assertTrue(img.width > 0 && img.height > 0)
        }
        for (skey in arc.sounds.keys) {
            val mp3 = arc.extractSoundMp3(skey)
            assertTrue(mp3.size > 4 && (mp3[0].toInt() and 0xFF) == 0xFF && (mp3[1].toInt() and 0xE0) == 0xE0)
        }
    }

    @Test
    fun verifiesOptionalRetailWbd4DcrIfPresent() {
        val path = System.getenv("WBD4_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
        assertEquals(DcrArchive.KNOWN_WBD4_SHA256, arc.sha256)
        assertEquals(GameVariant.WBD4, arc.detectGameVariant())
        assertTrue(arc.littleEndian)
        assertEquals(500, arc.stageWidth)
        assertEquals(330, arc.stageHeight)
        assertEquals(15, arc.frameRate)
        assertEquals(492, arc.bitmaps.size)
        assertEquals(57, arc.xmedTexts.size)
        assertEquals(8, arc.embeddedGifs.size)
        assertEquals(24, arc.sounds.size)
        // Secondary castLib 2 ("sounds") lookup
        assertNotNull(arc.soundKeyByName("CLINTON_snd"))
        assertNotNull(arc.soundKeyByName("GATES_APPLE_HIT_snd"))
        assertNotNull(arc.soundKeyByName("ALIEN_snd"))
        for (m in arc.bitmaps.keys) {
            val img = arc.decodeBitmapArgb(m, transparentBg = true)
            assertTrue(img.width > 0 && img.height > 0)
        }
        for (skey in arc.sounds.keys) {
            val mp3 = arc.extractSoundMp3(skey)
            assertTrue(mp3.size > 4 && (mp3[0].toInt() and 0xFF) == 0xFF && (mp3[1].toInt() and 0xE0) == 0xE0)
        }
    }
}

internal object SyntheticDcrBuilder {
    private fun varint(v: Long): ByteArray {
        if (v == 0L) return byteArrayOf(0)
        val tmp = ArrayList<Byte>()
        var cur = v
        tmp.add((cur and 0x7F).toByte())
        cur = cur ushr 7
        while (cur > 0) {
            tmp.add(((cur and 0x7F) or 0x80).toByte())
            cur = cur ushr 7
        }
        tmp.reverse()
        return tmp.toByteArray()
    }

    private fun zlibDeflate(src: ByteArray): ByteArray {
        val def = Deflater()
        def.setInput(src)
        def.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!def.finished()) {
            val n = def.deflate(buf)
            out.write(buf, 0, n)
        }
        def.end()
        return out.toByteArray()
    }

    private fun makeCast(ctype: Int, name: String, spec: ByteArray): ByteArray {
        val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
        val pascal = byteArrayOf(nameBytes.size.toByte()) + nameBytes
        val info = ByteArrayOutputStream()
        val hdr = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN).putInt(0, 32).array()
        info.write(hdr)
        val tbl = ByteBuffer.allocate(2 + 12).order(ByteOrder.BIG_ENDIAN)
            .putShort(2).putInt(0).putInt(0).putInt(pascal.size).array()
        info.write(tbl)
        info.write(pascal)
        val infoBytes = info.toByteArray()
        val out = ByteBuffer.allocate(12 + infoBytes.size + spec.size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(ctype).putInt(infoBytes.size).putInt(spec.size)
        out.put(infoBytes).put(spec)
        return out.array()
    }

    private fun bmSpec(w: Int, h: Int, regX: Int, regY: Int, bpp: Int, pal: Int): ByteArray {
        val pitch = if (bpp == 16) w * 2 else ((w + 1) and 0xFFFE)
        return ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN)
            .putShort(pitch.toShort())
            .putShort(0).putShort(0).putShort(h.toShort()).putShort(w.toShort())
            .putInt(0).putInt(0)
            .putShort(regY.toShort()).putShort(regX.toShort())
            .putShort(bpp.toShort()).putShort(0).putShort(pal.toShort())
            .array()
    }

    fun build(includeGameplaySprites: Boolean = false): ByteArray {
        val clut = ByteArray(256 * 6)
        ByteBuffer.wrap(clut).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0, 0xFFFF.toShort()); putShort(2, 0xFFFF.toShort()); putShort(4, 0xFFFF.toShort())
            putShort(6, 0xFFFF.toShort()); putShort(8, 0); putShort(10, 0)
            putShort(12, 0); putShort(14, 0); putShort(16, 0xFFFF.toShort())
        }

        val bm8Bitd = byteArrayOf(1, 0, 1, 1, 2, 1)
        val bm16Bitd = byteArrayOf(0x7F, 0x7C, 0xFF.toByte(), 0x00)
        val rtSpec = ByteArray(34).also {
            it[25] = 0xFF.toByte(); it[26] = 0xFF.toByte(); it[27] = 0x99.toByte()
        }
        val rte1 = "Hi".toByteArray(Charsets.ISO_8859_1)
        val rte2 = ByteBuffer.allocate(6 + 10).order(ByteOrder.BIG_ENDIAN)
            .putShort(4).putShort(2).putShort(4)
            .put(byteArrayOf(0, 1, 15, 2, 0, 0, 15, 4, 0, 0)).array()

        val dbTxt = (
            "--Synthetic\r~\r1,#FRAME\rStartScreen\r" +
                "#BUTTON,#STANDARD,10,10,50,30,bu-st1,30,20,#NORMAL,#NEWGAME,0,#RETURN\rStart\r~\r" +
                "10,#ROOFBOMBER\rRoofBomber1\r" +
                "#BUTTON,#STANDARD,-1,-1,0,0,dot,-1000,-1,#INACTIVE,#NOTHING,0,#NONE\rLevel 1\r" +
                "2,#EGG,60\r#Cab,4\r#WINDOWGUY,2\r~\r" +
                "11,#ROOFTALLY\rRoofTally\r" +
                "#BUTTON,#STANDARD,230,177,300,205,bu-ok1,265,191,#NORMAL,#mAdvanceActivity,0,#RETURN\rTally\r^\r"
            ).toByteArray(Charsets.ISO_8859_1)
        val stxt = ByteBuffer.allocate(12 + dbTxt.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(12).putInt(dbTxt.size).putInt(0).put(dbTxt).array()

        val swa = ByteArray(40) + byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x40, 0xC4.toByte(), 0, 1, 2, 3)

        val drcf = ByteArray(84).also {
            val bb = ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN)
            bb.putShort(0, 84); bb.putShort(2, 1223)
            bb.putShort(4, 0); bb.putShort(6, 0); bb.putShort(8, 264); bb.putShort(10, 384)
            bb.putShort(36, 1223); bb.putShort(54, 15)
        }

        val vwlb = ByteBuffer.allocate(14 + 22).order(ByteOrder.BIG_ENDIAN)
            .putShort(2).putShort(10).putShort(0).putShort(27).putShort(11).putShort(0).putShort(22)
            .put("StartScreenRoofBomber1".toByteArray(Charsets.ISO_8859_1)).array()

        val chunks = ArrayList<Quad>()
        val casIds = ArrayList<Int>()
        val keyRecs = ArrayList<Triple<Int, Int, String>>()

        fun addMember(castRid: Int, ctype: Int, name: String, spec: ByteArray, payloads: List<Pair<String, Pair<Int, ByteArray>>>) {
            casIds.add(castRid)
            chunks.add(Quad(castRid, "CASt", makeCast(ctype, name, spec), 0))
            for ((tag, pair) in payloads) {
                val (prid, bytes) = pair
                keyRecs.add(Triple(prid, castRid, tag))
                chunks.add(Quad(prid, tag, bytes, if (tag == "snd ") 1 else 0))
            }
        }

        addMember(10, 4, "TestPal", ByteArray(0), listOf("CLUT" to (20 to clut)))
        addMember(11, 1, "Spr8", bmSpec(2, 2, 1, 1, 8, 1), listOf("BITD" to (21 to bm8Bitd)))
        addMember(12, 1, "Spr16", bmSpec(2, 1, 0, 0, 16, -101), listOf("BITD" to (22 to bm16Bitd)))
        addMember(13, 12, "Lbl", rtSpec, listOf("RTE1" to (23 to rte1), "RTE2" to (24 to rte2)))
        addMember(14, 3, "Main Activity DB", ByteArray(0), listOf("STXT" to (25 to stxt)))
        addMember(15, 6, "Splat2.AIF", ByteArray(0), listOf("snd " to (26 to swa)))

        if (includeGameplaySprites) {
            var nextCast = 200
            var nextBitd = 500
            fun addBox(name: String, w: Int, h: Int, rx: Int, ry: Int, frames: Int = 1) {
                val pitch = (w + 1) and 0xFFFE
                val pixels = ByteArray(pitch * h) { 1 }
                for (f in 0 until frames) {
                    val nm = if (f == 0) name else ""
                    addMember(nextCast++, 1, nm, bmSpec(w, h, rx, ry, 8, 1), listOf("BITD" to (nextBitd++ to pixels)))
                }
            }
            addBox("Center Bomber", 26, 47, 11, 23, frames = 4)
            addBox("Bomber_Duck", 23, 10, 12, -14)
            addBox("BomberDie1", 26, 53, 13, 29, frames = 2)
            addBox("Egg1", 10, 13, 5, 6, frames = 7)
            addBox("Tomato1", 19, 18, 9, 9, frames = 7)
            addBox("LBndPlane1", 45, 19, 22, 9, frames = 3)
            addBox("RBndPlane1", 45, 19, 22, 9, frames = 3)
            addBox("LBoundCab1", 60, 40, 30, 20, frames = 2)
            addBox("RBoundCab1", 60, 40, 30, 20, frames = 2)
            addBox("LBound Cop Car 1", 60, 40, 30, 20, frames = 4)
            addBox("RBound Cop Car 1", 60, 40, 30, 20, frames = 4)
            addBox("LBoundOldLady1", 40, 60, 20, 30, frames = 10)
            addBox("RBoundOldLady1", 40, 60, 20, 30, frames = 10)
            addBox("Window Guy 1", 30, 30, 15, 15, frames = 5)
            addBox("Pilot Window Guy 1", 30, 30, 15, 15, frames = 8)
        }

        val cas = ByteBuffer.allocate(casIds.size * 4).order(ByteOrder.BIG_ENDIAN).apply {
            for (id in casIds) putInt(id)
        }.array()
        val key = ByteBuffer.allocate(12 + keyRecs.size * 12).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(12).putShort(12).putInt(keyRecs.size).putInt(keyRecs.size)
            for ((s, c, t) in keyRecs) {
                putInt(s).putInt(c).put(t.toByteArray(Charsets.ISO_8859_1))
            }
        }.array()

        chunks.add(0, Quad(100, "CAS*", cas, 0))
        chunks.add(0, Quad(101, "KEY*", key, 0))
        chunks.add(0, Quad(102, "VWLB", vwlb, 0))
        chunks.add(0, Quad(103, "DRCF", drcf, 0))

        val fgei = ByteArrayOutputStream()
        val abmpEnt = ByteArrayOutputStream()
        for (c in chunks) {
            val comp = if (c.ctype == 0) zlibDeflate(c.payload) else c.payload
            val off = fgei.size().toLong()
            fgei.write(comp)
            abmpEnt.write(varint(c.rid.toLong()))
            abmpEnt.write(varint(off))
            abmpEnt.write(varint(comp.size.toLong()))
            abmpEnt.write(varint(c.payload.size.toLong()))
            abmpEnt.write(varint(c.ctype.toLong()))
            abmpEnt.write(c.tag.toByteArray(Charsets.ISO_8859_1))
        }

        val abmpUncomp = ByteArrayOutputStream().apply {
            write(varint(0)); write(varint(0)); write(varint(chunks.size.toLong()))
            write(abmpEnt.toByteArray())
        }.toByteArray()
        val abmpComp = ByteArrayOutputStream().apply {
            write(varint(0)); write(varint(abmpUncomp.size.toLong()))
            write(zlibDeflate(abmpUncomp))
        }.toByteArray()
        val fver = varint(0x500) + varint(1) + varint(1223)

        val body = ByteArrayOutputStream().apply {
            write("FGDM".toByteArray(Charsets.ISO_8859_1))
            write("Fver".toByteArray(Charsets.ISO_8859_1)); write(varint(fver.size.toLong())); write(fver)
            write("ABMP".toByteArray(Charsets.ISO_8859_1)); write(varint(abmpComp.size.toLong())); write(abmpComp)
            write("FGEI".toByteArray(Charsets.ISO_8859_1)); write(varint(0)); write(fgei.toByteArray())
        }.toByteArray()

        return ByteBuffer.allocate(8 + body.size).order(ByteOrder.BIG_ENDIAN)
            .put("RIFX".toByteArray(Charsets.ISO_8859_1)).putInt(body.size).put(body).array()
    }

    /** Build a minimal valid Director 7 little-endian XFIR/MDGF archive with 32-bit BITD, XMED text, and GIF89a. */
    fun buildDirector7Xfir(): ByteArray {
        val bm32Spec = ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN)
            .putShort(8) // pitch = 2 pixels * 4 bytes
            .putShort(0).putShort(0).putShort(1).putShort(2) // rect 2x1
            .putInt(0).putInt(0)
            .putShort(0).putShort(0) // regY, regX
            .put(0).put(32) // D7 flags=0, bpp=32 in spec[23]
            .putShort(0).putShort(-101)
            .array()
        // Planar A, R, G, B for 2 pixels: px0=(255,255,255,255) white, px1=(255,0,255,0) green
        val bm32Bitd = byteArrayOf(
            0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0x00,
            0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0x00,
        )
        val xmedText = byteArrayOf(0x03, '0'.code.toByte(), '0'.code.toByte(), '0'.code.toByte(), '2'.code.toByte(), 0x00) +
            "a,Hello WBD4".toByteArray(Charsets.ISO_8859_1)
        val gif89a = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000;".toByteArray(Charsets.ISO_8859_1)

        val drcf = ByteArray(84).also {
            val bb = ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN)
            bb.putShort(0, 84); bb.putShort(2, 1406)
            bb.putShort(4, 0); bb.putShort(6, 0); bb.putShort(8, 330); bb.putShort(10, 500)
            bb.putShort(36, 1406); bb.putShort(54, 15)
        }

        val chunks = ArrayList<Quad>()
        val casIds = listOf(10, 11, 12)
        val keyRecs = listOf(
            Triple(20, 10, "BITD"),
            Triple(21, 11, "XMED"),
            Triple(22, 12, "XMED"),
        )
        val cas = ByteBuffer.allocate(casIds.size * 4).order(ByteOrder.BIG_ENDIAN).apply {
            for (id in casIds) putInt(id)
        }.array()
        // KEY* uses file endianness (little-endian for XFIR, tags reversed on disk)
        val key = ByteBuffer.allocate(12 + keyRecs.size * 12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(12).putShort(12).putInt(keyRecs.size).putInt(keyRecs.size)
            for ((s, c, t) in keyRecs) {
                putInt(s).putInt(c).put(t.reversed().toByteArray(Charsets.ISO_8859_1))
            }
        }.array()

        chunks.add(Quad(103, "DRCF", drcf, 0))
        chunks.add(Quad(101, "KEY*", key, 0))
        chunks.add(Quad(100, "CAS*", cas, 0))
        chunks.add(Quad(10, "CASt", makeCast(1, "Spr32", bm32Spec), 0))
        chunks.add(Quad(11, "CASt", makeCast(15, "TxtD7", ByteArray(0)), 0))
        chunks.add(Quad(12, "CASt", makeCast(15, "SplashGif", ByteArray(0)), 0))
        chunks.add(Quad(20, "BITD", bm32Bitd, 0))
        chunks.add(Quad(21, "XMED", xmedText, 0))
        chunks.add(Quad(22, "XMED", gif89a, 0))

        val fgei = ByteArrayOutputStream()
        val abmpEnt = ByteArrayOutputStream()
        for (c in chunks) {
            val comp = zlibDeflate(c.payload)
            val off = fgei.size().toLong()
            fgei.write(comp)
            abmpEnt.write(varint(c.rid.toLong()))
            abmpEnt.write(varint(off))
            abmpEnt.write(varint(comp.size.toLong()))
            abmpEnt.write(varint(c.payload.size.toLong()))
            abmpEnt.write(varint(0))
            // XFIR reverses 4-char tags in ABMP
            abmpEnt.write(c.tag.reversed().toByteArray(Charsets.ISO_8859_1))
        }

        val abmpUncomp = ByteArrayOutputStream().apply {
            write(varint(0)); write(varint(0)); write(varint(chunks.size.toLong()))
            write(abmpEnt.toByteArray())
        }.toByteArray()
        val abmpComp = ByteArrayOutputStream().apply {
            write(varint(0)); write(varint(abmpUncomp.size.toLong()))
            write(zlibDeflate(abmpUncomp))
        }.toByteArray()
        val fver = varint(0x500) + varint(1) + varint(1406)

        val body = ByteArrayOutputStream().apply {
            write("MDGF".toByteArray(Charsets.ISO_8859_1))
            write("revF".toByteArray(Charsets.ISO_8859_1)); write(varint(fver.size.toLong())); write(fver)
            write("PMBA".toByteArray(Charsets.ISO_8859_1)); write(varint(abmpComp.size.toLong())); write(abmpComp)
            write("IEGF".toByteArray(Charsets.ISO_8859_1)); write(varint(0)); write(fgei.toByteArray())
        }.toByteArray()

        return ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
            .put("XFIR".toByteArray(Charsets.ISO_8859_1)).putInt(body.size).put(body).array()
    }

    private data class Quad(val rid: Int, val tag: String, val payload: ByteArray, val ctype: Int)
}

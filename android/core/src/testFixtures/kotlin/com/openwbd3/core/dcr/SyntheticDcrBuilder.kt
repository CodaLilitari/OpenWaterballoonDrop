package com.openwbd3.core.dcr

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

object SyntheticDcrBuilder {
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

    private fun macSound(stereo: Boolean): ByteArray {
        val data = if (stereo) byteArrayOf(0x12, 0x34, -1, -2, 0, 0, 1, 2) else byteArrayOf(0, -128, -1, 64)
        return ByteBuffer.allocate(78 + data.size).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0, 2) // Macintosh snd Format 2 with one buffer command
            putShort(4, 1)
            putShort(6, 0x8051.toShort())
            putInt(10, 14)
            putInt(18, if (stereo) 2 else 1)
            putInt(22, 22050 shl 16)
            put(34, -1) // extended sound header
            putInt(36, if (stereo) 2 else 4)
            putShort(62, (if (stereo) 16 else 8).toShort())
            position(78)
            put(data)
        }.array()
    }

    private fun director5Score(): ByteArray {
        // Frame 10 defines a sprite. Frame 27 moves it and introduces a second one.
        val buffer = ByteBuffer.allocate(160).order(ByteOrder.BIG_ENDIAN)
        fun sprite(x: Short, y: Short) {
            buffer.put(1).put(36).putShort(1).putShort(2).putInt(0)
                .put(22).put(33).putShort(y).putShort(x).putShort(2).putShort(2).putInt(0)
        }
        with(buffer) {
            putInt(0).putInt(20).putInt(27).putShort(7).putShort(24).putShort(50).putShort(0)
            repeat(9) { putShort(2) }
            putShort(30).putShort(24).putShort(48)
            sprite(14, 39)
            repeat(16) { putShort(2) }
            putShort(36).putShort(2).putShort(62).putShort(123)
            putShort(24).putShort(240)
            sprite(280, 100)
            putInt(0, position())
        }
        return buffer.array().copyOf(buffer.position())
    }

    // Match the version and byte order of each title, with synthetic game data.
    fun build(
        includeGameplaySprites: Boolean = false,
        levelCount: Int = 1,
        variant: GameVariant = GameVariant.WBD3,
        hasActivityDatabase: Boolean = true,
        stereo: Boolean = false,
        mpegFrames: ByteArray? = null,
        separateSoundCast: Boolean = false,
    ): ByteArray {
        val director5 = variant == GameVariant.WBD1
        val version: Short = when (variant) {
            GameVariant.WBD1 -> 1217
            GameVariant.WBD3 -> 1223
            GameVariant.WBD2, GameVariant.WBD4 -> 1406
        }
        val order = if (version.toInt() == 1406) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val clut = ByteArray(256 * 6)
        ByteBuffer.wrap(clut).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0, 0xFFFF.toShort()); putShort(2, 0xFFFF.toShort()); putShort(4, 0xFFFF.toShort())
            putShort(6, 0xFFFF.toShort()); putShort(8, 0); putShort(10, 0)
            putShort(12, 0); putShort(14, 0); putShort(16, 0xFFFF.toShort())
        }

        val bm8Bitd = if (director5) byteArrayOf(1, 0, -1, 1, -1, 0) else byteArrayOf(1, 0, 1, 1, 2, 1)
        val bm16Bitd = byteArrayOf(0x7F, 0x7C, 0xFF.toByte(), 0x00)
        val rtSpec = ByteArray(34).also {
            it[25] = 0xFF.toByte(); it[26] = 0xFF.toByte(); it[27] = 0x99.toByte()
        }
        val rte1 = "Hi".toByteArray(Charsets.ISO_8859_1)
        val rte2 = ByteBuffer.allocate(6 + 10).order(ByteOrder.BIG_ENDIAN)
            .putShort(4).putShort(2).putShort(4)
            .put(byteArrayOf(0, 1, 15, 2, 0, 0, 15, 4, 0, 0)).array()

        val waves = if (variant == GameVariant.WBD3) "#Cab,4\r#WINDOWGUY,2\r" else ""
        val levels = (1..levelCount).joinToString("") { level ->
            "${10 + (level - 1) * 3},#ROOFBOMBER\rRoofBomber1\r" +
                "#BUTTON,#STANDARD,-1,-1,0,0,dot,-1000,-1,#INACTIVE,#NOTHING,0,#NONE\rLevel $level\r" +
                "2,#EGG,60\r$waves~\r"
        }
        val dbTxt = (
            "--Synthetic\r~\r1,#FRAME\rStartScreen\r" +
                "#BUTTON,#STANDARD,10,10,50,30,bu-st1,30,20,#NORMAL,#NEWGAME,0,#RETURN\rStart\r~\r" +
                levels +
                "11,#ROOFTALLY\rRoofTally\r" +
                "#BUTTON,#STANDARD,230,177,300,205,bu-ok1,265,191,#NORMAL,#mAdvanceActivity,0,#RETURN\rTally\r^\r"
            ).toByteArray(Charsets.ISO_8859_1)
        val stxt = ByteBuffer.allocate(12 + dbTxt.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(12).putInt(dbTxt.size).putInt(0).put(dbTxt).array()

        val swa = ByteArray(40) + (mpegFrames ?: byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x40, 0xC4.toByte(), 0, 1, 2, 3))

        val drcf = ByteArray(if (director5) 80 else 84).also {
            val bb = ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN)
            bb.putShort(0, it.size.toShort()); bb.putShort(2, version)
            bb.putShort(8, (if (variant == GameVariant.WBD4) 330 else 264).toShort())
            bb.putShort(10, (if (variant == GameVariant.WBD4) 500 else 384).toShort())
            bb.putShort(36, version); bb.putShort(54, 15)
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
                chunks.add(Quad(prid, tag, bytes, if (tag == "snd " && !director5) 1 else 0))
            }
        }

        addMember(10, 4, "TestPal", ByteArray(0), listOf("CLUT" to (20 to clut)))
        addMember(11, 1, "Spr8", bmSpec(2, 2, 1, 1, 8, if (director5) -101 else 1), listOf("BITD" to (21 to bm8Bitd)))
        addMember(12, 1, "Spr16", bmSpec(2, 1, 0, 0, 16, -101), listOf("BITD" to (22 to bm16Bitd)))
        addMember(13, 12, "Lbl", rtSpec, listOf("RTE1" to (23 to rte1), "RTE2" to (24 to rte2)))
        addMember(14, 3, if (hasActivityDatabase) "Main Activity DB" else "Notes", ByteArray(0), listOf("STXT" to (25 to stxt)))
        addMember(15, 6, "Splat2.AIF", ByteArray(0), listOf("snd " to (26 to if (director5) macSound(stereo) else swa)))
        if (separateSoundCast) {
            // Drop 4 keeps its sounds in a second cast. Include an unreferenced clip and an empty slot.
            casIds[5] = 0
            val secondary = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
                .putInt(15).putInt(16).putInt(17).putInt(18).array()
            chunks.add(Quad(105, "CAS*", secondary, 0))
            keyRecs.add(Triple(100, 1024, "CAS*"))
            keyRecs.add(Triple(105, 2048, "CAS*"))
            for ((id, bytes) in listOf(16 to swa, 17 to ByteArray(0), 18 to ByteArray(0))) {
                val rid = id + 11
                val label = if (id == 18) "Splat2.AIF" else ""
                chunks.add(Quad(id, "CASt", makeCast(6, label, ByteArray(0)), 0))
                keyRecs.add(Triple(rid, id, "snd "))
                chunks.add(Quad(rid, "snd ", bytes, if (id == 18) 0 else 1))
            }
        }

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
            if (director5) {
                addBox("PACGUY1", 36, 52, 18, 49, frames = 8)
            } else if (variant == GameVariant.WBD2) {
                addBox("NewGame Button1", 40, 20, 20, 10)
            } else {
                addBox("LBndPlane1", 45, 19, 22, 9, frames = 3)
                addBox("RBndPlane1", 45, 19, 22, 9, frames = 3)
            }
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
        val key = ByteBuffer.allocate(12 + keyRecs.size * 12).order(order).apply {
            putShort(12).putShort(12).putInt(keyRecs.size).putInt(keyRecs.size)
            for ((s, c, t) in keyRecs) {
                putInt(s).putInt(c).put(tag(t, order))
            }
        }.array()

        chunks.add(0, Quad(100, "CAS*", cas, 0))
        chunks.add(0, Quad(101, "KEY*", key, 0))
        chunks.add(0, Quad(102, "VWLB", vwlb, 0))
        chunks.add(0, Quad(103, if (director5) "VWCF" else "DRCF", drcf, 0))
        if (director5) chunks.add(Quad(104, "VWSC", director5Score(), 0))

        return movie(chunks, version, order)
    }

    private fun tag(value: String, order: ByteOrder): ByteArray =
        (if (order == ByteOrder.LITTLE_ENDIAN) value.reversed() else value).toByteArray(Charsets.ISO_8859_1)

    private fun movie(chunks: List<Quad>, version: Short, order: ByteOrder): ByteArray {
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
            abmpEnt.write(tag(c.tag, order))
        }

        val abmpUncomp = ByteArrayOutputStream().apply {
            write(varint(0)); write(varint(0)); write(varint(chunks.size.toLong()))
            write(abmpEnt.toByteArray())
        }.toByteArray()
        val abmpComp = ByteArrayOutputStream().apply {
            write(varint(0)); write(varint(abmpUncomp.size.toLong()))
            write(zlibDeflate(abmpUncomp))
        }.toByteArray()
        val fver = varint(0x500) + varint(1) + varint(version.toLong())

        val body = ByteArrayOutputStream().apply {
            write(tag("FGDM", order))
            write(tag("Fver", order)); write(varint(fver.size.toLong())); write(fver)
            write(tag("ABMP", order)); write(varint(abmpComp.size.toLong())); write(abmpComp)
            write(tag("FGEI", order)); write(varint(0)); write(fgei.toByteArray())
        }.toByteArray()

        return ByteBuffer.allocate(8 + body.size).order(order)
            .put(tag("RIFX", order)).putInt(body.size).put(body).array()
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

        return movie(chunks, 1406, ByteOrder.LITTLE_ENDIAN)
    }

    private data class Quad(val rid: Int, val tag: String, val payload: ByteArray, val ctype: Int)
}

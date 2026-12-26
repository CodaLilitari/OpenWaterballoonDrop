package com.openwbd3.core.dcr

import com.openwbd3.core.db.ActivityDatabase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun retailArchive(game: GameVariant): DcrArchive {
    val variable = "${game.name}_DCR"
    val path = System.getenv(variable).orEmpty()
    assumeTrue("Set $variable to run the retail check", path.isNotBlank())
    val file = File(path)
    assertTrue("$variable does not point to a file", file.isFile)
    return DcrArchive(file.readBytes())
}

class DcrArchiveTest {
    @Test
    fun director5AppliesDeltasAndTheSystemPalette() {
        val arc = DcrArchive(SyntheticDcrBuilder.build(variant = GameVariant.WBD1))
        assertEquals(1217, arc.dirVersion)
        assertEquals(GameVariant.WBD1, arc.detectGameVariant())
        val title = arc.frameSprites.getValue(arc.labels.getValue("StartScreen"))
        val roof = arc.frameSprites.getValue(arc.labels.getValue("RoofBomber1"))
        assertEquals(14, title.single().locH)
        assertEquals(listOf(1, 9), roof.map { it.channel })
        assertEquals(listOf(123, 280), roof.map { it.locH })
        assertEquals(listOf(39, 100), roof.map { it.locV })
        assertEquals(2, roof.first().memberNum)
        assertEquals(33, roof.last().bg)
        val pixels = arc.decodeBitmapArgb(2, true).argb
        assertEquals(0, pixels[0] ushr 24)
        assertEquals(0xFF000000.toInt(), pixels[1])
    }

    @Test
    fun director5WrapsMonoAndByteSwapsStereoAsWav() {
        for (stereo in listOf(false, true)) {
            val arc = DcrArchive(SyntheticDcrBuilder.build(variant = GameVariant.WBD1, stereo = stereo))
            val audio = arc.extractSoundAudio(arc.sounds.keys.single())
            assertEquals("wav", audio.format)
            val header = ByteBuffer.wrap(audio.bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(if (stereo) 2 else 1, header.getShort(22).toInt())
            assertEquals(if (stereo) 16 else 8, header.getShort(34).toInt())
            assertEquals(22050, header.getInt(24))
            val pcm = if (stereo) byteArrayOf(0x34, 0x12, -2, -1, 0, 0, 2, 1) else byteArrayOf(0, -128, -1, 64)
            assertEquals(pcm.size, header.getInt(40))
            assertArrayEquals(pcm, audio.bytes.copyOfRange(44, audio.bytes.size))
        }
    }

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
        val arc = retailArchive(GameVariant.WBD1)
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
        val arc = retailArchive(GameVariant.WBD3)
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
        val arc = retailArchive(GameVariant.WBD2)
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
        val arc = retailArchive(GameVariant.WBD4)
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

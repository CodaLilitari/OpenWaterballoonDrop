package com.openwbd3.core.media

import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.RenderSprite
import org.junit.Assert.*
import org.junit.Test

class PictureTest {
    @Test fun diagonalEdgesGainSubpixelsWithoutChangingPaletteOrLeavingWhiteFringes() {
        val a = 0x00ffffff
        val b = 0xff4ae4ff.toInt()
        val original = DecodedImage(3, 3, intArrayOf(a,b,b, b,b,a, b,a,a))
        val hd = upscale2x(original)
        assertEquals(6, hd.width)
        assertEquals(6, hd.height)
        assertEquals(0, hd.argb[3 * 6 + 3])
        assertEquals(b, hd.argb[2 * 6 + 2])
        assertTrue(hd.argb.all { it == b || it == 0 })
        assertEquals(a, original.argb.first())
        assertArrayEquals(IntArray(4) { b }, upscale2x(DecodedImage(1, 1, intArrayOf(b))).argb)
    }

    @Test fun cachePreservesInkRegistrationAndOriginalGeometry() {
        val archive = DcrArchive(SyntheticDcrBuilder.build(true))
        val bank = TextureBank(archive, { null }, { it })
        val sprite = RenderSprite(2, 18, 9, true)
        val classic = checkNotNull(bank.get(sprite))
        assertEquals(2, classic.image.width)
        bank.configure(true, null)
        val hd = checkNotNull(bank.get(sprite))
        assertEquals(4, hd.image.width)
        assertEquals(2, hd.width)
        assertEquals(2, hd.height)
        assertEquals(1, hd.regX)
        assertEquals(1, hd.regY)
        assertSame(hd, bank.get(sprite))
        assertEquals(0, hd.image.argb[0] ushr 24)
        assertEquals(255, bank.get(sprite.copy(transparentBg = false))!!.image.argb[0] ushr 24)
        val label = bank.get(sprite.copy(memberNum = 4, isRichText = true))!!
        assertEquals(4, label.width)
        assertEquals(8, label.image.width)
        val mask = archive.decodeRichTextArgb(4)
        for (y in 0 until label.image.height) for (x in 0 until label.image.width) {
            assertEquals(mask.argb[(y / 2) * mask.width + x / 2], label.image.argb[y * 8 + x])
        }
        bank.configure(false, null)
        assertArrayEquals(classic.image.argb, bank.get(sprite)!!.image.argb)
    }

    @Test fun scalingIsOptInAndNeverCropsASmallWindow() {
        assertEquals(Picture.CLASSIC, Enhancements().picture)
        assertFalse(Enhancements().hdSound)
        assertFalse(Enhancements().hdTextures)
        assertEquals(1.75, Picture.CLASSIC.scale(1.75), 0.0)
        assertEquals(1.75, Picture.SMOOTH.scale(1.75), 0.0)
        assertEquals(2.0, Picture.INTEGER.scale(2.95), 0.0)
        assertEquals(0.8, Picture.INTEGER.scale(0.8), 0.0)
        assertEquals(Picture.CLASSIC, Picture.parse("obsolete"))
        assertFalse(Picture.CLASSIC.filter(false, 8.0, 8.0, 12, 12))
        assertFalse(Picture.CLASSIC.filter(true, 12.0, 12.0, 12, 12))
        assertTrue(Picture.CLASSIC.filter(true, 12.0, 11.0, 12, 12))
        assertTrue(Picture.INTEGER.filter(true, 8.0, 8.0, 12, 12))
        assertTrue(Picture.SMOOTH.filter(false, 32.0, 32.0, 12, 12))
    }
}

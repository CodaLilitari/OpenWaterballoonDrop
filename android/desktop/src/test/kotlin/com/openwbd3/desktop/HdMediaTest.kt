package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.RenderSprite
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.media.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Point
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

class HdMediaTest {
    @get:Rule val temp = TemporaryFolder()
    private val movie = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1))
    private val teal = 0xff48eddb.toInt()
    private val gold = 0xffffd955.toInt()

    private fun png(w: Int = 4, h: Int = 4, fill: Int = teal): ByteArray {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) image.setRGB(x, y, if (x < w / 2) fill else 0x00ffffff)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun pack(vararg items: Pair<String, ByteArray>, hash: String = movie.sha256): HdPack {
        val zip = temp.newFile()
        ZipOutputStream(zip.outputStream()).use { out ->
            fun entry(path: String, data: ByteArray) {
                out.putNextEntry(ZipEntry(path))
                out.write(data)
                out.closeEntry()
            }
            entry("movie.sha256", hash.toByteArray())
            for ((name, content) in items) entry(name, content)
        }
        return HdPack.read(zip, movie, ::decodeImage)
    }

    @Test fun aCustomTextureDoesNotChangeScaleRegistrationFlipBlendOrHitBox() {
        val custom = pack("textures/2.png" to png(), "textures/2-opaque.png" to png(6, 6, gold))
        val engine = Wbd3Engine(movie)
        val stage = Stage(movie)
        val sprite = RenderSprite(2, 6, 6, true)
        val frame = engine.buildRenderFrame().copy(sprites = listOf(
            sprite, sprite.copy(locH = 12, flipH = true), sprite.copy(locH = 18, blend = 50),
            sprite.copy(locH = 24, transparentBg = false),
        ), texts = emptyList())
        fun draw(options: Enhancements): BufferedImage {
            stage.configure(MediaState.classic.change(movie, options, custom))
            val canvas = BufferedImage(1546, 1056, BufferedImage.TYPE_INT_RGB)
            val g = canvas.createGraphics()
            g.color = Color.GREEN
            g.fillRect(0, 0, canvas.width, canvas.height)
            stage.draw(g, fitStage(canvas.width, canvas.height, 384, 264, options.picture), frame)
            g.dispose()
            return canvas
        }
        val hd = draw(Enhancements(hdTextures = true))
        assertEquals(Color.GREEN.rgb, hd.getRGB(4, 22))
        assertEquals(Color.BLACK.rgb, hd.getRGB(24, 22))
        assertEquals(teal, hd.getRGB(25, 22))
        assertEquals(Color.BLACK.rgb, hd.getRGB(29, 22))
        assertEquals(Color.BLACK.rgb, hd.getRGB(25, 28))
        assertEquals(Color.BLACK.rgb, hd.getRGB(49, 22))
        assertEquals(teal, hd.getRGB(53, 22))
        assertTrue(Color(hd.getRGB(73, 22)).green in 117..120)
        assertEquals(gold, hd.getRGB(97, 22))
        val smooth = draw(Enhancements(true, Picture.SMOOTH))
        val boundary = Color(smooth.getRGB(29, 22))
        assertTrue(boundary.green in 1..230)
        assertTrue(boundary.red < boundary.green / 2) // no white fringe
        val original = draw(Enhancements())
        assertNotEquals(teal, original.getRGB(25, 22))
        val integer = fitStage(1000, 700, 384, 264, Picture.INTEGER)
        assertEquals(Rectangle(116, 86, 768, 528), integer)
        assertEquals(Point(5, 5), integer.stagePoint(Point(126, 96), 384, 264))
        assertEquals(fitStage(300, 200, 384, 264), fitStage(300, 200, 384, 264, Picture.INTEGER))
    }

    @Test fun wholePixelsAndHitTestingSurviveFractionalDesktopScaling() {
        val rect = fitStage(960, 700, 384, 264, Picture.INTEGER, pixelRatio = 1.25)
        assertEquals(3.0, rect.width * 1.25 / 384, 1e-8)
        assertEquals(3.0, rect.height * 1.25 / 264, 1e-8)
        assertNull(rect.stagePoint(Point(19, 34), 384, 264))
        assertEquals(Point(0, 0), rect.stagePoint(Point(20, 34), 384, 264))
        assertEquals(Point(5, 5), rect.stagePoint(Point(32, 46), 384, 264))
        val custom = pack("textures/2.png" to png())
        val stage = Stage(movie)
        stage.configure(MediaState.classic.change(movie, Enhancements(true, Picture.INTEGER), custom))
        val frame = Wbd3Engine(movie).buildRenderFrame().copy(
            sprites = listOf(RenderSprite(2, 6, 6, true)), texts = emptyList())
        val img = BufferedImage(1200, 875, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.scale(1.25, 1.25)
        stage.draw(g, rect, frame)
        g.dispose()
        // The one-pixel stroke at game X = 5 occupies exactly three physical pixels.
        assertEquals(listOf(39, 40, 41), (0 until img.width).filter { img.getRGB(it, 57) == teal })
    }

    @Test fun packRejectsUnrelatedOversizeOrAmbiguousInputs() {
        val name = "textures/2.png"
        assertThrows(IllegalArgumentException::class.java) { pack(name to png(), hash = "0".repeat(64)) }
        for (bad in listOf(name to png(4, 5), name to png(10, 10), name to ByteArray(80),
            "textures/9999.png" to png(), "sounds/6.wav" to ByteArray(44), "sounds/1.wav" to ByteArray(44))) {
            assertThrows(IllegalArgumentException::class.java) { pack(bad) }
        }
        assertThrows(IllegalStateException::class.java) { pack("../not-an-entry.png" to png()) }
        assertThrows(IllegalStateException::class.java) { pack("textures/02.png" to png()) }
        val header = png().also { it[16] = 0x7f }
        assertThrows(IllegalArgumentException::class.java) { pack(name to header) }
    }

    @Test fun portablePacksRoundTripAllTitlesAndCannotOverwriteFiles() {
        val emptyMp3 = byteArrayOf(-1, -13, 0x40, -60) + ByteArray(100)
        for (game in GameVariant.entries) {
            val archive = DcrArchive(SyntheticDcrBuilder.build(true, variant = game, mpegFrames = emptyMp3 + emptyMp3))
            val path = temp.root.toPath().resolve("${game.id}.zip")
            assertEquals(1, exportSounds(archive, path))
            val backup = Files.readAllBytes(path)
            assertThrows(IllegalArgumentException::class.java) { exportSounds(archive, path) }
            assertArrayEquals(backup, Files.readAllBytes(path))
            val pack = HdPack.read(path.toFile(), archive, ::decodeImage)
            assertEquals(1, pack.soundCount)
            assertEquals(0, pack.textureCount)
            val options = Enhancements().withPack(pack)
            assertFalse(options.hdTextures)
            assertTrue(options.hdSound)
            val original = EnhancedEffects.prepare(archive)
            val state = MediaState.classic.change(archive, options, pack)
            val hd = checkNotNull(state.effects?.get(SoundId.MISS))
            assertEquals(48000, hd.rate)
            assertArrayEquals(original[SoundId.MISS]!!.bytes, hd.bytes)
            assertSame(state.effects, state.change(archive, options.copy(picture = Picture.SMOOTH)).effects)
            assertNull(state.change(archive, Enhancements()).effects)
            if (game == GameVariant.WBD1) {
                val wav = ZipFile(path.toFile()).use { it.getInputStream(it.getEntry("sounds/6.wav")).readBytes() }
                val wrongRate = wav.clone().apply { this[24] = 0 }
                val wrongLength = wav.copyOf(wav.size - 6).apply { this[4] = (size - 8).toByte(); this[40] = (size - 44).toByte() }
                for (bad in listOf(wrongRate, wrongLength)) {
                    assertThrows(IllegalArgumentException::class.java) { pack("sounds/6.wav" to bad) }
                }
            }
        }
    }

    @Test fun secondaryCastIncludesUnusedEffectsAndSkipsEmptySlots() {
        val frame = byteArrayOf(-1, -13, 0x40, -60) + ByteArray(100)
        val archive = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD4,
            mpegFrames = frame + frame, separateSoundCast = true))
        assertEquals(200001, archive.soundKeyByName(SoundId.MISS.castName))
        assertTrue(archive.sounds.getValue(200003).isPlaceholder)
        val compressed = archive.sounds.getValue(200004)
        assertTrue(compressed.compSize > 0 && compressed.isPlaceholder)
        val zip = temp.root.toPath().resolve("drop-4.zip")
        assertEquals(2, exportSounds(archive, zip))
        ZipFile(zip.toFile()).use {
            assertEquals(setOf("movie.sha256", "sounds/200001.wav", "sounds/200002.wav"),
                it.entries().asSequence().map { entry -> entry.name }.toSet())
        }
        val pack = HdPack.read(zip.toFile(), archive, ::decodeImage)
        val effects = EnhancedEffects.prepare(archive, pack)
        assertEquals(2, effects.count)
        assertEquals(0, effects.skipped)
        assertEquals(48000, effects[SoundId.MISS]?.rate)
    }

    @Test fun anUnsupportedClipDoesNotCreateAPartialExportOrAbortPlayback() {
        val archive = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD3,
            mpegFrames = ByteArray(200)))
        val state = MediaState.classic.change(archive, Enhancements(hdSound = true))
        assertEquals(1, state.effects?.skipped)
        assertNull(state.effects?.get(SoundId.MISS))
        val output = temp.root.toPath().resolve("bad.zip")
        assertThrows(IllegalArgumentException::class.java) { exportSounds(archive, output) }
        assertFalse(Files.exists(output))
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun optionsAreGlobalAndPackReferencesArePerEdition() {
        val home = temp.root.toPath()
        val library = Library(home)
        val other = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD4))
        val zip = temp.newFile("pack #1.zip").toPath()
        val options = Enhancements(true, Picture.INTEGER, true)
        library.setMuted(true)
        library.saveEnhancements(movie.sha256, options, zip)
        val restored = Library(home)
        assertEquals(options, restored.enhancements)
        assertTrue(restored.muted)
        assertEquals(zip, restored.packPath(movie.sha256))
        assertNull(restored.packPath(other.sha256))
        restored.saveEnhancements(movie.sha256, Enhancements(), null)
        assertNull(Library(home).packPath(movie.sha256))
        assertTrue(Files.exists(zip))
    }
}

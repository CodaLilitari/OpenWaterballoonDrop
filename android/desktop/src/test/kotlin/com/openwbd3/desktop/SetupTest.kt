package com.openwbd3.desktop

import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.RenderSprite
import com.openwbd3.core.game.openMovie
import com.openwbd3.core.media.TextureBank
import com.openwbd3.core.media.HdPack
import com.openwbd3.core.media.HdRecipe
import com.openwbd3.core.media.SetupMode
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.swing.JButton
import javax.swing.SwingUtilities

class SetupTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun allChoicesFitAtMinimumSizeAndBusyControlsCannotStartAnotherJob() {
        SwingUtilities.invokeAndWait {
            for (game in GameVariant.entries) {
                var selected: SetupMode? = null
                var canceled = false
                val screen = SetupPanel(HdRecipe.bundled(game), { canceled = true }) { selected = it }
                screen.setSize(660, 460)
                screen.doLayout()
                val image = BufferedImage(screen.width, screen.height, BufferedImage.TYPE_INT_RGB)
                val g = image.createGraphics()
                screen.paint(g)
                val buttons = screen.components.filterIsInstance<JButton>()
                assertEquals(3, buttons.size)
                buttons.forEach { assertTrue(screen.bounds.contains(it.bounds)) }
                buttons.single { it.text == "Play Classic" }.doClick(0)
                assertEquals(SetupMode.CLASSIC, selected)
                buttons.single { it.text == "Build HD & play" }.doClick(0)
                assertEquals(SetupMode.HD, selected)
                screen.progress("Checking files", 90)
                screen.paint(g)
                assertTrue(buttons.none { it.isVisible })
                screen.escape()
                assertFalse(canceled)
                g.dispose()
            }
        }
    }

    @Test fun packDecodingDoesNotDependOnWritableImageIoCache() {
        val image = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0x80abcdef.toInt())
        val png = temp.newFile("test.png")
        assertTrue(ImageIO.write(image, "png", png))
        val old = ImageIO.getCacheDirectory()
        val cache = temp.newFolder("cache")
        try {
            ImageIO.setCacheDirectory(cache)
            assertTrue(cache.delete())
            val decoded = checkNotNull(decodeImage(png.readBytes()))
            assertEquals(0x80abcdef.toInt(), decoded.argb.first())
        } finally {
            ImageIO.setCacheDirectory(old)
        }
    }

    @Test fun aClassicSelectionDoesNotResetAnotherGame() {
        val folder = temp.root.toPath()
        val first = HdRecipe.bundled(GameVariant.WBD1).hash
        val other = HdRecipe.bundled(GameVariant.WBD2).hash
        val pack = folder.resolve("hd.zip")
        Library(folder).apply {
            saveEnhancements(first, SetupMode.HD.options, pack)
            saveEnhancements(other, SetupMode.CLASSIC.options, null)
        }
        val saved = Library(folder)
        assertEquals(SetupMode.HD.options, saved.optionsFor(first))
        assertEquals(pack, saved.packPath(first))
        assertEquals(SetupMode.CLASSIC.options, saved.optionsFor(other))
        assertNull(saved.packPath(other))
    }

    @Test fun originalIsRequiredEvenWhenAllDerivedAssetsArePresent() {
        val movies = GameVariant.entries.mapNotNull { game ->
            System.getenv("${game.name}_DCR")?.takeIf { it.isNotBlank() }?.let { game to File(it) }
        }
        assumeTrue("Set WBD1_DCR through WBD4_DCR for local recipe checks", movies.isNotEmpty())
        val folder = temp.newFolder("private library").toPath()
        val library = Library(folder)
        for ((game, source) in movies) {
            val bytes = readSource(source.toPath())
            val archive = openMovie(bytes, game).archive
            val recipe = HdRecipe.forMovie(archive)
            val classic = library.prepareSetup(archive, bytes, SetupMode.CLASSIC) { _, _ -> }
            assertNull(classic.assets.pack)
            assertFalse(classic.assets.originals.resolveSibling("hd.zip").exists())
            library.rememberSetup(archive, classic)
            val progress = mutableListOf<Int>()
            val setup = library.prepareSetup(archive, bytes, SetupMode.HD) { _, pct -> progress.add(pct) }
            assertEquals(progress.sorted(), progress)
            assertEquals(98, progress.last())
            library.rememberSetup(archive, setup)
            val saved = Library(folder)
            val movie = checkNotNull(saved.path(game))
            assertEquals(recipe.hash, saved.installedHash(game))
            assertNotEquals(source.toPath(), movie)
            assertArrayEquals(bytes, Files.readAllBytes(movie))
            assertEquals(SetupMode.HD.options, saved.optionsFor(recipe.hash))
            val zip = checkNotNull(saved.packPath(recipe.hash)).toFile()
            val pack = HdPack.read(zip, readGame(movie, game).archive, ::decodeImage)
            assertEquals(recipe.textures, pack.textureCount)
            assertEquals(recipe.sounds, pack.soundCount)
            val runtime = TextureBank(archive, ::decodeImage, { it }, pixelBudget = 0)
            val cached = TextureBank(archive, ::decodeImage, { it }, pixelBudget = 0)
            runtime.configure(true, null)
            cached.configure(true, pack)
            val ids = archive.bitmaps.keys + archive.richTexts.keys + archive.embeddedGifs.keys
            for (id in ids) for (ink in listOf(true, false)) {
                if (!ink && id !in archive.bitmaps) continue
                val sprite = RenderSprite(id, 0, 0, transparentBg = ink)
                val live = checkNotNull(runtime.get(sprite))
                val loaded = checkNotNull(cached.get(sprite))
                assertEquals(live.regX, loaded.regX)
                assertEquals(live.regY, loaded.regY)
                assertEquals(live.width * 2, loaded.image.width)
                assertEquals(live.height * 2, loaded.image.height)
                assertArrayEquals(live.image.argb, loaded.image.argb)
            }
            ZipFile(setup.assets.originals).use { native ->
                fun entry(name: String) = native.getInputStream(native.getEntry(name)).use { it.readBytes() }
                assertEquals(recipe.hash, entry("movie.sha256").decodeToString())
                assertEquals(recipe.images + 1, entry("registration.tsv").decodeToString().trim().lines().size)
                for ((id, info) in archive.sounds) if (!info.isPlaceholder) {
                    val effect = archive.extractSoundAudio(id)
                    assertArrayEquals(effect.bytes, entry("sounds/$id.${effect.format}"))
                }
                for ((id, gif) in archive.embeddedGifs) assertArrayEquals(gif, entry("gifs/$id.gif"))
            }
            val before = zip.readBytes()
            assertThrows(IllegalStateException::class.java) {
                library.prepareSetup(archive, bytes, SetupMode.HD) { _, pct ->
                    if (pct > 0) error("Simulated interrupted extraction")
                }
            }
            assertArrayEquals(before, zip.readBytes())
            assertTrue(zip.parentFile.listFiles()!!.none { it.extension == "tmp" })
            assertThrows(IllegalArgumentException::class.java) { readGame(zip.toPath()) }
            Files.delete(movie) // Only the test library's private copy.
            assertThrows(IllegalArgumentException::class.java) { readGame(movie, game) }
            assertArrayEquals(bytes, source.readBytes())
        }
    }
}

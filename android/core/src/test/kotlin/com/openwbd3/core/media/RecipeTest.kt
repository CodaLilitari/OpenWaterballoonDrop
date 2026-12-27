package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.openMovie
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

class RecipeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun fourPassiveRecipesMatchTheMovieCatalog() {
        val recipes = GameVariant.entries.map { HdRecipe.bundled(it) }
        assertEquals(DcrArchive.KNOWN_RETAIL_HASHES, recipes.map { it.hash }.toSet())
        assertEquals(listOf(155, 194, 354, 500), recipes.map { it.images })
        assertEquals(listOf(285, 386, 657, 992), recipes.map { it.textures })
        assertEquals(listOf(9, 14, 25, 24), recipes.map { it.sounds })
        for (recipe in recipes) assertTrue(recipe.textures + recipe.sounds + 1 <= 1024)
    }

    @Test fun correctTitleAndFilenameAreInsufficientForExtraction() {
        for (game in GameVariant.entries) {
            val folder = File(temp.root, game.id)
            val setup = MovieSetup(folder, { error("Unexpected decode") }) { _, _ -> error("Unexpected save") }
            val archive = DcrArchive(SyntheticDcrBuilder.build(true, variant = game))
            assertEquals(game, archive.detectGameVariant())
            for (mode in SetupMode.entries) {
                assertThrows(IllegalArgumentException::class.java) { setup.build(archive, mode) }
                assertFalse(folder.exists())
            }
        }
    }

    @Test fun aChangedEditionMustBeExplicitlyReimported() {
        val game = GameVariant.WBD2
        val different = SyntheticDcrBuilder.build(true, variant = game)
        val hash = HdRecipe.bundled(game).hash
        val error = assertThrows(IllegalArgumentException::class.java) { openMovie(different, game, hash) }
        assertTrue(error.message.orEmpty().contains("library copy has changed"))
        assertEquals(game, openMovie(different, game).gameVariant)
    }

    @Test fun pngWriterPreservesAlphaAndTheColorUnderIt() {
        val pixels = intArrayOf(0x00dadada, 0x01560f87, 0xff445566.toInt(), 0x77664422)
        val png = DecodedImage(2, 2, pixels).packPng()
        val image = ImageIO.read(png.inputStream())
        assertArrayEquals(pixels, image.getRGB(0, 0, 2, 2, null, 0, 2))
    }
}

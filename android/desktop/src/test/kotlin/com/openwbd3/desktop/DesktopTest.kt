package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.KeyEvent.*
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.swing.SwingUtilities

class DesktopTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun savesEachLibraryEntryIndependently() {
        val home = temp.root.toPath()
        val library = Library(home)
        val path = home.resolve("Some game = #1.dcr")
        library.remember(GameVariant.WBD4, path)
        library.setMuted(true)
        library.saveScores(GameVariant.WBD4, listOf(HighScoreEntry("A=B|Z", 999)))
        library.saveScores(GameVariant.WBD2, listOf(HighScoreEntry("J", 125)))
        val restored = Library(home)
        assertTrue(restored.muted)
        assertEquals(path, restored.path(GameVariant.WBD4))
        assertEquals("wbd4", restored.last)
        assertEquals("A=B|Z", restored.scores(GameVariant.WBD4).single().name)
        assertEquals(125, restored.scores(GameVariant.WBD2).single().score)
        assertTrue(restored.scores(GameVariant.WBD3).isEmpty())
    }

    @Test fun rejectsBadFilesAndChangedLibraryTargets() {
        val file = temp.newFile().toPath()
        assertThrows(IllegalArgumentException::class.java) { readGame(file) }
        Files.write(file, ByteArray(MAX_MOVIE_SIZE + 1))
        assertThrows(IllegalArgumentException::class.java) { readGame(file) }
        Files.write(file, SyntheticDcrBuilder.build(false))
        assertThrows(IllegalArgumentException::class.java) { readGame(file) }
        Files.write(file, SyntheticDcrBuilder.build(true))
        assertThrows(IllegalArgumentException::class.java) { readGame(file, GameVariant.WBD4) }
    }

    @Test fun clockLimitsCatchUpAndDiscardsPausedTime() {
        val clock = FrameClock(15)
        clock.reset(0)
        assertEquals(0, clock.count(20_000_000))
        assertEquals(1, clock.count(67_000_000))
        assertEquals(3, clock.count(2_000_000_000))
        assertEquals(0, clock.count(2_000_000_001))
        clock.reset(50_000_000_000L)
        assertEquals(1, clock.count(50_090_000_000L))
    }

    @Test fun letterboxingAndClicksUseTheSameGeometry() {
        val stage = fitStage(1000, 528, 384, 264)
        assertEquals(Rectangle(116, 0, 768, 528), stage)
        assertEquals(Point(383, 263), stage.stagePoint(Point(883, 527), 384, 264))
        assertNull(stage.stagePoint(Point(884, 100), 384, 264))
        assertNull(stage.stagePoint(Point(115, 0), 384, 264))
        assertEquals(Rectangle(0, 70, 1000, 660), fitStage(1000, 800, 500, 330))
    }

    @Test fun aliasesReleaseIndependentlyAndPauseClearsAll() {
        val c = Controls()
        c.press(VK_A)
        c.press(VK_LEFT)
        c.release(VK_A)
        c.press(VK_S)
        c.press(VK_SHIFT)
        c.aim = 100
        assertTrue(c.input().left && c.input().shift && c.input().duck)
        c.clear()
        assertEquals(InputState(), c.input())
    }

    @Test fun drawsTransparentInkAndMirroredSpritesWithoutTouchingTheGutters() {
        val engine = Wbd3Engine(DcrArchive(SyntheticDcrBuilder.build(true)))
        val stage = Stage(engine.archive)
        val image = BufferedImage(400, 264, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color.GREEN
        g.fillRect(0, 0, 400, 264)
        val sprite = RenderSprite(2, 21, 11, true)
        val frame = engine.buildRenderFrame().copy(
            sprites = listOf(sprite, sprite.copy(locH = 31, flipH = true), sprite.copy(locH = 41, blend = 50)),
            texts = emptyList(),
        )
        stage.draw(g, Rectangle(8, 0, 384, 264), frame)
        g.dispose()
        assertEquals(Color.GREEN.rgb, image.getRGB(7, 10))
        assertEquals(Color.BLACK.rgb, image.getRGB(28, 10))
        assertEquals(Color.RED.rgb, image.getRGB(29, 10))
        assertEquals(Color.RED.rgb, image.getRGB(38, 10))
        assertEquals(Color.BLACK.rgb, image.getRGB(39, 10))
        assertTrue(Color(image.getRGB(49, 10)).red in 127..128)
    }

    @Test fun opensPlaysPausesAndRestartsEveryVariant() {
        for (game in GameVariant.values()) {
            val file = temp.newFile(game.id).toPath()
            Files.write(file, SyntheticDcrBuilder.build(true, variant = game))
            val engine = readGame(file, game)
            SwingUtilities.invokeAndWait {
                val library = Library(temp.root.toPath())
                PlayPanel(engine, library, {}, {}).use { ui ->
                    fun tap(key: Int) { ui.key(key, true); ui.key(key, false) }
                    repeat(2) { if (engine.screen != GameScreen.PLAYING) tap(VK_ENTER) }
                    assertEquals(GameScreen.PLAYING, engine.screen)
                    val ammo = engine.ammo
                    ui.key(VK_SPACE, true)
                    ui.key(VK_SPACE, true)
                    ui.key(VK_SPACE, false)
                    assertEquals(ammo - 1, engine.ammo)
                    ui.suspendGame()
                    assertTrue(ui.paused)
                    tap(VK_R)
                    assertFalse(ui.paused)
                    assertEquals(ammo, engine.ammo)
                    val img = BufferedImage(830, 560, BufferedImage.TYPE_INT_RGB)
                    ui.setSize(830, 560)
                    ui.doLayout()
                    val g = img.createGraphics()
                    ui.printAll(g)
                    g.dispose()
                }
            }
        }
    }
}

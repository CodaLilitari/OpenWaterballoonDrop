package com.openwbd3.desktop

import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.GameScreen
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.BorderLayout
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent.*
import java.nio.file.Files
import java.util.concurrent.FutureTask
import javax.swing.JButton
import javax.swing.SwingUtilities

/** Only run with an isolated virtual display. Never send input to a developer's desktop. */
class WindowTest {
    @get:Rule val temp = TemporaryFolder()

    private fun <T> edt(block: () -> T): T {
        val task = FutureTask(block)
        SwingUtilities.invokeAndWait(task)
        return task.get()
    }

    private fun waitFor(label: String, check: () -> Boolean) {
        repeat(120) {
            if (edt(check)) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for $label")
    }

    @Test fun playAndSwitchUsingTheRealWindow() {
        assumeTrue(System.getenv("WBD_XVFB_TEST") == "1")
        assertFalse("A graphical JDK and Xvfb are required", GraphicsEnvironment.isHeadless())
        val library = Library(temp.root.toPath())
        for (game in GameVariant.values()) {
            val file = temp.newFile(game.defaultFilename).toPath()
            Files.write(file, SyntheticDcrBuilder.build(true, variant = game))
            library.remember(game, file)
        }
        val app = edt { DesktopApp(library).apply { open(null) } }
        try {
            val robot = Robot().apply { autoDelay = 45 }
            fun tap(code: Int) {
                robot.keyPress(code)
                robot.keyRelease(code)
            }
            waitFor("focus") { app.window.isFocused }
            GameVariant.values().forEachIndexed { index, game ->
                when (game) {
                    GameVariant.WBD1 -> tap(VK_1)
                    GameVariant.WBD4 -> tap(VK_4)
                    else -> edt { (app.window.contentPane.getComponent(index) as JButton).doClick() }
                }
                waitFor("$game load") { app.current?.engine?.gameVariant == game && app.window.isFocused }
                val ui = edt { app.current!! }
                val engine = ui.engine
                if (game == GameVariant.WBD3) {
                    tap(VK_SPACE)
                    waitFor("WBD3 title") { engine.screen == GameScreen.START }
                }
                tap(VK_SPACE)
                waitFor("play") { engine.screen == GameScreen.PLAYING && engine.ticks > 0 }
                val origin = edt { engine.bomberH }
                robot.keyPress(VK_RIGHT)
                waitFor("right arrow movement") { engine.bomberH > origin }
                if (game == GameVariant.WBD1) {
                    robot.keyPress(VK_DOWN)
                    val tickBeforeStop = edt { engine.ticks }
                    waitFor("brake pressed") { engine.ticks > tickBeforeStop }
                    val heldAt = edt { engine.bomberH }
                    waitFor("brake held") { engine.ticks >= tickBeforeStop + 16 }
                    assertEquals(heldAt, edt { engine.bomberH })
                    robot.keyRelease(VK_DOWN)
                }
                tap(VK_P)
                robot.keyRelease(VK_RIGHT)
                waitFor("pause") { ui.paused }
                val tick = edt { engine.ticks }
                Thread.sleep(165)
                assertEquals(tick, edt { engine.ticks })
                tap(VK_R)
                waitFor("retry") { !ui.paused && engine.ticks > tick }
                assertEquals(origin, edt { engine.bomberH })
                val ammo = edt { engine.ammo }
                tap(VK_SPACE)
                waitFor("one keyboard drop") { engine.ammo == ammo - 1 }
                val center = edt {
                    val stage = (ui.layout as BorderLayout).getLayoutComponent(BorderLayout.CENTER)
                    stage.locationOnScreen.apply { translate(stage.width / 2, stage.height / 2) }
                }
                robot.mouseMove(center.x, center.y)
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                waitFor("mouse drop") { engine.ammo == ammo - 2 }
                robot.mousePress(InputEvent.BUTTON3_DOWN_MASK)
                robot.mouseMove(center.x + 64, center.y)
                waitFor("mouse aim") { engine.bomberH > origin }
                robot.mouseRelease(InputEvent.BUTTON3_DOWN_MASK)
                tap(VK_G)
                waitFor("$game library") { app.window.contentPane is Lobby && ui.paused }
                tap(VK_ESCAPE)
                waitFor("resume") { app.window.contentPane === ui && !ui.paused }
                assertEquals(ammo - 2, edt { engine.ammo })
                tap(VK_G)
                waitFor("$game switcher") { app.window.contentPane is Lobby }
            }
        } finally {
            edt { app.window.dispose() }
        }
    }
}

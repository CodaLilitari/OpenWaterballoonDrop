package com.openwbd3.desktop

import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.Picture
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.BorderLayout
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent.*
import java.nio.file.Files
import java.util.concurrent.FutureTask
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JDialog
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

/** Opt-in window checks. Only the Xvfb test sends input, on an isolated display. */
class WindowTest {
    @get:Rule val temp = TemporaryFolder()

    private fun <T> edt(block: () -> T): T {
        val task = FutureTask(block)
        SwingUtilities.invokeAndWait(task)
        return task.get()
    }

    private fun waitFor(label: String, check: () -> Boolean) {
        repeat(300) {
            if (edt(check)) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for $label")
    }

    @Test fun openAllFourMoviesInOneDesktopWindow() {
        assumeTrue(System.getenv("WBD_WINDOW_TEST") == "1")
        assertFalse("A graphical JDK is required", GraphicsEnvironment.isHeadless())
        val library = Library(temp.root.toPath())
        val movies = GameVariant.entries.associateWith { game ->
            Files.write(temp.newFile(game.defaultFilename).toPath(),
                SyntheticDcrBuilder.build(true, variant = game))
        }
        val app = edt { DesktopApp(library).apply { open(movies.getValue(GameVariant.WBD1)) } }
        try {
            for ((game, file) in movies) {
                if (game != GameVariant.WBD1) edt { app.load(file) }
                // Synthetic movies have no retail fingerprint. Confirm the actual import dialog.
                waitFor("$game edition prompt") {
                    val dialog = app.window.ownedWindows.filterIsInstance<JDialog>()
                        .singleOrNull { it.isShowing && it.title == "Unrecognized edition" }
                        ?: return@waitFor false
                    val pane = dialog.contentPane.components.filterIsInstance<JOptionPane>().single()
                    assertTrue(pane.message.toString().contains(game.displayName))
                    pane.value = JOptionPane.YES_OPTION
                    true
                }
                waitFor("$game in the main window") {
                    app.window.isShowing && app.current?.engine?.gameVariant == game &&
                        app.window.contentPane === app.current && app.current?.isShowing == true
                }
                edt {
                    assertTrue(app.window.title.contains(game.displayName))
                    assertEquals(file, library.path(game))
                }
            }
        } finally {
            edt { app.window.dispose() }
        }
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
                if (game == GameVariant.WBD1) {
                    tap(VK_F8)
                    waitFor("HD panel") {
                        val dialog = app.window.ownedWindows.filterIsInstance<JDialog>()
                            .singleOrNull { it.isShowing && it.isFocused && it.title == "Picture & sound" } ?: return@waitFor false
                        val controls = dialog.contentPane.components.filterIsInstance<Container>().flatMap { it.components.toList() }
                        val boxes = controls.filterIsInstance<JCheckBox>()
                        assertEquals(2, boxes.size)
                        boxes.forEach { it.doClick(0) }
                        controls.filterIsInstance<JComboBox<*>>().single().selectedIndex = Picture.SMOOTH.ordinal
                        controls.filterIsInstance<JButton>().single { it.text == "Apply" }.doClick(0)
                        true
                    }
                    waitFor("HD panel to close") { app.window.ownedWindows.none { it.isShowing } }
                    val selected = Enhancements(true, Picture.SMOOTH, true)
                    assertEquals(selected, edt { library.enhancements })
                    assertEquals(selected, Library(temp.root.toPath()).enhancements)
                    // Bare Xvfb has no window manager to return focus after closing a modal.
                    edt { app.window.requestFocus() }
                    waitFor("keyboard focus after HD settings") { app.window.isFocused }
                    assertTrue(edt { app.current === ui && ui.paused && engine.ticks == tick })
                }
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

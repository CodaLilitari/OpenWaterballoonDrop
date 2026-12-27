package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.media.HdPack
import com.openwbd3.core.media.MediaState
import java.awt.*
import java.awt.datatransfer.DataFlavor
import java.awt.event.*
import java.awt.event.KeyEvent.*
import java.io.File
import java.nio.file.Path
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

private const val TITLE = "OpenWaterballoonDrop"

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--export-hd-sounds") {
        require(args.size == 3) { "Usage  OpenWaterballoonDrop --export-hd-sounds <movie.dcr> <new-pack.zip>" }
        val archive = readGame(Path.of(args[1])).archive
        val count = exportSounds(archive, Path.of(args[2]))
        val label = if (count == 1) "effect" else "effects"
        println("Saved $count $label for ${archive.detectGameVariant().displayName} to ${args[2]}")
        return
    }
    SwingUtilities.invokeLater {
        try {
            val home = System.getProperty("user.home")
            val library = Library(Path.of(home, ".openwaterballoondrop"))
            DesktopApp(library).open(args.firstOrNull()?.let { Path.of(it) })
        } catch (e: Exception) {
            JOptionPane.showMessageDialog(null, "Could not start. ${e.message}", TITLE, JOptionPane.ERROR_MESSAGE)
        }
    }
}

internal class DesktopApp(private val library: Library) {
    val window = JFrame(TITLE)
    var current: PlayPanel? = null
        private set
    private val held = mutableSetOf<Int>()
    private val dispatcher = KeyEventDispatcher(::keys)
    private var loading = false
    private val device get() = window.graphicsConfiguration.device

    fun open(path: Path?) {
        window.apply {
            defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
            iconImages = listOf(16, 32, 48, 128).map(::appIcon)
            minimumSize = Dimension(680, 510)
            val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            setSize(minOf(bounds.width, 1030), minOf(bounds.height, 740))
            setLocationRelativeTo(null)
            transferHandler = object : TransferHandler() {
                override fun canImport(support: TransferSupport): Boolean =
                    !loading && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                override fun importData(support: TransferSupport): Boolean {
                    if (!canImport(support)) return false
                    val files = support.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>
                    val file = files.singleOrNull() as? File ?: return false
                    load(file.toPath())
                    return true
                }
            }
            addWindowFocusListener(object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) {
                    held.clear()
                    if (contentPane == current && current?.engine?.screen == GameScreen.PLAYING) current?.suspendGame()
                }
            })
            addWindowListener(object : WindowAdapter() {
                override fun windowClosed(e: WindowEvent) {
                    KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
                    current?.close()
                }
            })
        }
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
        lobby()
        window.isVisible = true
        if (path != null) load(path)
    }

    private fun keys(e: KeyEvent): Boolean {
        val code = e.keyCode
        // Releases still matter if the press just switched panels or opened a modal.
        if (e.id == KEY_RELEASED) {
            held.remove(code)
            current?.key(code, false)
            return false
        }
        if (!window.isFocused || e.id != KEY_PRESSED || e.isAltDown) return false
        if (loading) return true
        val game = current?.takeIf { it == window.contentPane }
        val lobby = window.contentPane as? Lobby
        if (lobby != null && !e.isControlDown && !e.isMetaDown) {
            val number = when (code) {
                in VK_1..VK_4 -> code - VK_1
                in VK_NUMPAD1..VK_NUMPAD4 -> code - VK_NUMPAD1
                else -> null
            }
            if (number != null) {
                if (held.add(code)) lobby.chooseNumber(number)
                return true
            }
        }
        val openFile = code == VK_O && e.isControlDown
        if (openFile || code == VK_F11 || code == VK_ESCAPE || (game != null && code in PlayPanel.actions)) {
            if (!held.add(code)) return true
            when {
                code == VK_O -> choose()
                code == VK_F11 -> fullScreen()
                game == null -> current?.let { play(it) }
                else -> game.key(code, true)
            }
            return true
        }
        return game?.key(code, true) ?: false
    }

    private fun fullScreen() {
        val screen = device
        screen.fullScreenWindow = if (screen.fullScreenWindow == window) null else window
    }

    private fun lobby() {
        if (loading) return
        current?.suspendGame()
        window.title = TITLE
        window.contentPane = Lobby(library, current?.let { game -> { play(game) } }) { game ->
            if (game == null) choose() else library.path(game)?.let { load(it, game) }
        }
        window.revalidate()
        window.contentPane.requestFocusInWindow()
        window.repaint()
    }

    private fun play(game: PlayPanel) {
        window.title = "${game.engine.gameVariant.displayName}   |   $TITLE"
        window.contentPane = game
        window.revalidate()
        window.contentPane.requestFocusInWindow()
        window.repaint()
        if (!window.isFocused && game.engine.screen == GameScreen.PLAYING) game.suspendGame()
        else if (game.paused) game.togglePause() else game.start()
    }

    private fun choose() {
        if (loading) return
        current?.suspendGame()
        val picker = JFileChooser().apply {
            dialogTitle = "Open your Waterballoon Drop game"
            fileFilter = FileNameExtensionFilter("Director movie (*.dcr)", "dcr")
        }
        if (picker.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) load(picker.selectedFile.toPath())
    }

    /** A failed import must preserve the previous session, scores and file reference. */
    fun load(path: Path, expected: GameVariant? = null) {
        if (loading) return
        loading = true
        current?.suspendGame()
        window.glassPane.apply {
            cursor = Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR)
            isVisible = true
        }
        object : SwingWorker<Wbd3Engine, Unit>() {
            private var media = MediaState.classic
            private var warning: String? = null
            override fun doInBackground(): Wbd3Engine {
                val engine = readGame(path, expected)
                val archive = engine.archive
                val pack = try {
                    library.packPath(archive.sha256)?.let { HdPack.read(it.toFile(), archive, ::decodeImage) }
                } catch (e: Exception) {
                    warning = "Opening without the custom HD pack. ${e.message.orEmpty().take(160)}"
                    null
                }
                media = media.change(archive, library.enhancements, pack)
                return engine
            }
            override fun done() {
                loading = false
                if (!window.isDisplayable) return
                window.glassPane.isVisible = false
                try {
                    val engine = get()
                    val variant = engine.gameVariant
                    engine.setHighScores(library.scores(variant))
                    if (expected == null && engine.archive.sha256 !in DcrArchive.KNOWN_RETAIL_HASHES) {
                        val choice = JOptionPane.showConfirmDialog(window,
                            "This looks like ${variant.displayName}, but the file is unverified.\nOpen this copy?",
                            "Unrecognized edition", JOptionPane.YES_NO_OPTION)
                        if (choice != JOptionPane.YES_OPTION) return
                    }
                    warning?.let { JOptionPane.showMessageDialog(window, it, "HD pack", JOptionPane.WARNING_MESSAGE) }
                    val next = PlayPanel(engine, library, ::lobby, ::fullScreen, media)
                    try {
                        library.remember(variant, path)
                    } catch (e: Exception) {
                        JOptionPane.showMessageDialog(window, "Playing without a saved file link. ${e.message}")
                    }
                    current?.close()
                    current = next
                    play(next)
                } catch (e: Exception) {
                    val reason = (e.cause ?: e).message.orEmpty().take(200)
                    JOptionPane.showMessageDialog(window,
                        "Choose your own 3DJROOF.dcr, wbd2.dcr, waterballoon3.dcr or wbd4.dcr.\n$reason",
                        "Could not open game", JOptionPane.WARNING_MESSAGE)
                }
            }
        }.execute()
    }
}

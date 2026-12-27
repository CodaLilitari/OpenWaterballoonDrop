package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.openMovie
import com.openwbd3.core.media.HdPack
import com.openwbd3.core.media.HdRecipe
import com.openwbd3.core.media.SetupMode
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

fun main(arguments: Array<String>) {
    val custom = arguments.firstOrNull() == "--library"
    if (custom) require(arguments.size >= 2) { "Specify a library directory." }
    val directory = if (custom) Path.of(arguments[1]).toAbsolutePath().normalize()
        else Path.of(System.getProperty("user.home"), ".openwaterballoondrop")
    val args = arguments.drop(if (custom) 2 else 0)
    if (args.firstOrNull() == "--setup-hd" || args.firstOrNull() == "--setup-classic") {
        require(args.size == 2) { "Usage  OpenWaterballoonDrop [--library folder] ${args.first()} <movie.dcr>" }
        val mode = if (args.first() == "--setup-hd") SetupMode.HD else SetupMode.CLASSIC
        val library = Library(directory)
        val bytes = readSource(Path.of(args[1]))
        val archive = openMovie(bytes).archive
        val prepared = library.prepareSetup(archive, bytes, mode) { phase, percent ->
            if (percent % 10 == 0 || percent >= 72) println("$percent%   $phase")
        }
        library.rememberSetup(archive, prepared)
        println("Saved ${prepared.movie}")
        println("Extracted ${prepared.assets.originals}")
        prepared.assets.pack?.let { println("${it.summary} in ${prepared.assets.hdFile}") }
        return
    }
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
            val library = Library(directory)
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
                    !loading && contentPane !is SetupPanel && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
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
        val setup = window.contentPane as? SetupPanel
        if (setup != null && code != VK_F11) {
            if (code == VK_ESCAPE && held.add(code)) setup.escape()
            return code == VK_ESCAPE || code == VK_O && e.isControlDown
        }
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
        if (loading || window.contentPane is SetupPanel) return
        loading = true
        current?.suspendGame()
        window.glassPane.apply {
            cursor = Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR)
            isVisible = true
        }
        object : SwingWorker<Wbd3Engine, Unit>() {
            private var media = MediaState.classic
            private var setup: Pair<HdRecipe, ByteArray>? = null
            private var warning: String? = null
            override fun doInBackground(): Wbd3Engine {
                val bytes = readSource(path)
                val verified = expected?.let(library::installedHash)
                val engine = openMovie(bytes, expected, verified)
                val archive = engine.archive
                if (verified == null && archive.sha256 in DcrArchive.KNOWN_RETAIL_HASHES) {
                    setup = HdRecipe.forMovie(archive) to bytes
                    return engine
                }
                val pack = try {
                    library.packPath(archive.sha256)?.let { HdPack.read(it.toFile(), archive, ::decodeImage) }
                } catch (e: Exception) {
                    warning = "Opening without the HD pack. Run setup again to rebuild it. ${e.message.orEmpty().take(160)}"
                    null
                }
                media = media.change(archive, library.optionsFor(archive.sha256), pack)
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
                    setup?.let { (recipe, bytes) ->
                        showSetup(engine, recipe, bytes)
                        return
                    }
                    if (expected == null && engine.archive.sha256 !in DcrArchive.KNOWN_RETAIL_HASHES) {
                        val choice = JOptionPane.showConfirmDialog(window,
                            "This looks like ${variant.displayName}, but the file is unverified.\nOpen this copy?",
                            "Unrecognized edition", JOptionPane.YES_NO_OPTION)
                        if (choice != JOptionPane.YES_OPTION) return
                    }
                    warning?.let { JOptionPane.showMessageDialog(window, it, "HD pack", JOptionPane.WARNING_MESSAGE) }
                    val next = PlayPanel(engine, library, ::lobby, ::fullScreen, media)
                    try {
                        library.remember(variant, path, expected?.let(library::installedHash))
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

    private fun showSetup(engine: Wbd3Engine, recipe: HdRecipe, bytes: ByteArray) {
        val previous = window.contentPane
        val previousTitle = window.title
        fun back() {
            window.title = previousTitle
            window.contentPane = previous
            window.revalidate()
            previous.requestFocusInWindow()
            window.repaint()
        }
        lateinit var screen: SetupPanel
        screen = SetupPanel(recipe, ::back) { mode ->
            if (loading || window.contentPane !== screen) return@SetupPanel
            loading = true
            screen.progress("Preparing ${recipe.game.displayName}", 0)
            object : SwingWorker<PreparedSetup, Pair<String, Int>>() {
                override fun doInBackground() = library.prepareSetup(engine.archive, bytes, mode) { message, percent ->
                    publish(message to percent)
                }

                override fun process(chunks: MutableList<Pair<String, Int>>) {
                    val (phase, percent) = chunks.last()
                    screen.progress(phase, percent)
                }

                override fun done() {
                    loading = false
                    if (!window.isDisplayable) return
                    try {
                        val prepared = get()
                        val next = PlayPanel(engine, library, ::lobby, ::fullScreen, prepared.media)
                        try {
                            library.rememberSetup(engine.archive, prepared)
                        } catch (e: Exception) {
                            next.close()
                            throw e
                        }
                        current?.close()
                        current = next
                        play(next)
                    } catch (e: Exception) {
                        back()
                        val reason = (e.cause ?: e).message.orEmpty().take(200)
                        JOptionPane.showMessageDialog(window, "Setup could not finish. $reason",
                            "Set up ${recipe.game.displayName}", JOptionPane.WARNING_MESSAGE)
                    }
                }
            }.execute()
        }
        window.title = "Set up ${recipe.game.displayName}   |   $TITLE"
        window.contentPane = screen
        window.revalidate()
        screen.focusStart()
        window.repaint()
    }
}

package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.HdPack
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.Picture
import com.openwbd3.core.media.withPack
import java.awt.*
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.*
import javax.swing.border.EmptyBorder
import javax.swing.filechooser.FileNameExtensionFilter

internal fun exportSounds(archive: DcrArchive, path: Path): Int {
    val target = path.toAbsolutePath()
    require(!Files.exists(target)) { "Choose a new ZIP filename. Existing files are kept." }
    val staging = Files.createTempFile(target.parent, ".hd-sounds-", ".tmp")
    try {
        val count = Files.newOutputStream(staging).use { HdPack.exportSounds(archive, it) }
        val checked = HdPack.read(staging.toFile(), archive, ::decodeImage)
        check(checked.soundCount == count)
        Files.move(staging, target)
        return count
    } finally {
        Files.deleteIfExists(staging)
    }
}

/** Keep the active media and the saved library intact until a new selection has passed validation. */
internal fun showEnhancements(
    owner: PlayPanel,
    library: Library,
    archive: DcrArchive,
    current: MediaState,
    apply: (MediaState) -> Unit,
) {
    val window = JDialog(SwingUtilities.getWindowAncestor(owner), "Picture & sound", Dialog.ModalityType.APPLICATION_MODAL)
    val box = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = EmptyBorder(16, 22, 18, 22)
        background = navy
    }
    fun row(vararg controls: Component) {
        box.add(JPanel(FlowLayout(FlowLayout.LEFT, 5, 3)).apply {
            isOpaque = false
            controls.forEach { add(it) }
        })
    }
    fun label(value: String, ink: Color = mist, size: Int = 13) = JLabel(value).apply {
        font = Font(Font.SANS_SERIF, if (size > 14) Font.BOLD else Font.PLAIN, size)
        foreground = ink
    }
    fun toggle(title: String, checked: Boolean) = JCheckBox(title, checked).apply {
        font = Font(Font.SANS_SERIF, Font.BOLD, 15)
        isOpaque = false
        foreground = Color.WHITE
    }
    val textures = toggle("HD textures", current.options.hdTextures)
    val audio = toggle("HD sound", current.options.hdSound)
    val picture = JComboBox(Picture.entries.toTypedArray()).apply {
        selectedItem = current.options.picture
        accessibleContext.accessibleName = "Picture scaling"
    }
    val hint = label("")
    fun describe() {
        hint.text = when (picture.selectedItem) {
            Picture.SMOOTH -> "Blend neighboring pixels for a smoother fit."
            Picture.INTEGER -> "Use whole multiples when the stage fits."
            else -> "Fit the stage with crisp pixel edges."
        }
    }
    picture.addActionListener { describe() }
    describe()
    var file: Path? = library.packPath(archive.sha256)
    var changed = false
    val status = label(current.status, cyan)
    fun busy(working: Boolean) {
        window.defaultCloseOperation = if (working) WindowConstants.DO_NOTHING_ON_CLOSE else WindowConstants.DISPOSE_ON_CLOSE
        window.glassPane.isVisible = working
        window.cursor = Cursor.getPredefinedCursor(if (working) Cursor.WAIT_CURSOR else Cursor.DEFAULT_CURSOR)
        for (line in box.components.filterIsInstance<JPanel>()) {
            line.components.filter { it !is JLabel }.forEach { it.isEnabled = !working }
        }
    }
    val remove = ActionButton("Detach") {
        changed = true
        file = null
        status.text = "Use the built-in enhancements only"
    }.apply { isEnabled = file != null }
    val choose = ActionButton("Choose ZIP") {
        val picker = JFileChooser().apply {
            dialogTitle = "HD pack for ${archive.detectGameVariant().displayName}"
            fileFilter = FileNameExtensionFilter("HD packs (*.zip)", "zip")
        }
        if (picker.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) {
            file = picker.selectedFile.toPath()
            changed = true
            remove.isEnabled = true
            status.text = "Selected  " + picker.selectedFile.name.take(44)
        }
    }
    val export = ActionButton("Save sound ZIP") {
        val picker = JFileChooser().apply {
            dialogTitle = "Save 48 kHz effects from the original movie"
            selectedFile = java.io.File("${archive.detectGameVariant().id}-hd-sounds.zip")
            fileFilter = FileNameExtensionFilter("HD packs (*.zip)", "zip")
        }
        if (picker.showSaveDialog(window) == JFileChooser.APPROVE_OPTION) {
            val chosen = picker.selectedFile
            val output = if (chosen.extension.equals("zip", true)) chosen.toPath()
                else chosen.toPath().resolveSibling(chosen.name + ".zip")
            val previous = status.text
            busy(true)
            status.text = "Converting original sounds…"
            object : SwingWorker<Int, Unit>() {
                override fun doInBackground() = exportSounds(archive, output)
                override fun done() {
                    busy(false)
                    remove.isEnabled = file != null
                    status.text = previous
                    try {
                        val count = get()
                        val label = if (count == 1) "sound" else "sounds"
                        JOptionPane.showMessageDialog(window, "Saved $count $label at 48 kHz.\n$output")
                    } catch (e: Exception) {
                        JOptionPane.showMessageDialog(window,
                            "Could not export. ${(e.cause ?: e).message.orEmpty().take(180)}",
                            "HD sound", JOptionPane.WARNING_MESSAGE)
                    }
                }
            }.execute()
        }
    }.apply { toolTipText = "Convert all effects from the original movie to a new portable ZIP" }
    val cancel = ActionButton("Cancel") { window.dispose() }
    val save = ActionButton("Apply", gold) {
        val options = Enhancements(textures.isSelected, picture.selectedItem as Picture, audio.isSelected)
        val selected = file
        busy(true)
        val previousStatus = status.text
        status.text = "Preparing media…"
        object : SwingWorker<MediaState, Unit>() {
            override fun doInBackground(): MediaState {
                val pack = if (changed) selected?.let { HdPack.read(it.toFile(), archive, ::decodeImage) } else current.pack
                val next = if (changed && pack != null) options.withPack(pack) else options
                val media = current.change(archive, next, pack)
                library.saveEnhancements(archive.sha256, next, selected)
                return media
            }

            override fun done() {
                try {
                    apply(get())
                    window.dispose()
                } catch (e: Exception) {
                    busy(false)
                    remove.isEnabled = file != null
                    status.text = previousStatus
                    JOptionPane.showMessageDialog(window,
                        "Could not apply changes. ${(e.cause ?: e).message.orEmpty().take(180)}",
                        "Picture & sound", JOptionPane.WARNING_MESSAGE)
                }
            }
        }.execute()
    }
    row(label("Picture & sound", Color.WHITE, 22))
    row(textures, label("2× edge-aware scaling or custom artwork"))
    row(audio, label("48 kHz effects and voices"))
    row(label("Picture scaling", Color.WHITE, 15), picture)
    row(hint)
    box.add(Box.createVerticalStrut(9))
    row(label("Custom pack", Color.WHITE, 15), label(archive.detectGameVariant().displayName, cyan))
    row(status)
    row(choose, remove, export)
    row(label("Import enables the included enhancements. Original files stay intact."))
    box.add(Box.createVerticalStrut(9))
    row(save, cancel)
    window.contentPane = box
    window.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
    window.rootPane.defaultButton = save
    window.rootPane.registerKeyboardAction({ if (cancel.isEnabled) window.dispose() },
        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
    window.pack()
    window.setLocationRelativeTo(owner)
    window.isVisible = true
}

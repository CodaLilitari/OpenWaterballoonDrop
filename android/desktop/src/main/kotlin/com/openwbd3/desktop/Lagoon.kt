package com.openwbd3.desktop

import com.openwbd3.core.dcr.GameVariant
import java.awt.*
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import javax.swing.*
import javax.swing.border.EmptyBorder

internal val navy = Color(0x071D34)
internal val deep = Color(0x041122)
internal val cyan = Color(0x55E3F6)
internal val gold = Color(0xFFDA54)
internal val mist = Color(0xB7DCEA)
internal val coral = Color(0xFF917F)
internal val panel = Color(0x0D304C)
internal val line = Color(0x2B6584)

internal fun Graphics2D.smooth() {
    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
}

internal fun Graphics2D.center(s: String, x: Int, y: Int) {
    drawString(s, x - fontMetrics.stringWidth(s) / 2, y)
}

/** Original balloon mark, in a square of 100 design units. */
internal fun balloon(g: Graphics2D, x: Double, y: Double, size: Double, ink: Color, number: String = "") {
    val a = g.create() as Graphics2D
    a.translate(x, y)
    a.scale(size / 100, size / 100)
    a.rotate(0.18, 50.0, 50.0)
    a.color = gold
    a.fillPolygon(intArrayOf(43, 57, 53, 47), intArrayOf(4, 4, 16, 16), 4)
    val shape = Path2D.Double().apply {
        moveTo(46.0, 14.0)
        curveTo(40.0, 25.0, 12.0, 35.0, 12.0, 60.0)
        curveTo(12.0, 105.0, 88.0, 105.0, 88.0, 60.0)
        curveTo(88.0, 35.0, 60.0, 25.0, 54.0, 14.0)
        closePath()
    }
    a.color = ink
    a.fill(shape)
    a.clip(shape)
    a.color = Color(0, 40, 85, 55)
    a.stroke = BasicStroke(12f)
    a.translate(-5, -5)
    a.draw(shape)
    a.translate(5, 5)
    a.color = Color(255, 255, 255, 210)
    a.stroke = BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
    a.drawArc(22, 32, 58, 54, 136, 32)
    a.rotate(-0.18, 50.0, 50.0)
    a.color = navy
    a.font = Font(Font.SANS_SERIF, Font.BOLD, 41)
    a.center(number, 50, 74)
    a.dispose()
}

internal fun appIcon(size: Int) = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
    createGraphics().apply {
        smooth()
        color = navy
        fillRoundRect(0, 0, size, size, size / 3, size / 3)
        balloon(this, 0.0, 0.0, size.toDouble(), cyan)
        dispose()
    }
}

internal class ActionButton(label: String, private val accent: Color? = null, run: () -> Unit) : JButton(label) {
    init {
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        isRolloverEnabled = true
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        foreground = if (accent != null) navy else Color.WHITE
        font = Font(Font.SANS_SERIF, Font.BOLD, 14)
        border = EmptyBorder(9, 16, 9, 16)
        addActionListener { run() }
    }

    override fun paintComponent(g: Graphics) {
        val a = g.create() as Graphics2D
        a.smooth()
        val base = accent ?: panel
        a.color = when {
            model.isPressed -> base.darker()
            model.isRollover -> base.brighter()
            else -> base
        }
        a.fillRoundRect(1, 1, width - 2, height - 2, 16, 16)
        a.color = if (hasFocus()) Color.WHITE else accent ?: line
        a.stroke = BasicStroke(if (hasFocus()) 3f else 1f)
        a.drawRoundRect(2, 2, width - 5, height - 5, 15, 15)
        super.paintComponent(a)
        a.dispose()
    }
}

private class GameCard(
    val game: GameVariant, val ink: Color, val ready: Boolean,
    val last: Boolean, val best: Int?, val select: () -> Unit,
) : JButton() {
    init {
        getAccessibleContext().accessibleName = "${if (ready) "Play" else "Import"} ${game.displayName}"
        isContentAreaFilled = false
        isBorderPainted = false
        isRolloverEnabled = true
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addActionListener { select() }
    }

    override fun paintComponent(g: Graphics) {
        val a = g.create() as Graphics2D
        a.smooth()
        val hot = model.isRollover || hasFocus()
        val cx = width / 2
        a.color = if (hot) Color(0x103F61) else panel
        a.fillRoundRect(3, 3, width - 6, height - 6, 30, 30)
        a.color = if (hot || last) ink else line
        a.stroke = BasicStroke(if (hot) 3f else 1f)
        a.drawRoundRect(3, 3, width - 7, height - 7, 30, 30)
        val size = minOf(height * .37, width * .51)
        balloon(a, cx - size / 2, height * .05, size, ink, game.id.last().toString())
        a.font = Font(Font.SANS_SERIF, Font.BOLD, (width / 12).coerceIn(16, 24))
        a.color = Color.WHITE
        a.center("Drop ${game.id.last()}", cx, height * 51 / 100)
        a.font = Font(Font.MONOSPACED, Font.PLAIN, if (width < 210) 12 else 14)
        a.color = mist
        a.center(if (best == null) game.defaultFilename else "Best  %,d".format(best), cx, height * 62 / 100)
        a.font = Font(Font.SANS_SERIF, Font.BOLD, 12)
        a.color = if (last || ready) ink else mist
        a.center(when {
            last -> "LAST PLAYED"
            ready -> "READY"
            else -> "FILE NEEDED"
        }, cx, height * 72 / 100)
        a.color = if (model.isPressed) ink.darker() else ink
        val top = height * 79 / 100
        val bh = height * 14 / 100
        a.fillRoundRect(width / 10, top, width * 8 / 10, bh, 17, 17)
        a.font = Font(Font.SANS_SERIF, Font.BOLD, 15)
        a.color = navy
        a.center(if (ready) "Play" else "Import .dcr", cx, top + bh / 2 + 5)
        a.dispose()
    }
}

internal fun GameVariant.ink(): Color = when (this) {
    GameVariant.WBD1 -> Color(0x70E5AD)
    GameVariant.WBD2 -> cyan
    GameVariant.WBD3 -> gold
    GameVariant.WBD4 -> coral
}

internal fun skyline(a: Graphics2D, width: Int, height: Int) {
    for (i in 0..width / 44) {
        val y = height - 58 - (i * 79 % 120)
        a.color = Color(0x092843)
        a.fillRect(i * 44, y, 43, height - y)
        if (i % 4 == 0) a.fillRect(i * 44 + 15, y - 22, 3, 24)
        for (k in 0..5) for (j in 0..2) {
            a.color = if ((i * 7 + j + k * 3) % 11 == 0) Color(0xD4A452) else Color(0x155173)
            a.fillRect(i * 44 + 6 + j * 12, y + 9 + 14 * k, 6, 7)
        }
    }
    a.color = deep
    a.fillRect(0, height - 31, width, 31)
    for (i in 0..width / 30) a.fillOval(i * 30 - 8, height - 38, 45, 20)
}

/** Keyboard-accessible Swing buttons over a painted city at dusk. */
internal class Lobby(
    library: Library, resume: (() -> Unit)?, select: (GameVariant?) -> Unit,
) : JPanel(null) {
    private val cards = GameVariant.entries.map { game ->
        val ready = library.path(game)?.toFile()?.isFile == true
        val accent = game.ink()
        GameCard(game, accent, ready, ready && library.last == game.id,
            library.scores(game).firstOrNull()?.score) { select(if (ready) game else null) }.also { add(it) }
    }
    private val choose = ActionButton("Open file   Ctrl+O") { select(null) }.also { add(it) }
    private val back = resume?.let { ActionButton("Resume   Esc", gold, it).also { button -> add(button) } }

    fun chooseNumber(index: Int) {
        cards.getOrNull(index)?.doClick(0)
    }

    override fun doLayout() {
        val w = minOf(1024, width - 48)
        val h = minOf(720, height)
        val top = (height - h) / 2
        val gap = w / 60
        val cardW = (w - (cards.size - 1) * gap) / cards.size
        val left = (width - cardW * cards.size - gap * (cards.size - 1)) / 2
        cards.forEachIndexed { i, c -> c.setBounds(left + i * (cardW + gap), top + h * 28 / 100, cardW, h * 52 / 100) }
        choose.setBounds(width / 2 - if (back == null) 90 else 176, top + h * 85 / 100, 180, 42)
        back?.setBounds(width / 2 + 16, choose.y, 160, 42)
    }

    override fun paintComponent(g: Graphics) {
        val a = g.create() as Graphics2D
        a.smooth()
        a.paint = GradientPaint(0f, 0f, navy, 0f, height.toFloat(), Color(0x135378))
        a.fillRect(0, 0, width, height)
        val h = minOf(720, height)
        val top = (height - h) / 2
        val cx = width / 2
        skyline(a, width, height)
        val titleSize = (h / 12).coerceAtMost(width / 15)
        val y = top + h * 16 / 100
        a.font = Font(Font.SANS_SERIF, Font.ITALIC or Font.BOLD, titleSize)
        val s = "Waterballoon "
        val left = cx - a.fontMetrics.stringWidth(s + "Drop") / 2
        a.color = deep
        a.drawString(s + "Drop", left + 2, y + 5)
        a.color = Color.WHITE
        a.drawString(s, left, y)
        a.color = cyan
        a.drawString("Drop", left + a.fontMetrics.stringWidth(s), y)
        a.font = Font(Font.SANS_SERIF, Font.PLAIN, (h / 38).coerceIn(14, 18))
        a.color = mist
        a.center("Press 1–4 to choose a game or drop your original .dcr here.", cx, top + h * 23 / 100)
        a.dispose()
    }
}

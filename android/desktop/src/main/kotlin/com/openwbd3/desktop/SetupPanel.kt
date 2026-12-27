package com.openwbd3.desktop

import com.openwbd3.core.media.HdRecipe
import com.openwbd3.core.media.SetupMode
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.JPanel

/** All artwork on this screen belongs to the player. No cast artwork is needed to run setup. */
internal class SetupPanel(
    private val recipe: HdRecipe,
    private val back: () -> Unit,
    setup: (SetupMode) -> Unit,
) : JPanel(null) {
    private val accent = recipe.game.ink()
    private val hd = ActionButton("Build HD & play", gold) { setup(SetupMode.HD) }
    private val classic = ActionButton("Play Classic", cyan) { setup(SetupMode.CLASSIC) }
    private val cancel = ActionButton("Back   Esc", run = back)
    private var phase: String? = null
    private var percent = 0

    init {
        add(hd)
        add(classic)
        add(cancel)
        getAccessibleContext().accessibleName = "Set up ${recipe.game.displayName}"
        getAccessibleContext().accessibleDescription = "Verified original. Save a local copy and extract " +
            "${recipe.images} images and ${recipe.sounds} sounds."
        hd.accessibleContext.accessibleDescription = "Build 2× textures and 48 kHz audio, with smooth scaling."
        classic.accessibleContext.accessibleDescription = "Use the original picture and sound."
    }

    fun escape() { if (phase == null) back() }
    fun focusStart() { hd.requestFocusInWindow() }

    fun progress(message: String, value: Int) {
        if (phase == null) components.forEach { it.isVisible = false }
        phase = message
        percent = value
        getAccessibleContext().accessibleDescription = "$message   $value%"
        repaint()
    }

    private val span get() = minOf(width - 48, 784)
    private val h get() = minOf(height, 636)
    private val top get() = (height - h) / 2
    private val cardWidth get() = (span - 18) / 2
    private val cardY get() = top + h * 38 / 100
    private val cardHeight get() = h * 40 / 100

    override fun doLayout() {
        val bottom = cardY + cardHeight - 58
        hd.setBounds(width / 2 - 9 - cardWidth + 20, bottom, cardWidth - 40, 40)
        classic.setBounds(width / 2 + 9 + 20, bottom, cardWidth - 40, 40)
        cancel.setBounds(width / 2 - 72, top + h * 84 / 100, 144, 40)
    }

    override fun paintComponent(g: Graphics) {
        val a = g.create() as Graphics2D
        a.smooth()
        val cx = width / 2
        a.paint = GradientPaint(0f, 0f, deep, 0f, height.toFloat(), Color(0x155A80))
        a.fillRect(0, 0, width, height)
        for (i in 1..width / 12) {
            val x = i * 137 % width
            val y = (i * 71 + i * i * 5) % (height.coerceAtLeast(2) / 2)
            if (kotlin.math.abs(x - cx) < 250 && y in (top + h / 28)..(top + h / 3)) continue
            a.color = if (i % 7 == 0) Color(0xE8CA7C) else Color(0x387296)
            a.fillOval(x, y, 2, 2)
        }
        skyline(a, width, height)
        fun type(size: Int, color: Color, weight: Int = Font.BOLD) {
            a.font = Font(Font.SANS_SERIF, weight, size)
            a.color = color
        }
        val size = h * .171
        val title = "Set up Drop ${recipe.game.id.last()}"
        type((h / 13).coerceIn(30, 48), Color.WHITE, Font.BOLD or Font.ITALIC)
        val left = cx - (a.fontMetrics.stringWidth(title) + size.toInt() + 8) / 2
        balloon(a, left.toDouble(), top + h * .036, size, accent, recipe.game.id.takeLast(1))
        a.drawString(title, left + size.toInt() + 8, top + h * 16 / 100)
        type(14, accent)
        a.center("ORIGINAL VERIFIED    /    ${recipe.game.defaultFilename}", cx, top + h * 25 / 100)
        type(if (width < 740) 14 else 16, Color.WHITE, Font.PLAIN)
        a.center("Save a local copy and extract ${recipe.images} images and ${recipe.sounds} sounds.",
            cx, top + h * 32 / 100)
        val message = phase
        if (message != null) {
            val x = cx - span / 2
            val mid = cardY + cardHeight / 2
            a.color = navy
            a.fillRoundRect(x, cardY, span, cardHeight, 28, 28)
            type(20, Color.WHITE)
            a.center(message, cx, mid - 26)
            a.color = panel
            a.fillRoundRect(x + 32, mid, span - 64, 14, 14, 14)
            a.color = accent
            a.fillRoundRect(x + 32, mid, (span - 64) * percent / 100, 14, 14, 14)
            type(16, accent)
            a.center("$percent%", cx, mid + 48)
        } else {
            fun card(x: Int, ink: Color, label: String, title: String, detail: String) {
                val mid = x + cardWidth / 2
                a.color = deep
                a.fillRoundRect(x, cardY + 5, cardWidth, cardHeight, 26, 26)
                a.color = navy
                a.fillRoundRect(x, cardY, cardWidth, cardHeight, 26, 26)
                a.color = line
                a.drawRoundRect(x, cardY, cardWidth, cardHeight, 26, 26)
                val room = cardHeight - 58
                type(13, ink)
                a.center(label, mid, cardY + room * 28 / 100)
                type((cardWidth / 14).coerceIn(19, 25), Color.WHITE)
                a.center(title, mid, cardY + room * 55 / 100)
                type(if (cardWidth < 340) 13 else 15, mist, Font.PLAIN)
                a.center(detail, mid, cardY + room * 79 / 100)
            }
            card(cx - 9 - cardWidth, gold, "HD PACK", "2× textures", "Smooth scaling and 48 kHz audio")
            card(cx + 9, cyan, "CLASSIC", "Original pixels", "Crisp scaling and original audio")
        }
        a.dispose()
    }
}

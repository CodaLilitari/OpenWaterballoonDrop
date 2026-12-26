package com.openwbd3.desktop

import java.awt.Color
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.JPanel

/** Measure the actual platform fonts, keeping every shortcut visible at the minimum window size. */
internal class ControlHints : JPanel() {
    private val keyFont = Font(Font.SANS_SERIF, Font.BOLD, 12)
    private val labelFont = Font(Font.SANS_SERIF, Font.PLAIN, 13)
    private var hints = emptyList<Pair<String, String>>()

    init {
        isOpaque = false
    }

    fun showHints(items: List<Pair<String, String>>) {
        hints = items
        val description = items.joinToString("    ") { (key, action) -> "$key $action".trim() }
        getAccessibleContext().accessibleName = description
        toolTipText = description
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        if (hints.isEmpty() || width < 16) return
        val a = g.create() as Graphics2D
        try {
            a.smooth()
            val keys = a.getFontMetrics(keyFont)
            val labels = a.getFontMetrics(labelFont)
            val groupWidths = hints.map { (key, action) ->
                keys.stringWidth(key) + 14 + if (action.isEmpty()) 0 else labels.stringWidth(action) + 5
            }
            val space = width - 14
            val content = groupWidths.sum()
            val gap = ((space - content) / (hints.size - 1).coerceAtLeast(1)).coerceIn(8, 22)
            val row = content + gap * (hints.size - 1)
            val scale = minOf(1.0, space.toDouble() / row)
            a.translate(space / 2.0, height / 2.0)
            a.scale(scale, scale)
            var left = -row / 2
            hints.forEachIndexed { i, (key, action) ->
                val keyWidth = keys.stringWidth(key) + 14
                a.color = line
                a.fillRoundRect(left, -11, keyWidth, 24, 9, 9)
                a.color = panel
                a.fillRoundRect(left, -11, keyWidth, 22, 9, 9)
                a.font = keyFont
                a.color = cyan
                a.drawString(key, left + 7, (keys.ascent - keys.descent) / 2)
                a.font = labelFont
                a.color = Color.WHITE
                a.drawString(action, left + keyWidth + 5, (labels.ascent - labels.descent) / 2)
                left += groupWidths[i] + gap
            }
        } finally {
            a.dispose()
        }
    }
}

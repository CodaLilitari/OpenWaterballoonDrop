package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.game.RenderFrame
import com.openwbd3.core.game.RenderSprite
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints.*
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.min
import kotlin.math.roundToInt

/** Layout and hit testing share exactly the same rounded destination rectangle. */
internal fun fitStage(width: Int, height: Int, w: Int, h: Int): Rectangle {
    val scale = min(width.toDouble() / w, height.toDouble() / h)
    val dw = (w * scale).roundToInt().coerceAtLeast(1)
    val dh = (h * scale).roundToInt().coerceAtLeast(1)
    return Rectangle((width - dw) / 2, (height - dh) / 2, dw, dh)
}

internal fun Rectangle.stagePoint(p: Point, w: Int, h: Int): Point? =
    if (!contains(p)) null else Point((p.x - x) * w / width, (p.y - y) * h / height)

private fun DecodedImage.image() = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).apply {
    setRGB(0, 0, width, height, argb, 0, width)
}

/** Decode the same cast members as Android. Keep the two ink modes separate. */
internal class Stage(private val archive: DcrArchive) {
    private val opaque = mutableMapOf<Int, BufferedImage>()
    private val transparent = mutableMapOf<Int, BufferedImage>()

    private fun image(sp: RenderSprite): BufferedImage? {
        val key = sp.memberNum
        val cache = if (sp.transparentBg) transparent else opaque
        return cache.getOrPut(key) {
            when {
                sp.isEmbeddedGif -> archive.embeddedGifs[key]?.inputStream()?.use { ImageIO.read(it) } ?: return null
                sp.isRichText -> archive.decodeRichTextArgb(key).image()
                key in archive.bitmaps -> archive.decodeBitmapArgb(key, sp.transparentBg).image()
                else -> return null
            }
        }
    }

    fun draw(target: Graphics2D, rect: Rectangle, frame: RenderFrame) {
        val g = target.create(rect.x, rect.y, rect.width, rect.height) as Graphics2D
        try {
            g.color = Color.BLACK
            g.fillRect(0, 0, rect.width, rect.height)
            g.scale(rect.width.toDouble() / frame.stageWidth, rect.height.toDouble() / frame.stageHeight)
            g.setRenderingHint(KEY_INTERPOLATION, VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
            for (sp in frame.sprites) {
                val img = image(sp) ?: continue
                val info = archive.bitmaps[sp.memberNum]
                val w = sp.overrideWidth.takeIf { it > 0 } ?: img.width
                val h = sp.overrideHeight.takeIf { it > 0 } ?: img.height
                val x = sp.locH - if (sp.isEmbeddedGif) w / 2 else info?.regX ?: 0
                val y = sp.locV - if (sp.isEmbeddedGif) h / 2 else info?.regY ?: 0
                g.composite = AlphaComposite.SrcOver.derive(sp.blend.coerceIn(0, 100) / 100f)
                if (sp.flipH) g.drawImage(img, x + w, y, -w, h, null)
                else g.drawImage(img, x, y, w, h, null)
            }
            g.composite = AlphaComposite.SrcOver
            g.setRenderingHint(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_ON)
            for (text in frame.texts) {
                g.font = Font(Font.MONOSPACED, if (text.bold) Font.BOLD else Font.PLAIN, 11).deriveFont(text.textSizePx)
                g.color = Color(text.colorRgb)
                val fm = g.fontMetrics
                var y = text.y
                for (paragraph in text.text.lines()) {
                    var line = ""
                    for (word in paragraph.split(' ')) {
                        val next = if (line.isEmpty()) word else "$line $word"
                        if (!text.centered && line.isNotEmpty() && fm.stringWidth(next) > text.maxWidth) {
                            g.drawString(line, text.x, y)
                            y += fm.height
                            line = word
                        } else line = next
                    }
                    g.drawString(line, if (text.centered) text.x - fm.stringWidth(line) / 2 else text.x, y)
                    y += fm.height
                }
            }
        } finally {
            g.dispose()
        }
    }
}

package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.game.RenderFrame
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.Picture
import com.openwbd3.core.media.TextureBank
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints.*
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.min
import kotlin.math.roundToInt

/** Return logical Swing bounds. Integer zoom counts physical pixels, even at 125% OS scaling. */
internal fun fitStage(
    width: Int, height: Int, w: Int, h: Int, picture: Picture = Picture.CLASSIC, pixelRatio: Double = 1.0,
): Rectangle2D {
    if (picture == Picture.INTEGER && pixelRatio > 0 && pixelRatio != 1.0 &&
        width * pixelRatio >= w && height * pixelRatio >= h) {
        val pixels = fitStage((width * pixelRatio).toInt(), (height * pixelRatio).toInt(), w, h, picture)
        return Rectangle2D.Double(pixels.x / pixelRatio, pixels.y / pixelRatio,
            pixels.width / pixelRatio, pixels.height / pixelRatio)
    }
    val scale = picture.scale(min(width.toDouble() / w, height.toDouble() / h))
    val dw = (w * scale).roundToInt().coerceAtLeast(1)
    val dh = (h * scale).roundToInt().coerceAtLeast(1)
    return Rectangle((width - dw) / 2, (height - dh) / 2, dw, dh)
}

internal fun Rectangle2D.stagePoint(p: Point, w: Int, h: Int): Point? =
    if (!contains(p)) null else Point(((p.x - x) * w / width).toInt(), ((p.y - y) * h / height).toInt())

private fun DecodedImage.image() = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE).apply {
    setRGB(0, 0, width, height, argb, 0, width)
}

/** Each texture already fits in memory. Avoid creating a temporary file per PNG during validation. */
internal fun decodeImage(data: ByteArray): DecodedImage? = MemoryCacheImageInputStream(data.inputStream()).use { stream ->
    val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: return null
    try {
        reader.setInput(stream, true, true)
        val image = reader.read(0)
        DecodedImage(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
    } finally {
        reader.dispose()
    }
}

internal class Stage(archive: DcrArchive) {
    private val textures = TextureBank(archive, ::decodeImage, DecodedImage::image)
    private var options = Enhancements()

    fun configure(media: MediaState) {
        textures.configure(media.options.hdTextures, media.pack)
        options = media.options
    }

    fun draw(target: Graphics2D, rect: Rectangle2D, frame: RenderFrame) {
        val g = target.create() as Graphics2D
        try {
            g.clip(rect)
            g.color = Color.BLACK
            g.fill(rect)
            g.translate(rect.x, rect.y)
            g.scale(rect.width / frame.stageWidth, rect.height / frame.stageHeight)
            val transform = g.transform // Includes OS display scaling on HiDPI monitors.
            var filtering: Boolean? = null
            for (sp in frame.sprites) {
                val texture = textures.get(sp) ?: continue
                val img = texture.image
                val w = sp.overrideWidth.takeIf { it > 0 } ?: texture.width
                val h = sp.overrideHeight.takeIf { it > 0 } ?: texture.height
                val filter = options.picture.filter(options.hdTextures,
                    w * transform.scaleX, h * transform.scaleY, img.width, img.height)
                if (filter != filtering) {
                    g.setRenderingHint(KEY_INTERPOLATION, if (filter)
                        VALUE_INTERPOLATION_BILINEAR else VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
                    filtering = filter
                }
                val x = sp.locH - if (sp.isEmbeddedGif) w / 2 else texture.regX
                val y = sp.locV - if (sp.isEmbeddedGif) h / 2 else texture.regY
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

package com.openwbd3.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams as RowParams
import android.widget.ScrollView
import android.widget.TextView
import com.openwbd3.core.dcr.GameVariant
import kotlin.math.roundToInt

internal object Lagoon {
    val navy = Color.rgb(7, 29, 52)
    val deep = Color.rgb(4, 17, 34)
    val panel = Color.rgb(13, 48, 76)
    val line = Color.rgb(43, 101, 132)
    val mint = Color.rgb(112, 229, 173)
    val cyan = Color.rgb(85, 227, 246)
    val gold = Color.rgb(255, 218, 84)
    val mist = Color.rgb(183, 220, 234)
    val coral = Color.rgb(255, 154, 132)
}

/** A player's own library. A card's file name is a hint, never the detection key. */
internal class GameLibraryView(
    context: Context,
    installed: Set<GameVariant>,
    lastGameId: String?,
    scores: LocalHighScores,
    error: String?,
    onPick: (GameVariant?) -> Unit,
) : ScrollView(context) {
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private fun shape(fill: Int, stroke: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(radius).toFloat()
    }

    private fun label(title: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(context).apply {
            text = title
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

    private fun action(title: Int, accent: Int? = null, onClick: () -> Unit) =
        Button(context).apply {
            setText(title)
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minimumWidth = 0
            minimumHeight = dp(48)
            setTextColor(if (accent != null) Lagoon.navy else Lagoon.cyan)
            val fill = accent ?: Lagoon.navy
            val states = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(fill, Color.WHITE, 12))
                addState(intArrayOf(), shape(fill, accent ?: Lagoon.line, 12))
            }
            background = RippleDrawable(ColorStateList.valueOf(0x55ffffff), states, null)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick() }
        }

    private val skyline = Paint()

    override fun dispatchDraw(canvas: Canvas) {
        val block = dp(42)
        val base = height + scrollY
        for (i in 0..width / block) {
            val x = i * block
            val y = base - dp(26 + i * 53 % 68)
            skyline.color = Color.rgb(9, 40, 67)
            canvas.drawRect(x.toFloat(), y.toFloat(), (x + block - 1).toFloat(), base.toFloat(), skyline)
            for (k in 0..4) for (j in 0..2) {
                skyline.color = if ((i * 7 + j + k * 3) % 11 == 0) Color.rgb(212, 164, 82) else Color.rgb(21, 81, 115)
                val left = x + dp(6 + j * 12)
                val top = y + dp(8 + k * 13)
                canvas.drawRect(left.toFloat(), top.toFloat(), left + dp(6).toFloat(), top + dp(6).toFloat(), skyline)
            }
        }
        super.dispatchDraw(canvas)
    }

    init {
        isFillViewport = true
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Lagoon.navy, Lagoon.deep),
        )
        val config = resources.configuration
        val widthDp = (config.screenWidthDp - 24).coerceIn(1, 944)
        val heightDp = config.screenHeightDp
        val textScale = config.fontScale.coerceAtLeast(1f)
        val columns = when {
            widthDp >= 4 * 141 * textScale -> 4
            widthDp >= 2 * 141 * textScale -> 2
            else -> 1
        }
        val compact = columns < 4 && widthDp / columns >= 205 * textScale
        val hasFooter = installed.isNotEmpty()
        val available = heightDp - (if (hasFooter) 48 else 0)
        val balloonSize = when {
            columns < 4 -> 0
            available >= 322 * textScale -> 68
            available >= 284 * textScale -> 40
            else -> 0
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val titleSize = minOf(28f, widthDp / (10 * textScale))
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(label("Waterballoon ", titleSize, Color.WHITE).apply { setTypeface(typeface, Typeface.BOLD_ITALIC) })
            addView(label("Drop", titleSize, Lagoon.cyan).apply {
                setTypeface(typeface, Typeface.BOLD_ITALIC)
                setPadding(0, 0, dp(4), 0)
            })
        }
        body.addView(header)
        val help = if (installed.isEmpty()) R.string.setup_subtitle else R.string.setup_help
        body.addView(label(context.getString(help), 13f, Lagoon.mist))
        if (!error.isNullOrBlank()) {
            body.addView(label(error, 14f, Lagoon.coral).apply {
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
                setPadding(0, dp(8), 0, 0)
            })
        }

        val cards = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        for (games in GameVariant.entries.chunked(columns)) {
            val row = LinearLayout(context)
            for (game in games) {
                val card = gameCard(game, game in installed, lastGameId, scores, compact, balloonSize, onPick)
                row.addView(card, RowParams(0, MATCH_PARENT, 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            cards.addView(row, MATCH_PARENT, WRAP_CONTENT)
        }
        body.addView(cards, dp(widthDp), WRAP_CONTENT)
        if (hasFooter) body.addView(action(R.string.select_dcr) { onPick(null) })
        addView(body, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun gameCard(
        game: GameVariant, ready: Boolean, lastGameId: String?, scores: LocalHighScores,
        compact: Boolean, balloonSize: Int, onPick: (GameVariant?) -> Unit,
    ): View {
        val ink = game.ink()
        val recent = ready && lastGameId == game.id
        val best = scores.load(game.id).firstOrNull()
        val status = when {
            recent -> R.string.last_played
            ready -> R.string.ready
            else -> R.string.file_needed
        }
        val detail = if (best == null) game.defaultFilename else context.getString(R.string.best_score, best.score)
        val title = if (ready) R.string.play else R.string.import_game
        val button = action(title, ink) { onPick(if (ready) game else null) }
        button.contentDescription = context.getString(title) + " " + game.displayName
        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            if (balloonSize > 0) addView(Balloon(context, ink, game.id.takeLast(1)), dp(balloonSize), dp(balloonSize))
            addView(label(context.getString(R.string.drop_number, game.id.takeLast(1)), 20f, Color.WHITE, true))
            addView(label(context.getString(status), 12f, if (ready) ink else Lagoon.mist, true))
            addView(label(detail, 12f, Lagoon.mist))
        }
        return LinearLayout(context).apply {
            orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = shape(Lagoon.panel, if (recent) ink else Lagoon.line)
            setPadding(dp(6), dp(7), dp(6), dp(7))
            if (compact) {
                addView(info, RowParams(0, WRAP_CONTENT, 1f))
                addView(button, WRAP_CONTENT, WRAP_CONTENT)
            } else {
                addView(info, RowParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(6) })
                addView(button, MATCH_PARENT, WRAP_CONTENT)
            }
        }
    }
}

internal fun GameVariant.ink() = when (this) {
    GameVariant.WBD1 -> Lagoon.mint
    GameVariant.WBD2 -> Lagoon.cyan
    GameVariant.WBD3 -> Lagoon.gold
    GameVariant.WBD4 -> Lagoon.coral
}

internal class Balloon(context: Context, val ink: Int, val number: String) : View(context) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        textSize = 41f
    }
    private val outline = Path().apply {
        moveTo(46f, 14f)
        cubicTo(40f, 25f, 12f, 35f, 12f, 60f)
        cubicTo(12f, 105f, 88f, 105f, 88f, 60f)
        cubicTo(88f, 35f, 60f, 25f, 54f, 14f)
        close()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / 100f, height / 100f)
        canvas.save()
        canvas.rotate(10f, 50f, 50f)
        brush.color = Lagoon.gold
        canvas.drawRect(44f, 4f, 56f, 16f, brush)
        brush.color = ink
        canvas.drawPath(outline, brush)
        brush.color = Color.argb(210, 255, 255, 255)
        brush.strokeWidth = 5f
        brush.strokeCap = Paint.Cap.ROUND
        brush.style = Paint.Style.STROKE
        canvas.drawArc(22f, 32f, 80f, 86f, 194f, 32f, false, brush)
        canvas.clipPath(outline)
        canvas.translate(-5f, -5f)
        brush.color = Color.argb(55, 0, 40, 85)
        brush.strokeWidth = 12f
        canvas.drawPath(outline, brush)
        canvas.restore()
        brush.style = Paint.Style.FILL
        brush.color = Lagoon.navy
        canvas.drawText(number, 50f, 74f, brush)
        canvas.restore()
    }
}

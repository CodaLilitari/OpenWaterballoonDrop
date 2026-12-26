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
    val cyan = Color.rgb(85, 227, 246)
    val gold = Color.rgb(255, 218, 84)
    val mist = Color.rgb(183, 220, 234)
    val coral = Color.rgb(255, 154, 132)
}

/** A player's own library. A card's file name is a hint, never the detection key. */
internal class TrilogyHub(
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
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(label("Waterballoon ", 28f, Color.WHITE).apply { setTypeface(typeface, Typeface.BOLD_ITALIC) })
            addView(label("Drop", 28f, Lagoon.cyan).apply {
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

        val narrow = resources.configuration.screenWidthDp < 490
        val roomy = resources.configuration.screenHeightDp >= if (installed.isEmpty()) 325 else 380
        val cards = LinearLayout(context).apply {
            orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        for (game in GameVariant.values()) {
            val ink = when (game) {
                GameVariant.WBD2 -> Lagoon.cyan
                GameVariant.WBD3 -> Lagoon.gold
                GameVariant.WBD4 -> Lagoon.coral
            }
            val ready = game in installed
            val recent = ready && lastGameId == game.id
            val best = scores.load(game.id).firstOrNull()
            val status = when {
                recent -> R.string.last_played
                ready -> R.string.ready
                else -> R.string.file_needed
            }
            val detail = if (best == null) game.defaultFilename else context.getString(R.string.best_score, best.score)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = shape(Lagoon.panel, if (recent) Lagoon.gold else Lagoon.line)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                if (roomy) addView(Balloon(context, ink, game.id.last().toString()), dp(68), dp(68))
                addView(label(context.getString(R.string.drop_number, game.id.takeLast(1)), 20f, Color.WHITE, true))
                val accent = if (ready) ink else Lagoon.mist
                addView(label(context.getString(status), 12f, accent, true))
                addView(label(detail, 12f, Lagoon.mist).apply { setPadding(0, dp(1), 0, dp(8)) })
                val title = if (ready) R.string.play else R.string.import_game
                val button = action(title, ink) { onPick(if (ready) game else null) }
                button.contentDescription = context.getString(title) + " " + game.displayName
                addView(button, MATCH_PARENT, WRAP_CONTENT)
            }
            val params = if (narrow) RowParams(MATCH_PARENT, WRAP_CONTENT) else RowParams(0, WRAP_CONTENT, 1f)
            params.setMargins(dp(5), dp(4), dp(5), dp(4))
            cards.addView(card, params)
        }
        val contentWidth = minOf(dp(820), dp(resources.configuration.screenWidthDp - 24).coerceAtLeast(1))
        body.addView(cards, contentWidth, WRAP_CONTENT)
        if (installed.isNotEmpty()) {
            body.addView(action(R.string.select_dcr) { onPick(null) })
        }
        addView(body, MATCH_PARENT, WRAP_CONTENT)
    }
}


private class Balloon(context: Context, val ink: Int, val number: String) : View(context) {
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

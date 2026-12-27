package com.openwbd3.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.openwbd3.core.media.HdRecipe
import com.openwbd3.core.media.SetupMode
import kotlin.math.roundToInt

/** A scrollable setup sheet so all three choices remain reachable in split screen and at large font sizes. */
@SuppressLint("ViewConstructor") // Built in code with a verified recipe, never inflated from XML.
internal class SetupView(
    context: Context,
    recipe: HdRecipe,
    cancel: () -> Unit,
    start: (SetupMode) -> Unit,
) : ScrollView(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private val accent = recipe.game.ink()
    private val choices = LinearLayout(context)
    private val back = button("Back", Lagoon.panel, cancel)
    private val status = label("", 16f, accent, true)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(Lagoon.line)
    }

    private fun label(title: String, size: Float, ink: Int, bold: Boolean = false) = TextView(context).apply {
        text = title
        textSize = size
        setTextColor(ink)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
    }

    private fun button(title: String, ink: Int, action: () -> Unit) = Button(context).apply {
        text = title
        textSize = 15f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        minimumHeight = dp(48)
        minimumWidth = 0
        setTextColor(if (ink == Lagoon.panel) Color.WHITE else Lagoon.navy)
        val shape = GradientDrawable().apply {
            setColor(ink)
            cornerRadius = dp(12).toFloat()
        }
        background = RippleDrawable(ColorStateList.valueOf(0x55ffffff), shape, null)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        setOnClickListener { action() }
    }

    init {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Lagoon.panel, Lagoon.navy, Lagoon.deep)).apply {
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Lagoon.line)
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        val number = recipe.game.id.takeLast(1)
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(Balloon(context, accent, number), dp(54), dp(54))
            addView(label("Set up Drop $number", 24f, Color.WHITE, true))
        })
        body.addView(label("ORIGINAL VERIFIED    /    ${recipe.game.defaultFilename}", 13f, accent, true))
        body.addView(label("Save a local copy and extract ${recipe.images} images and ${recipe.sounds} sounds.",
            14f, Lagoon.mist).apply { setPadding(0, dp(5), 0, dp(7)) })
        val config = resources.configuration
        val wide = config.screenWidthDp >= config.fontScale * 460
        choices.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fun option(title: String, detail: String, ink: Int, mode: SetupMode) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(5), dp(4), dp(5), dp(8))
                addView(label(detail, 13f, Color.WHITE).apply { setPadding(0, 0, 0, dp(6)) })
                addView(button(title, ink) { start(mode) }, MATCH_PARENT, WRAP_CONTENT)
            }
            choices.addView(card, if (wide) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        option("Build HD & play", "2× textures · Smooth · 48 kHz", Lagoon.gold, SetupMode.HD)
        option("Play Classic", "Original pixels and sound", Lagoon.cyan, SetupMode.CLASSIC)
        body.addView(choices, MATCH_PARENT, WRAP_CONTENT)
        body.addView(back, dp(132), WRAP_CONTENT)
        body.addView(status.apply { visibility = GONE })
        body.addView(progress.apply { visibility = GONE }, MATCH_PARENT, dp(28))
        addView(body, MATCH_PARENT, WRAP_CONTENT)
    }

    fun report(phase: String, percent: Int) {
        choices.visibility = GONE
        back.visibility = GONE
        status.visibility = VISIBLE
        progress.visibility = VISIBLE
        status.text = phase
        progress.progress = percent
    }
}

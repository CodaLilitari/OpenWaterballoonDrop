package com.openwbd3.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.InputState
import com.openwbd3.core.game.RenderFrame
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.game.Wbd3Engine

/**
 * Canvas, controls and fixed-rate Director updates all run on the UI looper.
 * Repainting a button never advances the simulation or replays an audio event.
 */
class Wbd3GameView(
    context: Context,
    private val engine: Wbd3Engine,
    private val assets: DcrAndroidAssets,
    private val settings: AppSettings,
    private val onRequestPauseMenu: () -> Unit,
    private val onRequestGameLibrary: () -> Unit,
    private val onRequestSettingsDialog: () -> Unit,
    private val onGameOverScoreQualified: (Int) -> Unit,
) : View(context), Runnable {
    private val frameNs = 1_000_000_000L / engine.frameRate.coerceIn(1, 60)
    private var nextTickNs = 0L
    private var frame = engine.buildRenderFrame()
    private val density = resources.displayMetrics.density
    private val backdrop = Paint()
    var paused = false
        set(value) {
            field = value
            if (value) {
                clearInputs()
                assets.stopSounds()
            }
            refresh()
        }

    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    private val heldKeys = mutableSetOf<Int>()
    private val activePointers = mutableMapOf<Int, TouchControl>()
    private var dragTarget: Int? = null
    private var sprintLatched = false

    private enum class TouchControl { LEFT, RIGHT, SPRINT, DOWN, DROP, DRAG }

    // Computed layout rectangles (updated on view size or settings change)
    private val stageRect = RectF()
    private var scale = 1f
    private val btnLeft = RectF()
    private val btnRight = RectF()
    private val btnSprint = RectF()
    private val secondaryLabel = when {
        engine.supportsBrake -> "STOP"
        engine.supportsDuck -> "DUCK"
        else -> null
    }
    private val btnDown = RectF()
    private val btnDrop = RectF()
    private val chipPause = RectF()
    private val chipGames = RectF()
    private val chipMode = RectF()
    private val chipSettings = RectF()

    private val dst = RectF()
    private val src = Rect()
    private val spritePaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val uiBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val uiBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val uiLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    init {
        isSoundEffectsEnabled = false
        isClickable = true
        contentDescription = primaryLabel()
        isFocusable = true
        isFocusableInTouchMode = true
        assets.muted = settings.muted
    }

    fun applySettings() {
        assets.muted = settings.muted
        clearInputs()
        updateLayout(width, height)
        invalidate()
    }

    private fun clearInputs() {
        heldKeys.clear()
        activePointers.clear()
        sprintLatched = false
        dragTarget = null
    }

    fun pauseForInterruption() {
        clearInputs()
        if (engine.screen == GameScreen.PLAYING) paused = true else assets.stopSounds()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) refresh() else pauseForInterruption()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(this)
        nextTickNs = 0
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        updateLayout(w, h)
    }

    private fun updateLayout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        backdrop.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Lagoon.navy, Lagoon.deep, Shader.TileMode.CLAMP)
        // Reserve two rails before fitting the stage, even on narrow or split-screen devices.
        val size = settings.buttonScaleFactor
        val rail = minOf(w * .20f, maxOf(112f * density, h * .21f) * size)
        scale = minOf((w - rail * 2f) / engine.stageWidth, h.toFloat() / engine.stageHeight)
        val left = (w - engine.stageWidth * scale) * .5f
        val top = (h - engine.stageHeight * scale) * .5f
        stageRect.set(left, top, w - left, h - top)

        val pad = minOf(8f * density, h * .022f, rail * .08f)
        val buttonW = minOf(left - pad * 2, maxOf(120f * density, h * .28f) * size)
        val x = minOf((left - buttonW) * .5f, pad * 2)
        val right = w - x
        val bottom = h - pad
        val chipH = minOf(48f * density, h * .13f)
        chipPause.set(x, pad, x + buttonW, pad + chipH)
        chipGames.set(chipPause)
        chipGames.offset(0f, chipH + pad)
        chipMode.set(right - buttonW, pad, right, pad + chipH)
        chipSettings.set(chipMode)
        chipSettings.offset(0f, chipH + pad)

        val padH = minOf(112f * density, h * .21f) * size
        val half = (buttonW - pad) * .5f
        btnLeft.set(x, bottom - padH, x + half, bottom)
        btnRight.set(btnLeft)
        btnRight.offset(half + pad, 0f)
        val secondH = minOf(68f * density, h * .145f) * size
        val runBottom = btnLeft.top - pad
        btnSprint.set(x, runBottom - secondH, x + buttonW, runBottom)
        val dropH = minOf(138f * density, h * .26f) * size
        btnDrop.set(right - buttonW, bottom - dropH, right, bottom)
        btnDown.set(right - buttonW, btnDrop.top - pad - secondH, right, btnDrop.top - pad)
    }

    private fun down(control: TouchControl): Boolean = control in activePointers.values

    private fun input() = InputState(
        left = down(TouchControl.LEFT) || KeyEvent.KEYCODE_DPAD_LEFT in heldKeys || KeyEvent.KEYCODE_A in heldKeys,
        right = down(TouchControl.RIGHT) || KeyEvent.KEYCODE_DPAD_RIGHT in heldKeys || KeyEvent.KEYCODE_D in heldKeys,
        shift = sprintLatched || KeyEvent.KEYCODE_SHIFT_LEFT in heldKeys ||
            KeyEvent.KEYCODE_SHIFT_RIGHT in heldKeys || KeyEvent.KEYCODE_BUTTON_L1 in heldKeys,
        duck = down(TouchControl.DOWN) || KeyEvent.KEYCODE_DPAD_DOWN in heldKeys ||
            KeyEvent.KEYCODE_S in heldKeys || KeyEvent.KEYCODE_BUTTON_B in heldKeys,
        dragTargetH = dragTarget,
    )

    private fun refresh(next: RenderFrame = engine.buildRenderFrame()) {
        val changed = next.screen != frame.screen
        frame = next
        if (changed) clearInputs()
        val label = primaryLabel()
        if (contentDescription != label) contentDescription = label
        invalidate()
        if (paused || next.screen != GameScreen.PLAYING || !hasWindowFocus()) {
            removeCallbacks(this)
            nextTickNs = 0
        } else if (nextTickNs == 0L) {
            nextTickNs = System.nanoTime() + frameNs
            postDelayed(this, frameNs / 1_000_000L)
        }
        if (changed && next.screen == GameScreen.GAME_OVER && engine.qualifiesForHighScore()) {
            onGameOverScoreQualified(next.score)
        }
    }

    override fun run() {
        if (paused || !hasWindowFocus() || engine.screen != GameScreen.PLAYING) {
            nextTickNs = 0
            return
        }
        val next = engine.stepFrame(input())
        for (sid in next.soundsToPlay) {
            assets.playSound(sid)
            triggerHapticForSound(sid)
        }
        refresh(next)
        if (nextTickNs == 0L) return
        val now = System.nanoTime()
        // Keep fractional frame time, but avoid a burst of stale ticks after a long stall.
        nextTickNs = maxOf(nextTickNs + frameNs, now)
        postDelayed(this, (nextTickNs - now) / 1_000_000L)
    }

    private fun triggerHapticForSound(sid: SoundId) {
        if (!settings.hapticsEnabled) return
        when (sid) {
            SoundId.PLANE_CRASH, SoundId.FALL_OFF_BUILDING, SoundId.COP_CAR, SoundId.OLD_LADY,
            SoundId.APPLE_HIT, SoundId.ALIEN_HIT ->
                pulseHaptic(ms = 90L, amplitude = 230)
            SoundId.HIT_WILLY, SoundId.ELWAY_HIT, SoundId.CARTMAN_HIT ->
                pulseHaptic(ms = 55L, amplitude = 200)
            SoundId.MISS, SoundId.AWNING_HIT ->
                pulseHaptic(ms = 14L, amplitude = 70)
            SoundId.AIRPLANE, SoundId.END_OF_LEVEL, SoundId.WILLY_THANX, SoundId.PUPPY_PEE, SoundId.SHOOT ->
                Unit
            else ->
                pulseHaptic(ms = 28L, amplitude = 145)
        }
    }

    @Suppress("DEPRECATION")
    private fun pulseHaptic(ms: Long, amplitude: Int) {
        if (!settings.hapticsEnabled) return
        val vib = vibrator
        if (vib != null && vib.hasVibrator()) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(ms, amplitude.coerceIn(1, 255)))
                } else {
                    vib.vibrate(ms)
                }
                return
            } catch (_: SecurityException) {
                // Fall back to view haptic feedback if vibration permission is denied.
            }
        }
        post { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPaint(backdrop)
        canvas.save()
        canvas.clipRect(stageRect)
        canvas.drawColor(Color.BLACK)

        for (sp in frame.sprites) {
            spritePaint.alpha = (sp.blend * 255 / 100).coerceIn(0, 255)
            when {
                sp.isEmbeddedGif -> {
                    val bmp = assets.getEmbeddedGif(sp.memberNum) ?: continue
                    val w = if (sp.overrideWidth > 0) sp.overrideWidth else bmp.width
                    val h = if (sp.overrideHeight > 0) sp.overrideHeight else bmp.height
                    val x0 = stageRect.left + (sp.locH - w / 2f) * scale
                    val y0 = stageRect.top + (sp.locV - h / 2f) * scale
                    src.set(0, 0, bmp.width, bmp.height)
                    dst.set(x0, y0, x0 + w * scale, y0 + h * scale)
                    drawSpriteBitmap(canvas, bmp, src, dst, sp.flipH)
                }
                sp.isRichText -> {
                    val bmp = assets.getRichTextBitmap(sp.memberNum) ?: continue
                    val x0 = stageRect.left + sp.locH * scale
                    val y0 = stageRect.top + sp.locV * scale
                    src.set(0, 0, bmp.width, bmp.height)
                    dst.set(x0, y0, x0 + bmp.width * scale, y0 + bmp.height * scale)
                    drawSpriteBitmap(canvas, bmp, src, dst, sp.flipH)
                }
                else -> {
                    val info = assets.archive.bitmaps[sp.memberNum] ?: continue
                    val bmp = assets.getBitmap(sp.memberNum, sp.transparentBg) ?: continue
                    val x0 = stageRect.left + (sp.locH - info.regX) * scale
                    val y0 = stageRect.top + (sp.locV - info.regY) * scale
                    src.set(0, 0, bmp.width, bmp.height)
                    dst.set(x0, y0, x0 + bmp.width * scale, y0 + bmp.height * scale)
                    drawSpriteBitmap(canvas, bmp, src, dst, sp.flipH)
                }
            }
        }
        spritePaint.alpha = 255

        for (txt in frame.texts) {
            textPaint.color = (0xFF shl 24) or (txt.colorRgb and 0x00FFFFFF)
            textPaint.textSize = txt.textSizePx * scale
            textPaint.isFakeBoldText = txt.bold
            textPaint.textAlign = if (txt.centered) Paint.Align.CENTER else Paint.Align.LEFT
            drawWrappedText(
                canvas,
                txt.text,
                stageRect.left + txt.x * scale,
                stageRect.top + txt.y * scale,
                txt.maxWidth * scale,
                textPaint,
            )
        }

        if (paused && frame.screen == GameScreen.PLAYING) {
            uiBgPaint.color = Color.argb(190, 4, 17, 34)
            canvas.drawRect(stageRect, uiBgPaint)
            val size = minOf(stageRect.width() / 7, stageRect.height() / 6, density * 30f)
            drawLabel(canvas, "PAUSED", stageRect.centerX(), stageRect.centerY() - size * .5f, size, Lagoon.gold)
            drawLabel(canvas, "Tap to resume", stageRect.centerX(), stageRect.centerY() + size * .65f, size * .58f, Color.WHITE)
        }
        canvas.restore()
        uiBorderPaint.color = Lagoon.line
        canvas.drawRect(stageRect, uiBorderPaint)

        val playing = frame.screen == GameScreen.PLAYING
        val pauseLabel = if (!playing) "MENU" else if (paused) "RESUME" else "PAUSE"
        drawButton(canvas, chipPause, pauseLabel, paused && playing)
        drawButton(canvas, chipGames, "GAMES")
        drawButton(canvas, chipMode, if (settings.dragMode) "DRAG" else "PAD", settings.dragMode)
        drawButton(canvas, chipSettings, "OPTS")

        if (!playing) {
            val action = when (frame.screen) {
                GameScreen.START -> "PLAY"
                GameScreen.HIGH_SCORES -> "BACK"
                GameScreen.GAME_OVER -> "SCORES"
                else -> "NEXT"
            }
            drawButton(canvas, btnDrop, action, primary = true)
            return
        }

        val controls = input()
        val size = minOf(14f * density, btnDrop.width() * .135f, height * .041f)
        val labelY = (chipGames.bottom + btnSprint.top) / 2f
        drawLabel(canvas, "LV ${frame.levelNumber}/${frame.totalLevels}", chipGames.centerX(), labelY, size, Lagoon.mist)
        val timerColor = if (frame.timerSec <= 10) Lagoon.coral else Lagoon.mist
        val timerY = (chipSettings.bottom + if (secondaryLabel != null) btnDown.top else btnDrop.top) / 2f
        drawLabel(canvas, "${frame.timerSec}s", chipSettings.centerX(), timerY, size * 1.25f, timerColor)

        drawButton(canvas, btnSprint, if (sprintLatched) "RUN ON" else "RUN", controls.shift)
        if (settings.dragMode) {
            drawLabel(canvas, "DRAG ON", btnSprint.centerX(), btnLeft.centerY() - size * .65f, size, Lagoon.cyan)
            drawLabel(canvas, "STAGE", btnSprint.centerX(), btnLeft.centerY() + size * .65f, size, Lagoon.cyan)
        } else {
            drawButton(canvas, btnLeft, "◀", controls.left)
            drawButton(canvas, btnRight, "▶", controls.right)
        }
        secondaryLabel?.let { drawButton(canvas, btnDown, it, controls.duck) }
        drawButton(canvas, btnDrop, "DROP", down(TouchControl.DROP), primary = true)
    }

    private fun drawSpriteBitmap(canvas: Canvas, bmp: android.graphics.Bitmap, src: Rect, dst: RectF, flipH: Boolean) {
        if (!flipH) {
            canvas.drawBitmap(bmp, src, dst, spritePaint)
            return
        }
        canvas.save()
        canvas.scale(-1f, 1f, dst.centerX(), dst.centerY())
        canvas.drawBitmap(bmp, src, dst, spritePaint)
        canvas.restore()
    }

    private fun drawWrappedText(canvas: Canvas, text: String, x: Float, y: Float, maxW: Float, paint: Paint) {
        if (paint.measureText(text) <= maxW || paint.textAlign == Paint.Align.CENTER) {
            canvas.drawText(text, x, y, paint)
            return
        }
        val words = text.split(" ")
        var line = ""
        var curY = y
        val lineH = paint.textSize * 1.18f
        for (w in words) {
            val candidate = if (line.isEmpty()) w else "$line $w"
            if (paint.measureText(candidate) <= maxW) {
                line = candidate
            } else {
                if (line.isNotEmpty()) canvas.drawText(line, x, curY, paint)
                line = w
                curY += lineH
            }
        }
        if (line.isNotEmpty()) canvas.drawText(line, x, curY, paint)
    }

    private fun drawLabel(canvas: Canvas, label: String, x: Float, y: Float, size: Float, color: Int) {
        uiLabelPaint.color = color
        uiLabelPaint.textSize = size
        val baseline = y - (uiLabelPaint.descent() + uiLabelPaint.ascent()) / 2f
        canvas.drawText(label, x, baseline, uiLabelPaint)
    }

    private fun drawButton(canvas: Canvas, r: RectF, label: String, active: Boolean = false, primary: Boolean = false) {
        val radius = minOf(r.height() * .30f, r.width() * .23f, 18f * density)
        val accent = if (primary) Lagoon.gold else Lagoon.cyan
        uiBgPaint.color = if (active) accent else if (primary) Lagoon.gold else Lagoon.panel
        uiBgPaint.alpha = when {
            active -> 255
            // The dark label needs a bright fill even on the subtle preset.
            primary -> 128 + settings.buttonIdleAlpha / 2
            else -> settings.buttonIdleAlpha
        }
        canvas.drawRoundRect(r, radius, radius, uiBgPaint)
        uiBorderPaint.color = when {
            active -> Color.WHITE
            primary -> Lagoon.gold
            else -> Lagoon.line
        }
        canvas.drawRoundRect(r, radius, radius, uiBorderPaint)
        val arrow = r == btnLeft || r == btnRight
        val size = when {
            arrow -> minOf(r.width() * .55f, r.height() * .42f, 30f * density)
            primary -> minOf(r.width() * .20f, r.height() * .33f, 24f * density)
            else -> minOf(r.width() * .175f, r.height() * .37f, 16f * density)
        }
        val ink = if (active || primary) Lagoon.deep else Lagoon.cyan
        drawLabel(canvas, label, r.centerX(), r.centerY(), size, ink)
    }

    private fun primaryLabel() = when {
        paused -> "Resume"
        frame.screen == GameScreen.PLAYING -> "Drop"
        frame.screen == GameScreen.START -> "Play"
        frame.screen == GameScreen.HIGH_SCORES -> "Back"
        frame.screen == GameScreen.GAME_OVER -> "Scores"
        else -> "Next"
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (paused) {
            paused = false
        } else {
            if (engine.screen == GameScreen.PLAYING) {
                if (engine.dropProjectile()) pulseHaptic(ms = 12L, amplitude = 85)
            } else {
                engine.pressPrimaryAction()
            }
            refresh()
        }
        return true
    }

    private fun pressSecondary(x: Float, y: Float, pid: Int) {
        if (chipPause.contains(x, y) || (paused && stageRect.contains(x, y))) {
            if (paused) paused = false else onRequestPauseMenu()
            return
        }
        if (chipGames.contains(x, y)) return onRequestGameLibrary()
        if (chipSettings.contains(x, y)) return onRequestSettingsDialog()
        if (chipMode.contains(x, y)) {
            settings.dragMode = !settings.dragMode
            applySettings()
            return
        }
        if (paused) return

        val stageX = ((x - stageRect.left) / scale).toInt()
        val stageY = ((y - stageRect.top) / scale).toInt()
        if (engine.screen != GameScreen.PLAYING) {
            if (stageRect.contains(x, y)) {
                if (!engine.handleStageTap(stageX, stageY) && engine.screen == GameScreen.SPLASH) {
                    engine.pressPrimaryAction()
                }
            }
            refresh()
            return
        }

        when {
            secondaryLabel != null && btnDown.contains(x, y) -> activePointers[pid] = TouchControl.DOWN
            btnSprint.contains(x, y) -> {
                sprintLatched = !sprintLatched
                activePointers[pid] = TouchControl.SPRINT
            }
            !settings.dragMode && btnLeft.contains(x, y) -> activePointers[pid] = TouchControl.LEFT
            !settings.dragMode && btnRight.contains(x, y) -> activePointers[pid] = TouchControl.RIGHT
            settings.dragMode && stageRect.contains(x, y) && !down(TouchControl.DRAG) -> {
                activePointers[pid] = TouchControl.DRAG
                dragTarget = stageX
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val x = event.getX(i)
                val y = event.getY(i)
                val pid = event.getPointerId(i)
                if (!paused && btnDrop.contains(x, y)) {
                    if (engine.screen == GameScreen.PLAYING) activePointers[pid] = TouchControl.DROP
                    performClick()
                } else {
                    pressSecondary(x, y, pid)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val x = event.getX(i)
                    val y = event.getY(i)
                    when (activePointers[pid]) {
                        TouchControl.DRAG -> dragTarget = ((x - stageRect.left) / scale)
                            .toInt().coerceIn(0, engine.stageWidth - 1)
                        TouchControl.LEFT, TouchControl.RIGHT -> {
                            if (btnLeft.contains(x, y)) activePointers[pid] = TouchControl.LEFT
                            if (btnRight.contains(x, y)) activePointers[pid] = TouchControl.RIGHT
                        }
                        else -> Unit
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pid = event.getPointerId(event.actionIndex)
                if (activePointers.remove(pid) == TouchControl.DRAG) dragTarget = null
            }
            MotionEvent.ACTION_CANCEL -> clearInputs()
        }
        invalidate()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_BUTTON_START -> {
                if (event.repeatCount == 0) {
                    if (paused) paused = false else onRequestPauseMenu()
                }
            }
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) performClick()
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_BUTTON_B -> {
                if (!paused && event.repeatCount == 0) {
                    heldKeys.add(keyCode)
                    invalidate()
                }
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (heldKeys.remove(keyCode)) {
            invalidate()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

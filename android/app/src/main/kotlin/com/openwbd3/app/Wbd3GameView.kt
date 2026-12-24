package com.openwbd3.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.InputState
import com.openwbd3.core.game.RenderFrame
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.game.Wbd3Engine

/**
 * Hardware-friendly SurfaceView driving the 15 FPS Director clock with crisp
 * nearest-neighbor scaling of the 384x264 stage, ergonomic Android touch controls,
 * pause support, customizable button size/opacity, and haptic feedback.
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
) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private var renderThread: Thread? = null
    @Volatile
    private var running: Boolean = false
    @Volatile
    var paused: Boolean = false
    private val engineLock = Any()

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    private val keyInput = InputState()
    private val touchInput = InputState()
    private val activePointers = HashMap<Int, TouchControl>()
    private var sprintLatched: Boolean = false
    private var promptedHighScoreForGameOver: Boolean = false

    private enum class TouchControl { LEFT, RIGHT, SPRINT, DUCK, DROP, DRAG }

    // Computed layout rectangles (updated on surface size or settings change)
    private var stageRect = RectF()
    private var scale = 1f
    private var btnLeft = RectF()
    private var btnRight = RectF()
    private var btnSprint = RectF()
    private var btnDuck = RectF()
    private var btnDrop = RectF()
    private var chipPause = RectF()
    private var chipGames = RectF()
    private var chipMode = RectF()
    private var chipSettings = RectF()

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
        strokeWidth = 3f
    }
    private val uiLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
        assets.muted = settings.muted
    }

    fun applySettings() {
        assets.muted = settings.muted
        if (!settings.dragMode) touchInput.dragTargetH = null
        post { updateLayout(width, height) }
    }

    fun restartCurrentLevel() {
        synchronized(engineLock) {
            if (engine.screen == GameScreen.PLAYING || engine.screen == GameScreen.TALLY) {
                engine.startLevel(engine.currentLevelIndex)
            } else {
                engine.startNewGame()
            }
            clearInputs()
        }
        paused = false
    }

    fun returnToMainMenu() {
        synchronized(engineLock) {
            engine.openStartScreen()
            clearInputs()
        }
        paused = false
    }

    fun clearInputs() {
        activePointers.clear()
        touchInput.left = false
        touchInput.right = false
        touchInput.shift = false
        touchInput.duck = false
        touchInput.dragTargetH = null
        keyInput.left = false
        keyInput.right = false
        keyInput.shift = false
        keyInput.duck = false
    }

    fun currentScreen(): GameScreen = synchronized(engineLock) { engine.screen }

    override fun surfaceCreated(holder: SurfaceHolder) {
        updateLayout(width, height)
        running = true
        renderThread = Thread(this, "Wbd3Loop").apply { start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        updateLayout(w, h)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        renderThread?.join(500)
        renderThread = null
    }

    private fun updateLayout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val stageW = engine.stageWidth.toFloat()
        val stageH = engine.stageHeight.toFloat()
        val sizeScale = settings.buttonScaleFactor
        val sideGutter = if (w > h * 1.45f) (w * 0.14f * sizeScale).coerceIn(110f, w * 0.24f) else 0f
        val availW = (w - sideGutter * 2f).coerceAtLeast(stageW)
        val availH = h.toFloat()
        scale = minOf(availW / stageW, availH / stageH)
        val drawW = stageW * scale
        val drawH = stageH * scale
        val left = (w - drawW) / 2f
        val top = (h - drawH) / 2f
        stageRect = RectF(left, top, left + drawW, top + drawH)

        val pad = minOf(w, h) * 0.024f
        val btnH = (h * 0.21f * sizeScale).coerceIn(68f, h * 0.34f)
        val btnW = ((sideGutter - pad * 1.4f)).coerceIn(76f * sizeScale, 175f)

        val leftEdge = pad
        val bottomY = h - pad
        if (sideGutter >= 170f) {
            val halfW = (sideGutter - pad * 2.1f) / 2f
            btnLeft = RectF(leftEdge, bottomY - btnH, leftEdge + halfW, bottomY)
            btnRight = RectF(leftEdge + halfW + pad * 0.55f, bottomY - btnH, leftEdge + halfW * 2f + pad * 0.55f, bottomY)
            btnSprint = RectF(leftEdge, bottomY - btnH * 1.6f - pad, btnRight.right, bottomY - btnH - pad)
        } else {
            val wBtn = (w * 0.125f * sizeScale).coerceIn(68f, 140f)
            btnLeft = RectF(leftEdge, bottomY - btnH, leftEdge + wBtn, bottomY)
            btnRight = RectF(leftEdge + wBtn + pad * 0.55f, bottomY - btnH, leftEdge + wBtn * 2f + pad * 0.55f, bottomY)
            btnSprint = RectF(leftEdge, bottomY - btnH * 1.52f - pad, btnRight.right, bottomY - btnH - pad)
        }

        val rightEdge = w - pad
        val dropW = btnW.coerceAtLeast(100f * sizeScale).coerceAtMost(w * 0.24f)
        val dropH = (h * 0.27f * sizeScale).coerceIn(88f, h * 0.40f)
        btnDrop = RectF(rightEdge - dropW, bottomY - dropH, rightEdge, bottomY)
        btnDuck = RectF(rightEdge - dropW, bottomY - dropH - btnH * 0.84f - pad, rightEdge, bottomY - dropH - pad)

        val chipH = (h * 0.085f).coerceIn(36f, 58f)
        val chipW = (dropW * 0.92f).coerceIn(82f, 134f)
        chipPause = RectF(leftEdge, pad, leftEdge + chipW, pad + chipH)
        chipGames = RectF(leftEdge, pad + chipH + pad * 0.5f, leftEdge + chipW, pad + chipH * 2f + pad * 0.5f)
        chipMode = RectF(rightEdge - chipW, pad, rightEdge, pad + chipH)
        chipSettings = RectF(rightEdge - chipW, pad + chipH + pad * 0.5f, rightEdge, pad + chipH * 2f + pad * 0.5f)
    }

    override fun run() {
        val frameNs = 1_000_000_000L / engine.frameRate.coerceAtLeast(1)
        var nextTickNs = System.nanoTime()
        while (running) {
            val frame: RenderFrame
            var triggerScoreDialogScore: Int? = null

            synchronized(engineLock) {
                frame = if (paused) {
                    engine.buildRenderFrame()
                } else {
                    val combined = InputState(
                        left = keyInput.left || touchInput.left,
                        right = keyInput.right || touchInput.right,
                        shift = keyInput.shift || touchInput.shift || sprintLatched,
                        duck = keyInput.duck || touchInput.duck,
                        dragTargetH = if (settings.dragMode) touchInput.dragTargetH else null,
                    )
                    engine.stepFrame(combined)
                }
                if (frame.screen == GameScreen.GAME_OVER && !promptedHighScoreForGameOver) {
                    promptedHighScoreForGameOver = true
                    if (engine.qualifiesForHighScore()) {
                        triggerScoreDialogScore = engine.totalScore
                    }
                } else if (frame.screen != GameScreen.GAME_OVER) {
                    promptedHighScoreForGameOver = false
                }
            }

            if (!paused) {
                for (sid in frame.soundsToPlay) {
                    assets.playSound(sid)
                    triggerHapticForSound(sid)
                }
            }
            triggerScoreDialogScore?.let { sc ->
                post { onGameOverScoreQualified(sc) }
            }

            val canvas = holder.lockCanvas()
            if (canvas != null) {
                try {
                    drawFrame(canvas, frame)
                } finally {
                    holder.unlockCanvasAndPost(canvas)
                }
            }

            nextTickNs += frameNs
            val sleepMs = (nextTickNs - System.nanoTime()) / 1_000_000L
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs)
                } catch (_: InterruptedException) {
                    break
                }
            } else if (sleepMs < -250) {
                nextTickNs = System.nanoTime()
            }
        }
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

    private fun drawFrame(canvas: Canvas, frame: RenderFrame) {
        canvas.drawColor(Color.rgb(14, 18, 28))

        canvas.save()
        canvas.clipRect(stageRect)
        canvas.drawColor(Color.BLACK)

        val dst = RectF()
        val src = Rect()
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

        if (paused) {
            uiBgPaint.color = Color.argb(150, 10, 14, 24)
            canvas.drawRect(stageRect, uiBgPaint)
            uiLabelPaint.textSize = (28f * scale).coerceIn(28f, 72f)
            canvas.drawText("PAUSED", stageRect.centerX(), stageRect.centerY(), uiLabelPaint)
        }
        canvas.restore()

        uiBorderPaint.color = Color.argb(120, 120, 175, 255)
        canvas.drawRect(stageRect, uiBorderPaint)

        // Utility chips
        val pauseLabel = if (frame.screen == GameScreen.PLAYING) (if (paused) "RESUME" else "PAUSE") else "MENU"
        drawButton(canvas, chipPause, pauseLabel, active = paused, accent = Color.rgb(65, 86, 120))
        drawButton(canvas, chipGames, "GAMES", active = false, accent = Color.rgb(36, 132, 96))
        drawButton(canvas, chipMode, if (settings.dragMode) "DRAG" else "PAD", active = settings.dragMode, accent = Color.rgb(45, 115, 175))
        drawButton(canvas, chipSettings, "OPTS", active = false, accent = Color.rgb(95, 70, 140))

        if (frame.screen == GameScreen.PLAYING) {
            if (!settings.dragMode) {
                drawButton(canvas, btnLeft, "◀", active = touchInput.left, accent = Color.rgb(38, 92, 168))
                drawButton(canvas, btnRight, "▶", active = touchInput.right, accent = Color.rgb(38, 92, 168))
                drawButton(canvas, btnSprint, if (sprintLatched) "RUN ON" else "RUN", active = touchInput.shift || sprintLatched, accent = Color.rgb(185, 120, 25))
            }
            if (frame.supportsDuck) {
                drawButton(canvas, btnDuck, "DUCK", active = touchInput.duck, accent = Color.rgb(160, 85, 35))
            }
            drawButton(canvas, btnDrop, "DROP", active = activePointers.values.contains(TouchControl.DROP), accent = Color.rgb(200, 42, 42))
        }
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

    private fun drawButton(canvas: Canvas, r: RectF, label: String, active: Boolean, accent: Int) {
        val idleAlpha = settings.buttonIdleAlpha
        val alpha = if (active) minOf(245, idleAlpha + 75) else idleAlpha
        uiBgPaint.color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawRoundRect(r, 18f, 18f, uiBgPaint)
        uiBorderPaint.color = if (active) Color.WHITE else Color.argb(minOf(220, idleAlpha + 35), 210, 225, 255)
        canvas.drawRoundRect(r, 18f, 18f, uiBorderPaint)
        uiLabelPaint.textSize = (minOf(r.width(), r.height()) * 0.30f).coerceIn(18f, 36f)
        val textY = r.centerY() - (uiLabelPaint.descent() + uiLabelPaint.ascent()) / 2f
        canvas.drawText(label, r.centerX(), textY, uiLabelPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)
        val x = event.getX(idx)
        val y = event.getY(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (chipPause.contains(x, y)) {
                    clearInputs()
                    paused = true
                    onRequestPauseMenu()
                    return true
                }
                if (chipGames.contains(x, y)) {
                    clearInputs()
                    paused = true
                    onRequestGameLibrary()
                    return true
                }
                if (chipMode.contains(x, y)) {
                    settings.dragMode = !settings.dragMode
                    touchInput.dragTargetH = null
                    return true
                }
                if (chipSettings.contains(x, y)) {
                    clearInputs()
                    paused = true
                    onRequestSettingsDialog()
                    return true
                }
                if (paused) return true

                val screenNow = synchronized(engineLock) { engine.screen }
                if (screenNow != GameScreen.PLAYING) {
                    if (stageRect.contains(x, y)) {
                        val sx = ((x - stageRect.left) / scale).toInt()
                        val sy = ((y - stageRect.top) / scale).toInt()
                        synchronized(engineLock) {
                            if (!engine.handleStageTap(sx, sy) && screenNow == GameScreen.SPLASH) {
                                engine.pressPrimaryAction()
                            }
                        }
                    }
                    return true
                }

                when {
                    btnDrop.contains(x, y) -> {
                        activePointers[pid] = TouchControl.DROP
                        val dropped = synchronized(engineLock) { engine.dropProjectile() }
                        if (dropped) pulseHaptic(ms = 12L, amplitude = 85)
                    }
                    engine.supportsDuck && btnDuck.contains(x, y) -> activePointers[pid] = TouchControl.DUCK
                    !settings.dragMode && btnLeft.contains(x, y) -> activePointers[pid] = TouchControl.LEFT
                    !settings.dragMode && btnRight.contains(x, y) -> activePointers[pid] = TouchControl.RIGHT
                    !settings.dragMode && btnSprint.contains(x, y) -> {
                        sprintLatched = !sprintLatched
                        activePointers[pid] = TouchControl.SPRINT
                    }
                    settings.dragMode && stageRect.contains(x, y) -> {
                        activePointers[pid] = TouchControl.DRAG
                        touchInput.dragTargetH = ((x - stageRect.left) / scale).toInt()
                    }
                }
                recomputeTouchFlags()
            }
            MotionEvent.ACTION_MOVE -> {
                if (paused) return true
                for (i in 0 until event.pointerCount) {
                    val mpId = event.getPointerId(i)
                    if (activePointers[mpId] == TouchControl.DRAG) {
                        val mx = event.getX(i)
                        touchInput.dragTargetH = ((mx - stageRect.left) / scale).toInt()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val removed = activePointers.remove(pid)
                if (removed == TouchControl.DRAG) touchInput.dragTargetH = null
                if (action == MotionEvent.ACTION_CANCEL) {
                    activePointers.clear()
                    touchInput.dragTargetH = null
                }
                recomputeTouchFlags()
            }
        }
        return true
    }

    private fun recomputeTouchFlags() {
        touchInput.left = activePointers.values.contains(TouchControl.LEFT)
        touchInput.right = activePointers.values.contains(TouchControl.RIGHT)
        touchInput.shift = activePointers.values.contains(TouchControl.SPRINT)
        touchInput.duck = activePointers.values.contains(TouchControl.DUCK)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_P || keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            if (event.repeatCount == 0) {
                clearInputs()
                paused = true
                onRequestPauseMenu()
            }
            return true
        }
        if (paused) return true
        synchronized(engineLock) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> { keyInput.left = true; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> { keyInput.right = true; return true }
                KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                    keyInput.shift = true; return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_BUTTON_B -> {
                    keyInput.duck = true; return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> {
                    keyInput.duck = false; return true
                }
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.repeatCount == 0) engine.pressPrimaryAction()
                    return true
                }
                else -> Unit
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        synchronized(engineLock) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> { keyInput.left = false; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> { keyInput.right = false; return true }
                KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                    keyInput.shift = false; return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_BUTTON_B -> {
                    keyInput.duck = false; return true
                }
                else -> Unit
            }
        }
        return super.onKeyUp(keyCode, event)
    }
}

package com.openwbd3.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.InputState
import com.openwbd3.core.game.RenderFrame
import com.openwbd3.core.game.Wbd3Engine

/**
 * Hardware-friendly SurfaceView driving the 15 FPS Director clock with crisp
 * nearest-neighbor scaling of the 384x264 stage and ergonomic Android touch controls.
 */
class Wbd3GameView(
    context: Context,
    private val engine: Wbd3Engine,
    private val assets: DcrAndroidAssets,
    private val onRequestChangeDcr: () -> Unit,
    private val onGameOverScoreQualified: (Int) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private var renderThread: Thread? = null
    @Volatile
    private var running: Boolean = false
    private val engineLock = Any()

    private val keyInput = InputState()
    private val touchInput = InputState()
    private val activePointers = HashMap<Int, TouchControl>()
    private var dragMode: Boolean = false
    private var sprintLatched: Boolean = false
    private var promptedHighScoreForGameOver: Boolean = false

    private enum class TouchControl { LEFT, RIGHT, SPRINT, DUCK, DROP, DRAG }

    // Computed layout rectangles (updated on surface size change)
    private var stageRect = RectF()
    private var scale = 1f
    private var btnLeft = RectF()
    private var btnRight = RectF()
    private var btnSprint = RectF()
    private var btnDuck = RectF()
    private var btnDrop = RectF()
    private var chipMode = RectF()
    private var chipMute = RectF()
    private var chipDcr = RectF()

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
    }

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
        // Reserve side gutters when landscape is wide enough so controls stay off the playfield
        val sideGutter = if (w > h * 1.45f) (w * 0.14f).coerceAtLeast(120f) else 0f
        val availW = (w - sideGutter * 2f).coerceAtLeast(stageW)
        val availH = h.toFloat()
        scale = minOf(availW / stageW, availH / stageH)
        val drawW = stageW * scale
        val drawH = stageH * scale
        val left = (w - drawW) / 2f
        val top = (h - drawH) / 2f
        stageRect = RectF(left, top, left + drawW, top + drawH)

        val pad = minOf(w, h) * 0.025f
        val btnH = (h * 0.22f).coerceIn(78f, 150f)
        val btnW = (sideGutter - pad * 1.4f).coerceIn(82f, 150f)

        // Left side controls: LEFT / RIGHT stacked or side-by-side in left gutter + SPRINT above
        val leftEdge = pad
        val bottomY = h - pad
        if (sideGutter >= 180f) {
            val halfW = (sideGutter - pad * 2.2f) / 2f
            btnLeft = RectF(leftEdge, bottomY - btnH, leftEdge + halfW, bottomY)
            btnRight = RectF(leftEdge + halfW + pad * 0.6f, bottomY - btnH, leftEdge + halfW * 2f + pad * 0.6f, bottomY)
            btnSprint = RectF(leftEdge, bottomY - btnH * 1.65f - pad, btnRight.right, bottomY - btnH - pad)
        } else {
            val wBtn = (w * 0.13f).coerceIn(76f, 125f)
            btnLeft = RectF(leftEdge, bottomY - btnH, leftEdge + wBtn, bottomY)
            btnRight = RectF(leftEdge + wBtn + pad * 0.6f, bottomY - btnH, leftEdge + wBtn * 2f + pad * 0.6f, bottomY)
            btnSprint = RectF(leftEdge, bottomY - btnH * 1.55f - pad, btnRight.right, bottomY - btnH - pad)
        }

        // Right side controls: big DROP button at bottom-right + DUCK above it
        val rightEdge = w - pad
        val dropW = btnW.coerceAtLeast(108f)
        val dropH = (h * 0.28f).coerceIn(96f, 175f)
        btnDrop = RectF(rightEdge - dropW, bottomY - dropH, rightEdge, bottomY)
        btnDuck = RectF(rightEdge - dropW, bottomY - dropH - btnH * 0.85f - pad, rightEdge, bottomY - dropH - pad)

        // Top-right utility chips (PAD/DRAG, MUTE, DCR)
        val chipH = (h * 0.085f).coerceIn(36f, 56f)
        val chipW = (dropW * 0.92f).coerceIn(78f, 128f)
        chipMode = RectF(rightEdge - chipW, pad, rightEdge, pad + chipH)
        chipMute = RectF(rightEdge - chipW, pad + chipH + pad * 0.5f, rightEdge, pad + chipH * 2f + pad * 0.5f)
        chipDcr = RectF(leftEdge, pad, leftEdge + chipW, pad + chipH)
    }

    override fun run() {
        val frameNs = 1_000_000_000L / engine.frameRate.coerceAtLeast(1)
        var nextTickNs = System.nanoTime()
        while (running) {
            val frame: RenderFrame
            var triggerScoreDialogScore: Int? = null

            synchronized(engineLock) {
                val combined = InputState(
                    left = keyInput.left || touchInput.left,
                    right = keyInput.right || touchInput.right,
                    shift = keyInput.shift || touchInput.shift || sprintLatched,
                    duck = keyInput.duck || touchInput.duck,
                    dragTargetH = if (dragMode) touchInput.dragTargetH else null,
                )
                frame = engine.stepFrame(combined)
                if (frame.screen == GameScreen.GAME_OVER && !promptedHighScoreForGameOver) {
                    promptedHighScoreForGameOver = true
                    if (engine.qualifiesForHighScore()) {
                        triggerScoreDialogScore = engine.totalScore
                    }
                } else if (frame.screen != GameScreen.GAME_OVER) {
                    promptedHighScoreForGameOver = false
                }
            }

            for (sid in frame.soundsToPlay) {
                assets.playSound(sid)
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

    private fun drawFrame(canvas: Canvas, frame: RenderFrame) {
        canvas.drawColor(Color.rgb(14, 18, 28))

        // Draw stage clipped to 384x264 aspect-preserved viewport
        canvas.save()
        canvas.clipRect(stageRect)
        canvas.drawColor(Color.BLACK)

        val dst = RectF()
        val src = Rect()
        for (sp in frame.sprites) {
            if (sp.isRichText) {
                val bmp = assets.getRichTextBitmap(sp.memberNum) ?: continue
                val x0 = stageRect.left + sp.locH * scale
                val y0 = stageRect.top + sp.locV * scale
                src.set(0, 0, bmp.width, bmp.height)
                dst.set(x0, y0, x0 + bmp.width * scale, y0 + bmp.height * scale)
                canvas.drawBitmap(bmp, src, dst, spritePaint)
            } else {
                val info = assets.archive.bitmaps[sp.memberNum] ?: continue
                val bmp = assets.getBitmap(sp.memberNum, sp.transparentBg) ?: continue
                val x0 = stageRect.left + (sp.locH - info.regX) * scale
                val y0 = stageRect.top + (sp.locV - info.regY) * scale
                src.set(0, 0, bmp.width, bmp.height)
                dst.set(x0, y0, x0 + bmp.width * scale, y0 + bmp.height * scale)
                canvas.drawBitmap(bmp, src, dst, spritePaint)
            }
        }

        // Render HUD numbers, floating score popups, tally stats, and local high scores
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
        canvas.restore()

        // Crisp subtle frame around the 384x264 stage
        uiBorderPaint.color = Color.argb(120, 120, 175, 255)
        canvas.drawRect(stageRect, uiBorderPaint)

        // Utility chips
        drawButton(canvas, chipDcr, "DCR", active = false, accent = Color.rgb(60, 80, 110))
        drawButton(canvas, chipMode, if (dragMode) "DRAG" else "PAD", active = dragMode, accent = Color.rgb(45, 115, 175))
        drawButton(canvas, chipMute, if (assets.muted) "MUTED" else "SFX ON", active = assets.muted, accent = Color.rgb(95, 70, 140))

        // Show gameplay touch controls when on the rooftop
        if (frame.screen == GameScreen.PLAYING) {
            if (!dragMode) {
                drawButton(canvas, btnLeft, "◀", active = touchInput.left, accent = Color.rgb(38, 92, 168))
                drawButton(canvas, btnRight, "▶", active = touchInput.right, accent = Color.rgb(38, 92, 168))
                drawButton(canvas, btnSprint, if (sprintLatched) "RUN ON" else "RUN", active = touchInput.shift || sprintLatched, accent = Color.rgb(185, 120, 25))
            }
            drawButton(canvas, btnDuck, "DUCK", active = touchInput.duck, accent = Color.rgb(160, 85, 35))
            drawButton(canvas, btnDrop, "DROP", active = activePointers.values.contains(TouchControl.DROP), accent = Color.rgb(200, 42, 42))
        }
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
        val alpha = if (active) 225 else 155
        uiBgPaint.color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawRoundRect(r, 18f, 18f, uiBgPaint)
        uiBorderPaint.color = if (active) Color.WHITE else Color.argb(180, 210, 225, 255)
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
                if (chipDcr.contains(x, y)) {
                    onRequestChangeDcr()
                    return true
                }
                if (chipMode.contains(x, y)) {
                    dragMode = !dragMode
                    touchInput.dragTargetH = null
                    return true
                }
                if (chipMute.contains(x, y)) {
                    assets.muted = !assets.muted
                    return true
                }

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

                // Playing touch controls
                when {
                    btnDrop.contains(x, y) -> {
                        activePointers[pid] = TouchControl.DROP
                        synchronized(engineLock) { engine.dropProjectile() }
                    }
                    btnDuck.contains(x, y) -> activePointers[pid] = TouchControl.DUCK
                    !dragMode && btnLeft.contains(x, y) -> activePointers[pid] = TouchControl.LEFT
                    !dragMode && btnRight.contains(x, y) -> activePointers[pid] = TouchControl.RIGHT
                    !dragMode && btnSprint.contains(x, y) -> {
                        sprintLatched = !sprintLatched
                        activePointers[pid] = TouchControl.SPRINT
                    }
                    dragMode && stageRect.contains(x, y) -> {
                        activePointers[pid] = TouchControl.DRAG
                        touchInput.dragTargetH = ((x - stageRect.left) / scale).toInt()
                    }
                }
                recomputeTouchFlags()
            }
            MotionEvent.ACTION_MOVE -> {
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

package com.openwbd3.desktop

import com.openwbd3.core.game.*
import com.openwbd3.core.media.MediaState
import java.awt.*
import java.awt.event.KeyEvent.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Rectangle2D
import javax.swing.*
import javax.swing.border.EmptyBorder

/** Avoid auto-repeat drops, and keep moving when an alias key is released. */
internal class Controls {
    private val held = mutableSetOf<Int>()
    var aim: Int? = null
    fun press(code: Int) = held.add(code)
    fun release(code: Int) = held.remove(code)
    fun clear() {
        held.clear()
        aim = null
    }
    fun input() = InputState(
        left = VK_LEFT in held || VK_A in held,
        right = VK_RIGHT in held || VK_D in held,
        shift = VK_SHIFT in held,
        duck = VK_DOWN in held || VK_S in held,
        dragTargetH = aim,
    )
}

/** Director ticks must stay independent of repaint frequency and window resizing. */
internal class FrameClock(fps: Int) {
    private val step = 1_000_000_000L / fps.coerceIn(1, 60)
    private var last = 0L
    fun reset(now: Long) { last = now }
    fun count(now: Long): Int {
        val n = ((now - last) / step).coerceAtLeast(0)
        last += n * step
        return n.coerceAtMost(3).toInt()
    }
}

internal class PlayPanel(
    val engine: Wbd3Engine,
    private val library: Library,
    private val showLibrary: () -> Unit,
    private val fullScreen: () -> Unit,
    initialMedia: MediaState = MediaState.classic,
) : JPanel(BorderLayout()), AutoCloseable {
    private val controls = Controls()
    private var media = initialMedia
    private val stage = Stage(engine.archive).apply { configure(initialMedia) }
    private var sounds = DesktopSounds(engine.archive, media.effects)
    private val clock = FrameClock(engine.frameRate)
    private val timer = Timer(12) { tick() }
    private var frame = engine.buildRenderFrame()
    private var prompted = false
    private var closed = false
    private var muted = library.muted
    var paused = false
        private set
    private val pause = ActionButton("Pause") { togglePause() }
    private val sound = ActionButton("") { toggleMute() }
    private val scores = ActionButton("Scores") { change { engine.openHighScores() } }
    private val retry = ActionButton("Retry") { restartLevel() }
    private val primary = ActionButton("", gold) { action() }
    private val help = ControlHints()
    private val screen: JPanel = object : JPanel() {
        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val a = g.create() as Graphics2D
            val r = stageRect()
            stage.draw(a, r, frame)
            a.color = line
            a.draw(Rectangle2D.Double(r.x - 1, r.y - 1, r.width + 1, r.height + 1))
            if (paused) {
                a.smooth()
                a.color = Color(4, 17, 34, 188)
                a.fill(r)
                a.color = gold
                a.font = Font(Font.SANS_SERIF, Font.BOLD, 32)
                val mid = height / 2
                a.drawString("Paused", (width - a.fontMetrics.stringWidth("Paused")) / 2, mid)
                a.color = Color.WHITE
                a.font = Font(Font.SANS_SERIF, Font.PLAIN, 16)
                val label = "Click to resume   /   P"
                a.drawString(label, (width - a.fontMetrics.stringWidth(label)) / 2, mid + 32)
            }
            a.dispose()
        }
    }

    private fun stageRect(): Rectangle2D =
        fitStage(screen.width, screen.height, engine.stageWidth, engine.stageHeight, media.options.picture,
            screen.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0)

    init {
        background = navy
        screen.background = deep
        sounds.muted = muted
        val bar = JPanel(FlowLayout(FlowLayout.CENTER, 5, 8)).apply {
            isOpaque = false
            add(ActionButton("Games", cyan, showLibrary))
            add(ActionButton("Title") { change { engine.openStartScreen() } })
            add(scores)
            add(retry)
            add(pause)
            add(sound)
            add(ActionButton("HD") { enhancements() }.apply {
                toolTipText = "Picture, textures and sound (F8)"
            })
            add(ActionButton("Full screen") { fullScreen() })
        }
        add(bar, BorderLayout.NORTH)
        add(screen, BorderLayout.CENTER)
        add(JPanel(BorderLayout()).apply {
            border = EmptyBorder(8, 14, 8, 14)
            isOpaque = false
            add(help, BorderLayout.CENTER)
            primary.preferredSize = Dimension(120, 39)
            add(primary, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (paused) { togglePause(); return }
                val p = stageRect().stagePoint(e.point, frame.stageWidth, frame.stageHeight) ?: return
                if (SwingUtilities.isRightMouseButton(e) && engine.screen == GameScreen.PLAYING) {
                    controls.aim = p.x
                } else if (SwingUtilities.isLeftMouseButton(e)) {
                    if (engine.screen == GameScreen.PLAYING) action()
                    else change {
                        if (!engine.handleStageTap(p.x, p.y) && engine.screen == GameScreen.SPLASH) {
                            engine.pressPrimaryAction()
                        }
                    }
                }
            }

            override fun mouseReleased(e: MouseEvent) {
                if (SwingUtilities.isRightMouseButton(e)) controls.aim = null
            }

            override fun mouseDragged(e: MouseEvent) {
                if (controls.aim == null) return
                val r = stageRect()
                controls.aim = ((e.x - r.x) * frame.stageWidth / r.width).toInt().coerceIn(0, frame.stageWidth - 1)
            }
        }
        screen.addMouseListener(mouse)
        screen.addMouseMotionListener(mouse)
        updateBar()
    }

    fun start() {
        clock.reset(System.nanoTime())
        if (!paused && !closed && frame.screen == GameScreen.PLAYING) timer.start()
    }

    fun suspendGame() {
        controls.clear()
        timer.stop()
        paused = true
        sounds.muted = true
        updateBar()
    }

    fun togglePause() {
        if (paused) {
            paused = false
            sounds.muted = muted
            start()
            updateBar()
        } else suspendGame()
    }

    private fun toggleMute() {
        muted = !muted
        sounds.muted = muted || paused
        updateBar()
        save { library.setMuted(muted) }
    }

    private fun enhancements() {
        val wasPaused = paused
        suspendGame()
        try {
            showEnhancements(this, library, engine.archive, media) { next ->
                if (closed) return@showEnhancements
                if (next.effects !== media.effects) {
                    sounds.close()
                    sounds = DesktopSounds(engine.archive, next.effects).apply { muted = true }
                }
                media = next
                stage.configure(media)
                screen.repaint()
            }
        } finally {
            if (!closed && !wasPaused && paused) togglePause()
        }
    }

    private fun restartLevel() {
        if (engine.screen == GameScreen.PLAYING || engine.screen == GameScreen.TALLY) {
            change { engine.startLevel(engine.currentLevelIndex) }
        }
    }

    private fun change(block: () -> Unit) {
        controls.clear()
        block()
        frame = engine.buildRenderFrame()
        if (paused) togglePause() else start()
        updateBar()
        checkScore()
    }

    private fun action() {
        when {
            paused -> togglePause()
            engine.screen == GameScreen.PLAYING -> engine.dropProjectile()
            else -> change { engine.pressPrimaryAction() }
        }
    }

    fun key(code: Int, down: Boolean): Boolean {
        if (code !in keys) return false
        if (!down) { controls.release(code); return true }
        if (paused && code !in actions) return true
        if (!controls.press(code)) return true
        when (code) {
            VK_ESCAPE, VK_P -> togglePause()
            VK_SPACE, VK_ENTER -> action()
            VK_M -> toggleMute()
            VK_F8 -> enhancements()
            VK_R -> if (paused) restartLevel()
            VK_G -> showLibrary()
        }
        return true
    }

    private fun tick() {
        if (paused || closed) return
        repeat(clock.count(System.nanoTime())) {
            val previous = frame.screen
            frame = engine.stepFrame(controls.input())
            frame.soundsToPlay.forEach(sounds::play)
            if (frame.screen != previous) {
                controls.clear()
                updateBar()
                checkScore()
                return
            }
        }
        if (frame.screen == GameScreen.PLAYING) screen.repaint()
    }

    private fun checkScore() {
        if (frame.screen != GameScreen.GAME_OVER) {
            prompted = false
            return
        }
        if (prompted || !engine.qualifiesForHighScore()) return
        prompted = true
        suspendGame()
        val name = JOptionPane.showInputDialog(this, "${engine.totalScore} points! Enter your name", "PLAYER")
        if (name != null) {
            val entries = engine.recordHighScore(name)
            save { library.saveScores(engine.gameVariant, entries) }
        }
        togglePause()
    }

    private fun save(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            JOptionPane.showMessageDialog(this, "Could not save on this PC. ${e.message}")
        }
    }

    private fun updateBar() {
        if (frame.screen != GameScreen.PLAYING) timer.stop()
        pause.text = if (paused) "Resume" else "Pause"
        sound.text = if (muted) "Unmute" else "Mute"
        retry.isVisible = frame.screen == GameScreen.PLAYING || frame.screen == GameScreen.TALLY
        scores.isVisible = !retry.isVisible && frame.screen != GameScreen.HIGH_SCORES
        primary.text = if (paused) "Resume" else when (frame.screen) {
            GameScreen.START -> "Play"
            GameScreen.PLAYING -> "Drop"
            GameScreen.GAME_OVER -> "Scores"
            GameScreen.HIGH_SCORES -> "Title"
            else -> "Continue"
        }
        help.showHints(buildList {
            if (paused) {
                add("P" to "Resume")
                add("G" to "Games")
                add("M" to "Sound")
                add("F11" to "Full screen")
                if (retry.isVisible) add("R" to "Retry")
            } else if (frame.screen == GameScreen.PLAYING) {
                add("A/D" to "Move")
                add("Shift" to "Run")
                if (engine.supportsBrake) add("S" to "Stop")
                if (frame.supportsDuck) add("S" to "Duck")
                add("Space" to "Drop")
                add("Right drag" to "Aim")
                add("P" to "Pause")
            } else {
                add(engine.gameVariant.displayName to "")
                add("Space" to primary.text)
                add("G" to "Games")
            }
        })
        screen.repaint()
    }

    override fun close() {
        closed = true
        timer.stop()
        sounds.close()
    }

    companion object {
        val actions = setOf(VK_ESCAPE, VK_P, VK_SPACE, VK_ENTER, VK_M, VK_R, VK_G, VK_F8)
        private val keys = actions + setOf(VK_LEFT, VK_A, VK_RIGHT, VK_D, VK_SHIFT, VK_S, VK_DOWN)
    }
}

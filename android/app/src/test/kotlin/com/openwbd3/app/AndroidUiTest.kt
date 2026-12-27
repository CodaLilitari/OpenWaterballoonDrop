package com.openwbd3.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.HighScoreEntry
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.game.RenderSprite
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.Picture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h400dp-land-mdpi")
class AndroidUiTest {
    private fun View.layoutForTest(): Canvas {
        measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, 800, 400)
        return Canvas(Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)).also { draw(it) }
    }

    private fun View.tap(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, x, y, 0)
            try {
                assertTrue("Unhandled touch at ($x, $y)", dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
    }

    @Test
    fun integerPictureUsesTheDrawnStageForTapsAndKeepsTextureSizeSeparate() {
        val context = RuntimeEnvironment.getApplication()
        val movie = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1))
        val player = Wbd3Engine(movie)
        val assets = DcrAndroidAssets(context, movie)
        try {
            val settings = AppSettings(context).apply {
                enhancements = Enhancements(true, Picture.INTEGER, true)
                muted = true
            }
            assets.configure(MediaState.classic.change(movie, settings.enhancements))
            val art = checkNotNull(assets.textures.get(RenderSprite(2, 10, 10, true)))
            assertEquals(2, art.width)
            assertEquals(4, art.image.width)
            val view = Wbd3GameView(context, player, assets, settings, {}, {}, {}, {})
            view.layoutForTest()
            assertEquals(GameScreen.START, player.screen)
            view.tap(157f, 32f) // old fractional start button location is now in the gutter
            assertEquals(GameScreen.START, player.screen)
            view.tap(238f, 88f) // 384 × 264 centered at (208,68), plus the button center
            assertEquals(GameScreen.PLAYING, player.screen)
            assertEquals(0, player.ticks)
            assertEquals(1, assets.media.effects?.count)
        } finally {
            assets.release()
        }
    }

    @Test
    fun primaryTouchStartsEachVariantAndPauseBlocksDrops() {
        val context = RuntimeEnvironment.getApplication()
        val settings = AppSettings(context).apply {
            muted = true
            hapticsEnabled = false
            buttonSizePreset = 1
        }
        for (variant in GameVariant.values()) {
            settings.dragMode = false
            val archive = DcrArchive(SyntheticDcrBuilder.build(includeGameplaySprites = true, variant = variant))
            val game = Wbd3Engine(archive)
            assertEquals(variant, game.gameVariant)
            val assets = DcrAndroidAssets(context, archive)
            try {
                var pauses = 0
                lateinit var view: Wbd3GameView
                view = Wbd3GameView(
                    context, game, assets, settings,
                    onRequestPauseMenu = { pauses++; view.paused = true },
                    onRequestGameLibrary = { error("Unexpected game switch") },
                    onRequestSettingsDialog = { error("Unexpected settings dialog") },
                    onGameOverScoreQualified = { error("Unexpected high score") },
                )
                // A detached view lets us exercise input and redraws without advancing the clock.
                val canvas = view.layoutForTest()
                view.tap(744f, 340f) // primary action in the lower right
                if (variant == GameVariant.WBD3) {
                    assertEquals(GameScreen.START, game.screen)
                    view.tap(744f, 340f)
                }
                assertEquals(variant.id, GameScreen.PLAYING, game.screen)
                val ammo = game.ammo
                view.tap(744f, 340f)
                view.draw(canvas)
                assertEquals(variant.id, ammo - 1, game.ammo)

                view.tap(56f, 32f) // PAUSE
                assertTrue(view.paused)
                assertEquals(1, pauses)
                view.draw(canvas)
                view.tap(744f, 340f)
                assertEquals(variant.id, ammo - 1, game.ammo)
                view.tap(56f, 32f) // RESUME
                assertFalse(view.paused)
                assertEquals(1, pauses)

                view.tap(744f, 32f) // PAD to DRAG
                assertTrue(AppSettings(context).dragMode)
                view.draw(canvas)
                view.tap(744f, 32f)
                assertFalse(settings.dragMode)
                view.pauseForInterruption()
                assertTrue(view.paused)
                view.tap(400f, 200f) // tap the paused stage
                assertFalse(view.paused)
                view.tap(744f, 340f)
                assertEquals(variant.id, ammo - 2, game.ammo)
                assertEquals("Drop", view.contentDescription)
                var clicks = 0
                view.setOnClickListener { clicks++ }
                val now = SystemClock.uptimeMillis()
                for (repeat in 0..1) {
                    assertTrue(view.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, repeat)))
                }
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE))
                assertEquals("Auto-repeat fired an extra action", 1, clicks)
                assertEquals(ammo - 3, game.ammo)
                view.tap(744f, 340f)
                assertEquals("Touch bypassed the click listener", 2, clicks)
                assertTrue(view.performClick())
                assertEquals("Accessibility action bypassed the click listener", 3, clicks)
                assertEquals("Redraws advanced the clock", 0, game.ticks)
            } finally {
                assets.release()
            }
        }
    }

    @Test
    fun firstGameStopTouchOverridesDirectionAndReleasesCleanly() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val archive = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1))
        val game = Wbd3Engine(archive)
        val media = DcrAndroidAssets(activity, archive)
        val settings = AppSettings(activity).apply {
            muted = true
            hapticsEnabled = false
            buttonSizePreset = 1
        }
        try {
            val view = Wbd3GameView(activity, game, media, settings, {}, {}, {}, {})
            activity.setContentView(view)
            controller.windowFocusChanged(true)
            view.layoutForTest()
            view.performClick()
            val start = game.bomberH
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            repeat(4) { view.run() }
            val moving = game.bomberH
            assertTrue(moving > start)
            fun touch(action: Int) {
                val now = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(now, now, action, 744f, 250f, 0)
                try {
                    assertTrue(view.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
            touch(MotionEvent.ACTION_DOWN)
            repeat(4) { view.run() }
            assertEquals(moving, game.bomberH)
            touch(MotionEvent.ACTION_UP)
            repeat(4) { view.run() }
            assertTrue(game.bomberH > moving)
            view.pauseForInterruption()
            assertTrue(view.paused)
            val ticks = game.ticks
            view.run()
            assertEquals(ticks, game.ticks)
        } finally {
            controller.pause().stop().destroy()
            media.release()
        }
    }

    @Test
    fun libraryShowsScoresAndRoutesEachCardToPlayOrImport() {
        val context = RuntimeEnvironment.getApplication()
        val scores = LocalHighScores(context)
        scores.save(GameVariant.WBD3.id, listOf(HighScoreEntry("TEST", 420)))
        val selected = mutableListOf<GameVariant?>()
        val installed = setOf(GameVariant.WBD2, GameVariant.WBD3)
        val hub = GameLibraryView(context, installed, GameVariant.WBD3.id, scores, null) { selected.add(it) }
        hub.layoutForTest()

        fun find(text: String, flags: Int): View {
            val matches = arrayListOf<View>()
            hub.findViewsWithText(matches, text, flags)
            return matches.single()
        }

        find(context.getString(R.string.best_score, 420), View.FIND_VIEWS_WITH_TEXT)
        find(context.getString(R.string.last_played), View.FIND_VIEWS_WITH_TEXT)
        for (game in GameVariant.values()) {
            val action = if (game in installed) R.string.play else R.string.import_game
            val label = context.getString(action) + " " + game.displayName
            val button = find(label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            assertTrue("Missing click handler for $label", button.performClick())
        }
        assertEquals(listOf(null, GameVariant.WBD2, GameVariant.WBD3, null), selected)
    }
}

package com.openwbd3.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.HdPack
import com.openwbd3.core.media.Picture
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.HighScoreEntry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h400dp-land-mdpi")
class LibraryImportTest {
    private val original = SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1)

    private fun withPlayer(saved: ByteArray? = null, check: (MainActivity, File) -> Unit) {
        val activity = Robolectric.buildActivity(MainActivity::class.java)
        val app = activity.get()
        val slot = File(app.filesDir, "wbd1.dcr")
        saved?.let { slot.writeBytes(it) }
        activity.setup()
        try {
            check(app, slot)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    private fun MainActivity.find(label: String, flags: Int = View.FIND_VIEWS_WITH_TEXT): List<View> {
        val matches = arrayListOf<View>()
        window.decorView.findViewsWithText(matches, label, flags)
        return matches
    }

    private fun MainActivity.picking(movie: ByteArray): File {
        val doc = File(cacheDir, "renamed.dcr").also { it.writeBytes(movie) }
        val existing = find(getString(R.string.select_dcr))
        val button = existing.singleOrNull() ?: find("Import Waterballoon Drop 1", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION).single()
        assertTrue(button.performClick())
        val picker = shadowOf(this).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
        shadowOf(this).receiveResult(picker.intent, Activity.RESULT_OK, Intent().setData(Uri.fromFile(doc)))
        return doc
    }

    private fun await(condition: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Timed out waiting for the background movie loader")
    }

    private fun MainActivity.awaitPlay() {
        await { findViewById<ViewGroup>(android.R.id.content).getChildAt(0) is Wbd3GameView }
        assertEquals("wbd1", AppSettings(this).lastGameId)
    }

    @Test
    fun readsBundledCreditsOfflineAndReturnsToTheSamePausedGame() = withPlayer { app, _ ->
        app.picking(original)
        app.awaitPlay()
        val content = app.findViewById<ViewGroup>(android.R.id.content)
        val game = content.getChildAt(0) as Wbd3GameView
        fun latest() = ShadowAlertDialog.getLatestAlertDialog()
        fun click(button: Int) {
            assertTrue(latest().getButton(button).performClick())
            shadowOf(Looper.getMainLooper()).idle()
        }

        app.onBackPressed()
        val menu = latest().listView
        val index = (0 until menu.count).first { menu.getItemAtPosition(it) == "Controls & sound" }
        menu.performItemClick(menu.getChildAt(index), index, menu.getItemIdAtPosition(index))
        shadowOf(Looper.getMainLooper()).idle()
        click(AlertDialog.BUTTON_NEUTRAL)
        val text = latest().findViewById<android.widget.TextView>(android.R.id.message).text.toString()
        for (credit in listOf("Andrei Kiralv", "Vespera", "Coda (Codex", "AI Attribution Addendum", "Apache License", "JetBrains")) {
            assertTrue(credit, text.contains(credit))
        }
        assertTrue(game.paused)
        click(AlertDialog.BUTTON_POSITIVE)
        assertTrue(game.paused)
        click(AlertDialog.BUTTON_POSITIVE)
        assertFalse(game.paused)
        assertSame(game, content.getChildAt(0))
    }

    @Test
    @Config(sdk = [24, 34])
    fun hdChoicesAndValidatedZipKeepTheSessionAndOriginalMovie() = withPlayer { app, slot ->
        app.picking(original)
        app.awaitPlay()
        val content = app.findViewById<ViewGroup>(android.R.id.content)
        val view = content.getChildAt(0) as Wbd3GameView
        val archive = DcrArchive(original)
        val saved = HdPacks(app.filesDir)
        val pack = File(app.cacheDir, "new-sounds.zip")
        pack.outputStream().use { assertEquals(1, HdPack.exportSounds(archive, it)) }
        val good = pack.readBytes()
        fun latest() = ShadowAlertDialog.getLatestAlertDialog()
        fun click(index: Int) {
            val list = latest().listView
            list.performItemClick(list.getChildAt(index), index, list.getItemIdAtPosition(index))
            shadowOf(Looper.getMainLooper()).idle()
        }
        fun button(which: Int) {
            assertTrue(latest().getButton(which).performClick())
            shadowOf(Looper.getMainLooper()).idle()
        }
        fun hd() {
            app.onBackPressed()
            val list = latest().listView
            click((0 until list.count).first { list.getItemAtPosition(it) == "HD picture & sound" })
            assertTrue(view.paused)
        }
        fun selectPack() {
            button(AlertDialog.BUTTON_NEUTRAL)
            val picker = shadowOf(app).nextStartedActivityForResult
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
            shadowOf(app).receiveResult(picker.intent, Activity.RESULT_OK, Intent().setData(Uri.fromFile(pack)))
            await { latest().isShowing && latest().getButton(AlertDialog.BUTTON_NEUTRAL)?.text == "Import ZIP" }
        }
        hd()
        click(0)
        click(1)
        button(AlertDialog.BUTTON_POSITIVE)
        await { !view.paused }
        assertEquals(Enhancements(true, Picture.SMOOTH, false), AppSettings(app).enhancements)
        hd()
        selectPack()
        assertEquals(1, saved.load(archive)?.soundCount)
        assertEquals(Enhancements(true, Picture.SMOOTH, true), AppSettings(app).enhancements)
        assertTrue(view.paused)
        pack.writeBytes(ByteArray(19))
        selectPack()
        assertEquals(1, saved.load(archive)?.soundCount)
        assertSame(view, content.getChildAt(0))
        pack.writeBytes(good)
        button(AlertDialog.BUTTON_NEGATIVE)
        await { latest().isShowing && latest().getButton(AlertDialog.BUTTON_NEUTRAL)?.text == "Import ZIP" }
        assertNull(saved.load(archive))
        assertArrayEquals(good, pack.readBytes())
        click(0)
        click(1)
        click(1)
        click(2)
        button(AlertDialog.BUTTON_POSITIVE)
        await { !view.paused }
        assertEquals(Enhancements(), AppSettings(app).enhancements)
        assertArrayEquals(original, slot.readBytes())
        assertSame(view, content.getChildAt(0))
    }

    @Test
    fun migratesLegacyThirdGameAndKeepsScoresSeparateAcrossTheCollection() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val app = controller.get()
        val legacy = File(app.filesDir, "waterballoon3.dcr")
        val movie = SyntheticDcrBuilder.build(true, variant = GameVariant.WBD3)
        legacy.writeBytes(movie)
        app.getSharedPreferences("openwbd3_high_scores", Activity.MODE_PRIVATE)
            .edit().putString("entries_v1", "ORIGINAL\t250").apply()
        controller.setup()
        try {
            assertFalse(legacy.exists())
            assertArrayEquals(movie, File(app.filesDir, "wbd3.dcr").readBytes())
            val scores = LocalHighScores(app)
            assertEquals("ORIGINAL", scores.load("wbd3").single().name)
            for (game in GameVariant.entries) {
                if (game == GameVariant.WBD3) continue
                assertTrue(scores.load(game.id).isEmpty())
                scores.save(game.id, listOf(HighScoreEntry(game.name, 600)))
            }
            val restored = LocalHighScores(app)
            assertEquals(listOf("WBD1", "WBD2", "ORIGINAL", "WBD4"),
                GameVariant.entries.map { restored.load(it.id).single().name })
            assertTrue(app.find("Play Waterballoon Drop 3", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION).single().performClick())
            await { app.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) is Wbd3GameView }
            assertEquals("wbd3", AppSettings(app).lastGameId)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun unrelatedDirector5MovieDoesNotReplaceTheFirstGame() = withPlayer(original) { app, slot ->
        val foreign = SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1, hasActivityDatabase = false)
        AppSettings(app).lastGameId = "wbd2"
        val doc = app.picking(foreign)
        await { app.find("Main Activity DB not found").isNotEmpty() }
        assertArrayEquals(original, slot.readBytes())
        assertArrayEquals(foreign, doc.readBytes())
        assertEquals("wbd2", AppSettings(app).lastGameId)
    }

    @Test
    @Config(sdk = [24, 34])
    fun firstGameCanBeImportedAndReopened() {
        withPlayer { app, slot ->
            val doc = app.picking(original)
            app.awaitPlay()
            assertArrayEquals(original, slot.readBytes())
            assertArrayEquals(original, doc.readBytes())
        }
        withPlayer { app, _ ->
            assertTrue(app.find("Play Waterballoon Drop 1", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION).single().performClick())
            app.awaitPlay()
        }
    }

    @Test
    fun replacementRequiresConsentAndUsesTheCheckedBytes() = withPlayer(original) { app, slot ->
        val other = SyntheticDcrBuilder.build(true, levelCount = 2, variant = GameVariant.WBD1)
        fun confirmButton(which: Int): View {
            await { ShadowAlertDialog.getLatestAlertDialog()?.getButton(which)?.isShown == true }
            return ShadowAlertDialog.getLatestAlertDialog().getButton(which)
        }
        app.picking(other)
        val cancel = confirmButton(AlertDialog.BUTTON_NEGATIVE)
        assertTrue(cancel.performClick())
        await { !cancel.isShown }
        assertArrayEquals(original, slot.readBytes())
        val doc = app.picking(other)
        val replace = confirmButton(AlertDialog.BUTTON_POSITIVE)
        doc.writeBytes(byteArrayOf(1, 2))
        replace.performClick()
        app.awaitPlay()
        assertArrayEquals(other, slot.readBytes())
        assertArrayEquals(byteArrayOf(1, 2), doc.readBytes())
    }
}

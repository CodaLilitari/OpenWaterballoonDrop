package com.openwbd3.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.media.HdRecipe
import com.openwbd3.core.media.SetupMode
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h400dp-land-mdpi")
class SetupFlowTest {
    private fun View.find(title: String, flags: Int = View.FIND_VIEWS_WITH_TEXT): Button? {
        val found = arrayListOf<View>()
        findViewsWithText(found, title, flags)
        return found.filterIsInstance<Button>().singleOrNull()
    }

    private fun View.render(w: Int, h: Int) {
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(frame))
        frame.recycle()
    }

    @Test fun setupSheetIsUsableWithLargeTextAndSmallWindows() {
        val app = RuntimeEnvironment.getApplication()
        val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { fontScale = 1.6f })
        for (game in GameVariant.entries) {
            var selected: SetupMode? = null
            var back = false
            val sheet = SetupView(context, HdRecipe.bundled(game), { back = true }) { selected = it }
            sheet.render(320, 190)
            val classic = checkNotNull(sheet.find("Play Classic"))
            assertTrue(classic.height >= 48)
            assertTrue(sheet.canScrollVertically(1))
            classic.performClick()
            assertEquals(SetupMode.CLASSIC, selected)
            sheet.find("Build HD & play")!!.performClick()
            assertEquals(SetupMode.HD, selected)
            sheet.find("Back")!!.performClick()
            assertTrue(back)
            sheet.report("Reading images", 42)
            sheet.render(320, 190)
            assertFalse(classic.isShown)
        }
    }

    @Test fun savedSelectionsDoNotBleedIntoOtherMovies() {
        val app = RuntimeEnvironment.getApplication()
        val first = HdRecipe.bundled(GameVariant.WBD1).hash
        val last = HdRecipe.bundled(GameVariant.WBD4).hash
        AppSettings(app).apply {
            remember(first, SetupMode.HD.options, PackSource.RECIPE)
            remember(last, SetupMode.CLASSIC.options, PackSource.NONE)
        }
        val settings = AppSettings(app)
        assertEquals(SetupMode.HD.options, settings.optionsFor(first))
        assertEquals(PackSource.RECIPE, settings.source(first))
        assertEquals(SetupMode.CLASSIC.options, settings.optionsFor(last))
        assertEquals(PackSource.NONE, settings.source(last))
    }

    private fun await(label: String, condition: () -> Boolean) {
        repeat(3000) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Timed out waiting for $label")
    }

    /** Run locally with original movies. No external picker, saved data or retail art in the test APK. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun importSetupAndWarmLaunchUseTheSameVerifiedMovie() {
        val movies = GameVariant.entries.mapNotNull { game ->
            System.getenv("${game.name}_DCR")?.takeIf { it.isNotBlank() }?.let { game to File(it) }
        }
        assumeTrue("Provide at least one original movie for the native setup check", movies.isNotEmpty())
        for ((game, original) in movies) {
            val bytes = original.readBytes()
            val archive = DcrArchive(bytes)
            val recipe = HdRecipe.forMovie(archive)
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val app = controller.get()
            val input = File(app.cacheDir, "renamed.dcr")
            val slot = File(app.filesDir, "${game.id}.dcr")
            fun dialog(): AlertDialog = ShadowAlertDialog.getLatestAlertDialog()
            fun pick() {
                input.writeBytes(bytes)
                app.window.decorView.find("Import ${game.displayName}", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)!!
                    .performClick()
                val picker = shadowOf(app).nextStartedActivityForResult
                assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
                shadowOf(app).receiveResult(picker.intent, Activity.RESULT_OK, Intent().setData(Uri.fromFile(input)))
                await("setup") { dialog().isShowing && dialog().window!!.decorView.find("Build HD & play") != null }
            }
            try {
                pick()
                dialog().cancel()
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(slot.exists())
                pick()
                input.writeBytes(byteArrayOf(0))
                dialog().window!!.decorView.find("Build HD & play")!!.performClick()
                val content = app.findViewById<ViewGroup>(android.R.id.content)
                await("installation of $game") { content.getChildAt(0) is Wbd3GameView }
                assertArrayEquals(bytes, slot.readBytes())
                val settings = AppSettings(app)
                assertEquals(SetupMode.HD.options, settings.optionsFor(archive.sha256))
                assertEquals(PackSource.RECIPE, settings.source(archive.sha256))
                assertEquals(recipe.hash, settings.installedHash(game.id))
                val loaded = HdPacks(app.filesDir).load(archive, PackSource.RECIPE)!!
                assertEquals(recipe.textures, loaded.textureCount)
                assertEquals(recipe.sounds, loaded.soundCount)
                content.getChildAt(0).render(800, 400)
            } finally {
                controller.pause().stop().destroy()
            }
            val second = Robolectric.buildActivity(MainActivity::class.java).setup()
            try {
                val saved = second.get()
                val file = HdPacks(saved.filesDir).setup.packFile(recipe)
                val before = file.lastModified()
                assertTrue(before > 0)
                saved.window.decorView.find("Play ${game.displayName}", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)!!
                    .performClick()
                val content = saved.findViewById<ViewGroup>(android.R.id.content)
                await("replay of $game") { content.getChildAt(0) is Wbd3GameView }
                assertEquals(before, file.lastModified())
                assertEquals(game.id, AppSettings(saved).lastGameId)
            } finally {
                second.pause().stop().destroy()
            }
        }
    }
}

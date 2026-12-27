package com.openwbd3.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.util.AtomicFile
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.game.openMovie
import com.openwbd3.core.game.readMovie
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.HdRecipe
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.SetupMode
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var highScores: LocalHighScores
    private lateinit var settings: AppSettings
    private var assets: DcrAndroidAssets? = null
    private var engine: Wbd3Engine? = null
    private var gameView: Wbd3GameView? = null
    private val loader = Executors.newSingleThreadExecutor()
    private var progress: AlertDialog? = null
    private var libraryError: String? = null
    private val packs by lazy { HdPacks(filesDir) }
    private var pendingPack: Enhancements? = null

    private fun dcrFileFor(variant: GameVariant): File = File(filesDir, "${variant.id}.dcr")

    private fun migrateLegacyWbd3File() {
        val legacy = File(filesDir, "waterballoon3.dcr")
        val target = dcrFileFor(GameVariant.WBD3)
        if (legacy.exists() && legacy.length() > 0L && (!target.exists() || target.length() == 0L)) {
            legacy.renameTo(target)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        highScores = LocalHighScores(this)
        settings = AppSettings(this)
        migrateLegacyWbd3File()
        showSetupView()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (gameView == null) showSetupView(libraryError)
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
    }

    override fun onPause() {
        gameView?.pauseForInterruption()
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (gameView != null) showPauseDialog() else super.onBackPressed()
    }

    override fun onDestroy() {
        loader.shutdownNow()
        progress?.dismiss()
        assets?.release()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun enableImmersiveMode() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    private fun installedGames() = GameVariant.values().filterTo(mutableSetOf()) { dcrFileFor(it).length() > 0 }

    private fun showSetupView(error: String? = null) {
        libraryError = error
        gameView = null
        engine = null
        setContentView(GameLibraryView(this, installedGames(), settings.lastGameId, highScores, error) { game ->
            if (game == null) openDcrPicker() else loadGame(saved = game)
        })
        assets?.release()
        assets = null
        enableImmersiveMode()
    }

    @Suppress("DEPRECATION")
    private fun openDcrPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_DCR)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No Android document picker available.", Toast.LENGTH_LONG).show()
            resumeGame()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_PACK) {
            val next = pendingPack ?: return
            pendingPack = null
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) showHdDialog(next)
            else updateMedia(reopen = true, source = PackSource.CUSTOM) { archive, _ ->
                val input = contentResolver.openInputStream(uri) ?: error("Could not open that ZIP.")
                input.use { packs.install(it, archive, next) }
            }
            return
        }
        if (requestCode != REQ_PICK_DCR) return
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) loadGame(uri = uri) else resumeGame()
    }

    /** Keep the current session alive until the replacement is playable and saved. */
    private fun loadGame(saved: GameVariant? = null, uri: Uri? = null) {
        if (progress != null) return
        showLoading()
        loader.execute {
            try {
                val stream = if (uri != null) {
                    contentResolver.openInputStream(uri) ?: error("Could not read the selected file.")
                } else {
                    AtomicFile(dcrFileFor(requireNotNull(saved))).openRead()
                }
                val bytes = stream.use(::readMovie)
                val next = openMovie(bytes, saved, saved?.let { settings.installedHash(it.id) })
                val variant = next.gameVariant
                next.setHighScores(highScores.load(variant.id))
                val target = dcrFileFor(variant)
                val replacing = uri != null && target.length() > 0 &&
                    (target.length() != bytes.size.toLong() || !target.readBytes().contentEquals(bytes))
                if (replacing) {
                    runOnUiThread { confirmReplacement(next, bytes) }
                } else {
                    offerSetup(next, if (uri != null && target.length() == 0L) bytes else null, uri != null)
                }
            } catch (e: Exception) {
                runOnUiThread { loadFailed(e, saved) }
            }
        }
    }

    private fun showLoading() {
        progress = AlertDialog.Builder(this)
            .setMessage(R.string.loading)
            .setCancelable(false)
            .show()
    }

    private fun confirmReplacement(next: Wbd3Engine, bytes: ByteArray) {
        if (isDestroyed || isFinishing) return
        progress?.dismiss()
        val notice = if (next.archive.sha256 in DcrArchive.KNOWN_RETAIL_HASHES) "" else
            "This edition is unverified. "
        progress = AlertDialog.Builder(this)
            .setTitle("Replace ${next.gameVariant.displayName}?")
            .setMessage("${notice}This replaces the copy in your library. Your original file and scores stay intact.")
            .setPositiveButton("Replace") { _, _ ->
                showLoading()
                // Keep the exact bytes we checked, even if the provider changes.
                loader.execute { offerSetup(next, bytes, imported = true) }
            }
            .setNegativeButton("Keep existing") { _, _ -> progress = null; resumeGame() }
            .setOnCancelListener { progress = null; resumeGame() }
            .show()
    }

    private fun offerSetup(next: Wbd3Engine, toSave: ByteArray?, imported: Boolean) {
        val hash = next.archive.sha256
        if (hash !in DcrArchive.KNOWN_RETAIL_HASHES || !imported && settings.installedHash(next.gameVariant.id) == hash) {
            prepareGame(next, toSave)
            return
        }
        val recipe = try {
            HdRecipe.forMovie(next.archive)
        } catch (e: Exception) {
            runOnUiThread { loadFailed(e, next.gameVariant) }
            return
        }
        runOnUiThread {
            if (isDestroyed || isFinishing) return@runOnUiThread
            progress?.dismiss()
            lateinit var sheet: SetupView
            var started = false
            sheet = SetupView(this, recipe, { progress?.cancel() }) { mode ->
                if (started) return@SetupView
                started = true
                progress?.setCancelable(false)
                sheet.report("Preparing ${recipe.game.displayName}", 0)
                loader.execute {
                    prepareGame(next, toSave, mode) { phase, pct ->
                        runOnUiThread { if (!isDestroyed && !isFinishing) sheet.report(phase, pct) }
                    }
                }
            }
            progress = AlertDialog.Builder(this)
                .setView(sheet)
                .setOnCancelListener { progress = null; resumeGame() }
                .show().also { dialog ->
                    dialog.window?.apply {
                        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                        val metrics = resources.displayMetrics
                        setLayout(minOf((650 * metrics.density).toInt(), metrics.widthPixels * 94 / 100),
                            WindowManager.LayoutParams.WRAP_CONTENT)
                    }
                }
        }
    }

    private fun prepareGame(
        next: Wbd3Engine, toSave: ByteArray?, mode: SetupMode? = null,
        report: (String, Int) -> Unit = { _, _ -> },
    ) {
        var packWarning = false
        val media = try {
            val hash = next.archive.sha256
            val pack = if (mode != null) {
                packs.setup.build(next.archive, mode, report).pack
            } else try {
                packs.load(next.archive, settings.source(hash))
            } catch (_: Exception) {
                packWarning = true
                null
            }
            val initial = MediaState.classic.change(next.archive, mode?.options ?: settings.optionsFor(hash), pack)
            DcrAndroidAssets(applicationContext, next.archive).apply { configure(initial) }
        } catch (e: Exception) {
            runOnUiThread { loadFailed(e, next.gameVariant) }
            return
        }
        runOnUiThread {
            if (isDestroyed || isFinishing) {
                media.release()
                return@runOnUiThread
            }
            if (packWarning) Toast.makeText(this, "Unable to load the HD pack. Using built-in art and sound.", Toast.LENGTH_LONG).show()
            val view = try {
                Wbd3GameView(
                    this, next, media, settings,
                    onRequestPauseMenu = ::showPauseDialog,
                    onRequestGameLibrary = ::showGameLibraryDialog,
                    onRequestSettingsDialog = ::showSettingsDialog,
                    onGameOverScoreQualified = ::promptHighScoreName,
                )
            } catch (e: Exception) {
                media.release()
                loadFailed(e, next.gameVariant)
                return@runOnUiThread
            }
            if (toSave == null) {
                startGame(next, media, view, mode)
            } else {
                loader.execute {
                    try {
                        saveMovie(next.gameVariant, toSave)
                        runOnUiThread { startGame(next, media, view, mode) }
                    } catch (e: Exception) {
                        media.release()
                        runOnUiThread { loadFailed(e, next.gameVariant) }
                    }
                }
            }
        }
    }

    private fun saveMovie(variant: GameVariant, bytes: ByteArray) {
        val file = AtomicFile(dcrFileFor(variant))
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    private fun loadFailed(e: Exception, saved: GameVariant?) {
        if (isDestroyed || isFinishing) return
        progress?.dismiss()
        progress = null
        val error = "Could not open ${saved?.defaultFilename ?: "this file"}. " +
            (e.message ?: "Check that it is a Waterballoon Drop movie.")
        if (gameView == null) {
            showSetupView(error)
        } else {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            showPauseDialog()
        }
    }

    private fun startGame(next: Wbd3Engine, media: DcrAndroidAssets, view: Wbd3GameView, mode: SetupMode?) {
        if (isDestroyed || isFinishing) {
            media.release()
            return
        }
        progress?.dismiss()
        progress = null
        val previous = assets
        assets = media
        engine = next
        if (mode != null) {
            val source = if (mode == SetupMode.HD) PackSource.RECIPE else PackSource.NONE
            settings.remember(next.archive.sha256, mode.options, source)
            settings.bindMovie(next.gameVariant.id, next.archive.sha256)
        } else if (next.archive.sha256 !in DcrArchive.KNOWN_RETAIL_HASHES) {
            settings.bindMovie(next.gameVariant.id, null)
        }
        settings.lastGameId = next.gameVariant.id
        gameView = view
        setContentView(view)
        previous?.release()
        view.requestFocus()
        enableImmersiveMode()
        if (next.archive.sha256 !in DcrArchive.KNOWN_RETAIL_HASHES) {
            Toast.makeText(this, "Unverified edition of ${next.gameVariant.displayName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun resumeGame() {
        gameView?.paused = false
        enableImmersiveMode()
    }

    private fun showActions(title: String, items: List<Pair<String, () -> Unit>>) {
        gameView?.paused = true
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, index -> items[index].second() }
            .setOnCancelListener { resumeGame() }
            .show()
    }

    private fun showPauseDialog() {
        val game = engine ?: return
        val inGame = game.screen == GameScreen.PLAYING
        val title = game.gameVariant.displayName + if (inGame) "  •  Paused" else ""
        showActions(title, buildList {
            add("Resume" to ::resumeGame)
            if (inGame) add("Restart level" to {
                game.startLevel(game.currentLevelIndex)
                resumeGame()
            })
            add("Controls & sound" to ::showSettingsDialog)
            add("HD picture & sound" to { showHdDialog() })
            add("Switch or import a game" to ::showGameLibraryDialog)
            if (!inGame) add("High scores" to {
                game.openHighScores()
                resumeGame()
            })
            if (game.screen != GameScreen.START) add("Main menu" to {
                game.openStartScreen()
                resumeGame()
            })
        })
    }

    private fun showGameLibraryDialog() {
        val current = engine?.gameVariant ?: return
        val installed = installedGames()
        showActions("Switch game", buildList {
            for (variant in GameVariant.values()) {
                val status = when {
                    variant == current -> "Resume"
                    variant in installed -> "Play"
                    else -> "Import"
                }
                add("$status ${variant.displayName}" to {
                    when {
                        variant == current -> resumeGame()
                        variant in installed -> loadGame(saved = variant)
                        else -> openDcrPicker()
                    }
                })
            }
            add("Import another .dcr file" to ::openDcrPicker)
            add("Exit to library" to { showSetupView() })
        })
    }

    private fun showSettingsDialog() {
        val view = gameView ?: return
        view.paused = true
        val size = arrayOf("Small", "Normal", "Large")
        val opacity = arrayOf("Subtle", "Normal", "Solid")
        fun labels() = listOf(
            "Movement    ·    ${if (settings.dragMode) "Rooftop drag" else "Arcade pad"}",
            "Button size    ·    ${size[settings.buttonSizePreset]}",
            "Opacity    ·    ${opacity[settings.buttonOpacityPreset]}",
            "Haptics    ·    ${if (settings.hapticsEnabled) "On" else "Off"}",
            "Sound    ·    ${if (settings.muted) "Off" else "On"}",
        )
        val builder = AlertDialog.Builder(this)
        val adapter = ArrayAdapter(builder.context, android.R.layout.simple_list_item_1, labels().toMutableList())
        val dialog = builder.setTitle("Controls & sound")
            .setAdapter(adapter, null)
            .setNeutralButton(R.string.credits) { _, _ -> showCreditsDialog() }
            .setNegativeButton("HD") { _, _ -> showHdDialog() }
            .setPositiveButton("Done") { _, _ -> resumeGame() }
            .setOnCancelListener { resumeGame() }
            .show()
        // Keep the same dialog and scroll position as the player cycles each option.
        dialog.listView.setOnItemClickListener { _, _, which, _ ->
            when (which) {
                0 -> settings.dragMode = !settings.dragMode
                1 -> settings.buttonSizePreset = (settings.buttonSizePreset + 1) % size.size
                2 -> settings.buttonOpacityPreset = (settings.buttonOpacityPreset + 1) % opacity.size
                3 -> settings.hapticsEnabled = !settings.hapticsEnabled
                4 -> settings.muted = !settings.muted
            }
            view.applySettings()
            adapter.setNotifyOnChange(false)
            adapter.clear()
            adapter.addAll(labels())
            adapter.notifyDataSetChanged()
        }
    }

    private fun showHdDialog(initial: Enhancements? = null) {
        val media = assets?.media ?: return
        gameView?.paused = true
        showHdOptions(media, initial ?: media.options,
            applyChanges = { next -> updateMedia { archive, old -> old.change(archive, next) } },
            importZip = ::pickPack,
            detach = { next ->
                updateMedia(reopen = true, source = PackSource.NONE) { archive, old ->
                    old.change(archive, next, null).also {
                        if (settings.source(archive.sha256) == PackSource.CUSTOM) packs.detach(archive)
                    }
                }
            },
            cancel = ::resumeGame,
        )
    }

    @Suppress("DEPRECATION")
    private fun pickPack(options: Enhancements) {
        pendingPack = options
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }, REQ_PICK_PACK)
        } catch (_: ActivityNotFoundException) {
            pendingPack = null
            Toast.makeText(this, "No Android document picker available.", Toast.LENGTH_LONG).show()
            showHdDialog(options)
        }
    }

    private fun updateMedia(
        reopen: Boolean = false, source: PackSource? = null, prepare: (DcrArchive, MediaState) -> MediaState,
    ) {
        val current = assets ?: return
        if (progress != null) return
        val before = current.media
        progress = AlertDialog.Builder(this).setMessage("Preparing media…").setCancelable(false).show()
        loader.execute {
            val result = runCatching { prepare(current.archive, before) }
            runOnUiThread {
                if (isDestroyed || isFinishing || current !== assets) return@runOnUiThread
                progress?.dismiss()
                progress = null
                val next = result.getOrElse {
                    Toast.makeText(this, "Could not apply changes. ${it.message.orEmpty().take(150)}", Toast.LENGTH_LONG).show()
                    showHdDialog()
                    return@runOnUiThread
                }
                current.configure(next)
                val hash = current.archive.sha256
                settings.remember(hash, next.options, source ?: settings.source(hash))
                gameView?.applySettings()
                if (reopen) showHdDialog() else resumeGame()
            }
        }
    }

    private fun showCreditsDialog() {
        val notices = listOf("NOTICE", "LICENSE-ADDENDUM.md", "JetBrains.txt", "LICENSE", "JLayer.txt", "LGPL-2.txt")
            .joinToString("\n\n") { name ->
                resources.assets.open("legal/$name").bufferedReader().use { it.readText().trim() }
            }
        AlertDialog.Builder(this)
            .setTitle(R.string.credits_title)
            .setMessage(notices)
            .setPositiveButton(R.string.back_to_options) { _, _ -> showSettingsDialog() }
            .setOnCancelListener { showSettingsDialog() }
            .show()
    }

    private fun promptHighScoreName(score: Int) {
        val game = engine ?: return
        val input = EditText(this).apply {
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(16))
            setText(highScores.lastPlayerName)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("New high score • $score")
            .setMessage("Enter your name for ${game.gameVariant.displayName}.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "JOE" }
                highScores.lastPlayerName = name
                highScores.save(game.gameVariant.id, game.recordHighScore(name))
            }
            .setNegativeButton("Skip", null)
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    companion object {
        private const val REQ_PICK_DCR = 3001
        private const val REQ_PICK_PACK = 3002
    }
}

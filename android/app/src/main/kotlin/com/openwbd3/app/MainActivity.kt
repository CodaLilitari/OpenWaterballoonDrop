package com.openwbd3.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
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
        gameView = null
        engine = null
        setContentView(TrilogyHub(this, installedGames(), settings.lastGameId, highScores, error) { game ->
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
        if (requestCode != REQ_PICK_DCR) return
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) loadGame(uri = uri) else resumeGame()
    }

    /** Prepare the whole game before replacing either the active session or its disk copy. */
    private fun loadGame(saved: GameVariant? = null, uri: Uri? = null) {
        if (progress != null) return
        progress = AlertDialog.Builder(this)
            .setMessage(R.string.loading)
            .setCancelable(false)
            .show()
        loader.execute {
            var pending: DcrAndroidAssets? = null
            try {
                val stream = if (uri != null) {
                    contentResolver.openInputStream(uri) ?: error("Could not read the selected file.")
                } else {
                    AtomicFile(dcrFileFor(requireNotNull(saved))).openRead()
                }
                val bytes = stream.use(::readMovie)
                val newEngine = openMovie(bytes, saved)
                val archive = newEngine.archive
                val variant = newEngine.gameVariant
                newEngine.setHighScores(highScores.load(variant.id))
                val newAssets = DcrAndroidAssets(applicationContext, archive)
                pending = newAssets
                if (uri != null) {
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
                runOnUiThread {
                    if (isDestroyed || isFinishing) {
                        newAssets.release()
                    } else {
                        progress?.dismiss()
                        progress = null
                        startGame(newEngine, newAssets)
                        if (uri != null) {
                            val message = if (archive.sha256 in DcrArchive.KNOWN_RETAIL_HASHES) {
                                "Imported ${variant.displayName}"
                            } else {
                                "Loaded non-standard ${variant.displayName} (SHA-256 ${archive.sha256.take(12)}…)"
                            }
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } catch (e: Exception) {
                pending?.release()
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    progress?.dismiss()
                    progress = null
                    val error = "Could not open ${saved?.defaultFilename ?: "this file"}. " +
                        (e.message ?: "Check that it is a Waterballoon Drop 2, 3 or 4 movie.")
                    if (gameView == null) {
                        showSetupView(error)
                    } else {
                        Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                        showPauseDialog()
                    }
                }
            }
        }
    }

    private fun startGame(newEngine: Wbd3Engine, newAssets: DcrAndroidAssets) {
        val previous = assets
        assets = newAssets
        engine = newEngine
        settings.lastGameId = newEngine.gameVariant.id
        val view = Wbd3GameView(
            context = this,
            engine = newEngine,
            assets = newAssets,
            settings = settings,
            onRequestPauseMenu = ::showPauseDialog,
            onRequestGameLibrary = ::showGameLibraryDialog,
            onRequestSettingsDialog = ::showSettingsDialog,
            onGameOverScoreQualified = ::promptHighScoreName,
        )
        gameView = view
        setContentView(view)
        previous?.release()
        view.requestFocus()
        enableImmersiveMode()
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
    }
}

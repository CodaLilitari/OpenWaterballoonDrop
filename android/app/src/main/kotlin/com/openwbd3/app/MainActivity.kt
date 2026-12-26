package com.openwbd3.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.GameScreen
import com.openwbd3.core.game.Wbd3Engine
import java.io.File

class MainActivity : Activity() {
    private lateinit var highScores: LocalHighScores
    private lateinit var settings: AppSettings
    private var assets: DcrAndroidAssets? = null
    private var engine: Wbd3Engine? = null
    private var gameView: Wbd3GameView? = null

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

        // Always open the Trilogy Hub so WBD 2, 3, and 4 can be launched or imported directly.
        showSetupView(null)
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
    }

    override fun onPause() {
        gameView?.let { gv ->
            if (gv.currentScreen() == GameScreen.PLAYING) {
                gv.clearInputs()
                gv.paused = true
            }
        }
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val gv = gameView
        if (gv != null) {
            gv.clearInputs()
            gv.paused = true
            showPauseDialog()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        assets?.release()
        assets = null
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

    private fun showSetupView(errorMessage: String?) {
        gameView = null
        engine = null
        assets?.release()
        assets = null
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(16, 22, 34))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 28, 48, 28)
        }

        val title = TextView(this).apply {
            text = getString(R.string.setup_title)
            textSize = 24f
            setTextColor(Color.rgb(110, 200, 255))
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = getString(R.string.setup_subtitle)
            textSize = 13.5f
            setTextColor(Color.rgb(220, 230, 245))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 14)
        }

        root.addView(title)
        root.addView(subtitle)
        if (!errorMessage.isNullOrBlank()) {
            val err = TextView(this).apply {
                text = errorMessage
                textSize = 13f
                setTextColor(Color.rgb(255, 120, 120))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 12)
            }
            root.addView(err)
        }

        val variants = GameVariant.values()
        for (rowStart in variants.indices step 2) {
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, 6, 0, 8)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            for (idx in rowStart until minOf(rowStart + 2, variants.size)) {
                val variant = variants[idx]
                val file = dcrFileFor(variant)
                val ready = file.exists() && file.length() > 0L
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setBackgroundColor(if (ready) Color.rgb(24, 58, 48) else Color.rgb(30, 38, 56))
                    setPadding(20, 14, 20, 14)
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    ).apply { setMargins(8, 0, 8, 0) }
                }
                val nameTv = TextView(this).apply {
                    text = variant.displayName
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                }
                val statusTv = TextView(this).apply {
                    text = if (ready) "Ready (${file.length() / 1024} KB)" else "Not imported (${variant.defaultFilename})"
                    textSize = 11.5f
                    setTextColor(if (ready) Color.rgb(130, 245, 190) else Color.rgb(175, 190, 215))
                    gravity = Gravity.CENTER
                    setPadding(0, 3, 0, 8)
                }
                val actionBtn = Button(this).apply {
                    text = if (ready) "Play" else "Import .dcr"
                    textSize = 13.5f
                    setOnClickListener {
                        if (ready) tryStartGame(file) else openDcrPicker()
                    }
                }
                card.addView(nameTv)
                card.addView(statusTv)
                card.addView(actionBtn)
                btnRow.addView(card)
            }
            root.addView(btnRow)
        }

        val expected = TextView(this).apply {
            text = getString(R.string.expected_hash)
            textSize = 11.5f
            setTextColor(Color.rgb(155, 175, 200))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 10)
        }
        root.addView(expected)

        val pickBtn = Button(this).apply {
            text = getString(R.string.select_dcr)
            textSize = 14f
            setOnClickListener { openDcrPicker() }
        }
        root.addView(pickBtn)
        scroll.addView(root)
        setContentView(scroll)
    }

    @Suppress("DEPRECATION")
    private fun openDcrPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_PICK_DCR)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_DCR && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            importDcrUri(uri)
        } else if (requestCode == REQ_PICK_DCR) {
            gameView?.let {
                it.paused = false
                enableImmersiveMode()
            }
        }
    }

    private fun importDcrUri(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected file")
            val arc = DcrArchive(bytes)
            val variant = arc.detectGameVariant()
            dcrFileFor(variant).writeBytes(bytes)
            settings.lastGameId = variant.id
            if (arc.sha256 !in DcrArchive.KNOWN_RETAIL_HASHES) {
                Toast.makeText(
                    this,
                    "Loaded non-standard ${variant.displayName} DCR (SHA-256 ${arc.sha256.take(12)}…)",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(this, "Imported ${variant.displayName}", Toast.LENGTH_SHORT).show()
            }
            startWithArchive(arc)
        } catch (t: Throwable) {
            showSetupView("Failed to load DCR file: ${t.message}")
        }
    }

    private fun tryStartGame(file: File) {
        try {
            val arc = DcrArchive(file.readBytes())
            val variant = arc.detectGameVariant()
            settings.lastGameId = variant.id
            startWithArchive(arc)
        } catch (t: Throwable) {
            showSetupView("Saved ${file.name} could not be parsed: ${t.message}")
        }
    }

    private fun startWithArchive(arc: DcrArchive) {
        assets?.release()
        val newAssets = DcrAndroidAssets(this, arc).apply {
            muted = settings.muted
        }
        val newEngine = Wbd3Engine(arc).apply {
            setHighScores(this@MainActivity.highScores.load(gameVariant.id))
        }
        assets = newAssets
        engine = newEngine

        val view = Wbd3GameView(
            context = this,
            engine = newEngine,
            assets = newAssets,
            settings = settings,
            onRequestPauseMenu = { runOnUiThread { showPauseDialog() } },
            onRequestGameLibrary = { runOnUiThread { showSetupView(null) } },
            onRequestSettingsDialog = { runOnUiThread { showSettingsDialog() } },
            onGameOverScoreQualified = { score -> promptHighScoreName(score) },
        )
        gameView = view
        setContentView(view)
        view.requestFocus()
        enableImmersiveMode()
    }

    private fun showPauseDialog() {
        val gv = gameView ?: return
        val gameTitle = engine?.gameVariant?.displayName ?: "OpenWaterballoonDrop3"
        val inGame = gv.currentScreen() == GameScreen.PLAYING
        val options = if (inGame) {
            arrayOf(
                "Resume",
                "Restart Level",
                "Options (Controls / Size / Haptics)",
                "Switch / Import Game (WBD 1 / 2 / 3 / 4)",
                "Main Menu",
            )
        } else {
            arrayOf(
                "Resume",
                "Options (Controls / Size / Haptics)",
                "Switch / Import Game (WBD 1 / 2 / 3 / 4)",
                "High Scores",
            )
        }
        AlertDialog.Builder(this)
            .setTitle(if (inGame) "$gameTitle — Paused" else gameTitle)
            .setItems(options) { _, which ->
                when (options[which]) {
                    "Resume" -> {
                        gv.paused = false
                        enableImmersiveMode()
                    }
                    "Restart Level" -> {
                        gv.restartCurrentLevel()
                        enableImmersiveMode()
                    }
                    "Options (Controls / Size / Haptics)" -> showSettingsDialog()
                    "Switch / Import Game (WBD 1 / 2 / 3 / 4)" -> showGameLibraryDialog()
                    "Main Menu" -> {
                        gv.returnToMainMenu()
                        enableImmersiveMode()
                    }
                    "High Scores" -> {
                        engine?.openHighScores()
                        gv.paused = false
                        enableImmersiveMode()
                    }
                }
            }
            .setOnCancelListener {
                gv.paused = false
                enableImmersiveMode()
            }
            .show()
    }

    private fun showGameLibraryDialog() {
        val gv = gameView ?: return
        val currentVariant = engine?.gameVariant
        val variants = GameVariant.values()
        val labels = Array(variants.size + 1) { idx ->
            if (idx < variants.size) {
                val v = variants[idx]
                val ready = dcrFileFor(v).let { it.exists() && it.length() > 0L }
                val status = when {
                    v == currentVariant -> "Playing"
                    ready -> "Ready — tap to switch"
                    else -> "Not imported — tap to pick ${v.defaultFilename}"
                }
                "${v.displayName}  [$status]"
            } else {
                "Import another .dcr file (auto-detects WBD 1 / 2 / 3 / 4)…"
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Waterballoon Drop Library")
            .setItems(labels) { _, which ->
                if (which < variants.size) {
                    val v = variants[which]
                    val f = dcrFileFor(v)
                    if (v == currentVariant) {
                        gv.paused = false
                        enableImmersiveMode()
                    } else if (f.exists() && f.length() > 0L) {
                        tryStartGame(f)
                    } else {
                        openDcrPicker()
                    }
                } else {
                    openDcrPicker()
                }
            }
            .setNegativeButton("Back") { _, _ ->
                gv.paused = false
                enableImmersiveMode()
            }
            .setOnCancelListener {
                gv.paused = false
                enableImmersiveMode()
            }
            .show()
    }

    private fun showSettingsDialog() {
        val gv = gameView ?: return
        val sizeLabels = arrayOf("Small", "Normal", "Large")
        val opacityLabels = arrayOf("Subtle", "Normal", "Solid")
        val items = arrayOf(
            "Controls: ${if (settings.dragMode) "Rooftop Drag" else "Arcade Pad"}",
            "Button Size: ${sizeLabels[settings.buttonSizePreset]}",
            "Button Opacity: ${opacityLabels[settings.buttonOpacityPreset]}",
            "Haptic Feedback: ${if (settings.hapticsEnabled) "ON" else "OFF"}",
            "Sound Effects: ${if (settings.muted) "MUTED" else "ON"}",
        )
        AlertDialog.Builder(this)
            .setTitle("Options")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> settings.dragMode = !settings.dragMode
                    1 -> settings.buttonSizePreset = (settings.buttonSizePreset + 1) % 3
                    2 -> settings.buttonOpacityPreset = (settings.buttonOpacityPreset + 1) % 3
                    3 -> settings.hapticsEnabled = !settings.hapticsEnabled
                    4 -> settings.muted = !settings.muted
                }
                gv.applySettings()
                showSettingsDialog()
            }
            .setPositiveButton("Done") { _, _ ->
                gv.applySettings()
                gv.paused = false
                enableImmersiveMode()
            }
            .setOnCancelListener {
                gv.paused = false
                enableImmersiveMode()
            }
            .show()
    }

    private fun promptHighScoreName(score: Int) {
        val eng = engine ?: return
        val input = EditText(this).apply {
            setText(highScores.lastPlayerName)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("New High Score: $score!")
            .setMessage("Enter your name for the ${eng.gameVariant.displayName} high score board:")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "JOE" }
                highScores.lastPlayerName = name
                val updated = eng.recordHighScore(name)
                highScores.save(eng.gameVariant.id, updated)
                enableImmersiveMode()
            }
            .setNegativeButton("Skip") { _, _ -> enableImmersiveMode() }
            .show()
    }

    companion object {
        private const val REQ_PICK_DCR = 3001
    }
}

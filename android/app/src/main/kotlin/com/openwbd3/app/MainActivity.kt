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
import android.widget.TextView
import android.widget.Toast
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.game.Wbd3Engine
import java.io.File

class MainActivity : Activity() {
    private lateinit var highScores: LocalHighScores
    private var assets: DcrAndroidAssets? = null
    private var engine: Wbd3Engine? = null
    private var gameView: Wbd3GameView? = null

    private val localDcrFile: File get() = File(filesDir, "waterballoon3.dcr")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        highScores = LocalHighScores(this)

        if (localDcrFile.exists() && localDcrFile.length() > 0L) {
            tryStartGame(localDcrFile)
        } else {
            showSetupView(null)
        }
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(16, 22, 34))
            setPadding(64, 48, 64, 48)
        }

        val title = TextView(this).apply {
            text = getString(R.string.setup_title)
            textSize = 26f
            setTextColor(Color.rgb(110, 200, 255))
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = getString(R.string.setup_subtitle)
            textSize = 15f
            setTextColor(Color.rgb(220, 230, 245))
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 20)
        }
        val expected = TextView(this).apply {
            text = getString(R.string.expected_hash)
            textSize = 12f
            setTextColor(Color.rgb(155, 175, 200))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 28)
        }
        val pickBtn = Button(this).apply {
            text = getString(R.string.select_dcr)
            textSize = 16f
            setOnClickListener { openDcrPicker() }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(expected)
        if (!errorMessage.isNullOrBlank()) {
            val err = TextView(this).apply {
                text = errorMessage
                textSize = 13f
                setTextColor(Color.rgb(255, 120, 120))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 18)
            }
            root.addView(err)
        }
        root.addView(pickBtn)
        setContentView(root)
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
        }
    }

    private fun importDcrUri(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected file")
            // Validate as Director 6 DCR before overwriting saved copy
            val arc = DcrArchive(bytes)
            localDcrFile.writeBytes(bytes)
            if (arc.sha256 != DcrArchive.KNOWN_RETAIL_SHA256) {
                Toast.makeText(
                    this,
                    "Loaded non-standard DCR (SHA-256 ${arc.sha256.take(12)}…)",
                    Toast.LENGTH_LONG
                ).show()
            }
            startWithArchive(arc)
        } catch (t: Throwable) {
            showSetupView("Failed to load DCR file: ${t.message}")
        }
    }

    private fun tryStartGame(file: File) {
        try {
            val arc = DcrArchive(file.readBytes())
            startWithArchive(arc)
        } catch (t: Throwable) {
            showSetupView("Saved waterballoon3.dcr could not be parsed: ${t.message}")
        }
    }

    private fun startWithArchive(arc: DcrArchive) {
        assets?.release()
        val newAssets = DcrAndroidAssets(this, arc)
        val newEngine = Wbd3Engine(arc).apply {
            setHighScores(this@MainActivity.highScores.load())
        }
        assets = newAssets
        engine = newEngine

        val view = Wbd3GameView(
            context = this,
            engine = newEngine,
            assets = newAssets,
            onRequestChangeDcr = { runOnUiThread { openDcrPicker() } },
            onGameOverScoreQualified = { score -> promptHighScoreName(score) },
        )
        gameView = view
        setContentView(view)
        view.requestFocus()
        enableImmersiveMode()
    }

    private fun promptHighScoreName(score: Int) {
        val eng = engine ?: return
        val input = EditText(this).apply {
            setText(highScores.lastPlayerName)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("New High Score: $score!")
            .setMessage("Enter your name for the local high score board:")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "JOE" }
                highScores.lastPlayerName = name
                val updated = eng.recordHighScore(name)
                highScores.save(updated)
                enableImmersiveMode()
            }
            .setNegativeButton("Skip") { _, _ -> enableImmersiveMode() }
            .show()
    }

    companion object {
        private const val REQ_PICK_DCR = 3001
    }
}

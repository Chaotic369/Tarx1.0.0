package com.tarx.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import com.tarx.app.ui.MainActivity
import java.io.File

class SafeRecoveryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        fun button(label: String, tap: () -> Unit) =
            column.addView(Button(this).apply { text = label; setOnClickListener { tap() } })
        button("Reset custom UI and hot files") {
            com.tarx.app.dev.HotSync.setHot(this, false)
            File(filesDir, "hot").deleteRecursively()
            getExternalFilesDir("ui")?.let { File(it, "index.html").renameTo(File(it, "index.html.bak")) }
        }
        // A bad release can crash the main screen, so the fix must be installable from here.
        button("Install latest release") {
            Thread {
                val said = runCatching { com.tarx.app.dev.AppUpdater.check(applicationContext, force = true) }
                    .getOrElse { "Update failed: ${it.message}" }
                runOnUiThread { android.widget.Toast.makeText(this, said, android.widget.Toast.LENGTH_LONG).show() }
            }.start()
        }
        button("Copy crash log") {
            val log = File(filesDir, "crash.txt").takeIf { it.exists() }?.readText() ?: "No crash log"
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Tarx crash", log))
        }
        button("Launch anyway") {
            CrashGuard.reset(this)
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
        setContentView(column)
    }
}

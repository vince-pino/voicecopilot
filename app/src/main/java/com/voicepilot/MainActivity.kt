package com.voicepilot

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** Setup, permissions and the honest disclosures the phone and Google Play both ask for. */
class MainActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var logView: TextView

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        status = findViewById(R.id.status)
        logView = findViewById(R.id.log)

        if (!prefs.consented) {
            AlertDialog.Builder(this)
                .setTitle(R.string.disclosure_title)
                .setMessage(R.string.disclosure_body)
                .setCancelable(false)
                .setPositiveButton(R.string.disclosure_accept) { _, _ ->
                    prefs.consented = true
                    askPermissions()
                }
                .setNegativeButton(R.string.disclosure_decline) { _, _ -> finish() }
                .show()
        }

        findViewById<Button>(R.id.enable_service).setOnClickListener { openAccessibility() }
        findViewById<Button>(R.id.save_voice).setOnClickListener { saveVoice() }
        findViewById<Button>(R.id.test_voice).setOnClickListener { testVoice() }
        findViewById<Button>(R.id.save_key).setOnClickListener { saveKey() }
        findViewById<Button>(R.id.listen_toggle).setOnClickListener { toggleListening() }
        findViewById<Button>(R.id.type_run).setOnClickListener { typedRun() }

        val keyBox = findViewById<EditText>(R.id.key_box)
        val modelBox = findViewById<EditText>(R.id.model_box)
        modelBox.setText(prefs.model)
        findViewById<Button>(R.id.save_model).setOnClickListener {
            prefs.model = modelBox.text.toString().trim().ifEmpty { "gemini-3.8-flash" }
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.paste_key).setOnClickListener { keyBox.setText(KeyExtract.from(keyBox.text.toString())) }
        findViewById<Button>(R.id.bundled_key).setOnClickListener {
            val k = BundledKey.get(this)
            if (k.isEmpty()) Toast.makeText(this, R.string.no_bundled_key, Toast.LENGTH_LONG).show()
            else {
                prefs.apiKey = k
                Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        keyBox.setText(if (prefs.apiKey.isEmpty()) "" else "•••••••• (already saved)")
        keyBox.setOnFocusChangeListener { _, focused -> if (focused) keyBox.setText("") }

        if (prefs.apiKey.isEmpty()) {
            val k = BundledKey.get(this)
            if (k.isNotEmpty()) prefs.apiKey = k
        }
        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun askPermissions() {
        val want = ArrayList<String>()
        want.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) want.add(Manifest.permission.POST_NOTIFICATIONS)
        if (want.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
            permissions.launch(want.toTypedArray())
        }
    }

    private fun refresh() {
        val lines = Doctor.check(this, prefs).map { (name, ok) -> (if (ok) "✅ " else "⬜️ ") + name }
        status.text = lines.joinToString("\n")
        logView.text = if (Session.log.isEmpty()) getString(R.string.no_activity) else Session.log
    }

    private fun openAccessibility() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, R.string.find_pilot, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun saveKey() {
        val box = findViewById<EditText>(R.id.key_box)
        val raw = box.text.toString().trim()
        if (raw.startsWith("•••")) return
        val key = KeyExtract.from(raw).ifEmpty { raw }
        when {
            key.isEmpty() -> Toast.makeText(this, R.string.key_missing, Toast.LENGTH_LONG).show()
            !KeyExtract.looksLikeKey(key) -> Toast.makeText(this, R.string.key_odd, Toast.LENGTH_LONG).show()
            else -> {
                prefs.apiKey = key
                Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
    }

    private fun saveVoice() {
        if (prefs.apiKey.isEmpty()) {
            Toast.makeText(this, R.string.key_first, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, R.string.get_ready, Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val ready = Setup.enrol(this) { step -> runOnUiThread { status.text = step } }
                prefs.voiceprint = ready.voiceprint
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.voice_saved, ready.samples), Toast.LENGTH_LONG).show()
                    refresh()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, e.message ?: "Failed", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun testVoice() {
        if (prefs.voiceprint == null) {
            Toast.makeText(this, R.string.save_voice_first, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, R.string.say_something, Toast.LENGTH_SHORT).show()
        Thread {
            val text = try {
                val r = Setup.verify(this, prefs)
                if (r.ok) getString(R.string.voice_matched, r.score) else getString(R.string.voice_not_matched, r.score)
            } catch (e: Exception) {
                e.message ?: "Failed"
            }
            runOnUiThread { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun toggleListening() {
        if (Session.listening) {
            ListenService.stop(this)
            Session.listening = false
        } else {
            if (prefs.voiceprint == null || prefs.apiKey.isEmpty()) {
                Toast.makeText(this, R.string.setup_first, Toast.LENGTH_LONG).show()
                return
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                askPermissions()
                return
            }
            if (PhoneService.instance == null) {
                Toast.makeText(this, R.string.service_first, Toast.LENGTH_LONG).show()
                openAccessibility()
                return
            }
            ListenService.start(this)
        }
        refresh()
    }

    private fun typedRun() {
        val box = findViewById<EditText>(R.id.command_box)
        val text = box.text.toString().trim()
        if (text.isEmpty()) return
        box.setText("")
        Session.typeToRun(this, text)
    }

    /** Warns when the phone is a version that blocks side-loaded screen readers. */
    private fun advancedProtection(): Boolean =
        Settings.Global.getInt(contentResolver, "advanced_protection", 0) == 1

    override fun onPause() {
        super.onPause()
        refresh()
    }

    companion object {
        fun openAppDetails(ctx: Context) {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        fun isServiceOn(ctx: Context): Boolean {
            val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.id.startsWith(ctx.packageName) }
        }
    }
}

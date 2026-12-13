package com.ffstream.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var keyInput: EditText
    private lateinit var qualitySpinner: Spinner
    private lateinit var fpsSpinner: Spinner
    private lateinit var audioSpinner: Spinner
    private lateinit var statusText: TextView
    private lateinit var goButton: Button

    private val fpsList = listOf(30, 60, 90, 120)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("ff", Context.MODE_PRIVATE)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(28), dp(20), dp(28))

        val title = TextView(this)
        title.text = "FF Stream"
        title.textSize = 26f
        title.setTextColor(Color.WHITE)
        root.addView(title)

        root.addView(label("YouTube Stream Key"))
        keyInput = EditText(this)
        keyInput.hint = "xxxx-xxxx-xxxx-xxxx-xxxx"
        keyInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyInput.setText(prefs.getString("key", ""))
        root.addView(keyInput)

        root.addView(label("Quality"))
        qualitySpinner = spinner(listOf("480p", "720p", "1080p"), prefs.getInt("q", 1))
        root.addView(qualitySpinner)

        root.addView(label("FPS"))
        fpsSpinner = spinner(fpsList.map { "$it fps" }, prefs.getInt("f", 0))
        root.addView(fpsSpinner)

        root.addView(label("Audio"))
        audioSpinner = spinner(
            listOf("Mic + Game audio", "Sirf Game audio", "Sirf Mic"), prefs.getInt("a", 0)
        )
        root.addView(audioSpinner)

        goButton = Button(this)
        goButton.text = "GO LIVE"
        goButton.setTextColor(Color.WHITE)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56))
        lp.topMargin = dp(24)
        root.addView(goButton, lp)
        goButton.setOnClickListener {
            if (StreamService.active) stopStream() else onGoLive()
        }

        statusText = TextView(this)
        statusText.textSize = 16f
        statusText.setTextColor(Color.WHITE)
        statusText.setPadding(0, dp(16), 0, dp(8))
        root.addView(statusText)

        val tip = TextView(this)
        tip.text = "YouTube Studio > Go Live > Stream me se Stream key copy karo.\n" +
            "Latency: Ultra-low rakho. Screen share me 'Entire screen' chuno, " +
            "phir Free Fire kholo."
        tip.textSize = 13f
        tip.setTextColor(Color.GRAY)
        root.addView(tip)

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        StreamService.listener = { text, active -> runOnUiThread { showStatus(text, active) } }
        showStatus(StreamService.lastStatus, StreamService.active)
    }

    override fun onPause() {
        super.onPause()
        StreamService.listener = null
    }

    private fun showStatus(text: String, active: Boolean) {
        statusText.text = text
        goButton.text = if (active) "STOP STREAM" else "GO LIVE"
        goButton.setBackgroundColor(
            if (active) Color.parseColor("#C62828") else Color.parseColor("#2E7D32")
        )
    }

    private fun onGoLive() {
        if (keyInput.text.toString().trim().isEmpty()) {
            toast("Pehle YouTube stream key daalo")
            return
        }
        saveSettings()
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 1)
        } else {
            askCapture()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                askCapture()
            } else {
                toast("Mic permission zaroori hai")
            }
        }
    }

    private fun askCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), 2)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2) {
            if (resultCode == RESULT_OK && data != null) {
                startStream(resultCode, data)
            } else {
                toast("Screen capture allow nahi hua")
            }
        }
    }

    private fun startStream(code: Int, data: Intent) {
        val q = qualitySpinner.selectedItemPosition
        val fps = fpsList[fpsSpinner.selectedItemPosition]
        val (w, h) = when (q) {
            0 -> 848 to 480
            1 -> 1280 to 720
            else -> 1920 to 1080
        }
        val baseKbps = when (q) {
            0 -> 1500
            1 -> 3500
            else -> 6000
        }
        val mult = when (fps) {
            30 -> 1.0
            60 -> 1.5
            90 -> 1.8
            else -> 2.0
        }
        val kbps = minOf((baseKbps * mult).toInt(), 9000)

        val i = Intent(this, StreamService::class.java)
        i.action = StreamService.ACTION_START
        i.putExtra("code", code)
        i.putExtra("data", data)
        i.putExtra("key", keyInput.text.toString().trim())
        i.putExtra("w", w)
        i.putExtra("h", h)
        i.putExtra("fps", fps)
        i.putExtra("bitrate", kbps * 1000)
        i.putExtra("mode", audioSpinner.selectedItemPosition)
        startForegroundService(i)
        moveTaskToBack(true)
    }

    private fun stopStream() {
        startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
    }

    private fun saveSettings() {
        getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
            .putString("key", keyInput.text.toString().trim())
            .putInt("q", qualitySpinner.selectedItemPosition)
            .putInt("f", fpsSpinner.selectedItemPosition)
            .putInt("a", audioSpinner.selectedItemPosition)
            .apply()
    }

    private fun spinner(items: List<String>, selected: Int): Spinner {
        val s = Spinner(this)
        s.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        s.setSelection(selected.coerceIn(0, items.size - 1))
        return s
    }

    private fun label(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 14f
        v.setTextColor(Color.LTGRAY)
        v.setPadding(0, dp(16), 0, dp(4))
        return v
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}

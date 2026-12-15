package com.ffstream.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private val cBg = Color.parseColor("#0E1218")
    private val cCard = Color.parseColor("#161C26")
    private val cField = Color.parseColor("#1F2733")
    private val cText = Color.parseColor("#EAEFF7")
    private val cSub = Color.parseColor("#8A94A6")
    private val cAccent = Color.parseColor("#7E6FE0")
    private val cGo = Color.parseColor("#2A9D8F")
    private val cStop = Color.parseColor("#C75B66")
    private val cOk = Color.parseColor("#4FD1A5")

    private lateinit var statusText: TextView
    private lateinit var linkText: TextView
    private lateinit var goButton: TextView

    private lateinit var problemCard: LinearLayout
    private lateinit var problemText: TextView

    private lateinit var modeCard: LinearLayout
    private lateinit var detailsCard: LinearLayout
    private lateinit var keyCard: LinearLayout
    private lateinit var keyInput: EditText
    private lateinit var titleInput: EditText
    private lateinit var descInput: EditText
    private lateinit var thumbInfo: TextView
    private lateinit var kbpsInput: EditText

    private lateinit var cidInput: EditText
    private lateinit var csecInput: EditText
    private lateinit var chatInfo: TextView
    private lateinit var chatBtn: TextView
    private var authBusy = false
    private var chatError = ""
    @Volatile private var authGen = 0

    private val fpsList = listOf(30, 60, 90, 120)
    private val privacyList = listOf("public", "unlisted", "private")
    private var qIdx = 1
    private var fIdx = 0
    private var aIdx = 0
    private var modeIdx = 0
    private var privIdx = 0
    private var brIdx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StreamService.installCrashSaver(this)
        window.statusBarColor = cBg
        window.navigationBarColor = cBg

        val prefs = getSharedPreferences("ff", Context.MODE_PRIVATE)
        qIdx = prefs.getInt("q", 1).coerceIn(0, 2)
        fIdx = prefs.getInt("f", 0).coerceIn(0, 3)
        aIdx = prefs.getInt("a", 0).coerceIn(0, 2)
        modeIdx = prefs.getInt("mode", 0).coerceIn(0, 1)
        privIdx = prefs.getInt("priv", 0).coerceIn(0, 2)
        brIdx = prefs.getInt("br", 0).coerceIn(0, 1)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(28), dp(18), dp(28))

        val title = TextView(this)
        title.text = "FF Stream"
        title.textSize = 28f
        title.setTextColor(cText)
        title.typeface = Typeface.DEFAULT_BOLD
        root.addView(title)

        val sub = TextView(this)
        sub.text = "Stream Free Fire to YouTube"
        sub.textSize = 14f
        sub.setTextColor(cSub)
        sub.setPadding(0, dp(2), 0, dp(14))
        root.addView(sub)

        statusText = TextView(this)
        statusText.textSize = 14f
        statusText.setPadding(dp(14), dp(10), dp(14), dp(10))
        statusText.background = rounded(cCard, dp(20))
        root.addView(statusText, lp(0))

        linkText = TextView(this)
        linkText.text = "Copy live link"
        linkText.textSize = 13f
        linkText.setTextColor(cAccent)
        linkText.setPadding(dp(14), dp(10), dp(14), dp(2))
        linkText.setOnClickListener {
            copyText(StreamService.liveUrl)
            toast("Live link copied")
        }
        linkText.visibility = View.GONE
        root.addView(linkText)

        // Last problem card (only shows when something went wrong)
        problemCard = LinearLayout(this)
        problemCard.orientation = LinearLayout.VERTICAL
        problemCard.setPadding(dp(16), dp(12), dp(16), dp(12))
        problemCard.background = rounded(Color.parseColor("#2A1A20"), dp(18))
        val pTitle = TextView(this)
        pTitle.text = "LAST PROBLEM"
        pTitle.textSize = 12f
        pTitle.setTextColor(cStop)
        pTitle.letterSpacing = 0.08f
        problemCard.addView(pTitle)
        problemText = TextView(this)
        problemText.textSize = 12f
        problemText.setTextColor(cText)
        problemText.setTextIsSelectable(true)
        problemText.setLineSpacing(0f, 1.15f)
        problemText.setPadding(0, dp(6), 0, 0)
        problemCard.addView(problemText)
        val dismiss = TextView(this)
        dismiss.text = "Dismiss"
        dismiss.textSize = 13f
        dismiss.setTextColor(cAccent)
        dismiss.setPadding(0, dp(10), 0, 0)
        dismiss.setOnClickListener { clearProblem() }
        problemCard.addView(dismiss)
        problemCard.visibility = View.GONE
        root.addView(problemCard, lp(dp(12)))

        // YouTube account card
        val ytCard = card("YouTube account")
        cidInput = inputField("Client ID", false)
        cidInput.setText(ChatClient.clientId(this))
        ytCard.addView(cidInput)

        csecInput = inputField("Client secret", true)
        csecInput.setText(ChatClient.clientSecret(this))
        ytCard.addView(csecInput, lp(dp(8)))

        chatBtn = TextView(this)
        chatBtn.textSize = 14f
        chatBtn.typeface = Typeface.DEFAULT_BOLD
        chatBtn.setTextColor(Color.WHITE)
        chatBtn.gravity = Gravity.CENTER
        chatBtn.setPadding(dp(8), dp(13), dp(8), dp(13))
        chatBtn.setOnClickListener {
            if (ChatClient.isConnected(this)) disconnectChat() else connectChat()
        }
        ytCard.addView(chatBtn, lp(dp(12)))

        chatInfo = TextView(this)
        chatInfo.textSize = 12f
        chatInfo.setLineSpacing(0f, 1.15f)
        chatInfo.setPadding(0, dp(10), 0, 0)
        ytCard.addView(chatInfo)
        root.addView(ytCard, lp(dp(14)))

        // Go live mode card (only when YouTube is connected)
        modeCard = card("Go live mode")
        modeCard.addView(chipRow(listOf("Auto (no key)", "Stream key"), modeIdx) {
            modeIdx = it
            updateVisibility()
        })
        val modeHelp = TextView(this)
        modeHelp.text = "Auto: the app creates the live on your channel by itself. " +
            "Use Stream key only if Auto does not work."
        modeHelp.textSize = 12f
        modeHelp.setTextColor(cSub)
        modeHelp.setPadding(0, dp(10), 0, 0)
        modeCard.addView(modeHelp)
        root.addView(modeCard, lp(dp(12)))

        // Live details card (Auto mode)
        detailsCard = card("Your live")
        detailsCard.addView(smallLabel("Title", false))
        titleInput = textField("Example: Free Fire ranked push", false)
        titleInput.setText(prefs.getString("title", ""))
        detailsCard.addView(titleInput)

        detailsCard.addView(smallLabel("Description (optional)", true))
        descInput = textField("Tell viewers about your live", true)
        descInput.setText(prefs.getString("desc", ""))
        detailsCard.addView(descInput)

        detailsCard.addView(smallLabel("Who can watch", true))
        detailsCard.addView(chipRow(listOf("Public", "Unlisted", "Private"), privIdx) { privIdx = it })

        detailsCard.addView(smallLabel("Thumbnail", true))
        val thumbRow = LinearLayout(this)
        thumbRow.orientation = LinearLayout.HORIZONTAL
        val pick = pillButton("Choose image", cAccent, Color.WHITE)
        pick.setOnClickListener { pickImage() }
        thumbRow.addView(pick)
        val remove = pillButton("Remove", cField, cSub)
        remove.setOnClickListener { removeThumb() }
        val rlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        rlp.marginStart = dp(8)
        thumbRow.addView(remove, rlp)
        detailsCard.addView(thumbRow)
        thumbInfo = TextView(this)
        thumbInfo.textSize = 12f
        thumbInfo.setPadding(0, dp(8), 0, 0)
        detailsCard.addView(thumbInfo)
        refreshThumb()
        root.addView(detailsCard, lp(dp(12)))

        // Stream key card (Stream key mode, or when YouTube is not connected)
        keyCard = card("Stream key")
        val keyRow = LinearLayout(this)
        keyRow.orientation = LinearLayout.HORIZONTAL
        keyRow.gravity = Gravity.CENTER_VERTICAL

        keyInput = EditText(this)
        keyInput.hint = "Paste your stream key"
        keyInput.setHintTextColor(cSub)
        keyInput.setTextColor(cText)
        keyInput.textSize = 15f
        keyInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyInput.background = rounded(cField, dp(12))
        keyInput.setPadding(dp(14), dp(13), dp(14), dp(13))
        keyInput.setText(prefs.getString("key", ""))
        keyRow.addView(
            keyInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val toggle = TextView(this)
        toggle.text = "Show"
        toggle.textSize = 13f
        toggle.setTextColor(cAccent)
        toggle.setPadding(dp(14), dp(12), dp(6), dp(12))
        var shown = false
        toggle.setOnClickListener {
            shown = !shown
            keyInput.inputType = InputType.TYPE_CLASS_TEXT or
                (if (shown) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else InputType.TYPE_TEXT_VARIATION_PASSWORD)
            keyInput.setSelection(keyInput.text.length)
            toggle.text = if (shown) "Hide" else "Show"
        }
        keyRow.addView(toggle)
        keyCard.addView(keyRow)

        val keyHelp = TextView(this)
        keyHelp.text = "Copy the Stream key (not the Stream URL) from YouTube Studio > Create > Go live > Stream."
        keyHelp.textSize = 12f
        keyHelp.setTextColor(cSub)
        keyHelp.setPadding(0, dp(10), 0, 0)
        keyCard.addView(keyHelp)
        root.addView(keyCard, lp(dp(12)))

        // Video quality card
        val qCard = card("Video quality")
        qCard.addView(chipRow(listOf("480p", "720p", "1080p"), qIdx) { qIdx = it })
        root.addView(qCard, lp(dp(12)))

        // FPS card
        val fCard = card("Smoothness (FPS)")
        fCard.addView(chipRow(fpsList.map { "$it" }, fIdx) { fIdx = it })
        val fHelp = TextView(this)
        fHelp.text = "60 is smooth for most phones. 90 and 120 can make the phone lag or get hot."
        fHelp.textSize = 12f
        fHelp.setTextColor(cSub)
        fHelp.setPadding(0, dp(10), 0, 0)
        fCard.addView(fHelp)
        root.addView(fCard, lp(dp(12)))

        // Bitrate card
        val bCard = card("Bitrate")
        bCard.addView(chipRow(listOf("Auto", "Custom"), brIdx) {
            brIdx = it
            updateVisibility()
        })
        kbpsInput = EditText(this)
        kbpsInput.hint = "kbps, for example 4500"
        kbpsInput.setHintTextColor(cSub)
        kbpsInput.setTextColor(cText)
        kbpsInput.textSize = 14f
        kbpsInput.maxLines = 1
        kbpsInput.inputType = InputType.TYPE_CLASS_NUMBER
        kbpsInput.background = rounded(cField, dp(12))
        kbpsInput.setPadding(dp(14), dp(12), dp(14), dp(12))
        kbpsInput.setText(prefs.getString("kbps", ""))
        bCard.addView(kbpsInput, lp(dp(10)))
        val bHelp = TextView(this)
        bHelp.text = "Auto picks a good value. For custom, try 3500 to 6000 for 720p and 6000 to 9000 " +
            "for 1080p. A higher number needs faster internet."
        bHelp.textSize = 12f
        bHelp.setTextColor(cSub)
        bHelp.setPadding(0, dp(10), 0, 0)
        bCard.addView(bHelp)
        root.addView(bCard, lp(dp(12)))

        // Sound card
        val aCard = card("Sound")
        aCard.addView(chipRow(listOf("Mic + Game", "Game only", "Mic only"), aIdx) { aIdx = it })
        root.addView(aCard, lp(dp(12)))

        // Go live button
        goButton = TextView(this)
        goButton.textSize = 17f
        goButton.typeface = Typeface.DEFAULT_BOLD
        goButton.setTextColor(Color.WHITE)
        goButton.gravity = Gravity.CENTER
        goButton.setOnClickListener {
            if (StreamService.active) stopStream() else onGoLive()
        }
        val glp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(58))
        glp.topMargin = dp(20)
        root.addView(goButton, glp)

        val tip = TextView(this)
        tip.text = "Tips\n" +
            "• With YouTube connected you do not need a stream key. The app creates the live " +
            "for you and ends it when you stop.\n" +
            "• For your first test, choose Unlisted so only people with the link can watch.\n" +
            "• When Android asks what to share, choose \"Share one app\" and pick Free Fire. " +
            "This keeps the floating button and your notifications out of the stream.\n" +
            "• Turn on Do Not Disturb before you go live.\n" +
            "• Use Wi-Fi if you can. 720p at 60 FPS uses about 2.4 GB per hour.\n" +
            "• Set Settings > Apps > FF Stream > Battery to Unrestricted, " +
            "so Android does not close the app during a long stream."
        tip.textSize = 12f
        tip.setTextColor(cSub)
        tip.setLineSpacing(0f, 1.15f)
        tip.setPadding(dp(4), dp(18), dp(4), 0)
        root.addView(tip)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(cBg)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)

        refreshChatCard()
        updateVisibility()
    }

    override fun onResume() {
        super.onResume()
        StreamService.listener = { text, active -> runOnUiThread { showStatus(text, active) } }
        showStatus(StreamService.lastStatus, StreamService.active)
        refreshProblem()

        val pending = (getSharedPreferences("ff", Context.MODE_PRIVATE).getString("dc", "") ?: "")
            .isNotEmpty()
        if (pending && !ChatClient.isConnected(this)) startPolling()
        refreshChatCard()
        updateVisibility()
    }

    override fun onPause() {
        super.onPause()
        StreamService.listener = null
    }

    private fun showStatus(text: String, active: Boolean) {
        statusText.text = text
        statusText.setTextColor(if (active) cOk else cSub)
        goButton.text = if (active) "STOP STREAM" else "GO LIVE"
        goButton.background = rounded(if (active) cStop else cGo, dp(18))
        if (active) problemCard.visibility = View.GONE
        linkText.visibility =
            if (active && StreamService.liveUrl.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun isAuto(): Boolean = ChatClient.isConnected(this) && modeIdx == 0

    private fun updateVisibility() {
        val connected = ChatClient.isConnected(this)
        val auto = connected && modeIdx == 0
        modeCard.visibility = if (connected) View.VISIBLE else View.GONE
        detailsCard.visibility = if (auto) View.VISIBLE else View.GONE
        keyCard.visibility = if (auto) View.GONE else View.VISIBLE
        kbpsInput.visibility = if (brIdx == 1) View.VISIBLE else View.GONE
        val fields = if (connected) View.GONE else View.VISIBLE
        cidInput.visibility = fields
        csecInput.visibility = fields
    }

    // ---------- Thumbnail ----------

    private fun refreshThumb() {
        val path = getSharedPreferences("ff", Context.MODE_PRIVATE).getString("thumb", "") ?: ""
        if (path.isNotEmpty() && File(path).exists()) {
            thumbInfo.text = "Thumbnail is ready."
            thumbInfo.setTextColor(cOk)
        } else {
            thumbInfo.text = "No thumbnail. YouTube will pick one for you."
            thumbInfo.setTextColor(cSub)
        }
    }

    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "image/*"
        i.addCategory(Intent.CATEGORY_OPENABLE)
        startActivityForResult(Intent.createChooser(i, "Choose a thumbnail"), 3)
    }

    private fun removeThumb() {
        val p = getSharedPreferences("ff", Context.MODE_PRIVATE)
        val path = p.getString("thumb", "") ?: ""
        if (path.isNotEmpty()) File(path).delete()
        p.edit().remove("thumb").apply()
        refreshThumb()
    }

    private fun prepareThumb(uri: Uri) {
        thumbInfo.text = "Preparing the image..."
        thumbInfo.setTextColor(cSub)
        Thread {
            try {
                val bounds = BitmapFactory.Options()
                bounds.inJustDecodeBounds = true
                contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (bounds.outWidth / sample > 2600 || bounds.outHeight / sample > 1500) sample *= 2
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = sample
                val src = contentResolver.openInputStream(uri).use {
                    BitmapFactory.decodeStream(it, null, o2)
                } ?: throw Exception("Could not read the image")

                // Crop the middle part to 16:9 and make it 1280 x 720
                val tw = 1280
                val th = 720
                val scale = maxOf(tw / src.width.toFloat(), th / src.height.toFloat())
                val cw = minOf((tw / scale).toInt(), src.width)
                val ch = minOf((th / scale).toInt(), src.height)
                val x = (src.width - cw) / 2
                val y = (src.height - ch) / 2
                val outBmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(outBmp)
                canvas.drawBitmap(
                    src, Rect(x, y, x + cw, y + ch), Rect(0, 0, tw, th),
                    Paint(Paint.FILTER_BITMAP_FLAG)
                )
                val file = File(filesDir, "thumb.jpg")
                file.outputStream().use { outBmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
                    .putString("thumb", file.absolutePath).apply()
                runOnUiThread { refreshThumb() }
            } catch (e: Exception) {
                runOnUiThread {
                    thumbInfo.text = "Could not use this image: ${e.message}"
                    thumbInfo.setTextColor(cStop)
                }
            }
        }.start()
    }

    // ---------- Last problem card ----------

    private fun refreshProblem() {
        val p = getSharedPreferences("ff", Context.MODE_PRIVATE)
        val crash = p.getString("crash", "") ?: ""
        val live = p.getBoolean("live", false)
        val stop = p.getString("lastStop", "") ?: ""

        val sb = StringBuilder()
        if (live && !StreamService.active) {
            sb.append("The app was closed by Android while you were live. ")
            sb.append("Set Battery to Unrestricted for FF Stream ")
            sb.append("(Settings > Apps > FF Stream > Battery).\n\n")
        }
        if (stop.isNotEmpty() && stop != "Stream stopped") {
            sb.append("Last stop reason: ").append(stop).append("\n\n")
        }
        if (crash.isNotEmpty()) {
            sb.append("Crash details (touch and hold to copy):\n").append(crash)
        }
        val text = sb.toString().trim()
        if (text.isEmpty() || StreamService.active) {
            problemCard.visibility = View.GONE
        } else {
            problemText.text = text
            problemCard.visibility = View.VISIBLE
        }
    }

    private fun clearProblem() {
        getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
            .remove("crash")
            .remove("lastStop")
            .putBoolean("live", false)
            .apply()
        problemCard.visibility = View.GONE
    }

    // ---------- YouTube login ----------

    private fun showChatInfo(text: String, color: Int) {
        chatInfo.text = text
        chatInfo.setTextColor(color)
    }

    private fun showLoginSteps() {
        val p = getSharedPreferences("ff", Context.MODE_PRIVATE)
        val code = p.getString("dcUser", "") ?: ""
        val url = p.getString("dcUrl", "https://www.google.com/device") ?: ""
        showChatInfo(
            "1. Open $url (Google should open by itself)\n" +
                "2. Enter this code: $code (it is already copied)\n" +
                "3. Choose your YouTube account and tap Allow. " +
                "If Google says the app is not verified, tap Continue.\n" +
                "4. Come back to this app. It will connect by itself.",
            cText
        )
    }

    private fun refreshChatCard() {
        val on = ChatClient.isConnected(this)
        chatBtn.text = if (on) "Disconnect YouTube" else "Connect YouTube"
        chatBtn.background = rounded(if (on) cStop else cAccent, dp(12))
        if (on) {
            showChatInfo(
                "Connected. You can go live without a stream key. " +
                    "While live, tap the FF button and choose Open chat.",
                cOk
            )
        } else if (chatError.isNotEmpty()) {
            showChatInfo(chatError, cStop)
        } else if (authBusy) {
            showLoginSteps()
        } else {
            showChatInfo(
                "Paste the Client ID and Client secret from Google Cloud, then tap Connect. " +
                    "The login lasts 7 days, then connect again.",
                cSub
            )
        }
        updateVisibility()
    }

    private fun copyText(t: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("text", t))
    }

    private fun connectChat() {
        val id = cidInput.text.toString().trim()
        val sec = csecInput.text.toString().trim()
        if (id.isEmpty() || sec.isEmpty()) {
            toast("Please paste both the Client ID and the Client secret")
            return
        }
        ChatClient.saveCredentials(this, id, sec)
        authGen++
        chatError = ""
        authBusy = true
        showChatInfo("Please wait...", cSub)
        val app = applicationContext

        Thread {
            try {
                val dc = ChatClient.startDeviceAuth(app)
                app.getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
                    .putString("dc", dc.deviceCode)
                    .putString("dcUser", dc.userCode)
                    .putString("dcUrl", dc.url)
                    .putLong("dcEnd", System.currentTimeMillis() + dc.expiresIn * 1000L)
                    .putInt("dcInt", dc.interval)
                    .apply()
                runOnUiThread {
                    copyText(dc.userCode)
                    showLoginSteps()
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dc.url)))
                    } catch (e: Exception) {
                    }
                    startPolling()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    authBusy = false
                    chatError = "Error: ${e.message}"
                    refreshChatCard()
                }
            }
        }.start()
    }

    private fun finishLogin(gen: Int) {
        getSharedPreferences("ff", Context.MODE_PRIVATE).edit().remove("dc").apply()
        runOnUiThread {
            if (gen == authGen) {
                authBusy = false
                chatError = ""
                refreshChatCard()
            }
        }
    }

    private fun startPolling() {
        val p = getSharedPreferences("ff", Context.MODE_PRIVATE)
        val dev = p.getString("dc", "") ?: ""
        val end = p.getLong("dcEnd", 0L)
        if (dev.isEmpty()) return
        if (System.currentTimeMillis() > end) {
            p.edit().remove("dc").apply()
            authBusy = false
            return
        }
        authBusy = true
        chatError = ""
        authGen++
        val gen = authGen
        val interval = maxOf(p.getInt("dcInt", 5), 5)
        val app = applicationContext

        Thread {
            var wait = interval
            var first = true
            try {
                while (gen == authGen && System.currentTimeMillis() < end) {
                    if (ChatClient.isConnected(app)) {
                        finishLogin(gen)
                        return@Thread
                    }
                    if (first) {
                        first = false
                    } else {
                        Thread.sleep(wait * 1000L)
                    }
                    if (gen != authGen) break
                    val r = ChatClient.pollOnce(app, dev)
                    if (r == 0) {
                        finishLogin(gen)
                        return@Thread
                    }
                    if (r == 2) wait += 5
                }
                if (gen == authGen) {
                    runOnUiThread {
                        if (gen == authGen) {
                            authBusy = false
                            chatError = "The code expired. Tap Connect YouTube to try again."
                            refreshChatCard()
                        }
                    }
                }
            } catch (e: Exception) {
                if (ChatClient.isConnected(app)) {
                    finishLogin(gen)
                } else {
                    runOnUiThread {
                        if (gen == authGen) {
                            authBusy = false
                            chatError = "Error: ${e.message}"
                            refreshChatCard()
                        }
                    }
                }
            }
        }.start()
    }

    private fun disconnectChat() {
        authGen++
        authBusy = false
        chatError = ""
        getSharedPreferences("ff", Context.MODE_PRIVATE).edit().remove("dc").apply()
        ChatClient.disconnect(this)
        refreshChatCard()
    }

    // ---------- Go live ----------

    private fun onGoLive() {
        if (!isAuto() && keyInput.text.toString().trim().isEmpty()) {
            toast("Please paste your stream key, or connect YouTube")
            return
        }
        saveSettings()

        if (!Settings.canDrawOverlays(this)) {
            toast("Please allow \"Display over other apps\", then tap GO LIVE again")
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }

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
                toast("The microphone permission is needed")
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
                toast("Screen sharing was not allowed")
            }
        } else if (requestCode == 3) {
            val u = data?.data
            if (resultCode == RESULT_OK && u != null) prepareThumb(u)
        }
    }

    private fun startStream(code: Int, data: Intent) {
        // Forget old problems before a new stream
        getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
            .remove("crash")
            .remove("lastStop")
            .apply()

        val fps = fpsList[fIdx]
        val (w, h) = when (qIdx) {
            0 -> 848 to 480
            1 -> 1280 to 720
            else -> 1920 to 1080
        }
        val baseKbps = when (qIdx) {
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
        val autoKbps = minOf((baseKbps * mult).toInt(), 9000)
        val kbps = if (brIdx == 1) {
            (kbpsInput.text.toString().trim().toIntOrNull() ?: autoKbps).coerceIn(500, 15000)
        } else {
            autoKbps
        }

        val thumb = getSharedPreferences("ff", Context.MODE_PRIVATE).getString("thumb", "") ?: ""

        val i = Intent(this, StreamService::class.java)
        i.action = StreamService.ACTION_START
        i.putExtra("code", code)
        i.putExtra("data", data)
        i.putExtra("auto", isAuto())
        i.putExtra("key", keyInput.text.toString().trim())
        i.putExtra("title", titleInput.text.toString().trim())
        i.putExtra("desc", descInput.text.toString().trim())
        i.putExtra("privacy", privacyList[privIdx])
        i.putExtra("thumb", if (File(thumb).exists()) thumb else "")
        i.putExtra("w", w)
        i.putExtra("h", h)
        i.putExtra("fps", fps)
        i.putExtra("bitrate", kbps * 1000)
        i.putExtra("mode", aIdx)
        startForegroundService(i)
                val handler = android.os.Handler(mainLooper)
        var tries = 0
        handler.postDelayed(object : Runnable {
            override fun run() {
                tries++
                if (StreamService.active) {
                    moveTaskToBack(true)
                } else if (tries < 12) {
                    handler.postDelayed(this, 250)
                }
            }
        }, 400)
    }

    private fun stopStream() {
        startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
    }

    private fun saveSettings() {
        getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
            .putString("key", keyInput.text.toString().trim())
            .putString("title", titleInput.text.toString().trim())
            .putString("desc", descInput.text.toString().trim())
            .putString("kbps", kbpsInput.text.toString().trim())
            .putInt("q", qIdx)
            .putInt("f", fIdx)
            .putInt("a", aIdx)
            .putInt("mode", modeIdx)
            .putInt("priv", privIdx)
            .putInt("br", brIdx)
            .apply()
    }

    // ---------- Small design helpers ----------

    private fun rounded(color: Int, radius: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = radius.toFloat()
        return g
    }

    private fun lp(top: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        p.topMargin = top
        return p
    }

    private fun smallLabel(text: String, space: Boolean): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 12f
        t.setTextColor(cSub)
        t.setPadding(0, if (space) dp(14) else 0, 0, dp(6))
        return t
    }

    private fun pillButton(text: String, bg: Int, fg: Int): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 13f
        t.setTextColor(fg)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(16), dp(10), dp(16), dp(10))
        t.background = rounded(bg, dp(12))
        return t
    }

    private fun textField(hint: String, multi: Boolean): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setHintTextColor(cSub)
        e.setTextColor(cText)
        e.textSize = 14f
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            (if (multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (multi) {
            e.minLines = 2
            e.maxLines = 4
            e.gravity = Gravity.TOP or Gravity.START
        } else {
            e.maxLines = 1
        }
        e.background = rounded(cField, dp(12))
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        return e
    }

    private fun inputField(hint: String, secret: Boolean): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setHintTextColor(cSub)
        e.setTextColor(cText)
        e.textSize = 14f
        e.maxLines = 1
        e.inputType = InputType.TYPE_CLASS_TEXT or
            (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        e.background = rounded(cField, dp(12))
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        return e
    }

    private fun card(title: String): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(14), dp(16), dp(16))
        c.background = rounded(cCard, dp(18))
        val t = TextView(this)
        t.text = title.uppercase()
        t.textSize = 12f
        t.setTextColor(cSub)
        t.letterSpacing = 0.08f
        t.setPadding(0, 0, 0, dp(10))
        c.addView(t)
        return c
    }

    private fun chipRow(labels: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val chips = ArrayList<TextView>()

        fun paint(sel: Int) {
            chips.forEachIndexed { i, c ->
                val on = i == sel
                c.setTextColor(if (on) Color.WHITE else cSub)
                c.background = rounded(if (on) cAccent else cField, dp(12))
            }
        }

        labels.forEachIndexed { i, label ->
            val c = TextView(this)
            c.text = label
            c.textSize = 13f
            c.gravity = Gravity.CENTER
            c.setPadding(dp(4), dp(12), dp(4), dp(12))
            c.setOnClickListener {
                paint(i)
                onPick(i)
            }
            val p = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            p.marginEnd = dp(6)
            row.addView(c, p)
            chips.add(c)
        }
        paint(selected)
        return row
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}

package com.ffstream.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.`object`.ImageObjectFilterRender
import com.pedro.encoder.input.sources.audio.InternalAudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.MixAudioSource
import com.pedro.encoder.input.sources.video.NoVideoSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.encoder.utils.gl.TranslateTo
import com.pedro.library.generic.GenericStream
import kotlin.math.abs

// Saves the reason of a crash, so the app can show it next time
class CrashSaver(
    private val ctx: Context,
    private val prev: Thread.UncaughtExceptionHandler?
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(t: Thread, e: Throwable) {
        try {
            val sw = java.io.StringWriter()
            e.printStackTrace(java.io.PrintWriter(sw))
            val text = (e.toString() + "\n" + sw.toString()).take(1200)
            ctx.getSharedPreferences("ff", Context.MODE_PRIVATE).edit()
                .putString("crash", "[" + t.name + "] " + text)
                .commit()
        } catch (x: Throwable) {
        }
        prev?.uncaughtException(t, e)
    }
}

class StreamService : Service(), ConnectChecker {

    companion object {
        const val ACTION_START = "com.ffstream.app.START"
        const val ACTION_STOP = "com.ffstream.app.STOP"
        private const val CHANNEL_ID = "ffstream"
        private const val ALERT_CHANNEL_ID = "ffalert"
        private const val NOTIFY_ID = 1001
        private const val ALERT_ID = 1002

        @Volatile var active = false
        @Volatile var lastStatus = "Ready to go live"
        @Volatile var liveUrl = ""
        @Volatile var listener: ((String, Boolean) -> Unit)? = null

        fun installCrashSaver(ctx: Context) {
            val cur = Thread.getDefaultUncaughtExceptionHandler()
            if (cur is CrashSaver) return
            Thread.setDefaultUncaughtExceptionHandler(CrashSaver(ctx.applicationContext, cur))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null

    private var streamW = 1280
    private var streamH = 720
    private var micOn = true
    private var gameOn = true
    private var screenMode = 0 // 0 = normal, 1 = screensaver, 2 = paused
    private var audioKey = ""

    // Live on YouTube (no stream key mode)
    private var broadcastId = ""
    private var note = ""
    @Volatile private var ytLive = false
    @Volatile private var sessionGen = 0

    private var wm: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var overlayPanel: LinearLayout? = null
    private var chatBtn: TextView? = null
    private var micBtn: TextView? = null
    private var gameBtn: TextView? = null
    private var pauseBtn: TextView? = null
    private var saverBtn: TextView? = null

    private var chatWindow: LinearLayout? = null
    private var chatParams: WindowManager.LayoutParams? = null
    private var chatList: LinearLayout? = null
    private var chatScroll: ScrollView? = null
    private var chatInput: EditText? = null
    private var chatStatus: TextView? = null
    private var chatId = ""

    @Volatile private var chatGen = 0

    override fun onCreate() {
        super.onCreate()
        installCrashSaver(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> stopSession("Stream stopped", false)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Live stream", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, StreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause), "STOP", stopPi
        ).build()
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("FF Stream")
            .setContentText("Your live stream is running")
            .setOngoing(true)
            .addAction(stopAction)
            .build()
                try {
            startForeground(
                NOTIFY_ID, n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: Exception) {
            startForeground(
                NOTIFY_ID, n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        }
        
            
    
        
    }

    private fun alertStopped(msg: String) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                ALERT_CHANNEL_ID, "Stream alerts", NotificationManager.IMPORTANCE_HIGH
            )
            ch.enableVibration(true)
            nm.createNotificationChannel(ch)
            val open = PendingIntent.getActivity(
                this, 1, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Your stream stopped")
                .setContentText(msg)
                .setStyle(Notification.BigTextStyle().bigText(msg))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(ALERT_ID, n)
        } catch (e: Exception) {
        }
    }

    private fun startSession(i: Intent) {
        if (active) return
        try {
            goForeground()
        } catch (e: Exception) {
            report("Error: ${e.message}", false)
            stopSelf()
            return
        }
        active = true
        getSharedPreferences("ff", MODE_PRIVATE).edit().putBoolean("live", true).apply()
        report("Starting...", true)

        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data")
        val auto = i.getBooleanExtra("auto", false)
        val key = i.getStringExtra("key") ?: ""
        val title = i.getStringExtra("title") ?: ""
        val desc = i.getStringExtra("desc") ?: ""
        val privacy = i.getStringExtra("privacy") ?: "public"
        val thumb = i.getStringExtra("thumb") ?: ""
        val w = i.getIntExtra("w", 1280)
        val h = i.getIntExtra("h", 720)
        val fps = i.getIntExtra("fps", 30)
        val bitrate = i.getIntExtra("bitrate", 3500000)
        val mode = i.getIntExtra("mode", 0)

        streamW = w
        streamH = h
        micOn = mode != 1
        gameOn = mode != 2
        screenMode = 0
        audioKey = "$micOn-$gameOn"
        broadcastId = ""
        note = ""
        ytLive = false
        liveUrl = ""
        sessionGen++
        val myGen = sessionGen

        if (data == null) {
            stopSession("Screen permission was not given")
            return
        }

        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = mpm.getMediaProjection(code, data)
        } catch (e: Exception) {
            stopSession("Error: ${e.message}")
            return
        }

        if (!auto) {
            beginStreaming("rtmp://a.rtmp.youtube.com/live2/$key", w, h, fps, bitrate, mode)
            return
        }

        report("Creating your live on YouTube...", true)
        val app = applicationContext
        Thread {
            try {
                val info = ChatClient.createLive(app, title, desc, privacy)
                var tnote = ""
                if (thumb.isNotEmpty()) {
                    try {
                        val f = java.io.File(thumb)
                        if (f.exists()) ChatClient.uploadThumbnail(app, info.broadcastId, f.readBytes())
                    } catch (e: Exception) {
                        tnote = "Thumbnail was not set: ${e.message}"
                    }
                }
                main.post {
                    if (myGen == sessionGen && active) {
                        broadcastId = info.broadcastId
                        chatId = info.chatId
                        liveUrl = "https://www.youtube.com/watch?v=" + info.broadcastId
                        note = tnote
                        beginStreaming(info.rtmpUrl, w, h, fps, bitrate, mode)
                    } else {
                        val id = info.broadcastId
                        Thread { ChatClient.endBroadcast(app, id) }.start()
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Unknown error"
                main.post {
                    if (myGen == sessionGen && active) {
                        stopSession("Could not start your live: $msg")
                    }
                }
            }
        }.start()
    }

    private fun beginStreaming(url: String, w: Int, h: Int, fps: Int, bitrate: Int, mode: Int) {
        val mp = projection ?: return
        try {
            val gs = GenericStream(applicationContext, this, NoVideoSource(), MicrophoneSource())
            stream = gs
            gs.getStreamClient().setReTries(5)
            gs.getGlInterface().setForceRender(true, fps)
            gs.getGlInterface().setCameraOrientation(0)
            gs.changeVideoSource(ScreenSource(applicationContext, mp))
            when (mode) {
                0 -> gs.changeAudioSource(MixAudioSource(mp))
                1 -> gs.changeAudioSource(InternalAudioSource(mp))
            }

            var ok = prepare(gs, w, h, bitrate, fps)
            if (!ok && fps > 60) {
                gs.getGlInterface().setForceRender(true, 60)
                ok = prepare(gs, w, h, bitrate, 60)
            }
            if (!ok) {
                stopSession("Could not start the encoder. Try a lower quality or FPS")
                return
            }
            gs.getGlInterface().setCameraOrientation(0)
            gs.startStream(url)
            showOverlay()
        } catch (e: Exception) {
            stopSession("Error: ${e.message}")
        }
    }

    private fun prepare(gs: GenericStream, w: Int, h: Int, bitrate: Int, fps: Int): Boolean {
        return try {
            gs.prepareVideo(width = w, height = h, bitrate = bitrate, fps = fps, rotation = 0) &&
                gs.prepareAudio(44100, true, 128000, echoCanceler = false, noiseSuppressor = false)
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    // Waits until YouTube accepts the video and moves the broadcast to "live"
    private fun watchGoLive() {
        val id = broadcastId
        if (id.isEmpty()) return
        val gen = sessionGen
        val app = applicationContext
        Thread {
            var tries = 0
            while (gen == sessionGen && tries < 25) {
                try {
                    val st = ChatClient.tryGoLive(app, id)
                    if (st == "live") {
                        ytLive = true
                        main.post { if (gen == sessionGen) report("You are LIVE on YouTube", true) }
                        return@Thread
                    }
                } catch (e: Exception) {
                }
                tries++
                try {
                    Thread.sleep(4000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
            }
            if (gen == sessionGen) {
                main.post {
                    if (gen == sessionGen) {
                        report("Video is reaching YouTube, but the live did not start. Open YouTube Studio and tap Go live", true)
                    }
                }
            }
        }.start()
    }

    // ---------- Overlay (floating button and panel) ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundBg(color: Int, radius: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = radius.toFloat()
        return g
    }

    private fun addPanelButton(parent: LinearLayout, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.textSize = 13f
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(10), dp(9), dp(10), dp(9))
        t.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(6)
        parent.addView(t, lp)
        return t
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        try {
            val manager = getSystemService(WINDOW_SERVICE) as WindowManager
            wm = manager

            val root = LinearLayout(this)
            root.orientation = LinearLayout.VERTICAL

            val bubble = TextView(this)
            bubble.text = "FF"
            bubble.textSize = 14f
            bubble.setTextColor(Color.WHITE)
            bubble.gravity = Gravity.CENTER
            bubble.background = roundBg(Color.parseColor("#E67E6FE0"), dp(24))
            root.addView(bubble, LinearLayout.LayoutParams(dp(48), dp(48)))

            val panel = LinearLayout(this)
            panel.orientation = LinearLayout.VERTICAL
            panel.setPadding(dp(8), dp(8), dp(8), dp(8))
            panel.background = roundBg(Color.parseColor("#F2121820"), dp(16))
            panel.visibility = View.GONE
            val plp = LinearLayout.LayoutParams(dp(176), LinearLayout.LayoutParams.WRAP_CONTENT)
            plp.topMargin = dp(8)
            root.addView(panel, plp)
            overlayPanel = panel

            chatBtn = addPanelButton(panel) { toggleChat() }
            micBtn = addPanelButton(panel) { toggleMic() }
            gameBtn = addPanelButton(panel) { toggleGame() }
            pauseBtn = addPanelButton(panel) { setScreenMode(2) }
            saverBtn = addPanelButton(panel) { setScreenMode(1) }
            refreshButtons()

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = dp(8)
            lp.y = dp(40)

            var downX = 0f
            var downY = 0f
            var startX = 0
            var startY = 0
            var moved = false
            bubble.setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        startX = lp.x
                        startY = lp.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - downX).toInt()
                        val dy = (e.rawY - downY).toInt()
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                        if (moved) {
                            lp.x = startX + dx
                            lp.y = startY + dy
                            manager.updateViewLayout(root, lp)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) togglePanel()
                        true
                    }
                    else -> false
                }
            }

            manager.addView(root, lp)
            overlayRoot = root
        } catch (e: Exception) {
            overlayRoot = null
        }
    }

    private fun removeOverlay() {
        closeChat()
        try {
            overlayRoot?.let { wm?.removeView(it) }
        } catch (e: Exception) {
        }
        overlayRoot = null
        overlayPanel = null
        chatBtn = null
        micBtn = null
        gameBtn = null
        pauseBtn = null
        saverBtn = null
    }

    private fun togglePanel() {
        val p = overlayPanel ?: return
        p.visibility = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun styleButton(b: TextView?, text: String, color: Int) {
        if (b == null) return
        b.text = text
        b.background = roundBg(color, dp(12))
    }

    private fun refreshButtons() {
        val on = Color.parseColor("#2A9D8F")
        val off = Color.parseColor("#C75B66")
        val neutral = Color.parseColor("#2A3342")
        val amber = Color.parseColor("#D9A441")
        val violet = Color.parseColor("#7E6FE0")
        val chatOpen = chatWindow != null
        styleButton(chatBtn, if (chatOpen) "Close chat" else "Open chat", if (chatOpen) violet else neutral)
        styleButton(micBtn, if (micOn) "Mic: ON" else "Mic: OFF", if (micOn) on else off)
        styleButton(gameBtn, if (gameOn) "Game sound: ON" else "Game sound: OFF", if (gameOn) on else off)
        styleButton(
            pauseBtn,
            if (screenMode == 2) "Resume stream" else "Pause stream",
            if (screenMode == 2) amber else neutral
        )
        styleButton(
            saverBtn,
            if (screenMode == 1) "Hide screensaver" else "Show screensaver",
            if (screenMode == 1) violet else neutral
        )
    }

    private fun toggleMic() {
        micOn = !micOn
        if (!applyAudio()) {
            micOn = !micOn
            Toast.makeText(this, "Could not change the mic. Please try again", Toast.LENGTH_SHORT).show()
        }
        refreshButtons()
    }

    private fun toggleGame() {
        gameOn = !gameOn
        if (!applyAudio()) {
            gameOn = !gameOn
            Toast.makeText(this, "Could not change the game sound. Please try again", Toast.LENGTH_SHORT).show()
        }
        refreshButtons()
    }

    // Returns true if the audio is as requested, false if the change failed
    private fun applyAudio(): Boolean {
        val gs = stream ?: return true
        val mp = projection ?: return true
        val effMic = micOn && screenMode != 2
        val effGame = gameOn && screenMode != 2
        val key = "$effMic-$effGame"
        if (key == audioKey) return true
        return try {
            val src = when {
                effMic && effGame -> MixAudioSource(mp)
                effGame -> InternalAudioSource(mp)
                else -> MicrophoneSource()
            }
            gs.changeAudioSource(src)
            if (!effMic && !effGame) {
                (gs.audioSource as? MicrophoneSource)?.mute()
            }
            audioKey = key
            true
        } catch (e: Throwable) {
            false
        }
    }

    private fun setScreenMode(target: Int) {
        val gs = stream ?: return
        screenMode = if (screenMode == target) 0 else target
        try {
            val gl = gs.getGlInterface()
            gl.clearFilters()
            if (screenMode != 0) {
                val bmp = if (screenMode == 2) {
                    makeBitmap("Stream paused", "We will be back soon")
                } else {
                    makeBitmap("Be right back", "Please wait a moment")
                }
                val filter = ImageObjectFilterRender()
                gl.setFilter(filter)
                filter.setImage(bmp)
                filter.setScale(100f, 100f)
                filter.setPosition(TranslateTo.CENTER)
            }
        } catch (e: Exception) {
        }
        applyAudio()
        refreshButtons()
    }

    private fun makeBitmap(title: String, sub: String): Bitmap {
        val w = streamW
        val h = streamH
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.parseColor("#0E1218"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.textAlign = Paint.Align.CENTER
        p.color = Color.WHITE
        p.textSize = h / 10f
        c.drawText(title, w / 2f, h / 2f, p)
        p.color = Color.parseColor("#8A94A6")
        p.textSize = h / 22f
        c.drawText(sub, w / 2f, h / 2f + h / 9f, p)
        return b
    }

    // ---------- Live chat ----------

    private fun toggleChat() {
        if (chatWindow != null) closeChat() else openChat()
    }

    private fun openChat() {
        val manager = wm ?: return
        if (!ChatClient.isConnected(this)) {
            Toast.makeText(this, "Connect YouTube in the FF Stream app first", Toast.LENGTH_LONG).show()
            return
        }

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(10), dp(8), dp(10), dp(10))
        box.background = roundBg(Color.parseColor("#F2121820"), dp(16))

        // Header
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL

        val title = TextView(this)
        title.text = "Live chat"
        title.textSize = 14f
        title.setTextColor(Color.WHITE)
        title.typeface = Typeface.DEFAULT_BOLD
        header.addView(title)

        val status = TextView(this)
        status.textSize = 11f
        status.maxLines = 2
        status.setTextColor(Color.parseColor("#8A94A6"))
        status.setPadding(dp(8), 0, dp(8), 0)
        status.setOnClickListener { startChat() }
        header.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        chatStatus = status

        val closeBtn = TextView(this)
        closeBtn.text = "✕"
        closeBtn.textSize = 16f
        closeBtn.setTextColor(Color.WHITE)
        closeBtn.setPadding(dp(8), dp(2), dp(4), dp(2))
        closeBtn.setOnClickListener { closeChat() }
        header.addView(closeBtn)
        box.addView(header)

        // Reply row (kept above the messages so the keyboard does not hide it)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL

        val input = EditText(this)
        input.hint = "Reply to viewers"
        input.setHintTextColor(Color.parseColor("#8A94A6"))
        input.setTextColor(Color.WHITE)
        input.textSize = 13f
        input.maxLines = 1
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        input.background = roundBg(Color.parseColor("#1F2733"), dp(10))
        input.setPadding(dp(10), dp(8), dp(10), dp(8))
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat()
                true
            } else {
                false
            }
        }
        input.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) setChatFocusable(true)
            false
        }
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        chatInput = input

        val send = TextView(this)
        send.text = "Send"
        send.textSize = 13f
        send.setTextColor(Color.WHITE)
        send.gravity = Gravity.CENTER
        send.setPadding(dp(14), dp(9), dp(14), dp(9))
        send.background = roundBg(Color.parseColor("#7E6FE0"), dp(10))
        send.setOnClickListener { sendChat() }
        val slp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        slp.marginStart = dp(6)
        row.addView(send, slp)

        val rlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        rlp.topMargin = dp(6)
        box.addView(row, rlp)

        // Messages
        val scroll = ScrollView(this)
        scroll.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) setChatFocusable(false)
            false
        }
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        val llp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        llp.topMargin = dp(6)
        box.addView(scroll, llp)
        chatScroll = scroll
        chatList = list

        val lp = WindowManager.LayoutParams(
            dp(330),
            dp(250),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.x = dp(8)
        lp.y = dp(24)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING

        chatParams = lp
        chatWindow = box
        try {
            manager.addView(box, lp)
        } catch (e: Exception) {
            chatWindow = null
            return
        }
        refreshButtons()
        startChat()
    }

    private fun closeChat() {
        chatGen++
        try {
            chatWindow?.let { wm?.removeView(it) }
        } catch (e: Exception) {
        }
        chatWindow = null
        chatParams = null
        chatList = null
        chatScroll = null
        chatInput = null
        chatStatus = null
        refreshButtons()
    }

    private fun setChatStatus(t: String) {
        chatStatus?.text = t
    }

    private fun startChat() {
        chatGen++
        val gen = chatGen
        setChatStatus("Connecting...")
        Thread {
            var token: String? = null
            try {
                if (chatId.isEmpty()) chatId = ChatClient.findLiveChatId(applicationContext)
                main.post { if (gen == chatGen) setChatStatus("Connected") }
                while (gen == chatGen) {
                    val page = ChatClient.fetchMessages(applicationContext, chatId, token)
                    token = page.nextToken
                    main.post { if (gen == chatGen) addMessages(page.msgs) }
                    var waited = 0L
                    while (gen == chatGen && waited < page.waitMs) {
                        Thread.sleep(250)
                        waited += 250
                    }
                }
            } catch (e: Exception) {
                if (broadcastId.isEmpty()) chatId = ""
                val msg = e.message ?: "Chat error"
                main.post { if (gen == chatGen) setChatStatus("$msg (tap to retry)") }
            }
        }.start()
    }

    private fun addMessages(list: List<ChatClient.Msg>) {
        val box = chatList ?: return
        for (m in list) {
            val t = TextView(this)
            t.textSize = 13f
            t.setTextColor(Color.parseColor("#EAEFF7"))
            t.setPadding(0, dp(3), 0, dp(3))
            val sb = SpannableStringBuilder()
            sb.append(m.author)
            if (m.author.isNotEmpty()) {
                sb.setSpan(
                    ForegroundColorSpan(Color.parseColor("#9D93F0")),
                    0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.setSpan(StyleSpan(Typeface.BOLD), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            sb.append("  ")
            sb.append(m.text)
            t.text = sb
            box.addView(t)
        }
        while (box.childCount > 100) box.removeViewAt(0)
        chatScroll?.post { chatScroll?.scrollTo(0, box.height) }
    }

    private fun sendChat() {
        val input = chatInput ?: return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        if (chatId.isEmpty()) {
            setChatStatus("Chat is not connected yet (tap to retry)")
            return
        }
        input.setText("")
        setChatFocusable(false)
        val id = chatId
        Thread {
            try {
                ChatClient.sendMessage(applicationContext, id, text)
                main.post { setChatStatus("Sent. It will show in a few seconds") }
            } catch (e: Exception) {
                val msg = e.message ?: "Could not send"
                main.post { setChatStatus(msg) }
            }
        }.start()
    }

    private fun setChatFocusable(on: Boolean) {
        val p = chatParams ?: return
        val w = chatWindow ?: return
        val manager = wm ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        p.flags = if (on) p.flags and flag.inv() else p.flags or flag
        try {
            manager.updateViewLayout(w, p)
        } catch (e: Exception) {
        }
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (on) {
            main.postDelayed({
                chatInput?.requestFocus()
                chatInput?.let { imm.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT) }
            }, 150)
        } else {
            chatInput?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
        }
    }

    // ---------- Stop and status ----------

    private fun stopSession(msg: String, alert: Boolean = true) {
        sessionGen++
        removeOverlay()
        try {
            stream?.let {
                if (it.isStreaming) it.stopStream()
                it.release()
            }
        } catch (e: Throwable) {
        }
        stream = null
        try {
            projection?.stop()
        } catch (e: Throwable) {
        }
        projection = null

        // End the live on YouTube too
        val bid = broadcastId
        if (bid.isNotEmpty()) {
            val app = applicationContext
            Thread { ChatClient.endBroadcast(app, bid) }.start()
        }
        broadcastId = ""
        ytLive = false
        liveUrl = ""
        note = ""

        screenMode = 0
        chatId = ""
        active = false
        getSharedPreferences("ff", MODE_PRIVATE).edit()
            .putBoolean("live", false)
            .putString("lastStop", msg)
            .apply()
        report(msg, false)
        if (alert) alertStopped(msg)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun report(text: String, isActive: Boolean) {
        lastStatus = text
        main.post { listener?.invoke(text, isActive) }
    }

    override fun onDestroy() {
        if (active) stopSession("The stream service was closed by Android", true)
        super.onDestroy()
    }

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        if (!active) return
        if (broadcastId.isNotEmpty()) {
            report("Connected. Waiting for YouTube to go live...", true)
            watchGoLive()
        } else {
            report("You are LIVE", true)
        }
    }

    override fun onConnectionFailed(reason: String) {
        val s = stream
        if (active && s != null && s.getStreamClient().reTry(3000, reason, null)) {
            report("Connection lost. Trying again...", true)
        } else {
            main.post { if (active) stopSession("Connection failed: $reason") }
        }
    }

    override fun onNewBitrate(bitrate: Long) {
        if (!active) return
        val base = if (broadcastId.isNotEmpty() && !ytLive) {
            "Connected. Waiting for YouTube to go live..."
        } else {
            "LIVE  |  ${bitrate / 1000} kbps"
        }
        report(if (note.isNotEmpty()) base + "\n" + note else base, true)
    }

    override fun onDisconnect() {}

    override fun onAuthError() {
        main.post { if (active) stopSession("Wrong stream key") }
    }

    override fun onAuthSuccess() {}
}

package com.ffstream.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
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

class StreamService : Service(), ConnectChecker {

    companion object {
        const val ACTION_START = "com.ffstream.app.START"
        const val ACTION_STOP = "com.ffstream.app.STOP"
        private const val CHANNEL_ID = "ffstream"
        private const val NOTIFY_ID = 1001

        @Volatile var active = false
        @Volatile var lastStatus = "Ready to go live"
        @Volatile var listener: ((String, Boolean) -> Unit)? = null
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

    private var wm: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var overlayPanel: LinearLayout? = null
    private var micBtn: TextView? = null
    private var gameBtn: TextView? = null
    private var pauseBtn: TextView? = null
    private var saverBtn: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> stopSession("Stream stopped")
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
        startForeground(
            NOTIFY_ID, n,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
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
        report("Connecting...", true)

        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data")
        val key = i.getStringExtra("key") ?: ""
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

        if (data == null) {
            stopSession("Screen permission was not given")
            return
        }

        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(code, data)
            projection = mp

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
            gs.startStream("rtmp://a.rtmp.youtube.com/live2/$key")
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
        t.setPadding(dp(10), dp(11), dp(10), dp(11))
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
            lp.y = dp(120)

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
        try {
            overlayRoot?.let { wm?.removeView(it) }
        } catch (e: Exception) {
        }
        overlayRoot = null
        overlayPanel = null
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
        applyAudio()
        refreshButtons()
    }

    private fun toggleGame() {
        gameOn = !gameOn
        applyAudio()
        refreshButtons()
    }

    private fun applyAudio() {
        val gs = stream ?: return
        val mp = projection ?: return
        val effMic = micOn && screenMode != 2
        val effGame = gameOn && screenMode != 2
        val key = "$effMic-$effGame"
        if (key == audioKey) return
        try {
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
        } catch (e: Exception) {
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

    // ---------- Stop and status ----------

    private fun stopSession(msg: String) {
        removeOverlay()
        try {
            stream?.let {
                if (it.isStreaming) it.stopStream()
                it.release()
            }
        } catch (e: Exception) {
        }
        stream = null
        try {
            projection?.stop()
        } catch (e: Exception) {
        }
        projection = null
        screenMode = 0
        active = false
        report(msg, false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun report(text: String, isActive: Boolean) {
        lastStatus = text
        main.post { listener?.invoke(text, isActive) }
    }

    override fun onDestroy() {
        if (active) stopSession("Stream stopped")
        super.onDestroy()
    }

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        if (active) report("You are LIVE", true)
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
        if (active) report("LIVE  |  ${bitrate / 1000} kbps", true)
    }

    override fun onDisconnect() {}

    override fun onAuthError() {
        main.post { if (active) stopSession("Wrong stream key") }
    }

    override fun onAuthSuccess() {}
}

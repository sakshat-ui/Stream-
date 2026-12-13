package com.ffstream.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.InternalAudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.MixAudioSource
import com.pedro.encoder.input.sources.video.NoVideoSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.library.generic.GenericStream

class StreamService : Service(), ConnectChecker {

    companion object {
        const val ACTION_START = "com.ffstream.app.START"
        const val ACTION_STOP = "com.ffstream.app.STOP"
        private const val CHANNEL_ID = "ffstream"
        private const val NOTIFY_ID = 1001

        @Volatile var active = false
        @Volatile var lastStatus = "Ready"
        @Volatile var listener: ((String, Boolean) -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> stopSession("Stream band ho gayi")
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
            .setContentText("Live stream chal rahi hai")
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
        report("Connect ho raha hai...", true)

        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data")
        val key = i.getStringExtra("key") ?: ""
        val w = i.getIntExtra("w", 1280)
        val h = i.getIntExtra("h", 720)
        val fps = i.getIntExtra("fps", 30)
        val bitrate = i.getIntExtra("bitrate", 3500000)
        val mode = i.getIntExtra("mode", 0)

        if (data == null) {
            stopSession("Screen permission nahi mili")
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
                stopSession("Encoder start nahi hua. Quality ya fps kam karo")
                return
            }
            gs.getGlInterface().setCameraOrientation(0)
            gs.startStream("rtmp://a.rtmp.youtube.com/live2/$key")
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

    private fun stopSession(msg: String) {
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
        if (active) stopSession("Stream band ho gayi")
        super.onDestroy()
    }

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        if (active) report("LIVE 🔴 chal rahi hai", true)
    }

    override fun onConnectionFailed(reason: String) {
        main.post { if (active) stopSession("Connect fail: $reason") }
    }

    override fun onNewBitrate(bitrate: Long) {
        if (active) report("LIVE 🔴 ${bitrate / 1000} kbps", true)
    }

    override fun onDisconnect() {}

    override fun onAuthError() {
        main.post { if (active) stopSession("Stream key galat hai") }
    }

    override fun onAuthSuccess() {}
}

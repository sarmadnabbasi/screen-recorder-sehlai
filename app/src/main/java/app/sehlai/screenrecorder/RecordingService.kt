package app.sehlai.screenrecorder

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import android.os.IBinder

/** Foreground service (type mediaProjection) that owns the active [Recorder]. */
class RecordingService : Service() {
    private var recorder: Recorder? = null
    private val main = Handler(Looper.getMainLooper())

    private fun toast(msg: String) = main.post {
        DebugLog.log("toast: $msg"); Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DebugLog.log("service onStartCommand action=${intent?.action}")
        if (intent?.action == ACTION_STOP) {
            stopRecording(); return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (data == null || recorder != null) return START_NOT_STICKY
        DebugLog.clear(); DebugLog.log("service start requested")
        val audio = AudioSource.valueOf(intent.getStringExtra(EXTRA_AUDIO) ?: AudioSource.NONE.name)

        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            DebugLog.log("foreground ok")
        } catch (e: Throwable) {
            DebugLog.error("startForeground", e); toast("Cannot start: ${e.message}"); stopSelf(); return START_NOT_STICKY
        }

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data)
        val m = resources.displayMetrics
        // Cap the long side at 1920 and align to 16 for broad encoder compatibility.
        val scale = minOf(1f, 1920f / maxOf(m.widthPixels, m.heightPixels))
        val w = ((m.widthPixels * scale).toInt() / 16) * 16
        val h = ((m.heightPixels * scale).toInt() / 16) * 16
        // Android 14+ requires a callback to be registered before creating the VirtualDisplay.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { DebugLog.log("projection onStop"); main.post { stopRecording() } }
        }, main)
        val r = Recorder(contentResolver, projection, audio, w, h, m.densityDpi) { msg -> toast(msg) }
        try {
            r.start(); recorder = r
        } catch (e: Throwable) {
            DebugLog.error("recorder start", e)
            projection.stop()
            toast("Recording failed: ${e.message ?: e.javaClass.simpleName}")
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun stopRecording() {
        recorder?.stop(); recorder = null
        toast("Recording saved to Movies/ScreenRecorderSehlAI")
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { recorder?.stop(); recorder = null; super.onDestroy() }

    private fun notification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Recording screen")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        const val ACTION_STOP = "app.sehlai.screenrecorder.STOP"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_AUDIO = "audio"
        private const val CHANNEL = "recording"

        fun start(ctx: Context, resultCode: Int, data: Intent, audio: AudioSource) {
            ctx.startForegroundService(Intent(ctx, RecordingService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_AUDIO, audio.name))
        }
    }
}

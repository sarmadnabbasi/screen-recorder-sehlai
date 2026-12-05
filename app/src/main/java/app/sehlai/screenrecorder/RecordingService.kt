package app.sehlai.screenrecorder

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Foreground service (type mediaProjection) that will own MediaProjection + MediaRecorder.
 * TODO: build notification, start projection, encode to local storage.
 */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

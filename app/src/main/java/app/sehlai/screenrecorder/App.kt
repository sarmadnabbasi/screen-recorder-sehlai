package app.sehlai.screenrecorder

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            DebugLog.error("CRASH in thread ${t.name}", e)
            prev?.uncaughtException(t, e)
        }
    }
}

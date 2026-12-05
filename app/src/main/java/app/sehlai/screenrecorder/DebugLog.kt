package app.sehlai.screenrecorder

import android.content.Context
import java.io.File

/** Tiny local-only log so failures can be read inside the app (no network, never leaves the device). */
object DebugLog {
    private var file: File? = null

    fun init(ctx: Context) { if (file == null) file = File(ctx.applicationContext.filesDir, "debug.log") }

    @Synchronized fun log(msg: String) {
        val f = file ?: return
        runCatching {
            if (f.length() > 20_000) f.delete()
            f.appendText("${java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())} $msg\n")
        }
    }

    fun error(msg: String, t: Throwable) = log("ERROR $msg: ${t.javaClass.simpleName}: ${t.message}\n" +
        t.stackTrace.take(6).joinToString("\n") { "    at $it" })

    @Synchronized fun read(): String = file?.takeIf { it.exists() }?.readText().orEmpty()
    @Synchronized fun clear() { file?.delete() }
}

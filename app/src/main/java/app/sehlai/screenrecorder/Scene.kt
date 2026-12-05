package app.sehlai.screenrecorder

/** Which audio goes into a recording. Video is always the full screen. */
enum class AudioSource { NONE, MIC, DEVICE, MIC_AND_DEVICE }

/** A saved recording setup. */
data class Scene(
    val id: Long,
    val name: String,
    val audio: AudioSource = AudioSource.MIC,
)

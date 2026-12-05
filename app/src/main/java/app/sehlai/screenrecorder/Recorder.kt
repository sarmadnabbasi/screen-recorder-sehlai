package app.sehlai.screenrecorder

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentValues
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.*
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/**
 * Records the full screen to a local MP4 in Movies/ScreenRecorderSehlAI.
 * Video: H.264 via MediaCodec surface. Audio (optional): AAC from mic and/or
 * device playback (AudioPlaybackCapture), mixed if both. Nothing leaves the device.
 */
class Recorder(
    private val resolver: ContentResolver,
    private val projection: MediaProjection,
    private val audio: AudioSource,
    private val width: Int,
    private val height: Int,
    private val dpi: Int,
    private val onError: (String) -> Unit = {},
) {
    private val lock = Object()
    private var muxer: MediaMuxer? = null
    private var pfd: android.os.ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var muxerStarted = false
    @Volatile private var running = false
    private var baseUs = 0L

    private lateinit var videoCodec: MediaCodec
    private var audioCodec: MediaCodec? = null
    private var display: VirtualDisplay? = null
    private var videoThread: Thread? = null
    private var audioThread: Thread? = null

    @Volatile private var firstFrame = false
    @Volatile private var audioOk = true
    private val wantsAudio get() = audio != AudioSource.NONE && audioOk

    fun start() {
        try { startInternal() } catch (e: Exception) {
            cleanupFailedStart(); throw e
        }
    }

    private fun cleanupFailedStart() {
        runCatching { display?.release() }
        runCatching { videoCodec.release() }
        runCatching { muxer?.release() }
        runCatching { pfd?.close() }
        uri?.let { runCatching { resolver.delete(it, null, null) } }
    }

    @SuppressLint("MissingPermission")
    private fun startInternal() {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ScreenRec_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecorderSehlAI")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
        pfd = resolver.openFileDescriptor(uri!!, "w")!!
        muxer = MediaMuxer(pfd!!.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        videoCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        videoCodec.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = videoCodec.createInputSurface()
        videoCodec.start()

        display = projection.createVirtualDisplay(
            "ScreenRecorderSehlAI", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
        )

        baseUs = System.nanoTime() / 1000
        running = true
        DebugLog.log("recorder started ${width}x$height audio=$audio")
        videoThread = Thread({
            try { drainVideo() } catch (e: Throwable) {
                DebugLog.error("video drain", e); onError("Video encoding failed: ${e.message}")
            }
        }, "video-drain").also { it.start() }
        if (wantsAudio) {
            audioThread = Thread({
                try { runAudio() } catch (e: Throwable) {
                    DebugLog.error("audio", e)
                    audioOk = false
                    onError("Audio capture failed (${e.message}); recording video only")
                    maybeStartMuxer()
                }
            }, "audio-capture").also { it.start() }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { videoCodec.signalEndOfInputStream() }
        videoThread?.join(3000)
        audioThread?.join(3000)
        display?.release()
        runCatching { videoCodec.stop() }; videoCodec.release()
        audioCodec?.let { runCatching { it.stop() }; it.release() }
        synchronized(lock) {
            if (muxerStarted) runCatching { muxer?.stop() }
            muxer?.release()
        }
        pfd?.close()
        uri?.let {
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(it, done, null, null)
        }
        projection.stop()
        DebugLog.log("recorder stopped cleanly")
    }

    private fun maybeStartMuxer() = synchronized(lock) {
        if (muxerStarted) return
        if (videoTrack < 0 || (wantsAudio && audioTrack < 0)) return
        muxer!!.start(); muxerStarted = true
        DebugLog.log("muxer started")
    }

    private fun write(track: Int, buf: java.nio.ByteBuffer, info: MediaCodec.BufferInfo) =
        synchronized(lock) { if (muxerStarted) muxer!!.writeSampleData(track, buf, info) }

    private fun drainVideo() {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val i = videoCodec.dequeueOutputBuffer(info, 10_000)
            when {
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(lock) { videoTrack = muxer!!.addTrack(videoCodec.outputFormat) }
                    maybeStartMuxer()
                }
                i >= 0 -> {
                    val buf = videoCodec.getOutputBuffer(i)!!
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (!firstFrame) { firstFrame = true; DebugLog.log("first video frame") }
                        info.presentationTimeUs = (info.presentationTimeUs - baseUs).coerceAtLeast(0)
                        write(videoTrack, buf, info)
                    }
                    videoCodec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runAudio() {
        val rate = 44100
        val ch = AudioFormat.CHANNEL_IN_STEREO
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate).setChannelMask(ch).build()
        val minBuf = AudioRecord.getMinBufferSize(rate, ch, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = minBuf * 2

        var mic: AudioRecord? = null
        var dev: AudioRecord? = null
        if (audio == AudioSource.MIC || audio == AudioSource.MIC_AND_DEVICE) {
            mic = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(fmt).setBufferSizeInBytes(bufSize).build()
        }
        if (audio == AudioSource.DEVICE || audio == AudioSource.MIC_AND_DEVICE) {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            dev = AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
                .setAudioFormat(fmt).setBufferSizeInBytes(bufSize).build()
        }

        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufSize)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        audioCodec = codec

        mic?.startRecording(); dev?.startRecording()
        val a = ShortArray(bufSize / 2)
        val b = ShortArray(bufSize / 2)
        val info = MediaCodec.BufferInfo()
        var eos = false

        fun drain() {
            while (true) {
                val o = codec.dequeueOutputBuffer(info, 0)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        synchronized(lock) { audioTrack = muxer!!.addTrack(codec.outputFormat) }
                        maybeStartMuxer()
                    }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            write(audioTrack, buf, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    else -> return
                }
            }
        }

        while (!eos) {
            val stopping = !running
            val n: Int
            if (mic != null && dev != null) {
                val nm = mic.read(a, 0, a.size); val nd = dev.read(b, 0, b.size)
                n = minOf(nm, nd).coerceAtLeast(0)
                for (k in 0 until n) a[k] = (a[k] + b[k]).coerceIn(-32768, 32767).toShort()
            } else {
                n = (mic ?: dev)!!.read(a, 0, a.size).coerceAtLeast(0)
            }
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                val inBuf = codec.getInputBuffer(idx)!!
                inBuf.clear()
                inBuf.asShortBuffer().put(a, 0, n)
                val pts = System.nanoTime() / 1000 - baseUs
                if (stopping) {
                    codec.queueInputBuffer(idx, 0, n * 2, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eos = true
                } else {
                    codec.queueInputBuffer(idx, 0, n * 2, pts, 0)
                }
            }
            drain()
        }
        mic?.stop(); mic?.release(); dev?.stop(); dev?.release()
    }
}

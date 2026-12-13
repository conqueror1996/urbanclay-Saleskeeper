package com.urbanclay.sales

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/** Records a short voice note (AAC, small file) for WhatsApp calls. */
class VoiceRecorder(private val ctx: Context) {
    private var recorder: MediaRecorder? = null
    var file: File? = null
        private set

    fun start() {
        val f = File(ctx.cacheDir, "note_${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else legacyRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioChannels(1)
        r.setAudioSamplingRate(16000)
        r.setAudioEncodingBitRate(32000)
        r.setMaxDuration(2 * 60 * 1000)
        r.setOutputFile(f.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        file = f
    }

    @Suppress("DEPRECATION")
    private fun legacyRecorder() = MediaRecorder()

    fun stop(): File? {
        try { recorder?.stop() } catch (_: RuntimeException) { file?.delete(); file = null }
        recorder?.release()
        recorder = null
        return file
    }
}

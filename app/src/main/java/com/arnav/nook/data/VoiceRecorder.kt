package com.arnav.nook.data

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Records voice notes as AAC (small and clear: about 240 KB a minute). The recording is written
 * to Nook's private scratch folder only while recording, then read into memory, encrypted, and
 * the scratch file deleted.
 */
class VoiceRecorder(private val context: Context, private val photos: PhotoStore) {

    class Result(val bytes: ByteArray, val durationMs: Long, val waveform: ByteArray)

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private val levels = ArrayList<Int>()
    private var sampler: Job? = null

    private val _elapsed = MutableStateFlow(0L)
    /** Milliseconds recorded so far, for the on-screen timer. */
    val elapsed: StateFlow<Long> = _elapsed

    private val _level = MutableStateFlow(0f)
    /** Current loudness 0..1, for the pulsing mic. */
    val level: StateFlow<Float> = _level

    val isRecording: Boolean get() = recorder != null

    /** Returns false if the microphone couldn't be started. */
    fun start(scope: CoroutineScope): Boolean {
        cancel()
        val out = photos.workFile("voice.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(32_000)
            r.setAudioSamplingRate(44_100)
            r.setAudioChannels(1)
            r.setMaxDuration(MAX_MS)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = out
            startedAt = System.currentTimeMillis()
            levels.clear()
            _elapsed.value = 0
            sampler = scope.launch(Dispatchers.Main) {
                while (isActive && recorder != null) {
                    val amp = try { recorder?.maxAmplitude ?: 0 } catch (e: Exception) { 0 }
                    levels.add(amp)
                    _level.value = (amp / 20_000f).coerceIn(0f, 1f)
                    _elapsed.value = System.currentTimeMillis() - startedAt
                    delay(80)
                }
            }
            true
        } catch (e: Exception) {
            try { r.release() } catch (_: Exception) {}
            out.delete()
            false
        }
    }

    /** Stops and returns the recording, or null if it was too short to be meant. */
    fun stop(): Result? {
        val r = recorder ?: return null
        val out = file
        val duration = System.currentTimeMillis() - startedAt
        sampler?.cancel()
        recorder = null
        file = null
        _level.value = 0f
        val ok = try {
            r.stop()
            true
        } catch (e: Exception) {
            false // stop() throws if nothing was recorded
        } finally {
            r.release()
        }
        val bytes = out?.takeIf { ok && it.exists() }?.readBytes()
        out?.delete()
        if (bytes == null || duration < MIN_MS) return null
        return Result(bytes, duration.coerceAtMost(MAX_MS.toLong()), waveform(levels))
    }

    fun cancel() {
        val r = recorder ?: return
        sampler?.cancel()
        recorder = null
        try { r.stop() } catch (_: Exception) {}
        r.release()
        file?.delete()
        file = null
        _level.value = 0f
    }

    companion object {
        const val MAX_MS = 5 * 60_000
        private const val MIN_MS = 700L
        private const val BARS = 48

        /** Squeezes the loudness samples into [BARS] bars, 0-255, scaled to the loudest moment. */
        fun waveform(samples: List<Int>): ByteArray {
            if (samples.isEmpty()) return ByteArray(BARS)
            val peak = (samples.maxOrNull() ?: 1).coerceAtLeast(1)
            return ByteArray(BARS) { i ->
                val from = i * samples.size / BARS
                val to = ((i + 1) * samples.size / BARS).coerceAtLeast(from + 1).coerceAtMost(samples.size)
                val avg = samples.subList(from, to).average()
                (kotlin.math.sqrt(avg / peak) * 255).toInt().coerceIn(8, 255).toByte()
            }
        }
    }
}

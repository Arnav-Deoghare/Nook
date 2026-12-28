package com.arnav.nook.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shrinks a video to at most 60 seconds and 720p (H.264, about 1.5 Mbit/s), or less when it
 * wouldn't fit what can be sent right now (see [ChatRepository.maxMediaBytes]). Processing happens on the phone; the result goes into memory and the
 * scratch file is deleted straight away.
 */
class VideoPrep(private val context: Context, private val photos: PhotoStore) {

    class Prepared(
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val thumb: ByteArray?,
        val poster: Bitmap?,
        val trimmed: Boolean,
    )

    class TooLargeException : Exception("Video too large even after compressing")

    /** Original length in ms, for the "trimmed to 60 s" notice before processing starts. */
    fun durationOf(uri: Uri): Long = retrieve(uri) {
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } ?: 0L

    @OptIn(UnstableApi::class)
    suspend fun prepare(uri: Uri, muted: Boolean = false, onProgress: (Int) -> Unit): Prepared {
        val original = durationOf(uri)
        val trimmed = original > MAX_MS
        val out = photos.workFile("video.mp4")
        out.delete()
        val quality = qualityFor(if (original > 0) minOf(original, MAX_MS) else MAX_MS, muted, ChatRepository.maxMediaBytes())
            ?: throw TooLargeException()
        try {
            withContext(Dispatchers.Main) { transform(uri, out.absolutePath, muted, quality, onProgress) }
            val bytes = withContext(Dispatchers.IO) { out.readBytes() }
            if (bytes.size > ChatRepository.maxMediaBytes()) throw TooLargeException()
            val info = retrieve(Uri.fromFile(out)) { r ->
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val frame = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (rot == 90 || rot == 270) Info(h, w, d, frame) else Info(w, h, d, frame)
            }
            val poster = info?.frame
            return Prepared(
                bytes = bytes,
                width = info?.width ?: 0,
                height = info?.height ?: 0,
                durationMs = info?.durationMs ?: minOf(original, MAX_MS),
                thumb = poster?.let { tinyJpeg(it) },
                poster = poster,
                trimmed = trimmed,
            )
        } finally {
            out.delete()
        }
    }

    private class Info(val width: Int, val height: Int, val durationMs: Long, val frame: Bitmap?)

    @OptIn(UnstableApi::class)
    private suspend fun transform(uri: Uri, outPath: String, muted: Boolean, quality: Quality, onProgress: (Int) -> Unit) =
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            val encoders = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(quality.bitrate).build())
                .build()
            lateinit var poll: Runnable
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoders)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        handler.removeCallbacks(poll)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        handler.removeCallbacks(poll)
                        if (cont.isActive) cont.resumeWith(Result.failure(exportException))
                    }
                })
                .build()
            val item = MediaItem.Builder()
                .setUri(uri)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(MAX_MS).build())
                .build()
            val edited = EditedMediaItem.Builder(item)
                .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(quality.height))))
                .setRemoveAudio(muted)
                .build()
            val holder = ProgressHolder()
            poll = Runnable {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                handler.postDelayed(poll, 250)
            }
            transformer.start(edited, outPath)
            handler.post(poll)
            cont.invokeOnCancellation {
                handler.post {
                    handler.removeCallbacks(poll)
                    transformer.cancel()
                }
            }
        }

    private fun <T> retrieve(uri: Uri, block: (MediaMetadataRetriever) -> T): T? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            block(r)
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    private fun tinyJpeg(frame: Bitmap): ByteArray {
        val scale = 24f / max(frame.width, frame.height)
        val small = Bitmap.createScaledBitmap(
            frame,
            (frame.width * scale).roundToInt().coerceAtLeast(1),
            (frame.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        return ByteArrayOutputStream().use { out ->
            small.compress(Bitmap.CompressFormat.JPEG, 40, out)
            small.recycle()
            out.toByteArray()
        }
    }

    companion object {
        const val MAX_MS = 60_000L
        private const val BITRATE = 1_500_000
        /** Below this a video isn't worth watching, so it's refused instead. */
        private const val MIN_BITRATE = 300_000
        private const val AUDIO_BITRATE = 135_000

        class Quality(val bitrate: Int, val height: Int)

        /** The best quality that keeps [durationMs] of video under [maxBytes], or null if it would be too poor. */
        fun qualityFor(durationMs: Long, muted: Boolean, maxBytes: Int): Quality? {
            // Encoders don't hit their target exactly, so aim a tenth lower.
            val total = maxBytes * 8L * 9 / 10 * 1000 / durationMs.coerceAtLeast(1)
            val video = minOf(total - if (muted) 0 else AUDIO_BITRATE, BITRATE.toLong()).toInt()
            return when {
                video >= 1_200_000 -> Quality(video, 720)
                video >= 600_000 -> Quality(video, 480)
                video >= MIN_BITRATE -> Quality(video, 360)
                else -> null
            }
        }
    }
}

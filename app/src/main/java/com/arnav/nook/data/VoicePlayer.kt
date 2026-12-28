package com.arnav.nook.data

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plays one voice note at a time, straight from decrypted bytes in memory (never a readable file).
 * Use from the main thread.
 */
class VoicePlayer(private val context: Context) {

    class State(val id: String? = null, val playing: Boolean = false, val positionMs: Long = 0, val durationMs: Long = 0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** How fast voice notes play: 1, 1.5 or 2. Stays as set until Nook closes. */
    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: ExoPlayer? = null
    private var ticker: Job? = null

    /** Plays [id], or pauses/resumes it if it is the current one. */
    @OptIn(UnstableApi::class)
    fun toggle(id: String, bytes: ByteArray) {
        val p = player
        if (p != null && _state.value.id == id) {
            if (p.isPlaying) p.pause() else {
                if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
                p.play()
            }
            return
        }
        stop()
        val factory = DataSource.Factory { ByteArrayDataSource(bytes) }
        val source = ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(Uri.parse("nook://voice/$id")))
        val exo = ExoPlayer.Builder(context).build()
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = publish()
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    exo.pause()
                    exo.seekTo(0)
                }
                publish()
            }
        })
        exo.setMediaSource(source)
        exo.setPlaybackSpeed(_speed.value)
        exo.prepare()
        exo.play()
        player = exo
        _state.value = State(id, true, 0, 0)
        ticker = scope.launch {
            while (isActive) {
                publish()
                delay(100)
            }
        }
    }

    /** 1x, 1.5x, 2x, and back to 1x. */
    fun nextSpeed() {
        _speed.value = when (_speed.value) {
            1f -> 1.5f
            1.5f -> 2f
            else -> 1f
        }
        player?.setPlaybackSpeed(_speed.value)
    }

    fun seek(id: String, fraction: Float) {
        val p = player ?: return
        if (_state.value.id != id || p.duration <= 0) return
        p.seekTo((p.duration * fraction.coerceIn(0f, 1f)).toLong())
        publish()
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        player?.release()
        player = null
        _state.value = State()
    }

    private fun publish() {
        val p = player ?: return
        _state.value = State(
            id = _state.value.id,
            playing = p.isPlaying,
            positionMs = p.currentPosition.coerceAtLeast(0),
            durationMs = p.duration.coerceAtLeast(0),
        )
    }
}

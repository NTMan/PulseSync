package com.example.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LocalPlaybackSnapshot(
    val trackTitle: String = "Obsidian Pulse (Ambient)",
    val artist: String = "PulseSync Audio Engine",
    val playing: Boolean = false,
    val volumePercent: Int = 70,
    val positionMs: Long = 0L,
    val durationMs: Long = 30000L,
    val trackIndex: Int = 0,
    val trackTitles: List<String> = emptyList(),
    val connected: Boolean = false
)

class MediaEngineController(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _snapshot = MutableStateFlow(
        LocalPlaybackSnapshot(
            volumePercent = readSystemVolumePercent(),
            trackTitles = BuiltInAudioCatalog.loadTracks(appContext).map { it.title }
        )
    )
    val snapshot: StateFlow<LocalPlaybackSnapshot> = _snapshot.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null

    fun connect() {
        if (controller != null || controllerFuture != null) return
        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, PulseMediaService::class.java)
        )
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                try {
                    val ctrl = future.get()
                    controller = ctrl
                    attachListener(ctrl)
                    syncFromController(ctrl)
                } catch (e: Exception) {
                    Log.w("MediaEngine", "Failed to connect MediaController: ${e.message}")
                    controllerFuture = null
                }
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    private fun attachListener(ctrl: MediaController) {
        ctrl.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncFromController(ctrl)
                if (isPlaying) startProgressTicker() else stopProgressTicker()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncFromController(ctrl)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncFromController(ctrl)
            }
        })
        if (ctrl.isPlaying) startProgressTicker()
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                controller?.let { syncFromController(it) }
                delay(1000L)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun syncFromController(ctrl: MediaController) {
        val currentItem = ctrl.currentMediaItem
        val metaTitle = currentItem?.mediaMetadata?.title?.toString()
            ?.takeIf { it.isNotBlank() } ?: "Obsidian Pulse (Ambient)"
        val metaArtist = currentItem?.mediaMetadata?.artist?.toString()
            ?.takeIf { it.isNotBlank() } ?: "PulseSync Audio Engine"
        val duration = ctrl.duration.takeIf { it > 0L } ?: 30000L
        val pos = ctrl.currentPosition.coerceIn(0L, duration)
        val titles = (0 until ctrl.mediaItemCount).mapNotNull { idx ->
            ctrl.getMediaItemAt(idx).mediaMetadata.title?.toString()
        }
        _snapshot.update {
            it.copy(
                trackTitle = metaTitle,
                artist = metaArtist,
                playing = ctrl.isPlaying,
                volumePercent = readSystemVolumePercent(),
                positionMs = pos,
                durationMs = duration,
                trackIndex = ctrl.currentMediaItemIndex.coerceAtLeast(0),
                trackTitles = titles.ifEmpty { it.trackTitles },
                connected = true
            )
        }
    }

    fun togglePlayPause() {
        val ctrl = controller
        if (ctrl != null) {
            if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
        } else {
            connect()
        }
    }

    fun play() {
        controller?.play() ?: connect()
    }

    fun pause() {
        controller?.pause()
    }

    fun next() {
        val ctrl = controller ?: return
        if (ctrl.hasNextMediaItem()) {
            ctrl.seekToNextMediaItem()
        } else if (ctrl.mediaItemCount > 0) {
            ctrl.seekToDefaultPosition(0)
        }
        ctrl.play()
    }

    fun previous() {
        val ctrl = controller ?: return
        if (ctrl.hasPreviousMediaItem()) {
            ctrl.seekToPreviousMediaItem()
        } else if (ctrl.mediaItemCount > 0) {
            ctrl.seekToDefaultPosition(ctrl.mediaItemCount - 1)
        }
        ctrl.play()
    }

    fun selectTrack(index: Int) {
        val ctrl = controller ?: return
        if (index in 0 until ctrl.mediaItemCount) {
            ctrl.seekToDefaultPosition(index)
            ctrl.play()
        }
    }

    fun addAndPlayLocalUri(uri: Uri) {
        val ctrl = controller ?: return
        val title = queryDisplayName(uri) ?: "Локальный трек"
        val newItem = MediaItem.Builder()
            .setMediaId(uri.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist("Локальный файл")
                    .build()
            )
            .build()
        ctrl.addMediaItem(newItem)
        val idx = ctrl.mediaItemCount - 1
        ctrl.seekToDefaultPosition(idx)
        ctrl.play()
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = ((clamped / 100f) * maxVol).toInt().coerceIn(0, maxVol)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        _snapshot.update { it.copy(volumePercent = clamped) }
    }

    fun dispatchExternalMediaKey(keyCode: Int) {
        val eventTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun readSystemVolumePercent(): Int {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((current * 100f) / maxVol).toInt().coerceIn(0, 100)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
                }
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        stopProgressTicker()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }
}

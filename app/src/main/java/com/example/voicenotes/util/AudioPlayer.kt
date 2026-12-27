package com.example.voicenotes.util

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class AudioPlayer internal constructor(
    private val context: Context,
    mainDispatcher: CoroutineDispatcher,
    private val ioDispatcher: CoroutineDispatcher,
    private val mediaPlayerFactory: () -> MediaPlayer,
    private val dataSourceBinder: (MediaPlayer, File) -> Unit
) {
    constructor(context: Context) : this(
        context, Dispatchers.Main.immediate, Dispatchers.IO, ::MediaPlayer,
        { player, file -> player.setDataSource(context, Uri.fromFile(file)) }
    )

    private var mediaPlayer: MediaPlayer? = null
    private var preparedPath: String? = null
    private var loadingPath: String? = null
    private var progressJob: Job? = null
    private var prepareJob: Job? = null
    private var loadToken = 0L
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val _playerState = MutableStateFlow(AudioPlayerState())
    val playerState: StateFlow<AudioPlayerState> = _playerState.asStateFlow()

    fun prepareFile(file: File) {
        val path = file.absolutePath
        if (preparedPath == path && mediaPlayer != null) {
            return
        }
        if (loadingPath == path && prepareJob?.isActive == true) return
        loadAsync(file, autoStart = false)
    }

    fun playFile(file: File) {
        val path = file.absolutePath
        if (loadingPath == path && prepareJob?.isActive == true) {
            _playerState.update { it.copy(playWhenReady = true) }
            return
        }
        val existing = mediaPlayer
        if (existing != null && preparedPath == path) {
            try {
                if (existing.duration > 0 && existing.currentPosition >= existing.duration) existing.seekTo(0)
                existing.start()
                _playerState.update { it.copy(isPlaying = true, duration = existing.duration.takeIf { d -> d > 0 } ?: it.duration, error = null) }
                startProgressTracker()
                return
            } catch (_: IllegalStateException) { /* reload below */ }
        }
        stop(resetDuration = true)
        loadAsync(file, autoStart = true)
    }

    /**
     * MediaPlayer.prepare() reads and parses the file, which can take long enough on big
     * recordings to stall the UI, so it runs on [ioDispatcher]. Only the finished player is
     * published on the main thread; a load that was superseded or cancelled releases its player.
     */
    private fun loadAsync(file: File, autoStart: Boolean) {
        val path = file.absolutePath
        val token = ++loadToken
        prepareJob?.cancel()
        releasePlayer()
        stopProgressTracker()
        loadingPath = path
        _playerState.value = AudioPlayerState(isPreparing = true, playWhenReady = autoStart)
        prepareJob = scope.launch {
            var created: MediaPlayer? = null
            try {
                withContext(ioDispatcher) { created = createPlayer(file) }
                val player = requireNotNull(created)
                if (token != loadToken) { runCatching { player.release() }; return@launch }
                releasePlayer()
                mediaPlayer = player; preparedPath = path; loadingPath = null
                val duration = player.duration.coerceAtLeast(0)
                if (_playerState.value.playWhenReady) {
                    player.start()
                    _playerState.value = AudioPlayerState(isPlaying = true, duration = duration)
                    startProgressTracker()
                } else {
                    _playerState.value = AudioPlayerState(duration = duration)
                }
            } catch (e: CancellationException) {
                if (mediaPlayer !== created) created?.let { runCatching { it.release() } }
                throw e
            } catch (e: Exception) {
                if (token != loadToken) return@launch
                loadingPath = null
                releasePlayer()
                val action = if (autoStart) "play" else "load"
                _playerState.value = AudioPlayerState(error = if (e is java.io.FileNotFoundException) AppError.AudioFileMissing else AppError.Unknown("Failed to $action audio"))
            }
        }
    }

    fun pause() {
        if (_playerState.value.isPreparing) {
            _playerState.update { it.copy(playWhenReady = false) }
            return
        }
        val player = mediaPlayer ?: return
        if (runCatching { player.isPlaying }.getOrDefault(false)) {
            if (runCatching { player.pause() }.isSuccess) {
                _playerState.update { it.copy(isPlaying = false, currentPosition = runCatching { player.currentPosition }.getOrDefault(it.currentPosition)) }
                stopProgressTracker()
            }
        }
    }

    fun resume() {
        val player = mediaPlayer ?: return
        if (!runCatching { player.isPlaying }.getOrDefault(true)) {
            if (runCatching { player.start() }.isSuccess) {
                _playerState.update { it.copy(isPlaying = true, error = null) }
                startProgressTracker()
            }
        }
    }

    fun stop(resetDuration: Boolean = false) {
        loadToken++; prepareJob?.cancel(); loadingPath = null
        val keptDuration = if (resetDuration) 0 else _playerState.value.duration
        releasePlayer(); stopProgressTracker()
        _playerState.value = AudioPlayerState(duration = keptDuration)
    }

    fun seekTo(position: Int) {
        val player = mediaPlayer ?: return
        val maxPos = _playerState.value.duration.coerceAtLeast(0)
        val clamped = if (maxPos > 0) position.coerceIn(0, maxPos) else position.coerceAtLeast(0)
        if (runCatching { player.seekTo(clamped) }.isSuccess) {
            _playerState.update { it.copy(currentPosition = clamped) }
        }
    }

    fun release() = stop(resetDuration = true)

    /**
     * The player is an app-wide singleton. A screen that is going away must not stop audio that a
     * newer screen already started for a different note, so it releases only its own file.
     */
    fun releaseIfOwnedBy(path: String?) {
        if (path != null && (preparedPath == path || loadingPath == path)) release()
    }

    private fun createPlayer(file: File): MediaPlayer {
        if (!file.isFile) throw java.io.FileNotFoundException()
        val player = mediaPlayerFactory()
        return try {
            dataSourceBinder(player, file)
            player.setOnCompletionListener { completed ->
                scope.launch {
                    if (mediaPlayer === completed) {
                        stopProgressTracker()
                        _playerState.update { it.copy(isPlaying = false, currentPosition = 0) }
                    }
                }
            }
            player.setOnErrorListener { failed, _, _ ->
                scope.launch {
                    if (mediaPlayer === failed) {
                        stopProgressTracker()
                        releasePlayer()
                        _playerState.value = AudioPlayerState(error = AppError.Unknown("Audio playback failed"))
                    }
                }
                true
            }
            player.prepare()
            player
        } catch (e: Exception) {
            runCatching { player.reset() }
            runCatching { player.release() }
            throw e
        }
    }

    private fun releasePlayer() {
        val player = mediaPlayer
        mediaPlayer = null; preparedPath = null
        if (player != null) {
            runCatching { player.reset() }
            runCatching { player.release() }
        }
    }

    private fun startProgressTracker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)) {
                _playerState.update { it.copy(currentPosition = runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)) }
                delay(100)
            }
        }
    }

    private fun stopProgressTracker() { progressJob?.cancel(); progressJob = null }
}

data class AudioPlayerState(
    val isPlaying: Boolean = false,
    val currentPosition: Int = 0,
    val duration: Int = 0,
    val error: AppError? = null,
    val isPreparing: Boolean = false,
    val playWhenReady: Boolean = false
)

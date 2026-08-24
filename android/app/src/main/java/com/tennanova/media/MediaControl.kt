package com.tennanova.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.roundToLong

enum class MediaPlayback(val wire: String) {
    PLAYING("playing"),
    PAUSED("paused"),
    BUFFERING("buffering"),
    STOPPED("stopped")
}

enum class MediaAction(val wire: String) {
    PLAY("play"),
    PAUSE("pause"),
    PREVIOUS("previous"),
    NEXT("next"),
    SEEK("seek");

    companion object {
        fun parse(raw: String): MediaAction? = entries.firstOrNull { it.wire == raw }
    }
}

data class MediaSnapshot(
    val sessionId: String,
    val pkg: String,
    val appLabel: String,
    val appIconHash: String?,
    val artworkHash: String?,
    val title: String?,
    val artist: String?,
    val album: String?,
    val playback: MediaPlayback,
    val positionMs: Long?,
    val durationMs: Long?,
    val speed: Double,
    val actions: List<MediaAction>
)

data class MediaCommandOutcome(val ok: Boolean, val error: String? = null)

/** Pure policy shared by the framework adapter and local unit tests. */
object MediaPolicy {
    fun preferredIndex(states: List<MediaPlayback>): Int? {
        if (states.isEmpty()) return null
        return states.indexOfFirst {
            it == MediaPlayback.PLAYING || it == MediaPlayback.BUFFERING
        }.takeIf { it >= 0 } ?: 0
    }

    fun playback(state: Int): MediaPlayback = when (state) {
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_FAST_FORWARDING,
        PlaybackState.STATE_REWINDING -> MediaPlayback.PLAYING
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> MediaPlayback.BUFFERING
        PlaybackState.STATE_PAUSED -> MediaPlayback.PAUSED
        else -> MediaPlayback.STOPPED
    }

    fun actions(flags: Long): List<MediaAction> = buildList {
        val toggle = flags and PlaybackState.ACTION_PLAY_PAUSE != 0L
        if (toggle || flags and PlaybackState.ACTION_PLAY != 0L) add(MediaAction.PLAY)
        if (toggle || flags and PlaybackState.ACTION_PAUSE != 0L) add(MediaAction.PAUSE)
        if (flags and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) add(MediaAction.PREVIOUS)
        if (flags and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) add(MediaAction.NEXT)
        if (flags and PlaybackState.ACTION_SEEK_TO != 0L) add(MediaAction.SEEK)
    }

    fun commandError(
        sessionMatches: Boolean,
        action: MediaAction?,
        allowed: List<MediaAction>,
        positionMs: Long?,
        durationMs: Long?
    ): String? {
        if (!sessionMatches) return "That media session is no longer active."
        action ?: return "That media command is not supported."
        if (action !in allowed) return "This player does not support ${action.label}."
        if (action == MediaAction.SEEK) {
            val duration = durationMs?.takeIf { it > 0 }
                ?: return "This item has no seekable timeline."
            if (positionMs == null || positionMs !in 0..duration) {
                return "That seek position is invalid."
            }
        }
        return null
    }

    private val MediaAction.label: String
        get() = when (this) {
            MediaAction.PLAY -> "play"
            MediaAction.PAUSE -> "pause"
            MediaAction.PREVIOUS -> "previous"
            MediaAction.NEXT -> "next"
            MediaAction.SEEK -> "seeking"
        }
}

/**
 * Adapts Android's active MediaSessions into one session-scoped wire snapshot.
 *
 * Every framework callback and command is serialized on the main looper. Socket callbacks
 * arrive on OkHttp threads, so posting commands here also prevents them racing a session
 * replacement while a stale button press is being checked.
 */
class MediaSessionBridge(
    private val context: Context,
    private val listenerComponent: ComponentName,
    private val cachePng: (ByteArray) -> String,
    private val appIconHash: (String) -> String?,
    private val publish: (MediaSnapshot?) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val tracked = LinkedHashMap<MediaSession.Token, Tracked>()
    private var priority: List<MediaSession.Token> = emptyList()
    private var selectedToken: MediaSession.Token? = null
    private var selectedId: String? = null
    private var peerReady = false
    private var started = false
    private var lastPublished: MediaSnapshot? = null
    private var publishedCleared = false
    private var cachedArtworkKey: String? = null
    private var cachedArtworkHash: String? = null
    private var cachedAppPackage: String? = null
    private var cachedAppIconHash: String? = null

    private data class Tracked(
        val controller: MediaController,
        val callback: MediaController.Callback
    )

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener {
        refresh(it.orEmpty())
    }

    fun start() {
        if (started) return
        started = true
        try {
            manager.addOnActiveSessionsChangedListener(
                sessionsChanged, listenerComponent, handler
            )
            refresh(manager.getActiveSessions(listenerComponent))
        } catch (error: SecurityException) {
            Log.w(TAG, "media sessions unavailable: ${error.message}")
            refresh(emptyList())
        }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { manager.removeOnActiveSessionsChangedListener(sessionsChanged) }
        tracked.values.forEach { tracked ->
            runCatching { tracked.controller.unregisterCallback(tracked.callback) }
        }
        tracked.clear()
        priority = emptyList()
        selectedToken = null
        selectedId = null
        peerReady = false
        lastPublished = null
        publishedCleared = false
        cachedArtworkKey = null
        cachedArtworkHash = null
        cachedAppPackage = null
        cachedAppIconHash = null
    }

    fun setPeerReady(ready: Boolean) {
        handler.post {
            if (peerReady == ready) return@post
            peerReady = ready
            lastPublished = null
            publishedCleared = false
            if (ready) publishCurrent(force = true)
        }
    }

    fun perform(
        sessionId: String,
        actionRaw: String,
        positionMs: Long?,
        completion: (MediaCommandOutcome) -> Unit
    ) {
        handler.post {
            completion(dispatch(sessionId, actionRaw, positionMs))
        }
    }

    private fun refreshFromSystem() {
        if (!started) return
        try {
            refresh(manager.getActiveSessions(listenerComponent))
        } catch (error: SecurityException) {
            Log.w(TAG, "lost media session access: ${error.message}")
            refresh(emptyList())
        }
    }

    private fun refresh(controllers: List<MediaController>) {
        if (!started) return
        val incoming = controllers.associateBy { it.sessionToken }
        val removed = tracked.keys.filter { it !in incoming }
        removed.forEach { token ->
            tracked.remove(token)?.let {
                runCatching { it.controller.unregisterCallback(it.callback) }
            }
        }

        controllers.forEach { controller ->
            val token = controller.sessionToken
            if (tracked[token] != null) return@forEach
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = refreshFromSystem()
                override fun onMetadataChanged(metadata: MediaMetadata?) = refreshFromSystem()
                override fun onSessionDestroyed() = refreshFromSystem()
            }
            runCatching { controller.registerCallback(callback, handler) }
                .onSuccess { tracked[token] = Tracked(controller, callback) }
                .onFailure { Log.w(TAG, "could not observe ${controller.packageName}: ${it.message}") }
        }

        priority = controllers.map { it.sessionToken }.filter { it in tracked }
        chooseSession()
        publishCurrent()
    }

    private fun chooseSession() {
        val controllers = priority.mapNotNull { tracked[it]?.controller }
        val index = MediaPolicy.preferredIndex(
            controllers.map { MediaPolicy.playback(it.playbackState?.state ?: PlaybackState.STATE_NONE) }
        )
        val token = index?.let { controllers[it].sessionToken }
        if (token == selectedToken) return
        selectedToken = token
        selectedId = token?.let { UUID.randomUUID().toString() }
        lastPublished = null
        publishedCleared = false
        cachedArtworkKey = null
        cachedArtworkHash = null
        cachedAppPackage = null
        cachedAppIconHash = null
    }

    private fun publishCurrent(force: Boolean = false) {
        if (!peerReady) return
        val snapshot = runCatching { snapshot() }
            .onFailure { Log.w(TAG, "could not read media session: ${it.message}") }
            .getOrNull()
        if (snapshot == null) {
            if (force || !publishedCleared) publish(null)
            publishedCleared = true
            lastPublished = null
            return
        }
        if (force || snapshot != lastPublished) publish(snapshot)
        lastPublished = snapshot
        publishedCleared = false
    }

    private fun snapshot(): MediaSnapshot? {
        val token = selectedToken ?: return null
        val sessionId = selectedId ?: return null
        val controller = tracked[token]?.controller ?: return null
        val metadata = runCatching { controller.metadata }.getOrNull()
        val state = runCatching { controller.playbackState }.getOrNull()
        val playback = MediaPolicy.playback(state?.state ?: PlaybackState.STATE_NONE)
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)
            ?.takeIf { it > 0 }
        val position = currentPosition(state, playback, duration)
        val pkg = controller.packageName.clean(255) ?: return null
        val label = runCatching {
            context.packageManager.getApplicationLabel(
                context.packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        }.getOrDefault(pkg).clean(200) ?: pkg
        val description = runCatching { metadata?.description }.getOrNull()
        val title = metadata.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: metadata.text(MediaMetadata.METADATA_KEY_TITLE)
            ?: description?.title?.toString().clean()
        val artist = metadata.text(MediaMetadata.METADATA_KEY_ARTIST)
            ?: description?.subtitle?.toString().clean()
        val album = metadata.text(MediaMetadata.METADATA_KEY_ALBUM)
        val artwork = description?.iconBitmap
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val iconHash = if (cachedAppPackage == pkg) cachedAppIconHash else {
            runCatching { appIconHash(pkg) }.getOrNull().also {
                cachedAppPackage = pkg
                cachedAppIconHash = it
            }
        }
        val artworkKey = artwork?.let {
            "${metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)}|$title|$artist|$album|" +
                "${it.generationId}|${it.width}x${it.height}"
        }
        val artHash = if (cachedArtworkKey == artworkKey) cachedArtworkHash else {
            artwork?.let(::artworkHash).also {
                cachedArtworkKey = artworkKey
                cachedArtworkHash = it
            }
        }

        return MediaSnapshot(
            sessionId = sessionId,
            pkg = pkg,
            appLabel = label,
            appIconHash = iconHash,
            artworkHash = artHash,
            title = title,
            artist = artist,
            album = album,
            playback = playback,
            positionMs = position,
            durationMs = duration,
            speed = state?.playbackSpeed?.toDouble()?.takeIf { it.isFinite() } ?: 0.0,
            actions = MediaPolicy.actions(state?.actions ?: 0)
        )
    }

    private fun dispatch(
        sessionId: String,
        actionRaw: String,
        positionMs: Long?
    ): MediaCommandOutcome {
        if (!peerReady) return MediaCommandOutcome(false, "The Mac is not connected.")
        val token = selectedToken
            ?: return MediaCommandOutcome(false, "Nothing is playing on the phone.")
        val controller = tracked[token]?.controller
            ?: return MediaCommandOutcome(false, "That media session is no longer available.")
        val action = MediaAction.parse(actionRaw)
        val allowed = MediaPolicy.actions(controller.playbackState?.actions ?: 0)
        val duration = controller.metadata
            ?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        MediaPolicy.commandError(sessionId == selectedId, action, allowed, positionMs, duration)
            ?.let { return MediaCommandOutcome(false, it) }

        return runCatching {
            when (action!!) {
                MediaAction.PLAY -> controller.transportControls.play()
                MediaAction.PAUSE -> controller.transportControls.pause()
                MediaAction.PREVIOUS -> controller.transportControls.skipToPrevious()
                MediaAction.NEXT -> controller.transportControls.skipToNext()
                MediaAction.SEEK -> {
                    controller.transportControls.seekTo(positionMs!!)
                }
            }
            MediaCommandOutcome(true)
        }.getOrElse {
            Log.w(TAG, "media command failed: ${it.message}")
            MediaCommandOutcome(false, "The phone could not control this player.")
        }
    }

    private fun currentPosition(
        state: PlaybackState?,
        playback: MediaPlayback,
        duration: Long?
    ): Long? {
        state ?: return null
        if (state.position < 0) return null
        var position = state.position.toDouble()
        if (playback == MediaPlayback.PLAYING && state.lastPositionUpdateTime > 0) {
            val elapsed = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime)
                .coerceAtLeast(0)
            position += elapsed * state.playbackSpeed
        }
        val whole = position.roundToLong().coerceAtLeast(0)
        return duration?.let { whole.coerceAtMost(it) } ?: whole
    }

    private fun artworkHash(bitmap: Bitmap): String? {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= 0) return null
        val scaled = if (largest > ARTWORK_PX) {
            val scale = ARTWORK_PX.toDouble() / largest
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToLong().toInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToLong().toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        return try {
            val png = ByteArrayOutputStream().use { output ->
                if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                output.toByteArray()
            }
            cachePng(png)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun MediaMetadata?.text(key: String): String? =
        this?.getText(key)?.toString().clean()

    private fun String?.clean(limit: Int = 500): String? = this
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.take(limit)

    companion object {
        private const val TAG = "TennaNovaMedia"
        private const val ARTWORK_PX = 512
    }
}

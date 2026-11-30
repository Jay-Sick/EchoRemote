package com.example.echoremote

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat

/**
 * Finds the media session for audio a phone is streaming to this device (A2DP sink)
 * and exposes its song info, playback state and transport controls.
 *
 * Two routes, both pointing at the same thing:
 *  1. Bind to the Bluetooth stack's AVRCP controller media service directly (no permission needed).
 *  2. If notification access is granted, also watch all active media sessions on the device.
 */
class MediaConnector(private val context: Context) {

    companion object {
        const val BT_PACKAGE = "com.android.bluetooth"
        private const val BT_BROWSER_SERVICE =
            "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService"
        private const val RETRY_MS = 5_000L
    }

    var controller by mutableStateOf<MediaController?>(null)
        private set
    var metadata by mutableStateOf<MediaMetadata?>(null)
        private set
    var playbackState by mutableStateOf<PlaybackState?>(null)
        private set
    var hasNotificationAccess by mutableStateOf(false)
        private set

    /** Where a scrub is heading (ms), or -1 when not scrubbing. */
    var scrubTarget by mutableStateOf(-1L)
        private set
    /** Short message shown under the progress bar while/after scrubbing. */
    var scrubStatus by mutableStateOf<String?>(null)
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, MediaListenerService::class.java)

    private var started = false
    private var browser: MediaBrowser? = null
    private var browserController: MediaController? = null
    private var sessionController: MediaController? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) {
            metadata = m
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            playbackState = state
        }

        override fun onSessionDestroyed() {
            if (controller === sessionController) sessionController = null
            if (controller === browserController) browserController = null
            updateController()
        }
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> onSessionsChanged(list) }

    private val retryBrowser = Runnable { if (started) connectBluetoothBrowser() }

    fun start() {
        if (started) return
        started = true

        hasNotificationAccess = NotificationManagerCompat
            .getEnabledListenerPackages(context)
            .contains(context.packageName)

        if (hasNotificationAccess) {
            try {
                sessionManager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent)
                onSessionsChanged(sessionManager.getActiveSessions(listenerComponent))
            } catch (e: SecurityException) {
                hasNotificationAccess = false
            }
        }
        connectBluetoothBrowser()
    }

    fun stop() {
        if (!started) return
        started = false
        cancelScrub()
        handler.removeCallbacks(retryBrowser)
        try {
            sessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Exception) {
        }
        browser?.disconnect()
        browser = null
        browserController = null
        sessionController = null
        updateController()
    }

    // ---- Transport controls ----

    val isPlaying: Boolean
        get() = playbackState?.state == PlaybackState.STATE_PLAYING ||
            playbackState?.state == PlaybackState.STATE_BUFFERING

    fun playPause() {
        cancelScrub()
        val c = controller ?: return
        if (isPlaying) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() {
        cancelScrub()
        controller?.transportControls?.skipToNext()
    }

    fun previous() {
        cancelScrub()
        controller?.transportControls?.skipToPrevious()
    }

    /** Best-guess current song position, moving forward while playing. */
    fun currentPosition(): Long {
        val state = playbackState ?: return 0L
        if (state.position < 0) return 0L
        if (state.state != PlaybackState.STATE_PLAYING) return state.position
        val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        return state.position + (elapsed * state.playbackSpeed).toLong()
    }

    // ---- Scrubbing ----
    // Bluetooth (AVRCP) has no "jump to time" command, so this holds fast-forward or rewind
    // and watches the reported position until it reaches the target, then lets go.

    private var scrubTick: Runnable? = null
    private val clearStatus = Runnable { scrubStatus = null }

    fun scrubTo(targetMs: Long) {
        val c = controller ?: return
        cancelScrub()
        handler.removeCallbacks(clearStatus)

        val start = currentPosition()
        if (kotlin.math.abs(targetMs - start) < 3_000) return // already close enough

        val forward = targetMs > start
        val wasPlaying = isPlaying
        val startedAt = SystemClock.elapsedRealtime()
        var lastProgressAt = startedAt
        var lastPos = start

        scrubTarget = targetMs
        scrubStatus = if (forward) "Fast-forwarding…" else "Rewinding…"

        fun press() {
            if (forward) c.transportControls.fastForward() else c.transportControls.rewind()
        }

        val tick = object : Runnable {
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                val pos = currentPosition()
                val reached = if (forward) pos >= targetMs - 1_500 else pos <= targetMs + 1_500
                val moved = if (forward) pos > lastPos + 2_500 else pos < lastPos - 1_000
                if (moved) {
                    lastProgressAt = now
                    lastPos = pos
                }
                when {
                    reached -> finishScrub(c, wasPlaying, null)
                    now - startedAt > 45_000 -> finishScrub(c, wasPlaying, "Stopped: took too long")
                    now - lastProgressAt > 5_000 ->
                        finishScrub(c, wasPlaying, "Your phone/app ignored fast-forward over Bluetooth")
                    else -> {
                        press()
                        handler.postDelayed(this, 400)
                    }
                }
            }
        }
        scrubTick = tick
        press()
        handler.postDelayed(tick, 400)
    }

    private fun finishScrub(c: MediaController, resumePlaying: Boolean, message: String?) {
        scrubTick?.let { handler.removeCallbacks(it) }
        scrubTick = null
        val code = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
        // Release the held key, then go back to normal playback.
        c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_REWIND))
        if (resumePlaying) c.transportControls.play() else c.transportControls.pause()
        scrubTarget = -1L
        scrubStatus = message
        if (message != null) handler.postDelayed(clearStatus, 5_000)
    }

    private fun cancelScrub() {
        val c = controller
        if (scrubTick != null && c != null) finishScrub(c, isPlaying, null)
        scrubTick?.let { handler.removeCallbacks(it) }
        scrubTick = null
        scrubTarget = -1L
    }

    // ---- Internals ----

    private fun onSessionsChanged(list: List<MediaController>?) {
        val sessions = list.orEmpty()
        sessionController =
            sessions.firstOrNull { it.packageName == BT_PACKAGE }
                ?: sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: sessions.firstOrNull()
        updateController()
    }

    private fun connectBluetoothBrowser() {
        if (browser != null) return
        val component = ComponentName(BT_PACKAGE, BT_BROWSER_SERVICE)
        val b = MediaBrowser(context, component, object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                val token = browser?.sessionToken ?: return
                browserController = MediaController(context, token)
                updateController()
            }

            override fun onConnectionSuspended() {
                browserController = null
                browser = null
                updateController()
                scheduleRetry()
            }

            override fun onConnectionFailed() {
                browser = null
                scheduleRetry()
            }
        }, null)
        browser = b
        try {
            b.connect()
        } catch (e: Exception) {
            browser = null
            scheduleRetry()
        }
    }

    private fun scheduleRetry() {
        handler.removeCallbacks(retryBrowser)
        if (started) handler.postDelayed(retryBrowser, RETRY_MS)
    }

    private fun updateController() {
        val next = sessionController ?: browserController
        val current = controller
        if (next != null && current != null && next.sessionToken == current.sessionToken) return
        current?.unregisterCallback(controllerCallback)
        controller = next
        metadata = next?.metadata
        playbackState = next?.playbackState
        next?.registerCallback(controllerCallback, handler)
    }
}

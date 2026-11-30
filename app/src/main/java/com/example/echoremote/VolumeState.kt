package com.example.echoremote

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/** The Echo's own speaker volume (the media stream that Bluetooth audio plays through). */
class VolumeState(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val stream = AudioManager.STREAM_MUSIC

    val max: Int = audio.getStreamMaxVolume(stream)
    var level by mutableIntStateOf(audio.getStreamVolume(stream))
        private set

    private var registered = false

    // Keeps the on-screen level in sync when volume changes elsewhere
    // (hardware buttons, or the phone via Bluetooth absolute volume).
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            refresh()
        }
    }

    fun start() {
        if (!registered) {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                ContextCompat.RECEIVER_EXPORTED
            )
            registered = true
        }
        refresh()
    }

    fun stop() {
        if (registered) {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
            registered = false
        }
    }

    fun up() {
        audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
        refresh()
    }

    fun down() {
        audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
        refresh()
    }

    fun set(value: Int) {
        audio.setStreamVolume(stream, value.coerceIn(0, max), 0)
        refresh()
    }

    private fun refresh() {
        level = audio.getStreamVolume(stream)
    }
}

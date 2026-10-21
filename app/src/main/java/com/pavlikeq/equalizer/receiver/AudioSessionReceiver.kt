package com.pavlikeq.equalizer.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.util.Log
import com.pavlikeq.equalizer.interception.AudioSessionTracker

/**
 * BroadcastReceiver listening for standard Android AudioEffect session announcements.
 *
 * Compliant media players (such as Spotify, Deezer, and others supporting system equalizers)
 * emit `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` when playback starts and
 * `ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION` when playback stops or the player is released.
 */
class AudioSessionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "AudioSessionReceiver"
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return

        val action = intent.action ?: return
        val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
        val packageName = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)

        // Session ID must be valid and positive (session 0 is global mix, not a specific track)
        if (sessionId <= 0) {
            Log.d(TAG, "Ignoring broadcast with invalid or global session ID: $sessionId (action=$action)")
            return
        }

        val tracker = AudioSessionTracker.getInstance(context)

        when (action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i(TAG, "Received OPEN_AUDIO_EFFECT_CONTROL_SESSION: ID=$sessionId, package=$packageName")
                tracker.onBroadcastSessionOpened(sessionId, packageName)
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i(TAG, "Received CLOSE_AUDIO_EFFECT_CONTROL_SESSION: ID=$sessionId, package=$packageName")
                tracker.onBroadcastSessionClosed(sessionId, packageName)
            }
            else -> {
                Log.d(TAG, "Unhandled action in AudioSessionReceiver: $action")
            }
        }
    }
}

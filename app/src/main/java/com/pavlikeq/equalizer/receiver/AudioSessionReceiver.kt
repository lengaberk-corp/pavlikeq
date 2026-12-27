package com.pavlikeq.equalizer.receiver

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pavlikeq.equalizer.PavlikEqApp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.service.EqualizerService

/**
 * BroadcastReceiver listening for standard Android AudioEffect session announcements.
 *
 * Compliant media players (such as Spotify, Deezer, and others supporting system equalizers)
 * emit `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` when playback starts and
 * `ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION` when playback stops or the player is released.
 *
 * On Android 8+/12+, background starts of foreground services may be blocked by the OS.
 * When `EqualizerService` is not running and a session opens, this receiver attempts a safe
 * [EqualizerService.startIfAllowed] launch and falls back gracefully to a gentle notification
 * (when permitted) instead of throwing `ForegroundServiceStartNotAllowedException`.
 */
class AudioSessionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "AudioSessionReceiver"
        private const val NOTIFICATION_WAKE_ID = 1002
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

                if (EqualizerService.running.value == null) {
                    val eqEnabled = (context.applicationContext as? PavlikEqApp)
                        ?.settings?.config?.value?.enabled ?: true
                    if (eqEnabled) {
                        val started = EqualizerService.startIfAllowed(context)
                        if (!started) {
                            Log.w(TAG, "Background launch of EqualizerService blocked by platform; notifying user")
                            postLaunchPromptIfAllowed(context, packageName)
                        }
                    }
                }
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i(TAG, "Received CLOSE_AUDIO_EFFECT_CONTROL_SESSION: ID=$sessionId, package=$packageName")
                tracker.onBroadcastSessionClosed(sessionId, packageName)
                // Never start the service merely to process a session close.
            }
            else -> {
                Log.d(TAG, "Unhandled action in AudioSessionReceiver: $action")
            }
        }
    }

    private fun postLaunchPromptIfAllowed(context: Context, packageName: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_WAKE_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (!packageName.isNullOrBlank()) {
            "Audio session detected from $packageName. Tap to start PavlikEQ."
        } else {
            "Audio playback detected. Tap to start PavlikEQ."
        }
        val notification = NotificationCompat.Builder(context, PavlikEqApp.CHANNEL_ID)
            .setContentTitle("PavlikEQ paused")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_WAKE_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to post launch prompt notification", e)
        }
    }
}

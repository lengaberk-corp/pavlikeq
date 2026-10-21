package com.pavlikeq.equalizer.interception

/**
 * Represents an intercepted or broadcast audio playback session.
 *
 * @property sessionId The unique Android audio session ID (e.g. from AudioTrack, MediaPlayer, or ExoPlayer).
 * @property packageName The package name of the media player application owning the session, if resolved.
 * @property uid The client application UID associated with this session, if known.
 * @property sampleRate The audio sample rate in Hz (default 44100).
 * @property isCompliant True if received via standard Android equalizer broadcast
 *                       (e.g., Spotify, Deezer emitting OPEN_AUDIO_EFFECT_CONTROL_SESSION),
 *                       false if intercepted via dumpsys / AudioFlinger tracking (e.g. YouTube, Yandex Music).
 * @property timestamp Time in milliseconds when this session was detected or last updated.
 */
data class AudioSession(
    val sessionId: Int,
    val packageName: String?,
    val uid: Int?,
    val sampleRate: Int = 44100,
    val isCompliant: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

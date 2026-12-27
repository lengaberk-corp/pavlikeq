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
 * @property usage Audio usage classification when available (e.g., `USAGE_MEDIA`, `USAGE_GAME`, `USAGE_VOICE_COMMUNICATION`).
 * @property flags Output/track flags when available (e.g., `DIRECT`, `OFFLOAD`, `MMAP`, `FAST`).
 */
data class AudioSession(
    val sessionId: Int,
    val packageName: String?,
    val uid: Int?,
    val sampleRate: Int = 44100,
    val isCompliant: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val usage: String? = null,
    val flags: Set<String> = emptySet()
) {
    /**
     * True when the session carries a flag associated with bypassing or failing
     * to attach standard AudioFlinger DynamicsProcessing effects.
     */
    val hasBypassRiskFlag: Boolean
        get() = FLAG_OFFLOAD in flags || FLAG_DIRECT in flags || FLAG_MMAP in flags

    companion object {
        const val FLAG_DIRECT = "DIRECT"
        const val FLAG_OFFLOAD = "OFFLOAD"
        const val FLAG_MMAP = "MMAP"
        const val FLAG_FAST = "FAST"

        const val USAGE_MEDIA = "USAGE_MEDIA"
        const val USAGE_GAME = "USAGE_GAME"
        const val USAGE_VOICE_COMMUNICATION = "USAGE_VOICE_COMMUNICATION"
        const val USAGE_ALARM = "USAGE_ALARM"
        const val USAGE_NOTIFICATION = "USAGE_NOTIFICATION"
    }
}

package com.pavlikeq.equalizer.interception

/**
 * Pure Kotlin state machine managing broadcast and dumpsys-discovered audio sessions.
 *
 * Designed for deterministic testing with an injectable monotonic clock:
 * - Broadcast sessions are kept alive while confirmed active or present in AudioFlinger,
 *   and never arbitrarily expire after 15 minutes during active playback or when dumpsys
 *   is unavailable.
 * - Dump sessions use true hysteresis (consecutive misses + elapsed TTL) to prevent
 *   flapping between a specific session ID and fallback session 0 during buffering/pauses.
 */
class SessionRegistry(
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val dumpSessionTtlMs: Long = DUMP_SESSION_TTL_MS,
    private val dumpMissThreshold: Int = DUMP_MISS_THRESHOLD,
    private val dumpUnavailableTtlMs: Long = DUMP_UNAVAILABLE_TTL_MS,
    private val broadcastMissingFromFlingerTtlMs: Long = BROADCAST_MISSING_FROM_FLINGER_TTL_MS,
    private val broadcastNeverSeenTtlMs: Long = BROADCAST_NEVER_SEEN_TTL_MS
) {
    companion object {
        const val DUMP_SESSION_TTL_MS = 6_000L
        const val DUMP_MISS_THRESHOLD = 3
        const val DUMP_UNAVAILABLE_TTL_MS = 10_000L
        const val BROADCAST_MISSING_FROM_FLINGER_TTL_MS = 60_000L
        const val BROADCAST_NEVER_SEEN_TTL_MS = 15 * 60_000L
    }

    private data class BroadcastEntry(
        var session: AudioSession,
        var lastConfirmedMs: Long,
        var seenInDump: Boolean = false,
        var missingFromFlingerSinceMs: Long? = null
    )

    private data class DumpEntry(
        var session: AudioSession,
        var lastSeenActiveMs: Long,
        var consecutiveMisses: Int = 0
    )

    private val broadcastEntries = LinkedHashMap<Int, BroadcastEntry>()
    private val dumpEntries = LinkedHashMap<Int, DumpEntry>()

    @Synchronized
    fun onBroadcastOpened(sessionId: Int, packageName: String?): List<AudioSession> {
        if (sessionId <= 0) return mergeLocked()
        val now = clockMs()
        val existing = broadcastEntries[sessionId]
        val session = AudioSession(
            sessionId = sessionId,
            packageName = packageName ?: existing?.session?.packageName,
            uid = existing?.session?.uid,
            sampleRate = existing?.session?.sampleRate ?: 44100,
            isCompliant = true,
            timestamp = now
        )
        broadcastEntries[sessionId] = BroadcastEntry(
            session = session,
            lastConfirmedMs = now,
            seenInDump = existing?.seenInDump ?: false,
            missingFromFlingerSinceMs = null
        )
        return mergeLocked()
    }

    @Synchronized
    fun onBroadcastClosed(sessionId: Int): List<AudioSession> {
        if (sessionId <= 0) return mergeLocked()
        broadcastEntries.remove(sessionId)
        return mergeLocked()
    }

    /**
     * Updates tracked sessions using the latest dumpsys observation.
     *
     * @param dumpAvailable `true` when dumpsys executed and returned parseable output
     *                      (even if zero tracks are active); `false` when dumpsys failed or lacked permission.
     * @param activeDumpSessions Active playback sessions parsed from output threads.
     * @param allKnownDumpSessionIds All session IDs seen in output threads (active + paused/stopped).
     */
    @Synchronized
    fun onDumpObserved(
        dumpAvailable: Boolean,
        activeDumpSessions: List<AudioSession>,
        allKnownDumpSessionIds: Set<Int> = activeDumpSessions.mapTo(HashSet()) { it.sessionId }
    ): List<AudioSession> {
        val now = clockMs()

        if (dumpAvailable) {
            val activeIds = HashSet<Int>(activeDumpSessions.size * 2 + 1)

            for (session in activeDumpSessions) {
                if (session.sessionId <= 0) continue
                activeIds.add(session.sessionId)
                val updated = session.copy(timestamp = now)
                dumpEntries[session.sessionId] = DumpEntry(
                    session = updated,
                    lastSeenActiveMs = now,
                    consecutiveMisses = 0
                )
            }

            // Hysteresis for dump sessions: remove only after consecutive misses AND TTL expired
            val dumpIt = dumpEntries.entries.iterator()
            while (dumpIt.hasNext()) {
                val (id, entry) = dumpIt.next()
                if (id in activeIds) continue
                entry.consecutiveMisses += 1
                val elapsed = now - entry.lastSeenActiveMs
                if (entry.consecutiveMisses >= dumpMissThreshold && elapsed >= dumpSessionTtlMs) {
                    dumpIt.remove()
                }
            }

            // Keep broadcast sessions alive whenever observed active OR still present (paused) in AudioFlinger.
            // Clean up only if completely absent from AudioFlinger for the grace window.
            val broadcastIt = broadcastEntries.entries.iterator()
            while (broadcastIt.hasNext()) {
                val (id, entry) = broadcastIt.next()
                val inActive = id in activeIds
                val inKnown = id in allKnownDumpSessionIds
                if (inActive || inKnown) {
                    entry.seenInDump = true
                    entry.lastConfirmedMs = now
                    entry.missingFromFlingerSinceMs = null
                    entry.session = entry.session.copy(timestamp = now)
                } else {
                    val missingSince = entry.missingFromFlingerSinceMs ?: now.also {
                        entry.missingFromFlingerSinceMs = it
                    }
                    val missingDuration = now - missingSince
                    val ttl = if (entry.seenInDump) {
                        broadcastMissingFromFlingerTtlMs
                    } else {
                        broadcastNeverSeenTtlMs
                    }
                    if (missingDuration >= ttl) {
                        broadcastIt.remove()
                    }
                }
            }
        } else {
            // Dumpsys unavailable (e.g. no Shizuku or permission revoked):
            // Age out stale dump sessions conservatively; keep broadcast sessions until explicit CLOSE.
            val dumpIt = dumpEntries.entries.iterator()
            while (dumpIt.hasNext()) {
                val entry = dumpIt.next().value
                entry.consecutiveMisses += 1
                val elapsed = now - entry.lastSeenActiveMs
                if (elapsed >= dumpUnavailableTtlMs) {
                    dumpIt.remove()
                }
            }
        }

        return mergeLocked()
    }

    @Synchronized
    fun hasActiveSessions(): Boolean = broadcastEntries.isNotEmpty() || dumpEntries.isNotEmpty()

    @Synchronized
    fun hasActiveDumpSessions(): Boolean = dumpEntries.isNotEmpty()

    @Synchronized
    fun hasActiveBroadcastSessions(): Boolean = broadcastEntries.isNotEmpty()

    @Synchronized
    fun currentSessions(): List<AudioSession> = mergeLocked()

    @Synchronized
    fun clear() {
        broadcastEntries.clear()
        dumpEntries.clear()
    }

    private fun mergeLocked(): List<AudioSession> {
        val merged = LinkedHashMap<Int, AudioSession>()

        // Compliant broadcast sessions take precedence; enrich with dump metadata if present.
        for ((id, entry) in broadcastEntries) {
            val dumpInfo = dumpEntries[id]?.session
            val enriched = if (dumpInfo != null) {
                entry.session.copy(
                    sampleRate = dumpInfo.sampleRate,
                    uid = entry.session.uid ?: dumpInfo.uid,
                    packageName = entry.session.packageName ?: dumpInfo.packageName
                )
            } else {
                entry.session
            }
            merged[id] = enriched
        }

        for ((id, entry) in dumpEntries) {
            if (!merged.containsKey(id)) {
                merged[id] = entry.session
            }
        }

        return merged.values.toList()
    }
}

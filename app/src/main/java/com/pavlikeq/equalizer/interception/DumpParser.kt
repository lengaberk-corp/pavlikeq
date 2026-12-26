package com.pavlikeq.equalizer.interception

import android.util.Log

/**
 * Robust parser for `dumpsys media.audio_flinger` output.
 *
 * Extracts currently active playback tracks, session IDs, client UIDs, and sample rates.
 * Supports format variations across Android 11, 12, 13 (including Honor MagicOS / Huawei EMUI),
 * and Android 14+.
 */
object DumpParser {

    private const val TAG = "DumpParser"

    // Active playback states across various Android versions
    private val ACTIVE_STATE_CHARACTERS = setOf('p', 'P', 'a', 'A')
    private val ACTIVE_STATE_WORDS = setOf("active", "playing", "resuming", "yes", "true", "p", "a")
    private val INACTIVE_STATE_WORDS = setOf("stopped", "paused", "idle", "no", "false", "s", "i")

    // Key-value regex patterns for semi-structured / key-value dumpsys lines
    private val SESSION_KV_REGEX = Regex("""(?i)\b(?:session(?:id)?|sess)\s*[:=]\s*(\d+)\b""")
    private val CLIENT_KV_REGEX = Regex("""(?i)\b(?:client|uid|clientuid|client_uid)\s*[:=]\s*(\d+)\b""")
    private val SAMPLE_RATE_KV_REGEX = Regex("""(?i)\b(?:srate|sample[ _]?rate)\s*[:=]\s*(\d{4,6})\b""")
    private val STATE_KV_REGEX = Regex("""(?i)\b(?:state|status|active)\s*[:=]\s*([a-zA-Z0-9_-]+)\b""")

    // General sample rate pattern (e.g., 44100, 48000, 96000, 192000)
    private val SAMPLE_RATE_STANDALONE_REGEX = Regex("""\b(8000|11025|16000|22050|32000|44100|48000|88200|96000|176400|192000|384000)\b""")

    // Precompiled structural regexes to avoid recompilation on every poll cycle / line
    private val THREAD_START_REGEX = Regex("""(?i)^(?:Output|Input|Playback|Record|Mixer|DirectOutput|Offload|Spatializer|HwMixer)?\s*thread\s+0x[0-9a-fA-F]+.*""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val CHN_MASK_REGEX = Regex("""(?i)Chn\s+mask""")
    private val SESSION_LOOSE_REGEX = Regex("""\b(?:session|sess)\s*[:=]?\s*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val UID_LOOSE_REGEX = Regex("""\b(?:client|uid)\s*[:=]?\s*(\d+)\b""", RegexOption.IGNORE_CASE)

    /**
     * Parsed AudioFlinger snapshot containing both active playback sessions and
     * all session IDs observed in output threads (including paused/stopped tracks).
     */
    data class ParsedDump(
        val activeSessions: List<AudioSession>,
        val knownOutputSessionIds: Set<Int>
    )

    /**
     * Parses `dumpsys media.audio_flinger` into active playback sessions and all known output session IDs.
     */
    @JvmStatic
    @JvmOverloads
    fun parseAudioFlingerState(
        dumpText: String,
        packageResolver: ((uid: Int) -> String?)? = null
    ): ParsedDump {
        if (dumpText.isBlank()) return ParsedDump(emptyList(), emptySet())

        val activeSessionsMap = LinkedHashMap<Int, AudioSession>()
        val knownOutputIds = HashSet<Int>()

        try {
            val lines = dumpText.lines()
            val threadSections = splitIntoThreadSections(lines)

            for (section in threadSections) {
                if (isRecordOrInputThread(section.header)) continue

                collectKnownSessionIds(section.lines, knownOutputIds)
                val sessionsFromThread = parseThreadTracks(section.lines, packageResolver)
                for (session in sessionsFromThread) {
                    knownOutputIds.add(session.sessionId)
                    val existing = activeSessionsMap[session.sessionId]
                    if (existing == null || (existing.uid == null && session.uid != null)) {
                        activeSessionsMap[session.sessionId] = session
                    }
                }
            }

            if (threadSections.isEmpty()) {
                collectKnownSessionIds(lines, knownOutputIds)
                val fallbackSessions = parseDirectFallback(lines, packageResolver)
                for (session in fallbackSessions) {
                    knownOutputIds.add(session.sessionId)
                    activeSessionsMap.putIfAbsent(session.sessionId, session)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing dumpsys media.audio_flinger", e)
        }

        return ParsedDump(activeSessionsMap.values.toList(), knownOutputIds)
    }

    /**
     * Parses the output of `dumpsys media.audio_flinger` and extracts active audio playback sessions.
     *
     * @param dumpText Raw text dump from `dumpsys media.audio_flinger`.
     * @param packageResolver Optional resolver function to map client UID to package name.
     * @return List of active [AudioSession] objects discovered in the dump.
     */
    @JvmStatic
    @JvmOverloads
    fun parseAudioFlingerDump(
        dumpText: String,
        packageResolver: ((uid: Int) -> String?)? = null
    ): List<AudioSession> = parseAudioFlingerState(dumpText, packageResolver).activeSessions

    private fun collectKnownSessionIds(lines: List<String>, outIds: MutableSet<Int>) {
        var inTracksBlock = false
        var tableHeader: TableHeader? = null
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            SESSION_KV_REGEX.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.let {
                if (it > 0) outIds.add(it)
            }

            if (trimmed.startsWith("Active tracks", ignoreCase = true) ||
                trimmed.startsWith("Tracks:", ignoreCase = true) ||
                trimmed.equals("Tracks", ignoreCase = true) ||
                trimmed.startsWith("Tracks (active):", ignoreCase = true)
            ) {
                inTracksBlock = true
                tableHeader = null
                continue
            }
            if (trimmed.startsWith("Effect chains:", ignoreCase = true) ||
                trimmed.startsWith("FastMixer", ignoreCase = true) ||
                trimmed.startsWith("Standby:", ignoreCase = true) ||
                trimmed.startsWith("Hal stream", ignoreCase = true)
            ) {
                inTracksBlock = false
                tableHeader = null
                continue
            }
            if (!inTracksBlock) continue
            if (isTableHeaderRow(trimmed)) {
                tableHeader = parseTableHeader(trimmed)
                continue
            }
            if (trimmed.startsWith("---") || trimmed.startsWith("===")) continue
            val tokens = trimmed.split(WHITESPACE_REGEX)
            val col = tableHeader?.sessionCol?.takeIf { it >= 0 && it < tokens.size } ?: 0
            val id = tokens.getOrNull(col)?.toIntOrNull()
            if (id != null && id > 0) {
                outIds.add(id)
            }
        }
    }

    private data class ThreadSection(val header: String, val lines: List<String>)

    /**
     * Splits dump text into sections corresponding to AudioFlinger threads.
     */
    private fun splitIntoThreadSections(lines: List<String>): List<ThreadSection> {
        val sections = mutableListOf<ThreadSection>()
        var currentHeader: String? = null
        val currentLines = mutableListOf<String>()

        for (line in lines) {
            val trimmed = line.trim()
            if (THREAD_START_REGEX.matches(trimmed) ||
                trimmed.startsWith("Output thread", ignoreCase = true) ||
                trimmed.startsWith("PlaybackThread", ignoreCase = true) ||
                trimmed.startsWith("Input thread", ignoreCase = true) ||
                trimmed.startsWith("RecordThread", ignoreCase = true)
            ) {
                if (currentHeader != null) {
                    sections.add(ThreadSection(currentHeader, currentLines.toList()))
                    currentLines.clear()
                }
                currentHeader = trimmed
            } else if (currentHeader != null) {
                currentLines.add(line)
            }
        }

        if (currentHeader != null && currentLines.isNotEmpty()) {
            sections.add(ThreadSection(currentHeader, currentLines.toList()))
        }

        return sections
    }

    /**
     * Checks if a thread is an input/capture thread rather than a playback thread.
     */
    private fun isRecordOrInputThread(header: String): Boolean {
        val lower = header.lowercase()
        return lower.contains("input thread") ||
                lower.contains("recordthread") ||
                lower.contains("type 1 (record") ||
                lower.contains("type record") ||
                lower.contains("fast_record")
    }

    /**
     * Parses tracks within a single output playback thread.
     */
    private fun parseThreadTracks(
        lines: List<String>,
        packageResolver: ((uid: Int) -> String?)?
    ): List<AudioSession> {
        val sessions = mutableListOf<AudioSession>()

        var inActiveTracksSection = false
        var inTracksSection = false
        var tableHeader: TableHeader? = null

        // Some Android versions put the fields of each Track on separate
        // indented lines. Keep state, session and rate together when parsing.
        var index = 0
        while (index < lines.size) {
            val line = lines[index++]
            val trimmed = line.trim()
            if (trimmed.startsWith("Track:", ignoreCase = true)) {
                val indent = line.length - line.trimStart().length
                val block = StringBuilder(trimmed)
                while (index < lines.size) {
                    val next = lines[index]
                    if (next.length - next.trimStart().length <= indent) break
                    block.append(' ').append(next.trim())
                    index++
                }
                parseKeyValueTrackLine(block.toString(), inActiveTracksSection, packageResolver)
                    ?.let(sessions::add)
                continue
            }

            // Check section demarcations
            if (trimmed.startsWith("Active tracks:", ignoreCase = true) ||
                trimmed.equals("Active tracks", ignoreCase = true) ||
                trimmed.startsWith("Tracks (active):", ignoreCase = true)
            ) {
                inActiveTracksSection = true
                inTracksSection = false
                tableHeader = null
                continue
            }

            if (trimmed.startsWith("Tracks:", ignoreCase = true) ||
                trimmed.equals("Tracks", ignoreCase = true)
            ) {
                inActiveTracksSection = false
                inTracksSection = true
                tableHeader = null
                continue
            }

            // End of tracks block on empty line or next section
            if (trimmed.isEmpty() ||
                trimmed.startsWith("Effect chains:", ignoreCase = true) ||
                trimmed.startsWith("FastMixer", ignoreCase = true) ||
                trimmed.startsWith("Standby:", ignoreCase = true) ||
                trimmed.startsWith("Hal stream", ignoreCase = true)
            ) {
                if (trimmed.isEmpty() && (inActiveTracksSection || inTracksSection)) {
                    // Keep reading in case of blank lines within table, but reset if table ended
                } else if (!trimmed.isEmpty()) {
                    inActiveTracksSection = false
                    inTracksSection = false
                    tableHeader = null
                    continue
                }
            }

            if (!inActiveTracksSection && !inTracksSection) {
                // Check if the line is an independent single-line track dump (Android 13/14 / MagicOS)
                val singleTrackSession = parseKeyValueTrackLine(trimmed, forceActive = false, packageResolver)
                if (singleTrackSession != null) {
                    sessions.add(singleTrackSession)
                }
                continue
            }

            // Detect table header row
            if (isTableHeaderRow(trimmed)) {
                tableHeader = parseTableHeader(trimmed)
                continue
            }

            // If we are in Active tracks or Tracks section, try parsing the line
            if (inActiveTracksSection) {
                // Every track under "Active tracks:" is active by definition
                val session = parseTrackLine(trimmed, tableHeader, forceActive = true, packageResolver)
                if (session != null) {
                    sessions.add(session)
                }
            } else if (inTracksSection) {
                // In "Tracks:", only parse tracks with active state (playing, resuming, active)
                val session = parseTrackLine(trimmed, tableHeader, forceActive = false, packageResolver)
                if (session != null) {
                    sessions.add(session)
                }
            }
        }

        return sessions
    }

    /**
     * Parses an individual track line using column indices if available, or regex heuristics.
     */
    private fun parseTrackLine(
        line: String,
        header: TableHeader?,
        forceActive: Boolean,
        packageResolver: ((uid: Int) -> String?)?
    ): AudioSession? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("---") || trimmed.startsWith("===")) {
            return null
        }

        // Try key-value format first (e.g. "Session: 41 Client: 10234 SRate: 48000")
        val kvSession = parseKeyValueTrackLine(trimmed, forceActive, packageResolver)
        if (kvSession != null) {
            return kvSession
        }

        val tokens = trimmed.split(WHITESPACE_REGEX)
        if (tokens.size < 3) return null

        // If we have a detected table header with column positions
        if (header != null && header.sessionCol >= 0 && header.sessionCol < tokens.size) {
            val sessionId = tokens[header.sessionCol].toIntOrNull() ?: return null
            if (sessionId <= 0) return null

            // Check active state if not already forced by "Active tracks:" section
            if (!forceActive && header.stateCol in tokens.indices) {
                val stateToken = tokens[header.stateCol]
                if (!isStateTokenActive(stateToken)) {
                    return null
                }
            }

            val uid = if (header.clientCol in tokens.indices) tokens[header.clientCol].toIntOrNull() else null
            val sampleRate = if (header.srateCol in tokens.indices) {
                tokens[header.srateCol].toIntOrNull()?.takeIf { it in 8000..384000 } ?: 44100
            } else {
                extractSampleRateFallback(line)
            }

            val packageName = uid?.let { packageResolver?.invoke(it) }
            return AudioSession(
                sessionId = sessionId,
                packageName = packageName,
                uid = uid,
                sampleRate = sampleRate,
                isCompliant = false
            )
        }

        // Fallback: Heuristic positional table parsing
        // Typical AudioFlinger formats:
        // Format A: [Session] [Id] [Client] [Fmt] [Chn] [Session] [fCount] [S] [F] [SRate] ...
        // Format B: [Name/Id] [Active] [Client] [Type] [Fmt] [Chn] [Session] [fCount] [S] [F] [SRate] ...
        // Format C (Honor/MagicOS): [Session] [Id] [Client] [Fmt] ... [S] ... [SRate]
        return parsePositionalTokens(tokens, line, forceActive, packageResolver)
    }

    /**
     * Parses positional tokens when no explicit column header was identified.
     */
    private fun parsePositionalTokens(
        tokens: List<String>,
        rawLine: String,
        forceActive: Boolean,
        packageResolver: ((uid: Int) -> String?)?
    ): AudioSession? {
        val firstTokenAsInt = tokens[0].toIntOrNull()

        // Case 1: First token is SessionId (most common across Android 10-14)
        if (firstTokenAsInt != null && firstTokenAsInt > 0) {
            val sessionId = firstTokenAsInt

            // Client UID is usually token 2: [Session] [Id] [Client]
            val clientCandidate = if (tokens.size > 2) tokens[2].toIntOrNull() else null

            // Detect state token (typically 'p', 'a', 's', 'i', or active/stopped)
            if (!forceActive) {
                val hasActiveState = tokens.any { isStateTokenActive(it) }
                if (!hasActiveState) {
                    return null
                }
            }

            val sampleRate = extractSampleRateFallback(rawLine)
            val packageName = clientCandidate?.let { packageResolver?.invoke(it) }

            return AudioSession(
                sessionId = sessionId,
                packageName = packageName,
                uid = clientCandidate,
                sampleRate = sampleRate,
                isCompliant = false
            )
        }

        // Case 2: Line starts with pointer/id (e.g. "0x7d8... 10234 41 ...")
        // Scan for session indicators in the line
        val sessionMatch = SESSION_LOOSE_REGEX.find(rawLine)
        if (sessionMatch != null) {
            val sessionId = sessionMatch.groupValues[1].toIntOrNull() ?: return null
            if (sessionId <= 0) return null

            if (!forceActive && !rawLine.contains("active", ignoreCase = true) && !rawLine.contains("playing", ignoreCase = true)) {
                return null
            }

            val uidMatch = UID_LOOSE_REGEX.find(rawLine)
            val uid = uidMatch?.groupValues?.get(1)?.toIntOrNull()
            val sampleRate = extractSampleRateFallback(rawLine)
            val packageName = uid?.let { packageResolver?.invoke(it) }

            return AudioSession(
                sessionId = sessionId,
                packageName = packageName,
                uid = uid,
                sampleRate = sampleRate,
                isCompliant = false
            )
        }

        return null
    }

    /**
     * Parses structured key-value lines such as:
     * "Session: 41, Client: 10234, SRate: 48000, State: ACTIVE"
     * or "sessionId=41 uid=10234 sampleRate=48000"
     */
    private fun parseKeyValueTrackLine(
        line: String,
        forceActive: Boolean,
        packageResolver: ((uid: Int) -> String?)?
    ): AudioSession? {
        val sessionMatch = SESSION_KV_REGEX.find(line) ?: return null
        val sessionId = sessionMatch.groupValues[1].toIntOrNull() ?: return null
        if (sessionId <= 0) return null

        if (!forceActive) {
            val stateMatch = STATE_KV_REGEX.find(line)
            if (stateMatch != null) {
                val state = stateMatch.groupValues[1].lowercase()
                if (state in INACTIVE_STATE_WORDS) return null
                if (state !in ACTIVE_STATE_WORDS && !isStateTokenActive(state)) return null
            } else {
                // If no state key-value, check if the line contains active/playing words
                val lower = line.lowercase()
                val isExplicitActive = lower.contains("active") || lower.contains("playing") || lower.contains("resuming")
                val isExplicitInactive = lower.contains("stopped") || lower.contains("paused") || lower.contains("idle")
                if (isExplicitInactive && !isExplicitActive) return null
            }
        }

        val clientMatch = CLIENT_KV_REGEX.find(line)
        val uid = clientMatch?.groupValues?.get(1)?.toIntOrNull()

        val srateMatch = SAMPLE_RATE_KV_REGEX.find(line)
        val sampleRate = srateMatch?.groupValues?.get(1)?.toIntOrNull() ?: extractSampleRateFallback(line)

        val packageName = uid?.let { packageResolver?.invoke(it) }

        return AudioSession(
            sessionId = sessionId,
            packageName = packageName,
            uid = uid,
            sampleRate = sampleRate,
            isCompliant = false
        )
    }

    /**
     * Fallback parser across the entire dump when thread boundaries are not cleanly separated.
     */
    private fun parseDirectFallback(
        lines: List<String>,
        packageResolver: ((uid: Int) -> String?)?
    ): List<AudioSession> {
        val results = mutableListOf<AudioSession>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val session = parseKeyValueTrackLine(trimmed, forceActive = false, packageResolver)
            if (session != null) {
                results.add(session)
            }
        }
        return results
    }

    private fun isStateTokenActive(token: String): Boolean {
        if (token.length == 1 && token[0] in ACTIVE_STATE_CHARACTERS) return true
        val lower = token.lowercase()
        return lower in ACTIVE_STATE_WORDS
    }

    private fun extractSampleRateFallback(line: String): Int {
        val match = SAMPLE_RATE_STANDALONE_REGEX.find(line)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 44100
    }

    private data class TableHeader(
        val sessionCol: Int = -1,
        val clientCol: Int = -1,
        val srateCol: Int = -1,
        val stateCol: Int = -1
    )

    private fun isTableHeaderRow(line: String): Boolean {
        val lower = line.lowercase()
        return (lower.contains("session") && lower.contains("client")) ||
                (lower.contains("session") && lower.contains("srate")) ||
                (lower.contains("session") && lower.contains("fcount"))
    }

    private fun parseTableHeader(line: String): TableHeader {
        // Multi-word column labels correspond to a single value in a row.
        val tokens = line.trim().replace(CHN_MASK_REGEX, "ChnMask").split(WHITESPACE_REGEX)
        var sessionCol = -1
        var clientCol = -1
        var srateCol = -1
        var stateCol = -1

        for ((index, token) in tokens.withIndex()) {
            val lower = token.lowercase()
            when {
                lower == "session" && sessionCol == -1 -> sessionCol = index
                lower in setOf("client", "uid") -> clientCol = index
                lower in setOf("srate", "samplerate", "sample_rate") -> srateCol = index
                lower in setOf("s", "state", "active") -> stateCol = index
            }
        }

        return TableHeader(sessionCol, clientCol, srateCol, stateCol)
    }
}

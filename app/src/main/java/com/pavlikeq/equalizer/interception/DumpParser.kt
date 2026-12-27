package com.pavlikeq.equalizer.interception

import android.util.Log

/**
 * Robust parser for `dumpsys media.audio_flinger` output.
 *
 * Extracts currently active playback tracks, session IDs, client UIDs, sample rates,
 * audio usage classifications, and playback flags (`DIRECT`, `OFFLOAD`, `MMAP`, `FAST`).
 * Supports format variations across Android 9–14+ (including Pixel, Samsung, Xiaomi,
 * and Honor MagicOS / Huawei EMUI).
 *
 * Unknown or headerless table formats fail safely instead of inventing session IDs
 * from column zero or loose single-letter tokens.
 */
object DumpParser {

    private const val TAG = "DumpParser"

    // Strict active/inactive state dictionaries
    private val ACTIVE_STATE_CHARACTERS = setOf('p', 'P', 'a', 'A')
    private val ACTIVE_STATE_WORDS = setOf("active", "playing", "resuming", "yes", "true")
    private val INACTIVE_STATE_WORDS = setOf("stopped", "paused", "idle", "no", "false", "s", "i")

    // Key-value regex patterns for semi-structured / key-value dumpsys lines
    private val SESSION_KV_REGEX = Regex("""(?i)\b(?:session(?:id)?|sess)\s*[:=]\s*(\d+)\b""")
    private val CLIENT_KV_REGEX = Regex("""(?i)\b(?:client|uid|clientuid|client_uid)\s*[:=]\s*(\d+)\b""")
    private val SAMPLE_RATE_KV_REGEX = Regex("""(?i)\b(?:srate|sample[ _]?rate)\s*[:=]\s*(\d{4,6})\b""")
    private val SAMPLE_RATE_WITH_UNIT_REGEX = Regex("""(?i)\b(8000|11025|16000|22050|32000|44100|48000|88200|96000|176400|192000|384000)\s*hz\b""")
    private val STATE_KV_REGEX = Regex("""(?i)\b(?:state|status|active)\s*[:=]\s*([a-zA-Z0-9_-]+)\b""")
    private val USAGE_KV_REGEX = Regex("""(?i)\busage\s*[:=]\s*(?:audio_)?([a-zA-Z0-9_]+)\b""")
    private val USAGE_TOKEN_REGEX = Regex("""(?i)\b(?:AUDIO_)?(USAGE_(?:MEDIA|GAME|VOICE_COMMUNICATION(?:_SIGNALLING)?|ALARM|NOTIFICATION(?:_RINGTONE|_EVENT)?|ASSISTANCE_[A-Z_]+|ASSISTANT|CALL_ASSISTANT))\b""")
    private val FLAGS_KV_REGEX = Regex("""(?i)\bflags?\s*[:=]\s*([0-9a-fxA-FX|_ ,-]+)""")

    // Precompiled structural regexes to avoid recompilation on every poll cycle / line
    private val THREAD_START_REGEX = Regex(
        """(?i)^(?:Output|Input|Playback|Record|Mixer|DirectOutput|Direct|Offload|Spatializer|HwMixer|MmapPlayback|MmapCapture|Mmap)?\s*thread\s+0x[0-9a-fA-F]+.*"""
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val SESSION_LOOSE_REGEX = Regex("""\b(?:session|sess)\s*[:=]?\s*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val UID_LOOSE_REGEX = Regex("""\b(?:client|uid)\s*[:=]?\s*(\d+)\b""", RegexOption.IGNORE_CASE)

    // Multi-word AudioFlinger table header labels that correspond to a single value column.
    // Ordered carefully so longer/more specific phrases normalize cleanly before tokenizing.
    private val HEADER_NORMALIZATIONS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\bSample\s+rate\b""") to "SampleRate",
        Regex("""(?i)\bChn\s+mask\b""") to "ChnMask",
        Regex("""(?i)\bPort\s+Id\b""") to "PortId",
        Regex("""(?i)\bFrame\s+cnt\b""") to "FrameCnt",
        Regex("""(?i)\bDev\s+Id\b""") to "DevId",
        Regex("""(?i)\bMain\s+buf\b""") to "MainBuf",
        Regex("""(?i)\bAux\s+Buf\b""") to "AuxBuf",
        Regex("""(?i)\bL\s+dB\b""") to "LdB",
        Regex("""(?i)\bR\s+dB\b""") to "RdB",
        Regex("""(?i)\bOutput\s+flags\b""") to "OutputFlags",
        Regex("""(?i)\bTrack\s+flags\b""") to "TrackFlags"
    )

    // Explicit flag indicators in headers/lines (avoid matching FastMixer subsection headers!)
    private val FLAG_OFFLOAD_REGEX = Regex("""(?i)(?:\bOFFLOAD\b|\bCOMPRESS_OFFLOAD\b|AUDIO_OUTPUT_FLAG_COMPRESS_OFFLOAD|\btype\s+\d+\s*\(\s*OFFLOAD)""")
    private val FLAG_DIRECT_REGEX = Regex("""(?i)(?:\bDIRECT\b|\bDirectOutput\b|AUDIO_OUTPUT_FLAG_DIRECT|\btype\s+\d+\s*\(\s*DIRECT)""")
    private val FLAG_MMAP_REGEX = Regex("""(?i)(?:\bMMAP(?:_NOIRQ)?\b|\bMmapPlayback\b|AUDIO_OUTPUT_FLAG_MMAP_NOIRQ)""")
    private val FLAG_FAST_REGEX = Regex("""(?i)(?:\bFAST\b|AUDIO_OUTPUT_FLAG_FAST)""")
    private val FAST_MIXER_NOISE_REGEX = Regex("""(?i)\bFastMixer\b|\bfast_mixer\b""")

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
                if (isExcludedThread(section.header)) continue

                val threadFlags = extractThreadFlags(section.header, section.lines)
                collectKnownSessionIds(section.lines, knownOutputIds)
                val sessionsFromThread = parseThreadTracks(section.lines, threadFlags, packageResolver)
                for (session in sessionsFromThread) {
                    knownOutputIds.add(session.sessionId)
                    val existing = activeSessionsMap[session.sessionId]
                    if (existing == null) {
                        activeSessionsMap[session.sessionId] = session
                    } else {
                        activeSessionsMap[session.sessionId] = existing.copy(
                            uid = existing.uid ?: session.uid,
                            packageName = existing.packageName ?: session.packageName,
                            usage = existing.usage ?: session.usage,
                            flags = existing.flags + session.flags
                        )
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

            if (isTracksSectionStart(trimmed)) {
                inTracksBlock = true
                tableHeader = null
                continue
            }
            if (isTracksSectionEnd(trimmed)) {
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

            // Never fall back to column 0 when the Session header is missing:
            // column 0 in Android 12-14 tables is often Type, Id, or Port Id.
            val sessionCol = tableHeader?.sessionCol ?: -1
            if (sessionCol < 0) continue
            val tokens = trimmed.split(WHITESPACE_REGEX)
            val id = tokens.getOrNull(sessionCol)?.toIntOrNull()
            if (id != null && id > 0) {
                outIds.add(id)
            }
        }
    }

    private data class ThreadSection(val header: String, val lines: List<String>)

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
                trimmed.startsWith("RecordThread", ignoreCase = true) ||
                trimmed.startsWith("Spatializer", ignoreCase = true) ||
                trimmed.startsWith("MmapCapture", ignoreCase = true)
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
     * Checks if a thread is an input/capture, record, or spatializer thread
     * that must not be parsed as regular app playback.
     */
    private fun isExcludedThread(header: String): Boolean {
        val lower = header.lowercase()
        return lower.contains("input thread") ||
            lower.contains("recordthread") ||
            lower.contains("type 1 (record") ||
            lower.contains("type record") ||
            lower.contains("fast_record") ||
            lower.contains("spatializer") ||
            lower.contains("mmapcapture") ||
            lower.contains("mmap_capture") ||
            lower.contains("capture thread")
    }

    private fun extractThreadFlags(header: String, lines: List<String>): Set<String> {
        val flags = LinkedHashSet<String>()
        flags.addAll(extractFlagsFromText(header))

        // Only inspect thread-level metadata lines before tracks begin.
        for (line in lines) {
            val trimmed = line.trim()
            if (isTracksSectionStart(trimmed) || isTracksSectionEnd(trimmed) || trimmed.startsWith("Track:", ignoreCase = true)) {
                break
            }
            if (trimmed.contains("flag", ignoreCase = true) ||
                trimmed.contains("thread type", ignoreCase = true) ||
                trimmed.contains("offload", ignoreCase = true) ||
                trimmed.contains("mmap", ignoreCase = true)
            ) {
                flags.addAll(extractFlagsFromText(trimmed))
            }
        }
        return flags
    }

    private fun extractFlagsFromText(text: String): Set<String> {
        val sanitized = FAST_MIXER_NOISE_REGEX.replace(text, " ")
        val flags = LinkedHashSet<String>()
        if (FLAG_OFFLOAD_REGEX.containsMatchIn(sanitized)) flags.add(AudioSession.FLAG_OFFLOAD)
        if (FLAG_DIRECT_REGEX.containsMatchIn(sanitized)) flags.add(AudioSession.FLAG_DIRECT)
        if (FLAG_MMAP_REGEX.containsMatchIn(sanitized)) flags.add(AudioSession.FLAG_MMAP)
        if (FLAG_FAST_REGEX.containsMatchIn(sanitized)) flags.add(AudioSession.FLAG_FAST)
        return flags
    }

    private fun extractUsageFromText(text: String): String? {
        USAGE_TOKEN_REGEX.find(text)?.groupValues?.get(1)?.uppercase()?.let { token ->
            return normalizeUsage(token)
        }
        USAGE_KV_REGEX.find(text)?.groupValues?.get(1)?.uppercase()?.let { raw ->
            return normalizeUsage(if (raw.startsWith("USAGE_")) raw else "USAGE_$raw")
        }
        return null
    }

    private fun normalizeUsage(raw: String): String = when {
        raw.startsWith("USAGE_MEDIA") -> AudioSession.USAGE_MEDIA
        raw.startsWith("USAGE_GAME") -> AudioSession.USAGE_GAME
        raw.startsWith("USAGE_VOICE_COMMUNICATION") -> AudioSession.USAGE_VOICE_COMMUNICATION
        raw.startsWith("USAGE_ALARM") -> AudioSession.USAGE_ALARM
        raw.startsWith("USAGE_NOTIFICATION") -> AudioSession.USAGE_NOTIFICATION
        else -> raw
    }

    private fun isTracksSectionStart(trimmed: String): Boolean =
        trimmed.startsWith("Active tracks", ignoreCase = true) ||
            trimmed.startsWith("Tracks:", ignoreCase = true) ||
            trimmed.equals("Tracks", ignoreCase = true) ||
            trimmed.startsWith("Tracks (active):", ignoreCase = true)

    private fun isActiveTracksHeader(trimmed: String): Boolean =
        trimmed.startsWith("Active tracks:", ignoreCase = true) ||
            trimmed.equals("Active tracks", ignoreCase = true) ||
            trimmed.startsWith("Tracks (active):", ignoreCase = true)

    private fun isTracksSectionEnd(trimmed: String): Boolean =
        trimmed.startsWith("Effect chains:", ignoreCase = true) ||
            trimmed.startsWith("FastMixer", ignoreCase = true) ||
            trimmed.startsWith("Standby:", ignoreCase = true) ||
            trimmed.startsWith("Hal stream", ignoreCase = true)

    private fun parseThreadTracks(
        lines: List<String>,
        threadFlags: Set<String>,
        packageResolver: ((uid: Int) -> String?)?
    ): List<AudioSession> {
        val sessions = mutableListOf<AudioSession>()

        var inActiveTracksSection = false
        var inTracksSection = false
        var tableHeader: TableHeader? = null

        var index = 0
        while (index < lines.size) {
            val line = lines[index++]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            if (trimmed.startsWith("Track:", ignoreCase = true)) {
                val indent = line.length - line.trimStart().length
                val block = StringBuilder(trimmed)
                while (index < lines.size) {
                    val next = lines[index]
                    if (next.trim().isEmpty()) {
                        index++
                        continue
                    }
                    if (next.length - next.trimStart().length <= indent) break
                    block.append(' ').append(next.trim())
                    index++
                }
                parseKeyValueTrackLine(block.toString(), inActiveTracksSection, threadFlags, packageResolver)
                    ?.let(sessions::add)
                continue
            }

            if (isActiveTracksHeader(trimmed)) {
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

            if (isTracksSectionEnd(trimmed)) {
                inActiveTracksSection = false
                inTracksSection = false
                tableHeader = null
                continue
            }

            if (!inActiveTracksSection && !inTracksSection) {
                parseKeyValueTrackLine(trimmed, forceActive = false, threadFlags = threadFlags, packageResolver = packageResolver)
                    ?.let(sessions::add)
                continue
            }

            if (isTableHeaderRow(trimmed)) {
                tableHeader = parseTableHeader(trimmed)
                continue
            }

            val forceActive = inActiveTracksSection
            parseTrackLine(trimmed, tableHeader, forceActive, threadFlags, packageResolver)
                ?.let(sessions::add)
        }

        return sessions
    }

    private fun parseTrackLine(
        line: String,
        header: TableHeader?,
        forceActive: Boolean,
        threadFlags: Set<String>,
        packageResolver: ((uid: Int) -> String?)?
    ): AudioSession? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("---") || trimmed.startsWith("===")) {
            return null
        }

        // Try structured key-value format first
        parseKeyValueTrackLine(trimmed, forceActive, threadFlags, packageResolver)?.let { return it }

        val tokens = trimmed.split(WHITESPACE_REGEX)
        if (tokens.size < 3) return null

        // When a table header with an explicit Session column is present, parse strictly by column index.
        if (header != null && header.sessionCol in tokens.indices) {
            val sessionId = tokens[header.sessionCol].toIntOrNull() ?: return null
            if (sessionId <= 0) return null

            if (!forceActive) {
                if (header.stateCol in tokens.indices) {
                    val stateToken = tokens[header.stateCol]
                    if (!isExplicitStateColumnActive(stateToken)) return null
                } else {
                    // No state column and not in "Active tracks:" -> require explicit multi-letter active word.
                    if (!hasExplicitActiveWord(trimmed)) return null
                }
            }

            val uid = if (header.clientCol in tokens.indices) tokens[header.clientCol].toIntOrNull() else null
            val sampleRate = if (header.srateCol in tokens.indices) {
                tokens[header.srateCol].toIntOrNull()?.takeIf { it in 8000..384000 }
                    ?: extractSampleRateSafe(trimmed)
            } else {
                extractSampleRateSafe(trimmed)
            }

            val flags = LinkedHashSet<String>(threadFlags)
            if (header.flagsCol in tokens.indices) {
                flags.addAll(extractFlagsFromText(tokens[header.flagsCol]))
            }
            flags.addAll(extractFlagsFromText(trimmed))

            val usage = if (header.usageCol in tokens.indices) {
                extractUsageFromText(tokens[header.usageCol]) ?: extractUsageFromText(trimmed)
            } else {
                extractUsageFromText(trimmed)
            }

            val packageName = uid?.let { packageResolver?.invoke(it) }
            return AudioSession(
                sessionId = sessionId,
                packageName = packageName,
                uid = uid,
                sampleRate = sampleRate,
                isCompliant = false,
                usage = usage,
                flags = flags
            )
        }

        // Unknown header / missing Session column: fail safely unless the line explicitly names "session <id>".
        return parseExplicitSessionFallback(trimmed, forceActive, threadFlags, packageResolver)
    }

    /**
     * Strict fallback for lines without a recognized table header.
     * Never invents a session ID from column 0 or treats stray single letters `A`/`P` as active.
     */
    private fun parseExplicitSessionFallback(
        rawLine: String,
        forceActive: Boolean,
        threadFlags: Set<String>,
        packageResolver: ((uid: Int) -> String?)?
    ): AudioSession? {
        val sessionMatch = SESSION_LOOSE_REGEX.find(rawLine) ?: return null
        val sessionId = sessionMatch.groupValues[1].toIntOrNull() ?: return null
        if (sessionId <= 0) return null

        if (!forceActive && !hasExplicitActiveWord(rawLine)) {
            return null
        }

        val uid = UID_LOOSE_REGEX.find(rawLine)?.groupValues?.get(1)?.toIntOrNull()
        val sampleRate = extractSampleRateSafe(rawLine)
        val flags = LinkedHashSet<String>(threadFlags).apply { addAll(extractFlagsFromText(rawLine)) }
        val usage = extractUsageFromText(rawLine)
        val packageName = uid?.let { packageResolver?.invoke(it) }

        return AudioSession(
            sessionId = sessionId,
            packageName = packageName,
            uid = uid,
            sampleRate = sampleRate,
            isCompliant = false,
            usage = usage,
            flags = flags
        )
    }

    private fun parseKeyValueTrackLine(
        line: String,
        forceActive: Boolean,
        threadFlags: Set<String>,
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
                if (!isExplicitStateColumnActive(state)) return null
            } else {
                val lower = line.lowercase()
                val isExplicitActive = hasExplicitActiveWord(lower)
                val isExplicitInactive = lower.contains("stopped") || lower.contains("paused") || lower.contains("idle")
                if (isExplicitInactive && !isExplicitActive) return null
            }
        }

        val uid = CLIENT_KV_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
        val sampleRate = extractSampleRateSafe(line)
        val usage = extractUsageFromText(line)
        val flags = LinkedHashSet<String>(threadFlags)
        FLAGS_KV_REGEX.find(line)?.groupValues?.get(1)?.let { flags.addAll(extractFlagsFromText(it)) }
        flags.addAll(extractFlagsFromText(line))
        val packageName = uid?.let { packageResolver?.invoke(it) }

        return AudioSession(
            sessionId = sessionId,
            packageName = packageName,
            uid = uid,
            sampleRate = sampleRate,
            isCompliant = false,
            usage = usage,
            flags = flags
        )
    }

    private fun parseDirectFallback(
        lines: List<String>,
        packageResolver: ((uid: Int) -> String?)?
    ): List<AudioSession> {
        val results = mutableListOf<AudioSession>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            parseKeyValueTrackLine(trimmed, forceActive = false, threadFlags = emptySet(), packageResolver = packageResolver)
                ?.let(results::add)
        }
        return results
    }

    /**
     * Checks state token ONLY when sourced from an explicit State/`S` column or `state=` KV field.
     */
    private fun isExplicitStateColumnActive(token: String): Boolean {
        if (token.length == 1 && token[0] in ACTIVE_STATE_CHARACTERS) return true
        return token.lowercase() in ACTIVE_STATE_WORDS
    }

    private fun hasExplicitActiveWord(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("active") || lower.contains("playing") || lower.contains("resuming")
    }

    /**
     * Safe sample-rate extraction that avoids false positives on bare integers
     * such as `Frame cnt`, byte counts, or port IDs.
     */
    private fun extractSampleRateSafe(line: String): Int {
        SAMPLE_RATE_KV_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 8000..384000 }
            ?.let { return it }
        SAMPLE_RATE_WITH_UNIT_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 8000..384000 }
            ?.let { return it }
        return 44100
    }

    private data class TableHeader(
        val sessionCol: Int = -1,
        val clientCol: Int = -1,
        val srateCol: Int = -1,
        val stateCol: Int = -1,
        val flagsCol: Int = -1,
        val usageCol: Int = -1
    )

    private fun isTableHeaderRow(line: String): Boolean {
        val lower = line.lowercase()
        val hasSession = lower.contains("session")
        val hasKnownCompanion = lower.contains("client") ||
            lower.contains("srate") ||
            lower.contains("sample rate") ||
            lower.contains("fcount") ||
            lower.contains("frame cnt")
        return hasSession && hasKnownCompanion
    }

    internal fun normalizeHeaderLine(line: String): List<String> {
        var normalized = line.trim()
        for ((regex, replacement) in HEADER_NORMALIZATIONS) {
            normalized = regex.replace(normalized, replacement)
        }
        return normalized.split(WHITESPACE_REGEX)
    }

    private fun parseTableHeader(line: String): TableHeader {
        val tokens = normalizeHeaderLine(line)
        var sessionCol = -1
        var clientCol = -1
        var srateCol = -1
        var stateCol = -1
        var flagsCol = -1
        var usageCol = -1

        for ((index, token) in tokens.withIndex()) {
            val lower = token.lowercase()
            when {
                lower == "session" && sessionCol == -1 -> sessionCol = index
                lower in setOf("client", "uid") && clientCol == -1 -> clientCol = index
                lower in setOf("srate", "samplerate", "sample_rate") && srateCol == -1 -> srateCol = index
                lower in setOf("s", "state", "active") && stateCol == -1 -> stateCol = index
                lower in setOf("flags", "flag", "outputflags", "trackflags") && flagsCol == -1 -> flagsCol = index
                lower == "usage" && usageCol == -1 -> usageCol = index
            }
        }

        return TableHeader(
            sessionCol = sessionCol,
            clientCol = clientCol,
            srateCol = srateCol,
            stateCol = stateCol,
            flagsCol = flagsCol,
            usageCol = usageCol
        )
    }
}

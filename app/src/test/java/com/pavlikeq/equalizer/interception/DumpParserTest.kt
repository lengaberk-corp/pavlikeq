package com.pavlikeq.equalizer.interception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DumpParserTest {

    @Test
    fun `parse empty or invalid dump returns empty list`() {
        assertTrue(DumpParser.parseAudioFlingerDump("").isEmpty())
        assertTrue(DumpParser.parseAudioFlingerDump("   \n\t  ").isEmpty())
        assertTrue(DumpParser.parseAudioFlingerDump("Random noise from kernel logs").isEmpty())
    }

    @Test
    fun `parse Android 11 standard table format in Active tracks`() {
        val dump = """
            Output thread 0xb400007890 (type 0 (MIXER))
              Active tracks:
               Session   Id Client Fmt Chn mask Session fCount S F SRate  L dB   R dB    Server Main buf    Aux Buf Flags UndCount
                    17    1  10234   1        3      17  192000 p Y 48000     0      0  0x7d80 0x7d80       0x0       0        0
                    42    2  10567   1        3      42  192000 p Y 44100     0      0  0x7d88 0x7d88       0x0       0        0
              Effect chains:
                none
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertEquals(2, sessions.size)

        val session17 = sessions.find { it.sessionId == 17 }
        assertNotNull(session17)
        assertEquals(10234, session17?.uid)
        assertEquals(48000, session17?.sampleRate)
        assertFalse(session17!!.isCompliant)

        val session42 = sessions.find { it.sessionId == 42 }
        assertNotNull(session42)
        assertEquals(10567, session42?.uid)
        assertEquals(44100, session42?.sampleRate)
    }

    @Test
    fun `parse Android 12 Tracks table filters out stopped and idle tracks`() {
        val dump = """
            Output thread 0xb400007890 (type 0 (MIXER))
              Tracks:
               Session   Id Client Fmt Chn mask Session fCount S F SRate  L dB   R dB    Server Main buf
                    17    1  10234   1        3      17  192000 p Y 48000     0      0  0x7d80
                    25    2  10999   1        3      25  192000 s N 44100     0      0  0x7d88
                    33    3  10888   1        3      33  192000 i N 48000     0      0  0x7d90
                    41    4  10777   1        3      41  192000 a Y 96000     0      0  0x7d98
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        // Session 17 (p = playing) and 41 (a = active) should be included; 25 (s = stopped) and 33 (i = idle) excluded
        assertEquals(2, sessions.size)
        assertTrue(sessions.any { it.sessionId == 17 && it.sampleRate == 48000 })
        assertTrue(sessions.any { it.sessionId == 41 && it.sampleRate == 96000 })
    }

    @Test
    fun `parse Android 13 Honor MagicOS with HwMixerThread and package resolver`() {
        val dump = """
            Output thread 0x0000007c00123000 (type 0 (HwMixerThread))
              Normal frame count: 960
              Active tracks:
               Session Id Client Fmt Chn mask Session fCount S F SRate
                  1033  1  10245   1        3    1033  192000 p Y 48000
              Tracks:
               Session Id Client Fmt Chn mask Session fCount S F SRate
                  1033  1  10245   1        3    1033  192000 p Y 48000
                  2044  2  10260   1        3    2044  192000 s N 44100
        """.trimIndent()

        val packageMap = mapOf(10245 to "com.yandex.music", 10260 to "com.spotify.music")
        val sessions = DumpParser.parseAudioFlingerDump(dump) { uid -> packageMap[uid] }

        assertEquals(1, sessions.size)
        val session = sessions[0]
        assertEquals(1033, session.sessionId)
        assertEquals(10245, session.uid)
        assertEquals("com.yandex.music", session.packageName)
        assertEquals(48000, session.sampleRate)
        assertFalse(session.isCompliant)
    }

    @Test
    fun `parse Android 14 structured key-value track lines`() {
        val dump = """
            Output thread 0x12345678 (type DIRECT)
              Track: 0xb4000001
                Session: 88
                Client: 10333
                Format: 0x1
                Sample rate: 44100
                State: ACTIVE
              Track: 0xb4000002
                Session: 99
                Client: 10444
                Format: 0x1
                Sample rate: 48000
                State: STOPPED
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertEquals(1, sessions.size)
        assertEquals(88, sessions[0].sessionId)
        assertEquals(10333, sessions[0].uid)
        assertEquals(44100, sessions[0].sampleRate)
    }

    @Test
    fun `parse ignores record threads entirely`() {
        val dump = """
            Input thread 0xb400005555 (type 1 (RECORD))
              Active tracks:
               Session   Id Client Fmt Chn mask Session fCount S F SRate
                    99    1  10002   1        3      99  192000 p Y 16000
            RecordThread 0xb400006666
              Session: 100, Client: 10003, State: ACTIVE, SRate: 16000
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertTrue("Input/record threads must be ignored", sessions.isEmpty())
    }

    @Test
    fun `parse single line key-value dumpsys variants`() {
        val dump = """
            sessionId=55 uid=10234 sampleRate=48000 state=active
            sessionId=66 uid=10555 sampleRate=44100 state=stopped
            Session: 77, Client: 10666, SRate: 96000, State: PLAYING
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertEquals(2, sessions.size)
        assertTrue(sessions.any { it.sessionId == 55 && it.sampleRate == 48000 && it.uid == 10234 })
        assertTrue(sessions.any { it.sessionId == 77 && it.sampleRate == 96000 && it.uid == 10666 })
    }

    @Test
    fun `parseAudioFlingerState reports paused tracks in knownOutputSessionIds`() {
        val dump = """
            Output thread 0xb400007890 (type 0 (MIXER))
              Tracks:
               Session   Id Client Fmt Chn mask Session fCount S F SRate  L dB   R dB
                    17    1  10234   1        3      17  192000 p Y 48000     0      0
                    25    2  10999   1        3      25  192000 s N 44100     0      0
        """.trimIndent()

        val state = DumpParser.parseAudioFlingerState(dump)
        assertEquals(listOf(17), state.activeSessions.map { it.sessionId })
        assertTrue(state.knownOutputSessionIds.containsAll(setOf(17, 25)))
    }

    @Test
    fun `android 13 multi-word header normalization parses aligned columns accurately`() {
        val dump = """
            Output thread 0xb400007a10 (type 0 (MIXER))
              Tracks:
               Type  Port Id  Client  Fmt  Chn mask  Session  Frame cnt  S  F  Sample rate  L dB  R dB  Dev Id  Main buf  Aux Buf  Flags  Usage
                  M       42   10234    1         3      314     192000  A  Y        96000   0.0   0.0      12    0x1000      0x0   FAST  USAGE_MEDIA
                  M       43   10567    1         3      628     192000  S  N        48000   0.0   0.0      12    0x1000      0x0   NONE  USAGE_GAME
        """.trimIndent()

        val state = DumpParser.parseAudioFlingerState(dump)
        assertEquals(1, state.activeSessions.size)
        val active = state.activeSessions[0]
        assertEquals(314, active.sessionId)
        assertEquals(10234, active.uid)
        assertEquals(96000, active.sampleRate)
        assertEquals(AudioSession.USAGE_MEDIA, active.usage)
        assertTrue(AudioSession.FLAG_FAST in active.flags)
        assertTrue(state.knownOutputSessionIds.containsAll(setOf(314, 628)))
        assertFalse("Port Id 42 must not be invented as session ID", 42 in state.knownOutputSessionIds)
    }

    @Test
    fun `missing Session header fails safely instead of inventing column zero`() {
        val dump = """
            Output thread 0xb400007b20 (type 0 (MIXER))
              Tracks:
               Port Id   Id  Client  Fmt  Chn mask  Frame cnt  S  F  Sample rate
                   701    1   10234    1         3      48000  A  Y        44100
                   702    2   10567    1         3      48000  P  Y        48000
        """.trimIndent()

        val state = DumpParser.parseAudioFlingerState(dump)
        assertTrue("Active sessions must be empty when Session header is missing", state.activeSessions.isEmpty())
        assertTrue("Known session IDs must not invent column 0", state.knownOutputSessionIds.isEmpty())
    }

    @Test
    fun `spatializer and mmap capture threads are excluded`() {
        val dump = """
            Spatializer thread 0xb400007c30 (type 6 (SPATIALIZER))
              Active tracks:
               Session  Id  Client  Fmt  Chn mask  fCount  S  F  SRate
                   501   1   10100    1         3    1920  A  Y  48000
            MmapCapture thread 0xb400007c40 (type 5 (MMAP_CAPTURE))
              Active tracks:
               Session  Id  Client  Fmt  Chn mask  fCount  S  F  SRate
                   502   2   10200    1         3    1920  A  Y  48000
            Output thread 0xb400007c50 (type 0 (MIXER))
              Active tracks:
               Session  Id  Client  Fmt  Chn mask  fCount  S  F  SRate
                   503   3   10300    1         3    1920  A  Y  48000
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertEquals(listOf(503), sessions.map { it.sessionId })
    }

    @Test
    fun `loose single-letter A or P flags do not cause false active detection`() {
        val dump = """
            Output thread 0xb400007d10 (type 0 (MIXER))
              Tracks:
               Session  Id  Client  Fmt  Chn mask  fCount  S  F  SRate  Flags
                   801   1   10400    1         3   48000  S  A  44100  P
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertTrue("Stopped track with A/P in other columns must not be marked active", sessions.isEmpty())
    }

    @Test
    fun `standalone 48000 in frame count is not misread as sample rate`() {
        val dump = """
            Output thread 0xb400007d20 (type 0 (MIXER))
              Tracks:
               Session  Id  Client  Fmt  Chn mask  Frame cnt  S  F  Flags
                   901   1   10500    1         3      48000  A  Y  AUDIO_OUTPUT_FLAG_DIRECT
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump)
        assertEquals(1, sessions.size)
        // No SRate column or explicit Hz/KV value -> falls back cleanly to 44100 default, not fCount 48000.
        assertEquals(44100, sessions[0].sampleRate)
        assertTrue(AudioSession.FLAG_DIRECT in sessions[0].flags)
    }

    @Test
    fun `extracts offload direct mmap fast flags and usage categories on Android 14`() {
        val dump = """
            Offload thread 0xb400008001 (type 3 (OFFLOAD))
              Thread flags: AUDIO_OUTPUT_FLAG_COMPRESS_OFFLOAD|AUDIO_OUTPUT_FLAG_DIRECT
              Track: 0xb400009001
                Session: 111
                Client: 10601
                Sample rate: 48000
                Usage: AUDIO_USAGE_MEDIA
                State: ACTIVE
            MmapPlayback thread 0xb400008002 (type 4 (MMAP_NOIRQ))
              Track: 0xb400009002
                Session: 222
                Client: 10602
                Sample rate: 48000
                Usage: AUDIO_USAGE_GAME
                Flags: MMAP_NOIRQ|FAST
                State: ACTIVE
            Output thread 0xb400008003 (type 0 (MIXER))
              FastMixer state: active
              Track: 0xb400009003
                Session: 333
                Client: 10603
                Sample rate: 16000
                Usage: AUDIO_USAGE_VOICE_COMMUNICATION
                State: PLAYING
        """.trimIndent()

        val sessions = DumpParser.parseAudioFlingerDump(dump).associateBy { it.sessionId }
        assertEquals(3, sessions.size)

        val offload = sessions.getValue(111)
        assertEquals(AudioSession.USAGE_MEDIA, offload.usage)
        assertTrue(AudioSession.FLAG_OFFLOAD in offload.flags)
        assertTrue(AudioSession.FLAG_DIRECT in offload.flags)
        assertTrue(offload.hasBypassRiskFlag)

        val mmap = sessions.getValue(222)
        assertEquals(AudioSession.USAGE_GAME, mmap.usage)
        assertTrue(AudioSession.FLAG_MMAP in mmap.flags)
        assertTrue(AudioSession.FLAG_FAST in mmap.flags)
        assertTrue(mmap.hasBypassRiskFlag)

        val voice = sessions.getValue(333)
        assertEquals(AudioSession.USAGE_VOICE_COMMUNICATION, voice.usage)
        assertFalse("FastMixer header noise must not tag session as FAST", AudioSession.FLAG_FAST in voice.flags)
        assertFalse(voice.hasBypassRiskFlag)
    }

    @Test
    fun `unknown garbled format without session keys fails safely`() {
        val dump = """
            Output thread 0xdeadbeef (type 99 (VENDOR_CUSTOM))
              Tracks:
                foo  bar  baz  12345  A  P  48000
                100  200  300  400    P  A  44100
        """.trimIndent()

        val state = DumpParser.parseAudioFlingerState(dump)
        assertTrue(state.activeSessions.isEmpty())
        assertTrue(state.knownOutputSessionIds.isEmpty())
    }
}

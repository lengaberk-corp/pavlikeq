package com.pavlikeq.equalizer

import com.pavlikeq.equalizer.data.CatalogEntry
import com.pavlikeq.equalizer.data.ConfigCodec
import com.pavlikeq.equalizer.dsp.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EqConfigTest {
    private val profile = AutoEqProfile("Model", List(32) { if (it == 17) 4f else -2f })
    private val manual = EqConfig().editBand(EqBand(5, 1000f, 3f))

    @Test fun correctionsAreIndependentAndAddInDb() {
        val both = manual.withProfile(profile).copy(strength = 50)
        assertEquals(5f, both.response().gains[17], .001f)
        assertEquals(-5f, both.response().inputDb, .001f)
        assertEquals(2f, both.copy(manual = false).response().gains[17], .001f)
        assertEquals(manual.response(), both.copy(auto = false).response())
        assertEquals(manual.response().gains, both.copy(strength = 0).response().gains)
        assertEquals(profile.gains, both.withPreset(EqPreset.FLAT).copy(strength = 100).response().gains)
        assertEquals(manual.bands, both.bands)
    }

    @Test fun nativeCutoffsStayOrderedEvenWhenControlsCross() {
        val c = manual.editBand(EqBand(0, 13000f, 5f, .8f))
        val bins = c.response().nativeBands()
        assertTrue(bins.zipWithNext().all { (a, b) -> a.centerFreqHz < b.centerFreqHz })
        assertEquals(20000f, bins.last().centerFreqHz, .01f)
        assertTrue(bins[28].gainDb > 4f)
        assertTrue(c.editBand(EqBand(0, 13000f, 5f, 4f)).response().gains[27] < bins[27].gainDb)
    }

    @Test fun highQPeakBetweenBinsIsNotLost() {
        val gains = manual.editBand(EqBand(5, 1120f, 4f, 10f)).response().gains
        assertEquals(4f, gains[17] + gains[18], .01f)
    }

    @Test fun settingsRoundTripWithoutCatalog() {
        val c = manual.editBand(EqBand(1, 84f, -3.2f, 1.4f, false)).withProfile(profile)
            .withLimiter(LimiterConfig(isEnabled = false))
            .copy(enabled = false, auto = false, manual = false, strength = 33,
                preamp = -5.1f, bass = 6, treble = 70)
        for (value in listOf(c, EqConfig(), c.withPreset(EqPreset.ROCK))) {
            assertEquals(value, ConfigCodec.decode(ConfigCodec.encode(value)))
        }
        assertNull(ConfigCodec.decode("bad JSON"))
        assertNull(ConfigCodec.decode("""{"bands":[]}"""))
    }

    @Test fun bundledProfilesAreCompleteSearchableAndDistinct() {
        val entries = File("src/main/assets/autoeq.tsv").readLines().map(::CatalogEntry)
        assertEquals(6033, entries.map { it.name }.toSet().size)
        entries.forEach { assertEquals(32, it.profile().gains.size) }
        val sony = CatalogEntry.search(entries, "wh1000xm4 SONY").first { it.name == "Sony WH-1000XM4" }
        assertEquals(-3.7f, sony.profile().gains.first(), .01f)
        assertEquals(6f, CatalogEntry.search(entries, "HD600")
            .first { it.name == "Sennheiser HD 600" }.profile().gains.first(), .01f)
    }
}

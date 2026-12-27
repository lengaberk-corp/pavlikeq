package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AutoEqFormatsAndDspTest {

    private val hd600ParametricSample = """
        # brand: Sennheiser
        # model: HD 600
        # source: oratory1990
        # form_factor: over-ear
        Preamp: -6.3 dB
        Filter 1: ON LSC Fc 105 Hz Gain 6.5 dB Q 0.70
        Filter 2: ON PK Fc 125 Hz Gain -2.7 dB Q 0.55
        Filter 3: ON PK Fc 8445 Hz Gain 3.3 dB Q 1.61
        Filter 4: OFF PK Fc 522 Hz Gain 0.7 dB Q 1.02
        Filter 5: ON HSC Fc 10000 Hz Gain -3.1 dB Q 0.70
        Filter 6: ON LPQ Fc 18000 Hz Q 0.71
        Filter 7: ON HPQ Fc 25 Hz Q 0.71
        Filter 8: ON BP Fc 1000 Hz Q 1.50
        Filter 9: ON NO Fc 5433 Hz Q 5.70
    """.trimIndent()

    @Test
    fun parametricEqParseAndRoundTripPreserveAllFilterTypes() {
        val result = AutoEqFormats.parseParametricEq(hd600ParametricSample)
        assertTrue(result is AutoEqImportResult.Success)
        val profile = (result as AutoEqImportResult.Success).profile
        assertEquals("Sennheiser HD 600", profile.name)
        assertEquals("Sennheiser", profile.brand)
        assertEquals("oratory1990", profile.source)
        assertEquals(FormFactor.OVER_EAR, profile.formFactor)
        assertEquals(AutoEqProfileType.PARAMETRIC, profile.profileType)
        assertEquals(-6.3f, profile.recommendedPreampDb!!, 0.01f)
        assertEquals(PreampOrigin.UPSTREAM_EXPLICIT, profile.preampOrigin)
        assertEquals(9, profile.parametricFilters.size)
        assertEquals(FilterType.LOW_SHELF, profile.parametricFilters[0].type)
        assertEquals(FilterType.PEAKING, profile.parametricFilters[1].type)
        assertFalse(profile.parametricFilters[3].enabled)
        assertEquals(FilterType.HIGH_SHELF, profile.parametricFilters[4].type)
        assertEquals(FilterType.LOW_PASS, profile.parametricFilters[5].type)
        assertEquals(FilterType.HIGH_PASS, profile.parametricFilters[6].type)
        assertEquals(FilterType.BAND_PASS, profile.parametricFilters[7].type)
        assertEquals(FilterType.NOTCH, profile.parametricFilters[8].type)

        // Round-trip export -> parse
        val exported = AutoEqFormats.exportParametricEq(
            name = profile.name,
            preampDb = profile.recommendedPreampDb!!,
            filters = profile.parametricFilters,
            brand = profile.brand,
            source = profile.source,
            formFactor = profile.formFactor
        )
        val reparsed = AutoEqFormats.parseParametricEq(exported) as AutoEqImportResult.Success
        assertEquals(profile.parametricFilters.size, reparsed.profile.parametricFilters.size)
        assertEquals(profile.recommendedPreampDb!!, reparsed.profile.recommendedPreampDb!!, 0.05f)
        for (i in profile.parametricFilters.indices) {
            val a = profile.parametricFilters[i]
            val b = reparsed.profile.parametricFilters[i]
            assertEquals(a.enabled, b.enabled)
            assertEquals(a.type, b.type)
            assertEquals(a.freqHz, b.freqHz, 0.2f)
            assertEquals(a.gainDb, b.gainDb, 0.1f)
            assertEquals(a.qFactor, b.qFactor, 0.02f)
        }
    }

    @Test
    fun parametricEqRejectsMalformedAndUnsupportedActiveFiltersWithLineNumbers() {
        val bad = """
            Preamp: -6,3 dB
            Filter 1: ON UNKNOWN Fc 100 Hz Gain 3.0 dB Q 1.0
            Filter 2: ON PK Fc 100 Hz BW Oct 0.5 Gain 2.0 dB
            Filter 3: ON PK Fc 99999 Hz Gain 2.0 dB Q 1.0
            Filter 4: OFF UNKNOWN Fc 200 Hz
            Garbage line
        """.trimIndent()
        val result = AutoEqFormats.parseParametricEq(bad)
        assertTrue(result is AutoEqImportResult.Failure)
        val failure = result as AutoEqImportResult.Failure
        val errLines = failure.errors.map { it.lineNumber }.toSet()
        assertTrue("Expected error on line 1 (comma decimal): ${failure.errors}", 1 in errLines)
        assertTrue("Expected error on line 2 (unsupported active filter): ${failure.errors}", 2 in errLines)
        assertTrue("Expected error on line 3 (BW Oct): ${failure.errors}", 3 in errLines)
        assertTrue("Expected error on line 4 (freq out of range): ${failure.errors}", 4 in errLines)
        assertTrue("Expected error on line 6 (unrecognized line): ${failure.errors}", 6 in errLines)
        assertTrue("Expected warning for disabled unknown filter on line 5", failure.warnings.any { it.lineNumber == 5 })
    }

    @Test
    fun graphicEqParseInterpolateAndRoundTrip() {
        val raw = "GraphicEQ: 20 6.0; 100 3.0; 1000 -2.0; 10000 4.0; 20000 1.0"
        val res = AutoEqFormats.parseGraphicEq(raw, defaultName = "Test GEQ")
        assertTrue(res is AutoEqImportResult.Success)
        val prof = (res as AutoEqImportResult.Success).profile
        assertNotNullCurve(prof.graphicCurve)
        val curve = prof.graphicCurve!!
        // Verify log-frequency interpolation at geometric midpoint of 100 and 1000 (sqrt(100*1000)=316.23 Hz)
        val mid = curve.sampleLogFreq(316.22775f)
        assertEquals(0.5f, mid, 0.01f)
        // Verify boundary hold (no invented extrapolation)
        assertEquals(6.0f, curve.sampleLogFreq(10f), 0.001f)
        assertEquals(1.0f, curve.sampleLogFreq(22000f), 0.001f)

        // Round-trip export -> parse
        val exported = AutoEqFormats.exportGraphicEq(curve, name = "Test GEQ")
        val reparsed = AutoEqFormats.parseGraphicEq(exported) as AutoEqImportResult.Success
        val c2 = reparsed.profile.graphicCurve!!
        assertEquals(curve.size, c2.size)
        for (i in 0 until curve.size) {
            assertEquals(curve.gainsDb[i], c2.gainsDb[i], 0.1f)
        }

        // Malformed GraphicEQ cases
        assertTrue(AutoEqFormats.parseGraphicEq("100 2.0; 200 1.0") is AutoEqImportResult.Failure)
        assertTrue(AutoEqFormats.parseGraphicEq("GraphicEQ: 100 2.0; 100 1.0") is AutoEqImportResult.Failure)
        assertTrue(AutoEqFormats.parseGraphicEq("GraphicEQ: 100 NaN; 200 1.0") is AutoEqImportResult.Failure)
        assertTrue(AutoEqFormats.parseGraphicEq("GraphicEQ: 200 1.0; 100 2.0") is AutoEqImportResult.Failure)
        assertTrue(AutoEqFormats.parseGraphicEq("GraphicEQ: 20 99.0; 100 0.0") is AutoEqImportResult.Failure)
    }

    @Test
    fun parametricToEqConfigV3AndGraphicExportApproximationNotice() {
        val peq = (AutoEqFormats.parseParametricEq(hd600ParametricSample) as AutoEqImportResult.Success).profile
        val cfg = peq.applyAsManualBandsTo(EqConfig(), applyPreamp = true)
        assertEquals(ResponseCurveMode.RBJ_COOKBOOK, cfg.responseMode)
        assertEquals(9, cfg.bands.size)
        assertEquals(-6.3f, cfg.preamp, 0.05f)
        assertFalse("Should not keep auto correction active when loaded as manual bands", cfg.auto)

        // Preview separates original curve from 32-band projection.
        val preview = peq.buildCurvePreview(targetConfig = EqConfig())
        assertEquals(127, preview.originalFrequenciesHz.size)
        assertEquals(EqBand.FREQUENCIES_32_HZ.size, preview.projected32GainsDb.size)

        // Export to GraphicEQ includes approximation note.
        val geqExport = AutoEqFormats.exportGraphicEqFromConfig(cfg, name = "HD 600 Manual")
        assertTrue(geqExport.contains("approximation", ignoreCase = true))
        val parsed = AutoEqFormats.parseGraphicEq(geqExport)
        assertTrue(parsed is AutoEqImportResult.Success)
    }

    @Test
    fun preampHeadroomAndExtremeProfilesRemainSafeWithoutDoubleApplication() {
        // Extreme positive peak (+9.4 dB)
        val highPeakCurve = GraphicEqCurve(
            floatArrayOf(20f, 1000f, 20000f),
            floatArrayOf(9.4f, 4.0f, -15.0f)
        )
        val profile = AutoEqV2Profile(
            id = "test_extreme",
            name = "Extreme Test",
            brand = "Test",
            model = "Extreme",
            source = "Test",
            rig = "Test",
            formFactor = FormFactor.OVER_EAR,
            profileType = AutoEqProfileType.GRAPHIC_127,
            peakGainDb = 9.4f,
            recommendedPreampDb = -9.4f,
            preampOrigin = PreampOrigin.DERIVED_FROM_PEAK,
            graphicCurve = highPeakCurve
        )
        val legacy = profile.toLegacyProfile()
        // With autoHeadroom=true and preamp=0 -> compensates exactly +9.4 dB once.
        val respAuto = EqConfig(autoHeadroom = true, preamp = 0f).withProfile(legacy).response()
        assertEquals(9.4f, respAuto.headroomDb, 0.05f)
        assertEquals(-9.4f, respAuto.inputDb, 0.05f)
        assertTrue(respAuto.gains.maxOrNull()!! + respAuto.inputDb <= 0.05f)

        // With autoHeadroom=true and user preamp=-6 dB -> does NOT double-compensate (-15.4 dB); only -9.4 dB total!
        val respTrimmed = EqConfig(autoHeadroom = true, preamp = -6.0f).withProfile(legacy).response()
        assertEquals(-9.4f, respTrimmed.inputDb, 0.05f)
        assertEquals(3.4f, respTrimmed.headroomDb, 0.05f)

        // With autoHeadroom=false -> positive combined peak is honestly reported (no silent safety claim).
        val respUnsafe = EqConfig(autoHeadroom = false, preamp = 0f).withProfile(legacy).response()
        assertEquals(0f, respUnsafe.headroomDb, 0.001f)
        assertTrue(respUnsafe.combinedPeakDb > 9.0f)

        // Extreme negative dip combined with manual cut stays finite and guarded.
        val dipCurve = GraphicEqCurve(floatArrayOf(20f, 80f, 20000f), floatArrayOf(-31.1f, -31.1f, 0f))
        val dipCfg = EqConfig(manual = true, bass = -100, autoHeadroom = true)
            .withProfile(AutoEqV2Profile("dip", "Dip", "T", "D", "T", "T", FormFactor.OVER_EAR, AutoEqProfileType.GRAPHIC_32, 0f, 0f, PreampOrigin.DERIVED_FROM_PEAK, dipCurve).toLegacyProfile())
        val dipResp = dipCfg.response()
        assertTrue(dipResp.gains.all { it.isFinite() && abs(it) <= EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB + 0.01f })
    }

    private fun assertNotNullCurve(curve: GraphicEqCurve?) {
        assertTrue("Expected non-null GraphicEqCurve", curve != null)
    }
}

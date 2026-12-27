package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.EqBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import kotlin.math.abs

class AutoEqV2CatalogAndSearchTest {

    private fun assetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        )
        return candidates.first { it.isDirectory && File(it, AutoEqCatalogV2.V2_ASSET_NAME).exists() }
    }

    private fun loadV2Catalog(excludedSources: Set<String> = emptySet()): LoadedAutoEqCatalog {
        val dir = assetsDir()
        val manifest = AutoEqManifest.parse(File(dir, AutoEqCatalogV2.V2_MANIFEST_NAME).readText(Charsets.UTF_8))
        return File(dir, AutoEqCatalogV2.V2_ASSET_NAME).inputStream().use {
            AutoEqCatalogV2.parseV2Stream(it, manifest, excludedSources)
        }
    }

    @Test
    fun v2CatalogIntegrityManifestAndLegacyParity() {
        val dir = assetsDir()
        val v2File = File(dir, AutoEqCatalogV2.V2_ASSET_NAME)
        val v2Bytes = v2File.readBytes()
        val actualSha = MessageDigest.getInstance("SHA-256").digest(v2Bytes)
            .joinToString("") { "%02x".format(it) }

        val manifest = AutoEqManifest.parse(File(dir, AutoEqCatalogV2.V2_MANIFEST_NAME).readText(Charsets.UTF_8))
        assertNotNull("Manifest should parse cleanly", manifest)
        assertEquals(2, manifest!!.schemaVersion)
        assertEquals("7ae0f56d53074872b028649617a22bbb4232feb7", manifest.pinnedCommit)
        assertEquals(manifest.catalogSha256, actualSha)
        assertEquals(6033, manifest.profileCount)

        val loaded = loadV2Catalog()
        assertFalse(loaded.usedLegacyFallback)
        assertEquals(2, loaded.schemaVersion)
        assertEquals(6033, loaded.size)
        assertEquals(23, loaded.facets.sources.size)
        assertEquals(setOf(FormFactor.IN_EAR, FormFactor.OVER_EAR, FormFactor.EARBUD), loaded.facets.formFactors.toSet())
        assertEquals(loaded.size, loaded.entries.map { it.id }.toSet().size)
        assertEquals(loaded.size, loaded.entries.map { it.name }.toSet().size)

        // Verify exact model name set & interpolated 32-band parity with legacy autoeq.tsv.
        val legacyLines = File(dir, AutoEqCatalogV2.LEGACY_ASSET_NAME).readLines(Charsets.UTF_8)
        val legacyMap = legacyLines.associate { line ->
            val name = line.substringBefore('\t')
            val gains = line.substringAfter('\t').split(',').map { it.toInt() / 10f }
            name to gains
        }
        assertEquals(legacyMap.keys, loaded.entries.map { it.name }.toSet())

        var maxDiffDb = 0f
        var diffCount = 0
        for (entry in loaded.entries) {
            val v2Gains32 = entry.toLegacyProfile().gains
            val legGains32 = legacyMap.getValue(entry.name)
            assertEquals(EqBand.FREQUENCIES_32_HZ.size, v2Gains32.size)
            for (i in v2Gains32.indices) {
                val d = abs(v2Gains32[i] - legGains32[i])
                if (d > maxDiffDb) maxDiffDb = d
                if (d > 0.001f) diffCount++
            }
        }
        println("[DatasetParity] maxDiffDb=$maxDiffDb diffBins=$diffCount / ${loaded.size * 32}")
        // Quantization at 0.1 dB on 127-band curve before log-interpolation can differ by <= 0.1 dB from pre-rounded float sample.
        assertTrue("Max diff vs legacy autoeq.tsv exceeded 0.15 dB: $maxDiffDb", maxDiffDb <= 0.15f)
    }

    @Test
    fun runtimeSourceExclusionAndLegacyFallbackWork() {
        val withoutRtings = loadV2Catalog(excludedSources = setOf("Rtings"))
        assertEquals(6033 - 562, withoutRtings.size)
        assertFalse(withoutRtings.entries.any { it.source == "Rtings" })
        assertFalse(withoutRtings.facets.sources.contains("Rtings"))

        // Simulate missing v2 file -> falls back cleanly to legacy autoeq.tsv.
        val dir = assetsDir()
        val fallback = AutoEqCatalogV2.loadWithFallback(openAsset = { name ->
            if (name == AutoEqCatalogV2.V2_ASSET_NAME) throw FileNotFoundException("missing v2")
            File(dir, name).inputStream()
        })
        assertTrue(fallback.usedLegacyFallback)
        assertEquals(1, fallback.schemaVersion)
        assertEquals(6033, fallback.size)
        assertNotNull(fallback.fallbackReason)
        assertFalse(fallback.entries.first().hasMetadata)

        // Simulate corrupt v2 file -> also falls back cleanly.
        val corruptFallback = AutoEqCatalogV2.loadWithFallback(openAsset = { name ->
            if (name == AutoEqCatalogV2.V2_ASSET_NAME) {
                ByteArrayInputStream("CORRUPT_HEADER\nbad_line\n".toByteArray())
            } else {
                File(dir, name).inputStream()
            }
        })
        assertTrue(corruptFallback.usedLegacyFallback)
        assertEquals(6033, corruptFallback.size)
    }

    @Test
    fun searchRankingDiacriticsAliasesAndFuzzyTolerance() {
        val cat = loadV2Catalog()

        // Exact model / brand+model ranking
        val hd600 = AutoEqSearch.search(cat.entries, "HD 600")
        assertTrue(hd600.isNotEmpty())
        assertEquals("Sennheiser HD 600", hd600.first().name)

        val exactFull = AutoEqSearch.search(cat.entries, "Sennheiser HD 600")
        assertEquals("Sennheiser HD 600", exactFull.first().name)

        // Alias matching
        val xm4 = AutoEqSearch.search(cat.entries, "xm4")
        assertTrue(xm4.any { it.name == "Sony WH-1000XM4" })
        assertEquals("Sony WH-1000XM4", xm4.first().name)

        // Typo tolerance (transposition)
        val typo = AutoEqSearch.search(cat.entries, "Sennhesier HD 600")
        assertTrue("Typo query should find Sennheiser HD 600", typo.any { it.name == "Sennheiser HD 600" })
        assertEquals("Sennheiser HD 600", typo.first().name)

        // Diacritic folding + special transliteration + zero-width space stripping across all 18 non-ASCII entries
        val unicodeEntries = cat.entries.filter { it.hasUnicode }
        assertEquals(18, unicodeEntries.size)
        val diacriticChecks = mapOf(
            "AuR Audio Aure" to "AüR Audio Aure",
            "BOHM B-66" to "BÖHM B-66",
            "Gaudio Todi" to "Gaudio Tödi",
            "Mjolnir MKII" to "Linsoul x THOR Mjölnir MKII",
            "RODE NTH-100" to "RØDE NTH-100",
            "Tripowin Lea" to "Tripowin Leá",
            "Erlkonig" to "Vision Ears Erlkönig",
            "PHoNIX" to "Vision Ears PHöNIX",
            "ecoute Audio TH1" to "écoute Audio TH1 (passive)",
            "Bose QuietComfort 35 II Gaming Headset" to "Bose QuietComfort 35 II Gaming Headset\u200B"
        )
        for ((query, expected) in diacriticChecks) {
            val hits = AutoEqSearch.search(cat.entries, query)
            assertTrue("Query '$query' should match '$expected', got ${hits.take(3).map { it.name }}",
                hits.any { it.name == expected })
        }

        // Ranking determinism
        val r1 = AutoEqSearch.search(cat.entries, "sony wh").map { it.id }
        val r2 = AutoEqSearch.search(cat.entries, "sony wh").map { it.id }
        assertEquals(r1, r2)
    }

    @Test
    fun filtersAndDuplicateDisambiguationWork() {
        val cat = loadV2Catalog()

        val oratoryOverEar = AutoEqSearch.search(
            cat.entries,
            "",
            AutoEqSearchFilter(source = "oratory1990", formFactor = FormFactor.OVER_EAR)
        )
        assertTrue(oratoryOverEar.isNotEmpty())
        assertTrue(oratoryOverEar.all { it.source == "oratory1990" && it.formFactor == FormFactor.OVER_EAR })

        val crinacleIem = AutoEqSearch.search(
            cat.entries,
            "Moondrop",
            AutoEqSearchFilter(brand = "Moondrop", source = "crinacle", formFactor = FormFactor.IN_EAR)
        )
        assertTrue(crinacleIem.isNotEmpty())
        assertTrue(crinacleIem.all { it.brand == "Moondrop" && it.source == "crinacle" && it.formFactor == FormFactor.IN_EAR })

        val dups = AutoEqSearch.findDuplicateGroups(cat.entries)
        assertEquals(5, dups.caseInsensitiveGroups.size)
        assertEquals(19, dups.searchKeyCollisionGroups.size)
        assertEquals(1464, dups.modelsWithAlternateUpstreamSources)

        // Short query should not dump thousands of noisy fuzzy hits.
        val shortHits = AutoEqSearch.search(cat.entries, "hd")
        assertTrue("Short query returned too many results: ${shortHits.size}", shortHits.size < 400)
    }

    @Test
    fun jvmSearchAndLoadBenchmarks() {
        val rt = Runtime.getRuntime()
        System.gc()
        val memBefore = rt.totalMemory() - rt.freeMemory()
        val loadStartNs = System.nanoTime()
        val cat = loadV2Catalog()
        val loadMs = (System.nanoTime() - loadStartNs) / 1_000_000.0
        val memAfter = rt.totalMemory() - rt.freeMemory()
        val memDeltaMb = ((memAfter - memBefore).coerceAtLeast(0L)) / (1024.0 * 1024.0)

        // Warmup
        repeat(5) { AutoEqSearch.search(cat.entries, "Sennheiser HD 600") }

        val queries = listOf(
            "exact" to "Sennheiser HD 600",
            "partial" to "moondrop aria",
            "typo_fuzzy" to "sennhesier hd650",
            "diacritic" to "RODE NTH-100",
            "broad" to "sony"
        )
        println("[Bench] JVM=${System.getProperty("java.version")} OS=${System.getProperty("os.name")}")
        println("[Bench] catalog_v2 load=${"%.2f".format(loadMs)} ms, entries=${cat.size}, heap_delta≈${"%.2f".format(memDeltaMb)} MiB")
        for ((label, q) in queries) {
            val iters = 30
            val start = System.nanoTime()
            var count = 0
            repeat(iters) {
                count = AutoEqSearch.search(cat.entries, q).size
            }
            val avgMs = ((System.nanoTime() - start) / iters) / 1_000_000.0
            println("[Bench] search[$label] q='$q' avg=${"%.2f".format(avgMs)} ms hits=$count")
        }

        val filterStart = System.nanoTime()
        var filteredCount = 0
        repeat(30) {
            filteredCount = AutoEqSearch.search(
                cat.entries,
                "hd",
                AutoEqSearchFilter(source = "oratory1990", formFactor = FormFactor.OVER_EAR)
            ).size
        }
        val filterAvgMs = ((System.nanoTime() - filterStart) / 30) / 1_000_000.0
        println("[Bench] search[filtered] avg=${"%.2f".format(filterAvgMs)} ms hits=$filteredCount")

        assertTrue("Catalog load took unexpectedly long: $loadMs ms", loadMs < 5000.0)
    }
}

package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.AutoEqProfile

private fun String.searchKey() = lowercase().filter { it.isLetterOrDigit() || it == '+' }

// Keep the compact gain string until the user actually chooses a model.
class CatalogEntry(line: String) {
    val name = line.substringBefore('\t')
    private val key = name.searchKey()
    private val data = line.substringAfter('\t')

    fun profile() = AutoEqProfile(name, data.split(',').map { it.toInt() / 10f })

    companion object {
        fun search(entries: List<CatalogEntry>, query: String): List<CatalogEntry> {
            val words = query.split(' ').map { it.searchKey() }.filter { it.isNotBlank() }
            return if (words.isEmpty()) entries else entries.filter { entry ->
                words.all { it in entry.key }
            }
        }
    }
}

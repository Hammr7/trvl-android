package com.trvl.app.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceFilterTest {
    private fun file(id: Long, quality: Quality, hdr: Boolean = false, languages: List<String> = listOf("es")) =
        Source(id, "nebula://$id", quality, hdr, false, languages, emptyList(), false, 0)
    private val files = listOf(file(1, Quality.UHD, hdr = true), file(2, Quality.UHD), file(3, Quality.FHD))

    @Test fun offersOnlyWhatSplitsTheList() {
        assertEquals(listOf(SourceFilter.UHD, SourceFilter.FHD, SourceFilter.HDR), SourceFilter.useful(files))
        assertEquals(emptyList<SourceFilter>(), SourceFilter.useful(files.take(1)))
    }

    @Test fun qualitiesReplaceEachOtherAndTheRestAddUp() {
        var chosen = SourceFilter.toggle(emptySet(), SourceFilter.FHD)
        chosen = SourceFilter.toggle(chosen, SourceFilter.UHD)
        assertEquals(listOf(1L, 2L), files.filteredBy(chosen).map { it.linkId })
        chosen = SourceFilter.toggle(chosen, SourceFilter.HDR)
        assertEquals(listOf(1L), files.filteredBy(chosen).map { it.linkId })
        assertEquals(setOf(SourceFilter.UHD), SourceFilter.toggle(chosen, SourceFilter.HDR))
    }
}

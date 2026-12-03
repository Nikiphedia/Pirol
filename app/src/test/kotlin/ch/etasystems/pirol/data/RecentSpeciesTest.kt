package ch.etasystems.pirol.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSpeciesTest {
    @Test fun newestFirstNoDuplicates() {
        var l = emptyList<String>()
        l = RecentSpecies.update(l, "Parus major")
        l = RecentSpecies.update(l, "Turdus merula")
        l = RecentSpecies.update(l, "Parus major")
        assertEquals(listOf("Parus major", "Turdus merula"), l)
    }

    @Test fun cappedAtTen() {
        var l = emptyList<String>()
        for (i in 1..12) l = RecentSpecies.update(l, "Genus sp$i")
        assertEquals(10, l.size)
        assertEquals("Genus sp12", l.first())
    }

    @Test fun blankIgnored() {
        assertEquals(listOf("A b"), RecentSpecies.update(listOf("A b"), "  "))
    }
}

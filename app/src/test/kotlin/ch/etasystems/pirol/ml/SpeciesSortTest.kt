package ch.etasystems.pirol.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** T315: Sortierlogik der Artenlisten. */
class SpeciesSortTest {

    private data class Item(val sci: String, val name: String, val count: Int = 1, val time: Long = 0, val locked: Boolean = false)

    @Before fun setup() {
        SpeciesKey.setAliases(emptyMap())
        SpeciesTaxonomy.setRanks(
            listOf("Piciformes", "Passeriformes"),
            listOf("Picidae", "Paridae", "Turdidae")
        )
        fun i(g: String, o: String, f: String) = SpeciesTaxonomy.Info(g, o, f)
        SpeciesTaxonomy.setIndex(mapOf(
            "dendrocopos_major" to i("aves", "Piciformes", "Picidae"),
            "parus_major" to i("aves", "Passeriformes", "Paridae"),
            "cyanistes_caeruleus" to i("aves", "Passeriformes", "Paridae"),
            "periparus_ater" to i("aves", "Passeriformes", "Paridae"),
            "turdus_merula" to i("aves", "Passeriformes", "Turdidae"),
            "chorthippus_biguttulus" to i("orthoptera", "Orthoptera", "Acrididae")
        ))
    }

    @Test fun mergeByKey_prefersEntryWithFamily() {
        SpeciesKey.setAliases(mapOf("Thinornis_dubius" to "Charadrius_dubius"))
        val with = SpeciesTaxonomy.Info("aves", "Charadriiformes", "Charadriidae")
        val without = SpeciesTaxonomy.Info("aves", "", "")
        // beide Reihenfolgen (LinkedHashMap = feste Reihenfolge)
        val a = SpeciesTaxonomy.mergeByKey(linkedMapOf("Thinornis_dubius" to without, "Charadrius_dubius" to with))
        val b = SpeciesTaxonomy.mergeByKey(linkedMapOf("Charadrius_dubius" to with, "Thinornis_dubius" to without))
        val key = SpeciesKey.of("Charadrius_dubius")
        assertEquals("Charadriidae", a[key]?.family)
        assertEquals("Charadriidae", b[key]?.family)
        assertEquals(1, a.size)
        SpeciesKey.setAliases(emptyMap())
    }

    private fun sort(items: List<Item>, mode: SpeciesSortMode) = SpeciesSort.sort(
        items, mode, "de", { it.name }, { it.sci }, { it.count }, { it.time }, { it.locked }
    ).map { it.sci }

    private val all = listOf(
        Item("Chorthippus_biguttulus", "Nachtigall-Grashüpfer"),
        Item("Turdus_merula", "Amsel"),
        Item("Parus_major", "Kohlmeise"),
        Item("Periparus_ater", "Tannenmeise"),
        Item("Dendrocopos_major", "Buntspecht"),
        Item("Cyanistes_caeruleus", "Blaumeise"),
        Item("Unbekannt_art", "Ärmel")
    )

    @Test fun `systematisch haelt Meisen beisammen, Voegel vor Heuschrecken`() {
        val r = sort(all, SpeciesSortMode.SYSTEMATIC)
        // Piciformes vor Passeriformes, Paridae vor Turdidae, Meisen nach wiss. Name
        assertEquals(
            listOf("Dendrocopos_major", "Cyanistes_caeruleus", "Parus_major", "Periparus_ater", "Turdus_merula",
                "Chorthippus_biguttulus", "Unbekannt_art"), r
        )
    }

    @Test fun `alphabetisch mit Collator, Umlaut wie Grundbuchstabe`() {
        val r = sort(all, SpeciesSortMode.ALPHA).map { all.first { i -> i.sci == it }.name }
        assertEquals(listOf("Amsel", "Ärmel", "Blaumeise", "Buntspecht", "Kohlmeise", "Nachtigall-Grashüpfer", "Tannenmeise"), r)
    }

    @Test fun `Anzahl absteigend, Gleichstand alphabetisch`() {
        val items = listOf(Item("B_b", "Zeisig", 3), Item("A_a", "Amsel", 3), Item("C_c", "Fink", 9))
        assertEquals(listOf("C_c", "A_a", "B_b"), sort(items, SpeciesSortMode.COUNT))
    }

    @Test fun `Zeit neueste zuerst, gesperrte Arten immer oben`() {
        val items = listOf(Item("A_a", "A", time = 1), Item("B_b", "B", time = 9), Item("C_c", "C", time = 5, locked = true))
        assertEquals(listOf("C_c", "B_b", "A_a"), sort(items, SpeciesSortMode.TIME))
        assertEquals(listOf("C_c", "A_a", "B_b"), sort(items, SpeciesSortMode.ALPHA))
    }

    @Test fun `fromName faellt auf Default zurueck`() {
        assertEquals(SpeciesSortMode.COUNT, SpeciesSortMode.fromName("x", SpeciesSortMode.COUNT))
        assertTrue(SpeciesSortMode.fromName("ALPHA", SpeciesSortMode.TIME) == SpeciesSortMode.ALPHA)
    }
}

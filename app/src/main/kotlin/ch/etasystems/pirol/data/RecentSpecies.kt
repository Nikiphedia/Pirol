package ch.etasystems.pirol.data

import ch.etasystems.pirol.ml.SpeciesKey

/** T324: Liste der zuletzt manuell hinzugefuegten Arten (neueste zuerst, ohne Duplikate ueber SpeciesKey). */
object RecentSpecies {
    const val MAX = 10

    /** Setzt [added] an den Anfang, entfernt gleiche Arten (ueber [SpeciesKey.of]), kappt auf [max]. */
    fun update(current: List<String>, added: String, max: Int = MAX): List<String> {
        val name = added.trim()
        if (name.isEmpty()) return current
        val key = SpeciesKey.of(name.replace(' ', '_'))
        val rest = current.filter { SpeciesKey.of(it.replace(' ', '_')) != key }
        return (listOf(name) + rest).take(max)
    }
}

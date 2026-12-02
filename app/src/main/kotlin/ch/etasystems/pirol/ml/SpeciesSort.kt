package ch.etasystems.pirol.ml

import android.content.Context
import java.text.Collator
import java.util.Locale
import org.json.JSONObject

/** T315: Sortiermodi der Artenlisten (Analyse und Kartenfilter). */
enum class SpeciesSortMode {
    /** Zeit: zuletzt erfasste Art zuerst */
    TIME,
    /** Alphabetisch nach Anzeigename */
    ALPHA,
    /** Systematisch (IOC-Reihenfolge, Feldfuehrer) */
    SYSTEMATIC,
    /** Meiste Detektionen zuerst */
    COUNT;

    companion object {
        fun fromName(name: String?, default: SpeciesSortMode): SpeciesSortMode =
            entries.firstOrNull { it.name == name } ?: default
    }
}

/**
 * T315: Taxonomie (Tiergruppe, Ordnung, Familie) je Art aus species_master und die
 * systematische Reihenfolge von Ordnungen/Familien (IOC 15.1, `ioc_family_order.json`).
 * Schluessel immer ueber [SpeciesKey.of].
 */
object SpeciesTaxonomy {
    data class Info(val group: String, val order: String, val family: String)

    @Volatile private var index: Map<String, Info> = emptyMap()
    @Volatile private var orderRank: Map<String, Int> = emptyMap()
    @Volatile private var familyRank: Map<String, Int> = emptyMap()

    fun infoOf(scientificName: String): Info? = index[SpeciesKey.of(scientificName)]

    internal fun orderIndex(order: String): Int = orderRank[order] ?: Int.MAX_VALUE
    internal fun familyIndex(family: String): Int = familyRank[family] ?: Int.MAX_VALUE

    /**
     * T321: Zusammenfuehrung ueber [SpeciesKey.of]. Doppelt gefuehrte Arten (alter + neuer Name, z.B.
     * Thinornis/Charadrius dubius): der Eintrag MIT Familie gewinnt, unabhaengig von der Reihenfolge.
     */
    fun mergeByKey(entries: Map<String, Info>): Map<String, Info> {
        val out = HashMap<String, Info>(entries.size)
        for ((name, info) in entries) {
            val key = SpeciesKey.of(name)
            val old = out[key]
            if (old == null || (old.family.isEmpty() && info.family.isNotEmpty())) out[key] = info
        }
        return out
    }

    /** Wird vom SpeciesNameResolver beim Parsen von species_master gefuettert. */
    fun setIndex(map: Map<String, Info>) { index = map }

    internal fun setRanks(orders: List<String>, families: List<String>) {
        orderRank = orders.withIndex().associate { it.value to it.index }
        familyRank = families.withIndex().associate { it.value to it.index }
    }

    /** Reihenfolge der Ordnungen/Familien aus den Assets laden (klein, ~10 KB). */
    fun loadRanks(context: Context) {
        runCatching {
            val o = JSONObject(context.assets.open("species/ioc_family_order.json").bufferedReader().use { it.readText() })
            val orders = o.getJSONArray("orders").let { a -> List(a.length()) { a.getString(it) } }
            val families = o.getJSONArray("families").let { a -> List(a.length()) { a.getString(it) } }
            setRanks(orders, families)
        }
    }
}

/** T315: reine Sortierlogik. */
object SpeciesSort {

    /** Collator der Sprache, case-insensitiv (PRIMARY ignoriert auch Akzente: "Ae" ~ "Ä"). */
    fun collator(language: String): Collator =
        Collator.getInstance(Locale.forLanguageTag(language)).apply { strength = Collator.PRIMARY }

    /**
     * Sortierschluessel SYSTEMATIC: Voegel zuerst (Ordnung, Familie nach IOC, dann wiss. Name),
     * dann andere Gruppen (Gruppe, Ordnung, Familie alphabetisch), ohne Taxonomie ans Ende.
     */
    fun systematicComparator(): Comparator<String> = Comparator { a, b ->
        val ia = SpeciesTaxonomy.infoOf(a)
        val ib = SpeciesTaxonomy.infoOf(b)
        val ra = rank(ia)
        val rb = rank(ib)
        var c = ra.compareTo(rb)
        if (c == 0 && ia != null && ib != null) {
            c = if (ra == 0) {
                SpeciesTaxonomy.orderIndex(ia.order).compareTo(SpeciesTaxonomy.orderIndex(ib.order))
                    .takeIf { it != 0 } ?: SpeciesTaxonomy.familyIndex(ia.family).compareTo(SpeciesTaxonomy.familyIndex(ib.family))
            } else {
                ia.group.compareTo(ib.group).takeIf { it != 0 }
                    ?: ia.order.compareTo(ib.order).takeIf { it != 0 }
                    ?: ia.family.compareTo(ib.family)
            }
            // Voegel mit unbekannter Familie: alphabetisch nach Familie hinter den bekannten
            if (c == 0 && ra == 0) c = ia.family.compareTo(ib.family)
        }
        if (c != 0) c else SpeciesKey.normalize(a).compareTo(SpeciesKey.normalize(b))
    }

    private fun rank(i: SpeciesTaxonomy.Info?): Int = when {
        i == null -> 2
        i.group == "aves" -> 0
        else -> 1
    }

    /**
     * Sortiert [items] nach [mode]. [locked] steht immer oben (Analyse: lockSpecies).
     * TIME: neueste [time] zuerst; COUNT: meiste zuerst, Gleichstand alphabetisch.
     */
    fun <T> sort(
        items: List<T>,
        mode: SpeciesSortMode,
        language: String,
        name: (T) -> String,
        scientific: (T) -> String,
        count: (T) -> Int,
        time: (T) -> Long,
        locked: (T) -> Boolean = { false }
    ): List<T> {
        val coll = collator(language)
        val alpha = Comparator<T> { a, b ->
            val c = coll.compare(name(a), name(b))
            if (c != 0) c else scientific(a).compareTo(scientific(b))
        }
        val sys = systematicComparator()
        val main: Comparator<T> = when (mode) {
            SpeciesSortMode.TIME -> compareByDescending<T> { time(it) }.then(alpha)
            SpeciesSortMode.ALPHA -> alpha
            SpeciesSortMode.SYSTEMATIC -> Comparator<T> { a, b -> sys.compare(scientific(a), scientific(b)) }.then(alpha)
            SpeciesSortMode.COUNT -> compareByDescending<T> { count(it) }.then(alpha)
        }
        return items.sortedWith(compareByDescending<T> { locked(it) }.then(main))
    }
}

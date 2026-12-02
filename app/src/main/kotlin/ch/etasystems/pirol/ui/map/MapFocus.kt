package ch.etasystems.pirol.ui.map

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

/**
 * T316: Einschraenkung der Karte auf eine Session (und optional einzelne Detektionen).
 * @param sessionId Session-Ordnername; bei der laufenden Aufnahme der aktuelle Ordnername
 * @param detectionIds null = alle Meldungen der Session, sonst nur diese
 * @param label Anzeigetext fuer den Hinweis-Chip (Startzeit/Bemerkung)
 */
data class MapFocusScope(
    val sessionId: String,
    val detectionIds: Set<String>? = null,
    val label: String = ""
)

/**
 * T316: Anfrage an die Karte. [targetDetectionId] mit Position: zentrieren und Marker auswaehlen;
 * ohne: einmal auf alle Beobachtungen zoomen.
 */
data class MapFocusRequest(
    val scope: MapFocusScope,
    val targetDetectionId: String? = null,
    val targetLat: Double? = null,
    val targetLon: Double? = null
)

/**
 * T316: Koin-Singleton, ueber das Live/Analyse die Karte ansteuern.
 * [request] haelt die Anfrage bis die Karte sie uebernimmt; [navigateEvents] loest den Tab-Wechsel aus.
 */
class MapFocus {
    private val _request = MutableStateFlow<MapFocusRequest?>(null)
    val request: StateFlow<MapFocusRequest?> = _request.asStateFlow()
    private val _navigate = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val navigateEvents: SharedFlow<Unit> = _navigate.asSharedFlow()

    fun show(request: MapFocusRequest) {
        _request.value = request
        _navigate.tryEmit(Unit)
    }

    fun consume() { _request.value = null }
}

/** Reine Logik zu Fokus-Ansicht und Zentrierknopf (T316). */
object MapFocusLogic {

    /**
     * Marker der fokussierten Session. Historische Marker nach sessionId, Live-Marker nur wenn
     * [liveSessionId] der Fokus-Session entspricht (Live-Marker haben keine sessionId); Doppelte
     * (gleiche Detektions-ID) werden zugunsten des Live-Markers entfernt.
     */
    fun visibleMarkers(
        historical: List<MapViewModel.MapMarker>,
        live: List<MapViewModel.MapMarker>,
        scope: MapFocusScope,
        liveSessionId: String?
    ): List<MapViewModel.MapMarker> {
        val useLive = liveSessionId != null && liveSessionId == scope.sessionId
        val liveIn = if (useLive) live else emptyList()
        val liveIds = liveIn.mapTo(HashSet()) { it.detectionId }
        val hist = historical.filter { it.sessionId == scope.sessionId && it.detectionId !in liveIds }
        val all = hist + liveIn
        val ids = scope.detectionIds ?: return all
        return all.filter { it.detectionId in ids }
    }

    /** Anzeigetext fuer den Chip: Startzeit ohne Sekunden/Offset, dazu die Bemerkung (max. 24 Zeichen). */
    fun sessionLabel(startedAt: String, note: String?): String {
        val time = startedAt.take(16).replace('T', ' ')
        val n = note?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.length > 24) it.take(23) + "…" else it }
        return if (n != null) "$time $n" else time
    }

    data class Bounds(val north: Double, val south: Double, val east: Double, val west: Double) {
        val isPoint: Boolean get() = north == south && east == west
    }

    /** Umschliessendes Rechteck; null bei leerer Liste. */
    fun bounds(points: List<Pair<Double, Double>>): Bounds? {
        if (points.isEmpty()) return null
        var n = -90.0; var s = 90.0; var e = -180.0; var w = 180.0
        for ((lat, lon) in points) {
            n = max(n, lat); s = min(s, lat); e = max(e, lon); w = min(w, lon)
        }
        return Bounds(n, s, e, w)
    }

    /** Rechteck um [margin] (Anteil der Ausdehnung, je Seite) erweitert. */
    fun withMargin(b: Bounds, margin: Double = 0.15): Bounds {
        val dLat = (b.north - b.south) * margin
        val dLon = (b.east - b.west) * margin
        return Bounds(b.north + dLat, b.south - dLat, b.east + dLon, b.west - dLon)
    }
}

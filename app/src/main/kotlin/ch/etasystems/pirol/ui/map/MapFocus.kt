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
 * @param variant Rescan-Variante (T321), deren Detektionen die Karte zeigt; null = Original
 */
data class MapFocusScope(
    val sessionId: String,
    val detectionIds: Set<String>? = null,
    val label: String = "",
    val variant: String? = null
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
     * Marker der fokussierten Session. Historische Marker nach sessionId, Live-Marker nur wenn sie mit
     * dem Ordnernamen der Fokus-Session getaggt sind (T321: nie Marker zweier Aufnahmen mischen); Doppelte
     * (gleiche Detektions-ID) werden zugunsten des Live-Markers entfernt.
     */
    fun visibleMarkers(
        historical: List<MapViewModel.MapMarker>,
        live: List<MapViewModel.MapMarker>,
        scope: MapFocusScope
    ): List<MapViewModel.MapMarker> {
        val liveIn = live.filter { it.sessionId == scope.sessionId }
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

    /**
     * T321: Hat die Fokus-Session ihre Live-Marker verloren (Aufnahme gestoppt/neu gestartet), muss sie
     * aus den Dateien neu geladen werden: Fokus liegt auf der zuvor laufenden Session [prevLive] und die
     * laufende Session hat gewechselt oder die Live-Liste wurde geleert.
     */
    fun needsReload(focusSessionId: String?, prevLive: String?, curLive: String?, prevLiveCount: Int, liveCount: Int): Boolean {
        if (focusSessionId == null || focusSessionId != prevLive) return false
        return curLive != prevLive || (prevLiveCount > 0 && liveCount == 0)
    }

    /** T321: Mindest-Ausdehnung (Grad) um eine Gruppe nahe beieinander liegender Punkte, ~200 m. */
    const val MIN_SPAN_DEG = 0.0018

    /** T321: Rechteck mindestens [minSpan] Grad hoch und breit (um die Mitte aufgeweitet). */
    fun withMinSpan(b: Bounds, minSpan: Double = MIN_SPAN_DEG): Bounds {
        val dLat = (b.north - b.south)
        val dLon = (b.east - b.west)
        // Laengengrad schrumpft mit cos(Breite): gleiche Strecke in Metern
        val minLon = minSpan / kotlin.math.cos(Math.toRadians((b.north + b.south) / 2)).coerceAtLeast(0.2)
        val padLat = if (dLat < minSpan) (minSpan - dLat) / 2 else 0.0
        val padLon = if (dLon < minLon) (minLon - dLon) / 2 else 0.0
        return Bounds(b.north + padLat, b.south - padLat, b.east + padLon, b.west - padLon)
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

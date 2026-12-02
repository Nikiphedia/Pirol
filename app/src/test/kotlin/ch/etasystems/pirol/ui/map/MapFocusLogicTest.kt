package ch.etasystems.pirol.ui.map

import ch.etasystems.pirol.ml.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T316: Fokus-Filter der Marker, Umschliessendes Rechteck und Chip-Text. */
class MapFocusLogicTest {

    private fun marker(id: String, session: String, lat: Double = 47.0, lon: Double = 8.0, live: Boolean = false) =
        MapViewModel.MapMarker(
            detectionId = id, sessionId = session, latitude = lat, longitude = lon,
            species = "Parus major", confidence = 0.9f, timestampMs = 0L,
            verificationStatus = VerificationStatus.UNVERIFIED, isLive = live
        )

    @Test
    fun onlyFocusedSessionIsShown() {
        val hist = listOf(marker("a", "s1"), marker("b", "s2"), marker("c", "s1"))
        val r = MapFocusLogic.visibleMarkers(hist, emptyList(), MapFocusScope("s1"))
        assertEquals(listOf("a", "c"), r.map { it.detectionId })
    }

    @Test
    fun detectionIdsRestrictFurther() {
        val hist = listOf(marker("a", "s1"), marker("c", "s1"))
        val r = MapFocusLogic.visibleMarkers(hist, emptyList(), MapFocusScope("s1", setOf("c")))
        assertEquals(listOf("c"), r.map { it.detectionId })
    }

    @Test
    fun liveMarkersBelongToTheRunningSessionAndReplaceDuplicates() {
        val hist = listOf(marker("a", "s1"), marker("b", "s1"))
        val live = listOf(marker("b", "s1", live = true), marker("n", "s1", live = true))
        val r = MapFocusLogic.visibleMarkers(hist, live, MapFocusScope("s1"))
        assertEquals(listOf("a", "b", "n"), r.map { it.detectionId })
        assertTrue(r.last { it.detectionId == "b" }.isLive)
    }

    @Test
    fun liveMarkersIgnoredForOtherSession() {
        val live = listOf(marker("n", "s1", live = true))
        assertTrue(MapFocusLogic.visibleMarkers(emptyList(), live, MapFocusScope("s2")).isEmpty())
    }

    @Test
    fun boundsOfNoPointsIsNull() {
        assertNull(MapFocusLogic.bounds(emptyList()))
    }

    @Test
    fun boundsOfOnePointIsPoint() {
        val b = MapFocusLogic.bounds(listOf(47.0 to 8.0))!!
        assertTrue(b.isPoint)
        assertEquals(47.0, b.north, 0.0)
    }

    @Test
    fun boundsAndMargin() {
        val b = MapFocusLogic.bounds(listOf(47.0 to 8.0, 47.2 to 8.4, 47.1 to 8.1))!!
        assertEquals(47.2, b.north, 1e-9); assertEquals(47.0, b.south, 1e-9)
        assertEquals(8.4, b.east, 1e-9); assertEquals(8.0, b.west, 1e-9)
        val m = MapFocusLogic.withMargin(b, 0.1)
        assertEquals(47.22, m.north, 1e-9); assertEquals(46.98, m.south, 1e-9)
        assertEquals(8.44, m.east, 1e-9); assertEquals(7.96, m.west, 1e-9)
    }

    @Test
    fun liveMarkersOfNewRecordingNotMixedWithOldFocus() {
        // T321: Fokus auf Aufnahme A, inzwischen laeuft B (Live-Marker mit Tag B)
        val hist = listOf(marker("a", "A"))
        val live = listOf(marker("x", "B", live = true))
        assertEquals(listOf("a"), MapFocusLogic.visibleMarkers(hist, live, MapFocusScope("A")).map { it.detectionId })
    }

    @Test
    fun needsReloadOnStopOrSessionChange() {
        assertTrue(MapFocusLogic.needsReload("A", "A", "A", 3, 0))   // Liste geleert
        assertTrue(MapFocusLogic.needsReload("A", "A", null, 3, 3))  // Session beendet
        assertTrue(MapFocusLogic.needsReload("A", "A", "B", 0, 0))   // neue Aufnahme
        assertEquals(false, MapFocusLogic.needsReload("A", "A", "A", 3, 4))
        assertEquals(false, MapFocusLogic.needsReload("A", "B", "B", 3, 0))  // Fokus nicht auf der laufenden
        assertEquals(false, MapFocusLogic.needsReload(null, "A", null, 3, 0))
    }

    @Test
    fun minSpanWidensPointsAndKeepsLargeBounds() {
        val p = MapFocusLogic.withMinSpan(MapFocusLogic.Bounds(47.0, 47.0, 8.0, 8.0))
        assertEquals(MapFocusLogic.MIN_SPAN_DEG, p.north - p.south, 1e-9)
        assertTrue(p.east - p.west > MapFocusLogic.MIN_SPAN_DEG)
        val near = MapFocusLogic.withMinSpan(MapFocusLogic.Bounds(47.00005, 47.0, 8.00005, 8.0))
        assertEquals(MapFocusLogic.MIN_SPAN_DEG, near.north - near.south, 1e-9)
        val big = MapFocusLogic.Bounds(47.2, 47.0, 8.4, 8.0)
        assertEquals(big, MapFocusLogic.withMinSpan(big))
    }

    @Test
    fun sessionLabel() {
        assertEquals("2026-04-20 14:30", MapFocusLogic.sessionLabel("2026-04-20T14:30:00+02:00", null))
        assertEquals("2026-04-20 14:30 Hecke", MapFocusLogic.sessionLabel("2026-04-20T14:30:00+02:00", " Hecke "))
        assertEquals(24, MapFocusLogic.sessionLabel("2026-04-20T14:30:00+02:00", "x".repeat(40)).length - 17)
    }
}

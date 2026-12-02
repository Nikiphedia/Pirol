package ch.etasystems.pirol.ui.map

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.etasystems.pirol.data.repository.SessionManager
import ch.etasystems.pirol.location.LocationData
import ch.etasystems.pirol.location.LocationProvider
import ch.etasystems.pirol.location.SessionTrack
import ch.etasystems.pirol.ml.DetectionListState
import ch.etasystems.pirol.ml.DetectionResult
import ch.etasystems.pirol.ml.VerificationEvent
import ch.etasystems.pirol.ml.VerificationStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ch.etasystems.pirol.R
import ch.etasystems.pirol.ui.AppStrings

enum class FilterMode { ALL, LIVE_ONLY, RECENT_3 }

class MapViewModel(
    private val sessionManager: SessionManager,
    private val detectionListState: DetectionListState,
    private val locationProvider: LocationProvider,
    private val audioPlayer: ch.etasystems.pirol.audio.AudioPlayer,  // T173
    private val playback: ch.etasystems.pirol.audio.PlaybackController,  // T173
    private val appPreferences: ch.etasystems.pirol.data.AppPreferences,  // T173: excerptMaxSec
    private val trackRecorder: ch.etasystems.pirol.location.TrackRecorder,  // T191: Live-Route
    private val mapFocus: MapFocus  // T316: Auf-Karte-zeigen-Anfragen
) : ViewModel() {

    /** T173: Schluessel der laufenden Wiedergabe (gemeinsam mit Live/Analyse: "det:<id>") */
    val playingKey: StateFlow<String?> = playback.playingKey

    /**
     * T173: Ausschnitt der Detektion aus ihrer Session abspielen bzw. stoppen (Umschalter).
     * Historisch: Session-Ordner ueber die sessionId; live: laufende Session, sonst juengste.
     */
    fun toggleMarkerPlayback(marker: MapMarker) {
        val key = ch.etasystems.pirol.audio.PlaybackKeys.detection(marker.detectionId)
        if (playback.isPlaying(key)) {
            playback.stop()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val dir = if (marker.isLive) {
                sessionManager.currentSessionDir ?: sessionManager.listSessions().firstOrNull()
            } else findSessionDir(marker.sessionId)
            val det = if (marker.isLive) {
                detectionListState.getDetections().firstOrNull { it.id == marker.detectionId }
            } else dir?.let { d ->
                sessionManager.loadDetectionsWithVerifications(d).firstOrNull { it.id == marker.detectionId }
            }
            val rec = dir?.let { sessionManager.loadRecording(it) }
            if (det == null || rec == null || rec.durationSec <= 0f) {
                snackbarChannel.trySend(MapSnackbar(AppStrings.get(R.string.live_aufnahme_nicht_verfuegbar_teilen_in)))
                return@launch
            }
            val range = rec.excerptRange(det, appPreferences.excerptMaxSec.toFloat())
            playback.play(key) {
                audioPlayer.playFromOffset(rec, startSec = range.startSec, endSec = range.endSec, normalizeDbfs = -10f)
            }
        }
    }

    val currentLocation: StateFlow<LocationData?> = locationProvider.location

    /** T112: letzte bekannte Position holen (startet kein Tracking), damit die Karte auf den Standort zoomen kann. */
    fun requestLastKnownLocation() {
        viewModelScope.launch { locationProvider.ensureFix() }  // T206: bei Bedarf auch frischer Fix
    }

    data class MapMarker(
        val detectionId: String,
        val sessionId: String,
        val latitude: Double,
        val longitude: Double,
        val species: String,
        val scientificName: String = "",  // T111: fuer SpeciesNameResolver im Cluster-Dialog
        val confidence: Float,
        val timestampMs: Long,
        val verificationStatus: VerificationStatus,
        val isLive: Boolean = false,
        val count: Int = 1,
        val atlasCode: String? = null
    )

    data class MarkerCluster(
        val centerLat: Double,
        val centerLon: Double,
        val items: List<MapMarker>
    )

    enum class LinkType { SIMULTANEOUS, PROBABLE, SAME_INDIVIDUAL }

    data class SimultaneousLink(
        val lat1: Double, val lon1: Double,
        val lat2: Double, val lon2: Double,
        val type: LinkType,
        val detectionId1: String,
        val detectionId2: String
    )

    data class MapUiState(
        val markers: List<MapMarker> = emptyList(),
        val liveMarkers: List<MapMarker> = emptyList(),
        val selectedCluster: MarkerCluster? = null,
        val centerLat: Double = 47.38,
        val centerLon: Double = 8.54,
        val isLoading: Boolean = false,
        val filterMode: FilterMode = FilterMode.ALL,
        val longPressTarget: MapMarker? = null,
        val positionMoveTarget: MapMarker? = null,
        val editTarget: MapMarker? = null,
        val editDetection: DetectionResult? = null,
        val lockedSpecies: Set<String> = emptySet(),
        val focusMode: Boolean = false,
        val focusSpecies: String? = null,
        val focusKey: String? = null,  // T247: SpeciesKey der Fokus-Art (Vergleich statt Anzeigename)
        val linkAnchor: MapMarker? = null,
        val linkTarget: MapMarker? = null,
        val simultaneousLinks: List<SimultaneousLink> = emptyList(),
        /** T191: Routen der geladenen Sessions (ohne Live-Session) */
        val tracks: List<SessionTrack> = emptyList(),
        /** T272: Session-Memos mit Position (Mikrofon-Marker) und das angetippte Memo */
        val memoMarkers: List<MemoMapMarker> = emptyList(),
        val selectedMemo: MemoMapMarker? = null,
        /** T191: Route der laufenden Aufnahme, live fortgeschrieben */
        val liveTrack: SessionTrack? = null,
        /** T204: ausgeblendete Arten (Schluessel); neue Arten sind standardmaessig sichtbar */
        val hiddenSpecies: Set<String> = emptySet(),
        /** T204: nur Alarmarten (Watchlist) anzeigen */
        val onlyAlarm: Boolean = false,
        /** T316: Einschraenkung auf eine Session (null = normale Ansicht, FilterMode gilt) */
        val focus: MapFocusScope? = null,
        /** T316: Ordnername der laufenden Session beim Setzen des Fokus (Live-Marker gehoeren dazu) */
        /** T316: einmal auf alle angezeigten Beobachtungen zoomen */
        val pendingFit: Boolean = false,
        /** T316: Detektion, auf die zentriert und deren Marker ausgewaehlt wird */
        val pendingTarget: MapFocusRequest? = null
    ) {
        /** T191: anzuzeigende Routen; die laufende Session nur einmal (live statt Datei) */
        fun visibleTracks(): List<SessionTrack> {
            if (focus != null) {  // T316: nur die Spur der fokussierten Session
                val live = liveTrack?.takeIf { it.sessionId == focus.sessionId && it.points.size >= 2 }
                return if (live != null) listOf(live)
                    else tracks.filter { it.sessionId == focus.sessionId }
            }
            val live = liveTrack?.takeIf { it.points.size >= 2 }
            val hist = if (filterMode == FilterMode.LIVE_ONLY) emptyList()
                else tracks.filter { it.sessionId != liveTrack?.sessionId }
            return hist + listOfNotNull(live)
        }
    }

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    /** T321: laufender Ladevorgang; ein neuer ersetzt den alten */
    private var loadJob: Job? = null

    init {
        // Live-Arm: snapshotFlow auf version reagiert auf jede addDetections()-Aenderung
        viewModelScope.launch {
            var prevLive: String? = null
            var prevLiveCount = 0
            snapshotFlow { detectionListState.version.value }.collect { _ ->
                val liveSession = sessionManager.currentSessionDir?.name  // T321: Marker tragen ihre Aufnahme
                val live = detectionListState.getDetections().mapNotNull { det ->
                    if (det.latitude != null && det.longitude != null && isVisibleOnMap(det.verificationStatus)) {
                        MapMarker(
                            detectionId = det.id,
                            sessionId = liveSession ?: "",
                            latitude = det.latitude,
                            longitude = det.longitude,
                            species = ch.etasystems.pirol.ml.StoredSpeciesNames.of(det.scientificName, det.commonName),  // T287
                            scientificName = det.scientificName,
                            confidence = det.confidence,
                            timestampMs = det.timestampMs,
                            verificationStatus = det.verificationStatus,
                            isLive = true,
                            count = det.count,
                            atlasCode = det.atlasCode
                        )
                    } else null
                }
                _uiState.update { it.copy(liveMarkers = live) }
                // T321: Fokus auf der laufenden Aufnahme: nach Stopp/Neustart aus den Dateien nachladen
                val f = _uiState.value.focus
                if (MapFocusLogic.needsReload(f?.sessionId, prevLive, liveSession, prevLiveCount, live.size)) loadFocusSession(f!!)
                prevLive = liveSession
                prevLiveCount = live.size
            }
        }
        // T191: Live-Route der laufenden Aufnahme
        viewModelScope.launch {
            trackRecorder.liveTrack.collect { live -> _uiState.update { it.copy(liveTrack = live) } }
        }
        // Lock-Arm: gesperrte Arten beobachten
        viewModelScope.launch {
            detectionListState.lockedSpecies.collect { locked ->
                _uiState.update { it.copy(lockedSpecies = locked) }
            }
        }
        // T299: Session-Memos live auf die Karte (ohne Neuladen)
        viewModelScope.launch {
            sessionManager.sessionMemoEvents.collect { ev ->
                _uiState.update { st ->
                    val updated = when (ev) {
                        is ch.etasystems.pirol.data.repository.SessionMemoEvent.Added ->
                            MemoMapMarkers.append(st.memoMarkers, MemoMapMarkers.of(ev.sessionId, listOf(ev.memo)))
                        is ch.etasystems.pirol.data.repository.SessionMemoEvent.Removed ->
                            MemoMapMarkers.remove(st.memoMarkers, ev.sessionId, ev.file)
                    }
                    val live = sessionManager.currentSessionDir?.name
                    st.copy(memoMarkers = MemoMapMarkers.forFilter(st.filterMode, live, updated))
                }
            }
        }
        // T316: Anfragen "Auf Karte zeigen" uebernehmen
        viewModelScope.launch {
            mapFocus.request.collect { req ->
                if (req != null) { applyFocus(req); mapFocus.consume() }
            }
        }
        // T321: liegt schon eine Fokus-Anfrage an, laedt applyFocus nur die eine Session (kein doppeltes Laden)
        if (mapFocus.request.value == null) loadHistoricalDetections(FilterMode.ALL)
    }

    /** T316: Karte auf eine Session einschraenken; FilterMode bleibt gespeichert */
    private fun applyFocus(req: MapFocusRequest) {
        _uiState.update {
            it.copy(
                focus = req.scope,
                pendingFit = req.targetDetectionId == null,
                pendingTarget = req.takeIf { r -> r.targetDetectionId != null },
                selectedCluster = null,
                isLoading = true
            )
        }
        loadFocusSession(req.scope)  // T321: nur die Fokus-Session (evtl. Variante), Session evtl. frisch beendet
    }

    /** T321: Marker, Spur und Memos nur der Fokus-Session laden (mit Rescan-Variante, falls gesetzt). */
    private fun loadFocusSession(scope: MapFocusScope) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            val markers = mutableListOf<MapMarker>()
            val tracks = mutableListOf<SessionTrack>()
            val memos = mutableListOf<MemoMapMarker>()
            val sessions = sessionManager.listSessions()
            val dir = sessions.firstOrNull { it.name == scope.sessionId }
                ?: sessions.firstOrNull { sessionManager.loadMetadata(it)?.sessionId == scope.sessionId }
            if (dir != null) loadSessionInto(dir, scope.variant, markers, tracks, memos)
            ensureActive()
            _uiState.update {
                it.copy(
                    markers = markers, tracks = tracks, memoMarkers = memos,
                    centerLat = markers.lastOrNull()?.latitude ?: it.centerLat,
                    centerLon = markers.lastOrNull()?.longitude ?: it.centerLon,
                    isLoading = false
                )
            }
        }
    }

    /** T316: Hinweis-Chip geschlossen: zurueck zur normalen Ansicht */
    fun clearFocus() {
        val mode = _uiState.value.filterMode
        _uiState.update { it.copy(focus = null, pendingFit = false, pendingTarget = null) }
        setFilter(mode)
    }

    /** T316: Fokus-Aktion (Zoom bzw. Zentrieren) erledigt */
    fun focusHandled() {
        _uiState.update { it.copy(pendingFit = false, pendingTarget = null) }
    }

    /** T316: Zentrierknopf angetippt */
    fun requestFit() {
        _uiState.update { it.copy(pendingFit = true) }
    }

    /** T204: Art im Artfilter ein-/ausblenden */
    fun toggleSpecies(key: String) {
        _uiState.update { it.copy(hiddenSpecies = MapSpeciesFilter.toggle(it.hiddenSpecies, key)) }
    }

    /** T204: alle angegebenen Arten ein- (visible = true) bzw. ausblenden */
    fun setSpeciesVisible(keys: Collection<String>, visible: Boolean) {
        _uiState.update { it.copy(hiddenSpecies = if (visible) it.hiddenSpecies - keys.toSet() else it.hiddenSpecies + keys) }
    }

    fun setOnlyAlarm(on: Boolean) {
        _uiState.update { it.copy(onlyAlarm = on) }
    }

    /** Filter umschalten — LIVE_ONLY zeigt nur liveMarkers, sonst historische laden */
    fun setFilter(mode: FilterMode) {
        _uiState.update { it.copy(filterMode = mode) }
        // T321: waehrend der Einschraenkung nur merken (die Karte bleibt auf der Fokus-Session), gilt nach clearFocus
        if (_uiState.value.focus != null) return
        if (mode == FilterMode.LIVE_ONLY) {
            loadJob?.cancel()
            _uiState.update { it.copy(markers = emptyList(), tracks = emptyList(), memoMarkers = emptyList(), selectedMemo = null, isLoading = false) }
            // T299: Memos der laufenden Session zeigen
            viewModelScope.launch(Dispatchers.IO) {
                val dir = sessionManager.currentSessionDir ?: return@launch
                val memos = MemoMapMarkers.of(dir.name, sessionManager.loadSessionMemos(dir))
                _uiState.update { st ->
                    if (st.filterMode == FilterMode.LIVE_ONLY) st.copy(memoMarkers = MemoMapMarkers.append(st.memoMarkers, memos)) else st
                }
            }
        } else {
            loadHistoricalDetections(mode)
        }
    }

    /** Eine Session (Original oder Rescan-Variante [variant]) in die Listen laden. */
    private suspend fun loadSessionInto(
        dir: java.io.File, variant: String?,
        allMarkers: MutableList<MapMarker>, tracks: MutableList<SessionTrack>, memoMarkers: MutableList<MemoMapMarker>
    ) {
        val meta = sessionManager.loadMetadata(dir) ?: return
        val detections = sessionManager.loadDetectionsWithVerifications(dir, variant)
        // T191: Route (fehlt bei Sessions ohne track.jsonl -> leer, kein Fehler)
        val track = sessionManager.loadTrack(dir)
        if (track.size >= 2) tracks.add(SessionTrack(meta.sessionId, track))
        memoMarkers += MemoMapMarkers.of(meta.sessionId, sessionManager.loadSessionMemos(dir))  // T272
        for (det in detections) {
            if (det.latitude != null && det.longitude != null && isVisibleOnMap(det.verificationStatus)) {
                allMarkers.add(
                    MapMarker(
                        detectionId = det.id,
                        sessionId = meta.sessionId,
                        latitude = det.latitude,
                        longitude = det.longitude,
                        species = ch.etasystems.pirol.ml.StoredSpeciesNames.of(det.scientificName, det.commonName),  // T287
                        scientificName = det.scientificName,
                        confidence = det.confidence,
                        timestampMs = det.timestampMs,
                        verificationStatus = det.verificationStatus,
                        isLive = false,
                        count = det.count,
                        atlasCode = det.atlasCode
                    )
                )
            }
        }
    }

    /** Historische Detektionen aus Sessions laden (RECENT_3: nur die letzten 3 Sessions) */
    private fun loadHistoricalDetections(mode: FilterMode) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            val allMarkers = mutableListOf<MapMarker>()
            val tracks = mutableListOf<SessionTrack>()
            val memoMarkers = mutableListOf<MemoMapMarker>()  // T272
            val sessions = sessionManager.listSessions()
            val filtered = if (mode == FilterMode.RECENT_3) sessions.take(3) else sessions

            for (dir in filtered) loadSessionInto(dir, null, allMarkers, tracks, memoMarkers)
            ensureActive()  // T321: abgeloester Ladevorgang schreibt nichts mehr

            val center = allMarkers.lastOrNull()
            _uiState.update {
                it.copy(
                    markers = allMarkers,
                    tracks = tracks,
                    memoMarkers = memoMarkers,
                    centerLat = center?.latitude ?: 47.38,
                    centerLon = center?.longitude ?: 8.54,
                    isLoading = false
                )
            }
        }
    }

    fun selectCluster(cluster: MarkerCluster) {
        _uiState.update { it.copy(selectedCluster = cluster) }
    }

    /** T272: Session-Memo-Marker angetippt */
    fun selectMemo(memo: MemoMapMarker) {
        _uiState.update { it.copy(selectedMemo = memo) }
    }

    fun dismissMemo() {
        _uiState.update { it.copy(selectedMemo = null) }
    }

    /** T272: Session-Memo der Karte abspielen bzw. stoppen (Umschalter, gleicher Schluessel wie die Analyse). */
    fun toggleMemoPlayback(memo: MemoMapMarker) {
        val key = ch.etasystems.pirol.audio.PlaybackKeys.memo(memo.key)
        if (playback.isPlaying(key)) {
            playback.stop()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val dir = findSessionDir(memo.sessionId)
            val source = dir?.let { sessionManager.memoSource(it, memo.file) }
            withContext(Dispatchers.Main) {
                when (source) {
                    is java.io.File -> playback.play(key) { audioPlayer.play(source) }
                    is android.net.Uri -> playback.play(key) { audioPlayer.play(source) }
                    else -> snackbarChannel.trySend(MapSnackbar(AppStrings.get(R.string.analysis_memo_nicht_gefunden)))
                }
            }
        }
    }

    fun dismissCluster() {
        _uiState.update { it.copy(selectedCluster = null) }
    }

    /** Long-Press auf historischen Marker → Auswahl-Dialog oeffnen */
    fun onMarkerLongPress(marker: MapMarker) {
        _uiState.update { it.copy(longPressTarget = marker) }
    }

    fun dismissLongPressMenu() {
        _uiState.update { it.copy(longPressTarget = null) }
    }

    /** T165: true, wenn Live-Verschiebungen in detections.jsonl landen (laufende Session); sonst nur in der Liste. */
    val liveMovePersisted: Boolean get() = sessionManager.isActive

    /** Verschiebe-Modus starten (historisch und live, T165) */
    fun selectMarkerForMove(marker: MapMarker) {
        _uiState.update { it.copy(positionMoveTarget = marker, longPressTarget = null, selectedCluster = null) }
    }

    /** Neue Position bestaetigen, speichern und Snackbar mit Undo zeigen (T165) */
    fun confirmPositionMove(newLat: Double, newLon: Double) {
        val target = _uiState.value.positionMoveTarget ?: return
        _uiState.update { it.copy(positionMoveTarget = null) }
        val oldLat = target.latitude
        val oldLon = target.longitude
        viewModelScope.launch {
            if (!applyPosition(target, newLat, newLon)) {
                snackbarChannel.trySend(MapSnackbar(AppStrings.get(R.string.common_save_failed)))
                return@launch
            }
            snackbarChannel.trySend(
                MapSnackbar(AppStrings.get(R.string.map_position_verschoben, target.species), AppStrings.get(R.string.common_undo)) {
                    viewModelScope.launch { applyPosition(target, oldLat, oldLon) }
                }
            )
        }
    }

    /**
     * Position schreiben: Live -> Liste (+ detections.jsonl und Event bei laufender Session),
     * historisch -> POSITION_MOVED in die Session-Datei. Marker-State wird in-place aktualisiert.
     */
    private suspend fun applyPosition(target: MapMarker, lat: Double, lon: Double): Boolean {
        val ok = withContext(Dispatchers.IO) {
            verificationMutex.withLock {
                runCatching {
                    if (target.isLive) {
                        // T251 (M1): Liste atomar aendern, dann den aktuellen Listenstand schreiben (keine alte Kopie)
                        val det = detectionListState.modifyDetection(target.detectionId) {
                            it.copy(latitude = lat, longitude = lon)
                        } ?: return@runCatching false
                        if (sessionManager.isActive) {
                            runCatching { persistCurrent(det.id) }  // Fehler: bleibt vorgemerkt (naechster Flush)
                            sessionManager.appendVerification(
                                VerificationEvent(
                                    detectionId = det.id, status = det.verificationStatus,
                                    verifiedAtMs = System.currentTimeMillis(),
                                    actionType = VerificationEvent.ACTION_POSITION_MOVED,
                                    newValue = "$lat,$lon"
                                )
                            )
                        }
                    } else {
                        sessionManager.recordPositionMoved(
                            sessionId = target.sessionId, detectionId = target.detectionId,
                            newLat = lat, newLon = lon, status = target.verificationStatus
                        )
                    }
                    true
                }.getOrDefault(false)
            }
        }
        if (!ok) return false
        _uiState.update { state ->
            state.copy(
                markers = MapPositionMove.applyTo(state.markers, target.detectionId, lat, lon),
                selectedCluster = state.selectedCluster?.let { c ->
                    c.copy(items = MapPositionMove.applyTo(c.items, target.detectionId, lat, lon))
                }
            )
        }
        return true
    }

    /** Verschiebe-Modus beenden ohne Aenderung */
    fun dismissPositionMove() {
        _uiState.update { it.copy(positionMoveTarget = null) }
    }

    /** Marker bearbeiten: historisch aus Session-Datei, live aus DetectionListState (T111) */
    fun selectMarkerForEdit(marker: MapMarker) {
        if (marker.isLive) {
            val det = detectionListState.getDetections().firstOrNull { it.id == marker.detectionId } ?: return
            _uiState.update { it.copy(editTarget = marker, editDetection = det) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val dir = sessionManager.findSessionDir(marker.sessionId) ?: return@launch  // T251 (M5)
            val det = sessionManager.loadDetectionsWithVerifications(dir)
                .firstOrNull { it.id == marker.detectionId } ?: return@launch
            _uiState.update { it.copy(editTarget = marker, editDetection = det) }
        }
    }

    /** Speichern: Detection aktualisieren + Marker in-place updaten */
    fun saveDetectionEdit(count: Int, atlasCode: String?, note: String?) {
        val marker = _uiState.value.editTarget ?: return
        val det = _uiState.value.editDetection ?: return
        val updated = det.copy(count = count, atlasCode = atlasCode, note = note)
        fun patch(m: MapMarker) =
            if (m.detectionId == marker.detectionId) m.copy(count = count, atlasCode = atlasCode) else m
        if (marker.isLive) {
            // Live: Liste aktualisieren (triggert liveMarkers-Neuaufbau), Datei nur bei laufender Session.
            // T251 (M1): nur die eigenen Felder atomar auf den aktuellen Listenstand
            detectionListState.modifyDetection(det.id) { it.copy(count = count, atlasCode = atlasCode, note = note) }
            _uiState.update { state ->
                state.copy(
                    selectedCluster = state.selectedCluster?.let { c -> c.copy(items = c.items.map(::patch)) },
                    editTarget = null,
                    editDetection = null
                )
            }
            if (!sessionManager.isActive) return
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { persistCurrent(det.id) }  // T251 (M1)
                val now = System.currentTimeMillis()
                if (det.count != count) sessionManager.appendVerification(
                    VerificationEvent(det.id, det.verificationStatus, verifiedAtMs = now,
                        actionType = VerificationEvent.ACTION_COUNT_CHANGED))
                if (det.atlasCode != atlasCode) sessionManager.appendVerification(
                    VerificationEvent(det.id, det.verificationStatus, verifiedAtMs = now,
                        actionType = VerificationEvent.ACTION_ATLAS_SET))
                if (det.note != note) sessionManager.appendVerification(
                    VerificationEvent(det.id, det.verificationStatus, verifiedAtMs = now,
                        actionType = VerificationEvent.ACTION_NOTE_ADDED))
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Historisch: in die Datei der Marker-Session schreiben (replaceDetection trifft nur die aktive Session)
            // T251 (M5): Lookup ueber den Ordnernamen; (M1) nur die eigenen Felder auf den aktuellen Stand
            val dir = sessionManager.findSessionDir(marker.sessionId)
            if (dir != null) sessionManager.modifyDetectionIn(dir, marker.detectionId) {
                it.copy(count = count, atlasCode = atlasCode, note = note)
            }
            else sessionManager.replaceDetection(updated)
            _uiState.update { state ->
                state.copy(
                    markers = state.markers.map(::patch),
                    selectedCluster = state.selectedCluster?.let { c -> c.copy(items = c.items.map(::patch)) },
                    editTarget = null,
                    editDetection = null
                )
            }
        }
    }

    // ── T113: Verifikation auf der Karte ─────────────────────────────

    data class MapSnackbar(val message: String, val actionLabel: String? = null, val onAction: (() -> Unit)? = null)

    private val snackbarChannel = Channel<MapSnackbar>(Channel.BUFFERED)
    val snackbarEvents = snackbarChannel.receiveAsFlow()

    // Serialisiert Verifikations-IO (Schnell-Taps)
    private val verificationMutex = Mutex()
    private val verifyJson = Json { encodeDefaults = true }

    private suspend fun findSessionDir(sessionId: String) = sessionManager.findSessionDir(sessionId)  // T251 (M5)

    /** T251 (M1): aktuellen Listenstand unter der Listen-Sperre vormerken und sofort schreiben (wie LiveViewModel). */
    private suspend fun persistCurrent(detectionId: String) {
        detectionListState.withCurrent(detectionId) { sessionManager.queueDetectionUpdate(it) }
        sessionManager.flushDetectionUpdatesOrThrow()
    }

    /** Aktualisiert Marker in Hauptliste + offenem Cluster; abgelehnte verschwinden (T108). */
    private fun applyMarkerStatus(marker: MapMarker, status: VerificationStatus) {
        val visible = MapVerification.visibleAfter(status)
        fun patch(list: List<MapMarker>) =
            if (visible) list.map { if (it.detectionId == marker.detectionId) MapVerification.withStatus(it, status) else it }
            else list.filter { it.detectionId != marker.detectionId }
        _uiState.update { state ->
            state.copy(
                markers = patch(state.markers),
                selectedCluster = state.selectedCluster?.let { c ->
                    val items = patch(c.items)
                    if (items.isEmpty()) null else c.copy(items = items)
                },
                longPressTarget = null
            )
        }
    }

    /** Bestaetigen / Unsicher / Ablehnen direkt auf der Karte, mit Snackbar-Undo. */
    fun verifyMarker(marker: MapMarker, status: VerificationStatus) {
        viewModelScope.launch {
            var prevCorrected: String? = null
            if (marker.isLive) {
                val det = detectionListState.getDetections().firstOrNull { it.id == marker.detectionId } ?: return@launch
                prevCorrected = det.correctedSpecies
                // Gleiche Logik wie LiveViewModel.verifyDetection: Liste (Live-Tab zieht nach) + Datei bei aktiver Session
                detectionListState.updateVerification(marker.detectionId, status, null)
                if (sessionManager.isActive) withContext(Dispatchers.IO) {
                    verificationMutex.withLock {
                        runCatching {
                            sessionManager.appendVerification(
                                MapVerification.eventFor(marker.detectionId, status, System.currentTimeMillis()))
                        }.onFailure {
                            detectionListState.updateVerification(marker.detectionId, marker.verificationStatus, prevCorrected)
                            snackbarChannel.trySend(MapSnackbar(AppStrings.get(R.string.common_save_failed)))
                        }
                    }
                }
            } else {
                val ok = withContext(Dispatchers.IO) {
                    verificationMutex.withLock {
                        val dir = findSessionDir(marker.sessionId) ?: return@withLock false
                        prevCorrected = sessionManager.loadDetectionsWithVerifications(dir)
                            .firstOrNull { it.id == marker.detectionId }?.correctedSpecies
                        runCatching {
                            sessionManager.appendVerificationLine(
                                dir,
                                verifyJson.encodeToString(
                                    MapVerification.eventFor(marker.detectionId, status, System.currentTimeMillis())
                                ) + "\n"
                            )
                        }.isSuccess
                    }
                }
                if (!ok) {
                    snackbarChannel.trySend(MapSnackbar(AppStrings.get(R.string.common_save_failed)))
                    return@launch
                }
            }
            applyMarkerStatus(marker, status)
            val record = MapVerification.UndoRecord(marker, marker.verificationStatus, prevCorrected)
            snackbarChannel.trySend(
                MapSnackbar(MapVerification.message(status, marker.species), AppStrings.get(R.string.common_undo)) {
                    undoVerification(record)
                }
            )
        }
    }

    private fun undoVerification(record: MapVerification.UndoRecord) {
        val m = record.marker
        viewModelScope.launch {
            if (m.isLive) {
                // Live-Marker bauen sich ueber die Liste neu auf
                detectionListState.updateVerification(m.detectionId, record.previousStatus, record.previousCorrected)
                if (sessionManager.isActive) withContext(Dispatchers.IO) {
                    verificationMutex.withLock { runCatching { sessionManager.removeLastVerification(m.detectionId) } }
                }
            } else {
                withContext(Dispatchers.IO) {
                    verificationMutex.withLock {
                        val dir = findSessionDir(m.sessionId) ?: return@withLock
                        runCatching {
                            sessionManager.appendVerificationLine(
                                dir,
                                verifyJson.encodeToString(MapVerification.undoEvent(record, System.currentTimeMillis())) + "\n"
                            )
                        }
                    }
                }
                // Marker wieder einblenden bzw. Status zuruecksetzen
                _uiState.update { state ->
                    val restored = MapVerification.withStatus(m, record.previousStatus)
                    val exists = state.markers.any { it.detectionId == m.detectionId }
                    state.copy(
                        markers = when {
                            exists -> state.markers.map { if (it.detectionId == m.detectionId) restored else it }
                            MapVerification.visibleAfter(record.previousStatus) -> state.markers + restored
                            else -> state.markers
                        }
                    )
                }
            }
        }
    }

    fun dismissEdit() {
        _uiState.update { it.copy(editTarget = null, editDetection = null) }
    }

    fun enterFocusMode(anchor: MapMarker) {
        if (anchor.isLive) return
        _uiState.update {
            it.copy(
                focusMode = true,
                focusSpecies = anchor.species,
                focusKey = MapSpeciesFilter.keyOf(anchor),
                linkAnchor = anchor,
                longPressTarget = null
            )
        }
    }

    fun selectLinkTarget(marker: MapMarker) {
        if (!_uiState.value.focusMode) return
        if (marker.detectionId == _uiState.value.linkAnchor?.detectionId) return
        _uiState.update { it.copy(linkTarget = marker) }
    }

    fun confirmLink(type: LinkType) {
        val anchor = _uiState.value.linkAnchor ?: return
        val target = _uiState.value.linkTarget ?: return
        val actionType = when (type) {
            LinkType.SIMULTANEOUS    -> VerificationEvent.ACTION_SIMULTANEOUS_LINK
            LinkType.PROBABLE        -> VerificationEvent.ACTION_PROBABLE_LINK
            LinkType.SAME_INDIVIDUAL -> VerificationEvent.ACTION_SAME_INDIVIDUAL
        }
        viewModelScope.launch(Dispatchers.IO) {
            sessionManager.recordSimultaneousLink(
                sessionId = anchor.sessionId,
                detectionId1 = anchor.detectionId,
                detectionId2 = target.detectionId,
                actionType = actionType
            )
            val newLink = SimultaneousLink(
                lat1 = anchor.latitude, lon1 = anchor.longitude,
                lat2 = target.latitude, lon2 = target.longitude,
                type = type,
                detectionId1 = anchor.detectionId,
                detectionId2 = target.detectionId
            )
            _uiState.update {
                it.copy(
                    simultaneousLinks = it.simultaneousLinks + newLink,
                    linkTarget = null
                )
            }
        }
    }

    fun exitFocusMode() {
        _uiState.update {
            it.copy(
                focusMode = false,
                focusSpecies = null,
                focusKey = null,
                linkAnchor = null,
                linkTarget = null
            )
        }
    }

    fun dismissLinkTarget() {
        _uiState.update { it.copy(linkTarget = null) }
    }
}

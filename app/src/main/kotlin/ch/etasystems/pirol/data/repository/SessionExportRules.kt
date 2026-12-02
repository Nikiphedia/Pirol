package ch.etasystems.pirol.data.repository

import ch.etasystems.pirol.ml.DetectionResult
import ch.etasystems.pirol.rescan.RescanFiles
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** T258: Eine Datei einer Session fuer Export (ZIP oder Ordner); [path] relativ zum Session-Ordner mit '/'. */
class ExportEntry(val path: String, val open: () -> InputStream)

/**
 * T258: Gemeinsame Regeln fuer Upload-ZIP und "Speichern unter" (ZIP/Ordner).
 * Nicht exportiert werden Schattendateien (T240), die Zusatzdatei der Detektions-Updates (T253)
 * und die Auftragsdatei des Bearbeitens (T257). detections.jsonl kommt aus dem zusammengefuehrten Stand.
 * T261: auch nicht die Merkliste der Mensch-Fenster (verriete, wo Menschen zu hoeren waren).
 * T303: unter memos/ nur WAVs, die noch zu einem Memo gehoeren (memos.jsonl oder voiceMemoFile einer
 * Detektion) und nicht gerade zum Loeschen vorgemerkt sind ([PendingMemoDeletes]).
 */
object SessionExportRules {

    const val DETECTIONS_ENTRY = "detections.jsonl"

    /** true = Datei mit diesem Namen gehoert nicht in den Export. */
    fun isExcluded(fileName: String): Boolean =
        ShadowReplace.isShadowFile(fileName) ||
            fileName == DetectionUpdateLog.FILE ||
            fileName == SessionInfoEdit.JOURNAL_FILE ||
            fileName == ch.etasystems.pirol.audio.export.HumanWindows.FILE

    /** Alle exportierbaren Dateien eines Session-Ordners im Dateisystem (rekursiv). */
    fun entriesOf(sessionDir: File): List<ExportEntry> {
        fun entry(f: File) = ExportEntry(f.relativeTo(sessionDir).path.replace(BACKSLASH, '/')) { FileInputStream(f) }
        val files = sessionDir.walkTopDown().filter { it.isFile }.toList()
        return keepReferencedMemos(
            files.filter { !isExcluded(it.name) }.map(::entry),
            sessionDir.name,
            files.filter { isUpdatesFile(it.name) }.map(::entry)  // T305: Zusatzdatei nur lesen
        )
    }

    private const val BACKSLASH = '\\'

    /** T305: Zusatzdatei der Detektions-Updates des Originals; wird nie exportiert, nur zum Lesen der Memo-Referenzen. */
    fun isUpdatesFile(fileName: String): Boolean = fileName == DetectionUpdateLog.FILE

    private fun isMemoEntry(path: String): Boolean = path.startsWith(SessionMemos.DIR + "/")

    /**
     * T303: Memo-WAVs ohne Bezug weglassen (verwaiste Datei nach gescheitertem Loeschen, Memo in der Undo-Frist).
     * Bezug: Eintrag in memos.jsonl (Session-Memo) oder voiceMemoFile der aktuellen Fassung einer Detektion
     * (Original und Varianten, Art-Memo). Gelesen wird ueber die Eintraege selbst (File und SAF gleich).
     * [sessionName] = Ordnername (Schluessel fuer [PendingMemoDeletes]).
     */
    fun keepReferencedMemos(
        entries: List<ExportEntry>,
        sessionName: String,
        /** T305 (N1): nicht exportierte Zusatzdatei (detections.updates.jsonl), nur zum Lesen der Referenzen */
        readOnly: List<ExportEntry> = emptyList()
    ): List<ExportEntry> {
        if (entries.none { isMemoEntry(it.path) }) return entries
        val byPath = (readOnly + entries).associateBy { it.path }
        fun text(path: String): String? = byPath[path]?.let { e -> e.open().use { it.readBytes().toString(Charsets.UTF_8) } }
        val detectionTexts = entries.map { it.path }
            .filter { '/' !in it && RescanFiles.updatesFor(it) != null }
            .mapNotNull { name ->
                val main = text(name) ?: return@mapNotNull null
                val updates = DetectionUpdateLog.latestLines(text(RescanFiles.updatesFor(name)!!))
                if (updates.isEmpty()) main else DetectionUpdateLog.applyTo(main, updates).text
            }
        val referenced = referencedMemos(text(SessionMemos.FILE), detectionTexts) - PendingMemoDeletes.of(sessionName)
        return entries.filter { !isMemoEntry(it.path) || it.path in referenced }
    }

    /** T303: referenzierte Memo-Pfade (relativ, mit '/') aus memos.jsonl und Detektionstexten (letzte Fassung je ID). */
    fun referencedMemos(memosJsonl: String?, detectionTexts: List<String>): Set<String> {
        val out = HashSet<String>()
        SessionMemos.parse(memosJsonl).forEach { out += normalize(it.file) }
        for (t in detectionTexts) {
            val last = LinkedHashMap<String, String?>()
            t.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val d = try { SessionJson.lenient.decodeFromString<DetectionResult>(line) } catch (_: Exception) { null }
                if (d != null) last[d.id] = d.voiceMemoFile
            }
            last.values.filterNotNull().filter { it.isNotBlank() }.forEach { out += normalize(it) }
        }
        return out
    }

    private fun normalize(p: String): String = p.trim().replace('\\', '/').removePrefix("./")
}

/**
 * T303: Session-Memos in der Undo-Frist des Loeschens (prozessweit, nur Speicher). Ein Export in dieser Frist
 * laesst sie bereits weg; Undo nimmt die Vormerkung zurueck. Nach einem Prozess-Ende ist nichts vorgemerkt
 * (das Memo wurde dann nie geloescht und ist wieder sichtbar).
 */
object PendingMemoDeletes {
    private val pending = ConcurrentHashMap.newKeySet<String>()
    /** T319: Schluessel -> sofortiges Ausfuehren der Loeschung (kehrt erst nach deren Ende zurueck) */
    private val expediters = ConcurrentHashMap<String, suspend () -> Unit>()

    private fun key(sessionName: String, file: String) = "$sessionName|$file"

    /** [expedite] fuehrt die Loeschung sofort aus und wartet bis sie fertig ist (idempotent). */
    fun add(sessionName: String, file: String, expedite: (suspend () -> Unit)? = null) {
        pending += key(sessionName, file)
        if (expedite != null) expediters[key(sessionName, file)] = expedite
    }
    fun remove(sessionName: String, file: String) {
        pending -= key(sessionName, file)
        expediters -= key(sessionName, file)
    }

    /** Vorgemerkte Memo-Pfade der Session [sessionName] */
    fun of(sessionName: String): Set<String> {
        val prefix = "$sessionName|"
        return pending.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
    }

    /**
     * T319: Vorgemerkte Loeschungen der Session sofort ausfuehren (Undo-Frist endet). Vor jedem Export/Upload
     * aufrufen, damit memos.jsonl, WAV und Raven-Tabelle uebereinstimmen, bevor die Dateien gelesen werden.
     */
    suspend fun flush(sessionName: String) {
        val prefix = "$sessionName|"
        for (run in expediters.filterKeys { it.startsWith(prefix) }.values.toList()) run()
    }
}

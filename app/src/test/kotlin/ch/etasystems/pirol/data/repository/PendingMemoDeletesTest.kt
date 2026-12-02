package ch.etasystems.pirol.data.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** T319: Vorgemerkte Memo-Loeschungen werden vor einem Export sofort ausgefuehrt */
class PendingMemoDeletesTest {

    @Test fun flushFuehrtNurDieSessionAus() = runBlocking {
        val ran = mutableListOf<String>()
        PendingMemoDeletes.add("sA", "memos/a.wav") { ran += "a"; PendingMemoDeletes.remove("sA", "memos/a.wav") }
        PendingMemoDeletes.add("sB", "memos/b.wav") { ran += "b"; PendingMemoDeletes.remove("sB", "memos/b.wav") }
        PendingMemoDeletes.flush("sA")
        assertEquals(listOf("a"), ran)
        assertTrue(PendingMemoDeletes.of("sA").isEmpty())
        assertEquals(setOf("memos/b.wav"), PendingMemoDeletes.of("sB"))
        PendingMemoDeletes.flush("sB")
        assertEquals(listOf("a", "b"), ran)
    }

    @Test fun undoNimmtVormerkungZurueckFlushLaeuftNichtMehr() = runBlocking {
        var ran = 0
        PendingMemoDeletes.add("sU", "memos/u.wav") { ran++ }
        PendingMemoDeletes.remove("sU", "memos/u.wav")  // Undo in der Frist
        PendingMemoDeletes.flush("sU")
        assertEquals(0, ran)
        assertTrue(PendingMemoDeletes.of("sU").isEmpty())
    }

    @Test fun zweiterFlushVorZipIstHarmlos() = runBlocking {
        // T321: Worker ruft flush vor dem Nachscannen und vor dem ZIP; die Aktion bleibt idempotent
        var ran = 0
        PendingMemoDeletes.add("sZ", "memos/z.wav") { ran++; PendingMemoDeletes.remove("sZ", "memos/z.wav") }
        PendingMemoDeletes.flush("sZ")
        PendingMemoDeletes.flush("sZ")
        assertEquals(1, ran)
    }

    @Test fun flushOhneVormerkungTutNichts() = runBlocking {
        PendingMemoDeletes.flush("keine")
    }
}

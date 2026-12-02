package ch.etasystems.pirol.data.sync

import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T319: Sperr-Entscheid aus Work-Zustaenden und Status nach Abbruch */
class UploadCancelTest {

    @Test fun eingereihteArbeitSperrt() {
        assertTrue(UploadQueueProbe.isPending(listOf(WorkInfo.State.ENQUEUED)))
        assertTrue(UploadQueueProbe.isPending(listOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.RUNNING)))
        assertTrue(UploadQueueProbe.isPending(listOf(WorkInfo.State.BLOCKED)))
    }

    @Test fun abgeschlosseneArbeitSperrtNicht() {
        assertFalse(UploadQueueProbe.isPending(emptyList()))
        assertFalse(UploadQueueProbe.isPending(listOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED)))
    }

    @Test fun abbruchSetztStatusDerSessionZurueck() {
        assertEquals(UploadStatus.Idle, statusAfterCancel(UploadStatus.InProgress("a", 0.3f), "a"))
        assertEquals(UploadStatus.Idle, statusAfterCancel(UploadStatus.AwaitingDecision("a", true), "a"))
    }

    @Test fun abbruchLaesstFremdenStatusStehen() {
        val other = UploadStatus.InProgress("b", 0.3f)
        assertEquals(other, statusAfterCancel(other, "a"))
        assertEquals(UploadStatus.Idle, statusAfterCancel(UploadStatus.Idle, "a"))
        val ok = UploadStatus.Success("a")
        assertEquals(ok, statusAfterCancel(ok, "a"))
    }
}

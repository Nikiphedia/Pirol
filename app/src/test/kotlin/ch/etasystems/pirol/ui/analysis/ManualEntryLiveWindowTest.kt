package ch.etasystems.pirol.ui.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** T321: Live-Fenster von "+ Art" und gezieltes Schliessen der Undo-Snackbar. */
class ManualEntryLiveWindowTest {

    @Test fun lastTenSeconds() {
        assertEquals(35f to 45f, ManualEntryTime.liveWindow(45f, 32000))
    }

    @Test fun neverNegative() {
        assertEquals(0f to 4f, ManualEntryTime.liveWindow(4f, 48000))
        assertEquals(0f to 0f, ManualEntryTime.liveWindow(0f, 48000))
    }

    @Test fun withoutPositionOrRateNoWindow() {
        assertNull(ManualEntryTime.liveWindow(null, 48000))
        assertNull(ManualEntryTime.liveWindow(30f, 0))
    }

    @Test fun undoDismissOnlyForSameTag() {
        val tag = UndoTags.memo("memos/a.wav")
        assertEquals(true, UndoTags.shouldDismiss(tag, tag))
        assertEquals(false, UndoTags.shouldDismiss(null, tag))              // keine Snackbar des Memos sichtbar
        assertEquals(false, UndoTags.shouldDismiss("alt", tag))             // Undo einer Alternative
        assertEquals(false, UndoTags.shouldDismiss(UndoTags.memo("b"), tag))
    }
}

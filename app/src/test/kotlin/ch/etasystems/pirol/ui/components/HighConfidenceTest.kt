package ch.etasystems.pirol.ui.components

import ch.etasystems.pirol.ml.DetectionResult
import ch.etasystems.pirol.ml.VerificationStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HighConfidenceTest {
    private fun det(conf: Float, status: VerificationStatus = VerificationStatus.UNVERIFIED, manual: Boolean = false) =
        DetectionResult(
            id = "x", scientificName = "Turdus merula", commonName = "Amsel", confidence = conf,
            timestampMs = 0L, chunkStartSec = 0f, chunkEndSec = 3f, sampleRate = 48000, verificationStatus = status, manualEntry = manual
        )

    @Test fun boundaryIsInclusive() {
        assertTrue(HighConfidence.isHighConfidence(det(0.90f), 0.90f))
        assertFalse(HighConfidence.isHighConfidence(det(0.89f), 0.90f))
    }

    @Test fun verifiedIsNotHighlighted() {
        VerificationStatus.values().filter { it != VerificationStatus.UNVERIFIED }.forEach {
            assertFalse(HighConfidence.isHighConfidence(det(0.99f, it), 0.90f))
        }
    }

    @Test fun manualIsNotHighlighted() {
        assertFalse(HighConfidence.isHighConfidence(det(0.99f, manual = true), 0.90f))
    }
}

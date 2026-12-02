package ch.etasystems.pirol.ui.components

import ch.etasystems.pirol.ml.DetectionResult
import ch.etasystems.pirol.ml.VerificationStatus

/** T318: Logik fuer den maigruenen Rand sicherer Erkennungen (nur Anzeige). */
object HighConfidence {
    const val MIN = 0.50f
    const val MAX = 0.99f

    /** true = unverifizierte, nicht manuelle Detektion mit Konfidenz >= Schwelle. */
    fun isHighConfidence(d: DetectionResult, threshold: Float): Boolean =
        d.verificationStatus == VerificationStatus.UNVERIFIED && !d.manualEntry && d.confidence >= threshold
}

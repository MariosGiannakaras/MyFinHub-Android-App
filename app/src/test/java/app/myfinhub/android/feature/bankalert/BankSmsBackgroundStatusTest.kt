package app.myfinhub.android.feature.bankalert

import org.junit.Assert.assertTrue
import org.junit.Test

class BankSmsBackgroundStatusTest {
    @Test
    fun restrictedPowerSaveAndOrdinaryOptimizationRemainSeparateSignals() {
        val status = BankSmsBackgroundStatus(restricted = true, powerSave = false, powerAllowlisted = false)
        assertTrue(status.restrictionText.contains("ενεργός περιορισμός"))
        assertTrue(status.powerSaveText.contains("ανενεργή"))
        assertTrue(status.optimizationText.contains("δεν σημαίνει αποκλεισμό SMS"))
    }

    @Test
    fun noRestrictionReportedIsNotProofOfDeliveryAndUnknownDoesNotMeanAllowed() {
        val status = BankSmsBackgroundStatus(restricted = false, powerSave = true, powerAllowlisted = true)
        assertTrue(status.restrictionText.contains("δεν αναφέρθηκε"))
        assertTrue(status.powerSaveText.contains(": ενεργή"))
        assertTrue(status.optimizationText.contains("εξαίρεση ενεργή"))
        val unknown = BankSmsBackgroundStatus()
        assertTrue(unknown.restrictionText.contains("δεν είναι γνωστός"))
        assertTrue(unknown.powerSaveText.contains("άγνωστη"))
        assertTrue(unknown.optimizationText.contains("άγνωστη"))
    }
}

package app.myfinhub.android.feature.bankalert

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankSmsPermissionUiTest {
    @Test
    fun blockedNotificationChannelDoesNotOfferEmptyRuntimeRequest() {
        val ui = bankSmsPermissionUi(true, true, true, false, false, false)
        assertFalse(ui.showCaptureRequest)
        assertTrue(ui.showNotificationSettings)
        assertFalse(ui.showReceiveSettings)
        assertFalse(ui.showReadSettings)
        assertTrue(ui.captureStatus.contains("απενεργοποιημένες"))
    }

    @Test
    fun deniedRuntimePermissionsExposeDirectSettingsInsteadOfRepeatingRequest() {
        val ui = bankSmsPermissionUi(true, false, false, false, true, false)
        assertFalse(ui.showCaptureRequest)
        assertTrue(ui.showReceiveSettings)
        assertTrue(ui.showNotificationSettings)
        assertTrue(ui.showReadSettings)
        assertTrue(ui.captureStatus.contains("άδεια SMS"))
        val notificationOnly = bankSmsPermissionUi(true, true, false, false, false, false)
        assertFalse(notificationOnly.showCaptureRequest)
        assertFalse(notificationOnly.showReceiveSettings)
        assertTrue(notificationOnly.captureStatus.contains("Χωρίς άδεια ειδοποιήσεων"))
    }

    @Test
    fun readSettingsRemainSeparateFromCaptureAndRequireRecoveryOptIn() {
        val beforeConsent = bankSmsPermissionUi(true, true, true, true, false, false)
        assertFalse(beforeConsent.showReadSettings)
        val firstConsent = bankSmsPermissionUi(false, false, false, false, false, false)
        assertTrue(firstConsent.showCaptureRequest)
        assertFalse(firstConsent.showReceiveSettings)
        assertFalse(firstConsent.showNotificationSettings)
        assertFalse(beforeConsent.showCaptureRequest)
        val deniedRead = bankSmsPermissionUi(true, true, true, true, true, false)
        assertTrue(deniedRead.showReadSettings)
        assertFalse(deniedRead.showReceiveSettings)
        assertFalse(deniedRead.showNotificationSettings)
        val fullyGranted = bankSmsPermissionUi(true, true, true, true, true, true)
        assertFalse(fullyGranted.showReadSettings)
        assertFalse(fullyGranted.showCaptureRequest)
        val notOptedIn = bankSmsPermissionUi(false, true, true, true, false, false)
        assertTrue(notOptedIn.showCaptureRequest)
        assertFalse(notOptedIn.showReadSettings)
    }
}

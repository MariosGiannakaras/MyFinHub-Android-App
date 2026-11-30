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
    fun deniedRuntimePermissionsExposeBothRequestAndSettings() {
        val ui = bankSmsPermissionUi(true, false, false, false, true, false)
        assertTrue(ui.showCaptureRequest)
        assertTrue(ui.showReceiveSettings)
        assertTrue(ui.showNotificationSettings)
        assertTrue(ui.showReadSettings)
        assertTrue(ui.captureStatus.contains("άδεια SMS"))
        val notificationOnly = bankSmsPermissionUi(true, true, false, false, false, false)
        assertTrue(notificationOnly.showCaptureRequest)
        assertFalse(notificationOnly.showReceiveSettings)
        assertTrue(notificationOnly.captureStatus.contains("Χωρίς άδεια ειδοποιήσεων"))
    }

    @Test
    fun readSettingsRemainSeparateFromCaptureAndRequireRecoveryOptIn() {
        val beforeConsent = bankSmsPermissionUi(true, true, true, true, false, false)
        assertFalse(beforeConsent.showReadSettings)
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

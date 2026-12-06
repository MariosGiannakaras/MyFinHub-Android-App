package app.myfinhub.android.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.core.network.DeviceSessionRecord
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.utilities.AmountVisibilityPreference
import app.myfinhub.android.feature.utilities.AppDiagnosticsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Full native Home → phone Settings route acceptance, not the retired Web admin screen. */
class D6MobileSettingsNavigationAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realSettingsRouteOpensExistingPrivacySafeNoticeHistory() {
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Ρυθμίσεις").performClick()
        compose.onNodeWithText("Ιστορικό ειδοποιήσεων")
            .performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Δεν υπάρχουν ειδοποιήσεις").assertIsDisplayed()
    }

    @Test fun realSettingsRouteOpensExistingDiagnosticsOnlyWithSnapshot() {
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    diagnostics = AppDiagnosticsSnapshot(
                        versionName = "1.0.0-test",
                        buildType = "debug",
                        environment = "Test",
                        apiHost = "api.example.invalid",
                        networkStatus = "Χωρίς σύνδεση",
                        apiStatus = "Χωρίς δεδομένα",
                        sessionStatus = "Ενεργή",
                        lastSuccessfulSync = "2026-11-16T10:00:00Z",
                        lastDiagnosticCode = null,
                    ),
                )
            }
        }
        compose.onNodeWithContentDescription("Ρυθμίσεις").performClick()
        compose.onNodeWithText("Διαγνωστικά και υποστήριξη")
            .performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Ασφαλή στοιχεία για έλεγχο και υποστήριξη")
            .assertIsDisplayed()
    }

    @Test fun homePrivacyToggleSettingsAndActivityShareOneRetainedDevicePreference() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = AmountVisibilityPreference.read(context)
        try {
            AmountVisibilityPreference.write(context, false)
            compose.setContent {
                MyFinHubTheme {
                    MyFinHubAppContent(
                        homeState = syntheticHomeUiState(),
                        onHomeAction = {},
                    )
                }
            }

            // Home privacy action updates the same device preference that Settings reads.
            compose.onNodeWithContentDescription("Εμφάνιση ποσών").assertExists().performClick()
            compose.runOnIdle { assertTrue(AmountVisibilityPreference.read(context)) }
            compose.onNodeWithContentDescription("Απόκρυψη ποσών").assertExists()

            compose.onNodeWithContentDescription("Ρυθμίσεις").performClick()
            compose.onNodeWithText("Εμφάνιση ποσών").performScrollTo().performClick()
            compose.runOnIdle { assertFalse(AmountVisibilityPreference.read(context)) }

            // Back to Home and then Activity must not leak a once-visible amount.
            compose.onNodeWithContentDescription("Πίσω").performClick()
            compose.onNodeWithContentDescription("Εμφάνιση ποσών").assertExists()
            compose.onNodeWithTag("primary_navigation_ACTIVITY", useUnmergedTree = true).performClick()
            assertTrue("Activity amounts must remain masked after Settings privacy change",
                compose.onAllNodesWithText("•••• €", substring = true)
                    .fetchSemanticsNodes().isNotEmpty())
        } finally {
            AmountVisibilityPreference.write(context, original)
        }
    }

    @Test fun homeSettingsRouteKeepsPrivacyAndLogoutReachableWithoutWebAdministration() {
        var logoutCount = 0
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    onLogout = { logoutCount += 1 },
                )
            }
        }

        compose.onNodeWithContentDescription("Ρυθμίσεις").assertIsDisplayed().performClick()
        compose.onNodeWithText("Ρυθμίσεις").assertIsDisplayed()
        compose.onNodeWithText("Εμφάνιση ποσών").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Αποσύνδεση από αυτή τη συσκευή")
            .performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, logoutCount) }
        compose.onNodeWithText("Αντίγραφο οικονομικών δεδομένων").assertDoesNotExist()
        compose.onNodeWithText("Αυτόματη ταξινόμηση").assertDoesNotExist()
    }
    @Test fun activeSettingsRevokesOnlyExplicitlyConfirmedOtherDevice() {
        val current = DeviceSessionRecord(
            "5b90719d-65c1-4abc-8299-3e07b192ac00", "android", "This phone", null,
            "2026-10-01T09:00:00Z", "2026-10-16T09:00:00Z", true,
            defaultLabel = "Galaxy S24 Ultra",
        )
        val other = current.copy(
            sessionId = "5b90719d-65c1-4abc-8299-3e07b192ac11",
            label = "Office browser", platform = "web", current = false,
            defaultLabel = "Browser",
        )
        val initial = DeviceSessionsUiSnapshot(loaded = true, devices = listOf(current, other))
        val snapshot = mutableStateOf(initial)
        val revoked = mutableListOf<String>()
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    deviceSessions = snapshot.value,
                    onRenameDeviceSession = { _, _ -> },
                    onRevokeDeviceSession = { revoked += it },
                )
            }
        }
        compose.onNodeWithContentDescription("Ρυθμίσεις").performClick()
        compose.onNodeWithTag("mobile_settings_device_sessions").performScrollTo().performClick()
        val remoteTag = "device_revoke_${other.sessionId}"
        compose.onNodeWithTag("device_revoke_${current.sessionId}").assertDoesNotExist()
        compose.onNodeWithTag(remoteTag).performScrollTo().performClick()
        compose.onNodeWithText("Ακύρωση").performClick()
        compose.runOnIdle { assertTrue(revoked.isEmpty()) }

        compose.onNodeWithTag(remoteTag).performScrollTo().performClick()
        compose.runOnIdle { snapshot.value = initial.copy(revokingSessionId = other.sessionId) }
        compose.onNodeWithTag("device_revoke_confirm").assertDoesNotExist()
        compose.onNodeWithTag(remoteTag).assertIsNotEnabled()
        compose.runOnIdle { snapshot.value = initial }
        compose.onNodeWithTag("device_revoke_confirm").assertDoesNotExist()

        compose.onNodeWithTag(remoteTag).performScrollTo().performClick()
        compose.runOnIdle { snapshot.value = initial.copy(devices = listOf(current, other.copy(label = "Renamed browser"))) }
        compose.onNodeWithTag("device_revoke_confirm").assertDoesNotExist()
        compose.runOnIdle { snapshot.value = initial.copy(devices = listOf(current, other, other.copy(current = true))) }
        compose.onNodeWithTag(remoteTag).assertDoesNotExist()
        compose.runOnIdle { snapshot.value = initial }

        compose.onNodeWithTag(remoteTag).performScrollTo().performClick()
        compose.runOnIdle { snapshot.value = DeviceSessionsUiSnapshot() }
        compose.onNodeWithTag("device_revoke_confirm").assertDoesNotExist()
        compose.runOnIdle { snapshot.value = initial }
        compose.onNodeWithTag("device_revoke_confirm").assertDoesNotExist()
        compose.onNodeWithTag(remoteTag).performScrollTo().performClick()
        compose.onNodeWithTag("device_revoke_confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(other.sessionId), revoked) }
    }

}

package app.myfinhub.android.feature.utilities

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.app.DeviceSessionsUiSnapshot
import app.myfinhub.android.core.network.DeviceSessionRecord
import app.myfinhub.android.core.update.LocalUpdateController
import app.myfinhub.android.core.update.UpdateController
import app.myfinhub.android.core.update.UpdateFailureKind
import app.myfinhub.android.core.update.UpdateRelease
import app.myfinhub.android.core.update.UpdateUiState
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest

// Capture the active Android-only Settings screen; Web financial administration is not a mobile route.
@PreviewTest
@Preview(name = "production_settings_compact_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionSettingsCompactLightScreenshot() {
    ProductionSettingsFixture(darkTheme = false)
}

@PreviewTest
@Preview(name = "production_settings_compact_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionSettingsCompactDarkScreenshot() {
    ProductionSettingsFixture(darkTheme = true)
}

@PreviewTest
@Preview(
    name = "production_settings_compact_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionSettingsCompactLargeFontScreenshot() {
    ProductionSettingsFixture(darkTheme = false)
}

@PreviewTest
@Preview(
    name = "production_settings_update_available_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionSettingsUpdateAvailableLargeFontScreenshot() {
    UpdateCardFixture(
        state = UpdateUiState.Available(updateRelease()),
    )
}

@PreviewTest
@Preview(
    name = "production_settings_update_verification_required_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionSettingsUpdateVerificationRequiredLargeFontScreenshot() {
    UpdateCardFixture(
        state = UpdateUiState.Failure(
            kind = UpdateFailureKind.MFA_REQUIRED,
            retryable = true,
        ),
    )
}

@PreviewTest
@Preview(name = "production_diagnostics_compact_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionDiagnosticsCompactDarkScreenshot() {
    DiagnosticsCardFixture(
        darkTheme = true,
        supportDetailsInitiallyExpanded = false,
    )
}

@PreviewTest
@Preview(name = "production_diagnostics_support_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionDiagnosticsSupportLightScreenshot() {
    DiagnosticsCardFixture(
        darkTheme = false,
        supportDetailsInitiallyExpanded = true,
    )
}

@PreviewTest
@Preview(
    name = "production_diagnostics_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionDiagnosticsLargeFontScreenshot() {
    DiagnosticsCardFixture(
        darkTheme = false,
        supportDetailsInitiallyExpanded = false,
    )
}

@Composable
private fun ProductionSettingsFixture(darkTheme: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        CompositionLocalProvider(
            LocalUpdateController provides UpdateController(
                state = UpdateUiState.Available(updateRelease()),
            ),
        ) {
            MobileDeviceSettingsScreen(
                onBack = {},
                onLogout = {},
                onOpenBankSms = {},
                pendingBankSmsCount = 2,
                onOpenNoticeHistory = {},
                noticeHistoryCount = 4,
                onOpenDiagnostics = {},
                deviceSessions = DeviceSessionsUiSnapshot(
                    loaded = true,
                    devices = List(12) { index ->
                        DeviceSessionRecord(
                            "synthetic-$index", "web", "Δοκιμαστική συσκευή $index", null,
                            "2026-10-01T09:00:00Z", "2026-10-16T09:00:00Z", index == 0,
                            defaultLabel = "Συνθετικό πρόγραμμα περιήγησης",
                        )
                    },
                ),
                onRenameDeviceSession = { _, _ -> },
            )
        }
    }
}

@Composable
private fun UpdateCardFixture(state: UpdateUiState) {
    MyFinHubTheme(darkTheme = false) {
        Surface {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(MyFinHubSpacing.lg),
            ) {
                UpdateSettingsCard(
                    currentVersionName = "0.1.0",
                    state = state,
                    onCheck = {},
                    onDownload = {},
                    onInstall = {},
                    onOpenInstallPermission = {},
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsCardFixture(
    darkTheme: Boolean,
    supportDetailsInitiallyExpanded: Boolean,
) {
    MyFinHubTheme(darkTheme = darkTheme) {
        Surface {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(MyFinHubSpacing.lg),
            ) {
                ProductionDiagnosticsCard(
                    diagnostics = diagnosticsSnapshot(),
                    supportDetailsInitiallyExpanded = supportDetailsInitiallyExpanded,
                )
            }
        }
    }
}

private fun diagnosticsSnapshot() = AppDiagnosticsSnapshot(
    versionName = "1.0.0-rc7",
    buildType = "release",
    environment = "Production public client",
    apiHost = "api.myfinhub.app",
    networkStatus = "Χωρίς σύνδεση",
    apiStatus = "Offline cache · 2 εκκρεμείς",
    sessionStatus = "Ενεργή · AAL2",
    lastSuccessfulSync = "2026-09-10T12:30:00Z",
    lastDiagnosticCode = "MFH-API-SERVER-503",
)

private fun updateRelease() = UpdateRelease(
    versionCode = 2,
    versionName = "0.2.0",
    downloadUrl = "https://example.invalid/private.apk",
    sha256 = "a".repeat(64),
    sizeBytes = 24L * 1024L * 1024L,
    mandatory = false,
    notes = "Βελτιώσεις σταθερότητας και ιδιωτική ασφαλής ενημέρωση.",
    publishedAt = "2026-09-03T12:00:00Z",
)

package app.myfinhub.android.core.update

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLifecyclePolicyTest {
    private val release = UpdateRelease(
        10029L, "test", "https://storage.example.test/test.apk", "a".repeat(64),
        5L, false, "test", "2026-12-01T00:00:00Z",
    )

    @Test
    fun freshMetadataReusesOnlyVerifiedCachedApk() {
        val file = File.createTempFile("update-cache-test", ".apk")
        try {
            var verified = false
            assertEquals(UpdateUiState.ReadyToInstall(release, file), resolveAvailableUpdate(
                release, file, { InstallStatus.NONE to -1L },
            ) { candidate, metadata ->
                verified = true
                assertEquals(file, candidate)
                assertEquals(release, metadata)
                null
            })
            assertTrue(verified)
            assertEquals(UpdateUiState.Available(release), resolveAvailableUpdate(
                release, file, { InstallStatus.NONE to -1L },
            ) { _, _ -> UpdateFailureKind.WRONG_SIGNER })
            file.delete()
            assertEquals(UpdateUiState.Available(release), resolveAvailableUpdate(
                release, file, { InstallStatus.NONE to -1L },
            ) { _, _ -> error("Absent cache must not be verified") })
        } finally {
            file.delete()
        }
    }

    @Test
    fun exactVersionBlockSurvivesFreshSessionButDoesNotBlockNewRelease() {
        val file = File.createTempFile("update-block-test", ".apk")
        try {
            val outcome = InstallStatus.BLOCKED to release.versionCode
            val state = resolveAvailableUpdate(release, file, { outcome }) { _, _ ->
                error("Blocked release must not become ready")
            } as UpdateUiState.Failure
            assertEquals(UpdateFailureKind.INSTALL_BLOCKED, state.kind)
            assertFalse(state.retryable)
            val newer = release.copy(versionCode = release.versionCode + 1)
            assertEquals(UpdateUiState.ReadyToInstall(newer, file),
                resolveAvailableUpdate(newer, file, { outcome }) { _, _ -> null })
        } finally {
            file.delete()
        }
    }

    @Test
    fun callbackDuringVerificationWinsAndOrdinaryFailureRemainsRetryable() {
        val file = File.createTempFile("update-result-test", ".apk")
        try {
            var outcome = InstallStatus.NONE to -1L
            val state = resolveAvailableUpdate(release, file, { outcome }) { _, _ ->
                outcome = InstallStatus.BLOCKED to release.versionCode
                null
            } as UpdateUiState.Failure
            assertEquals(UpdateFailureKind.INSTALL_BLOCKED, state.kind)
            val failure = recordedInstallFailure(release, InstallStatus.FAILURE to release.versionCode)
            assertEquals(UpdateUiState.Failure(UpdateFailureKind.INSTALL_FAILED, true, release), failure)
        } finally {
            file.delete()
        }
    }
}

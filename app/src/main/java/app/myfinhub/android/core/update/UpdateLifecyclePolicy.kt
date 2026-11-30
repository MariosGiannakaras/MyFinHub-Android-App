package app.myfinhub.android.core.update

import java.io.File

/**
 * A platform rejection is durable evidence for this exact version. It must not be
 * erased just because the app locked while Android's installer was in front.
 */
internal fun recordedInstallFailure(
    release: UpdateRelease,
    outcome: Pair<InstallStatus, Long>,
): UpdateUiState.Failure? {
    if (outcome.second != release.versionCode) return null
    return when (outcome.first) {
        InstallStatus.BLOCKED -> UpdateUiState.Failure(UpdateFailureKind.INSTALL_BLOCKED, false, release)
        InstallStatus.FAILURE -> UpdateUiState.Failure(UpdateFailureKind.INSTALL_FAILED, true, release)
        else -> null
    }
}

/** Cache reuse requires fresh authenticated release metadata and the full APK verification. */
internal fun resolveAvailableUpdate(
    release: UpdateRelease,
    cachedFile: File,
    readOutcome: () -> Pair<InstallStatus, Long>,
    verify: (File, UpdateRelease) -> UpdateFailureKind?,
): UpdateUiState {
    recordedInstallFailure(release, readOutcome())?.let { return it }
    val ready = cachedFile.isFile && verify(cachedFile, release) == null
    // An installer callback may have arrived while hashing the file.
    recordedInstallFailure(release, readOutcome())?.let { return it }
    return if (ready) UpdateUiState.ReadyToInstall(release, cachedFile)
    else UpdateUiState.Available(release)
}

package app.myfinhub.android.core.update

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.network.NetworkClientFactory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val client = PrivateUpdateClient(AppConfiguration.fromBuildConfig(), NetworkClientFactory.create())
    private val verifier = ApkVerifier(application)
    private val installer = PackageInstallerUpdateInstaller(application)
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var session: AuthSession? = null
    private var activeJob: Job? = null
    private var autoCheckedUserId: String? = null
    private val operationLock = Any()
    private var operationEpoch = 0L

    private fun beginOperation(): Long {
        val epoch = synchronized(operationLock) { ++operationEpoch }
        activeJob?.cancel()
        return epoch
    }

    private fun isCurrent(epoch: Long): Boolean =
        synchronized(operationLock) { operationEpoch == epoch }

    private fun publish(epoch: Long, value: UpdateUiState) {
        synchronized(operationLock) {
            if (operationEpoch == epoch) _state.value = value
        }
    }

    private fun cachedFile(release: UpdateRelease) =
        File(File(getApplication<Application>().cacheDir, "private-updates"), "MyFinHub-${release.versionCode}.apk")

    private fun readOutcome() = UpdateInstallStatusStore.read(getApplication())

    private fun recordedFailure(release: UpdateRelease) = recordedInstallFailure(release, readOutcome())

    fun attachSession(value: AuthSession) {
        val previous = session
        val changed = previous != value
        session = value
        if (changed || autoCheckedUserId != value.userId) {
            autoCheckedUserId = value.userId
            checkForUpdates(manual = false)
        }
    }

    internal fun matchesSession(value: AuthSession): Boolean =
        session == value && value.assuranceLevel == AssuranceLevel.AAL2

    fun clearSession() {
        session = null
        autoCheckedUserId = null
        val epoch = beginOperation()
        activeJob = null
        publish(epoch, UpdateUiState.Idle)
    }

    fun checkForUpdates(manual: Boolean = true) {
        val currentSession = session ?: run {
            if (manual) _state.value = UpdateUiState.Failure(UpdateFailureKind.AUTH_REQUIRED, retryable = false)
            return
        }
        val epoch = beginOperation()
        publish(epoch, UpdateUiState.Checking)
        activeJob = viewModelScope.launch {
            val next = when (val result = client.check(currentSession)) {
                UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
                is UpdateCheckResult.Available -> withContext(Dispatchers.IO) {
                    resolveAvailableUpdate(result.release, cachedFile(result.release), ::readOutcome, verifier::verify)
                }
                is UpdateCheckResult.Failure -> UpdateUiState.Failure(result.kind, result.retryable)
            }
            publish(epoch, next)
        }
    }

    fun downloadAvailableUpdate() {
        val currentSession = session ?: return
        val release = when (val current = _state.value) {
            is UpdateUiState.Available -> current.release
            is UpdateUiState.Failure -> current.release
            else -> null
        } ?: return
        val rejected = recordedFailure(release)
        if (rejected?.kind == UpdateFailureKind.INSTALL_BLOCKED) {
            _state.value = rejected
            return
        }
        // An explicit retry may supersede a generic failure, never a verifier block.
        if (rejected != null) UpdateInstallStatusStore.clearFailureForVersion(getApplication(), release.versionCode)
        val epoch = beginOperation()
        publish(epoch, UpdateUiState.Downloading(release, 0f))
        activeJob = viewModelScope.launch {
            val directory = File(getApplication<Application>().cacheDir, "private-updates")
            when (val result = client.download(currentSession, release, directory) { progress ->
                publish(epoch, UpdateUiState.Downloading(release, progress))
            }) {
                is UpdateDownloadResult.Failure ->
                    publish(epoch, UpdateUiState.Failure(result.kind, result.retryable, release))
                is UpdateDownloadResult.Success -> {
                    val verificationFailure = withContext(Dispatchers.IO) {
                        verifier.verify(result.file, release)
                    }
                    val next = if (verificationFailure == null) {
                        // Only the active verified release may replace older cached APKs.
                        if (isCurrent(epoch)) {
                            directory.listFiles()?.filter {
                                it.name.startsWith("MyFinHub-") && it.name.endsWith(".apk") &&
                                    (it.name.removePrefix("MyFinHub-").removeSuffix(".apk").toLongOrNull() ?: Long.MAX_VALUE) < release.versionCode
                            }?.forEach(File::delete)
                        }
                        recordedFailure(release) ?: UpdateUiState.ReadyToInstall(release, result.file)
                    } else {
                        if (isCurrent(epoch)) result.file.delete()
                        UpdateUiState.Failure(verificationFailure, retryable = false, release = release)
                    }
                    publish(epoch, next)
                }
            }
        }
    }

    fun installReadyUpdate(mayInstall: () -> Boolean) {
        if (session?.assuranceLevel != AssuranceLevel.AAL2 || !mayInstall()) return
        val pair = when (val current = _state.value) {
            is UpdateUiState.ReadyToInstall -> current.release to current.file
            is UpdateUiState.PermissionRequired -> current.release to current.file
            is UpdateUiState.Failure -> {
                val release = current.release ?: return
                if (current.kind != UpdateFailureKind.INSTALL_FAILED || !current.retryable) return
                release to cachedFile(release)
            }
            else -> return
        }
        val release = pair.first
        val file = pair.second
        val rejected = recordedFailure(release)
        if (rejected?.kind == UpdateFailureKind.INSTALL_BLOCKED) {
            _state.value = rejected
            return
        }
        if (!file.isFile) {
            _state.value = UpdateUiState.Available(release)
            return
        }
        if (!installer.canRequestInstalls()) {
            _state.value = UpdateUiState.PermissionRequired(release, file)
            return
        }
        // Do not hash/copy a potentially large signed APK on Compose's UI thread.
        // Installing state also prevents repeated taps while verification is running.
        if (rejected != null) UpdateInstallStatusStore.clearFailureForVersion(getApplication(), release.versionCode)
        val epoch = beginOperation()
        publish(epoch, UpdateUiState.Installing(release))
        activeJob = viewModelScope.launch {
            // The file may have changed or the installed version may have advanced
            // while Android's unknown-source permission screen was open.
            val recheckFailure = withContext(Dispatchers.IO) { verifier.verify(file, release) }
            if (recheckFailure != null) {
                if (isCurrent(epoch)) file.delete()
                publish(epoch, UpdateUiState.Failure(recheckFailure, retryable = false, release = release))
                return@launch
            }
            if (!isCurrent(epoch) || !mayInstall()) return@launch
            val blocked = recordedFailure(release)?.takeIf { it.kind == UpdateFailureKind.INSTALL_BLOCKED }
            if (blocked != null) {
                publish(epoch, blocked)
                return@launch
            }
            val failure = withContext(Dispatchers.IO) {
                installer.install(file, release) {
                    isCurrent(epoch) && mayInstall() &&
                        recordedFailure(release)?.kind != UpdateFailureKind.INSTALL_BLOCKED
                }
            }
            val next = recordedFailure(release) ?: when (failure) {
                null -> UpdateUiState.Installing(release)
                UpdateFailureKind.INSTALL_PERMISSION_REQUIRED -> UpdateUiState.PermissionRequired(release, file)
                else -> UpdateUiState.Failure(failure, retryable = failure != UpdateFailureKind.INSTALL_BLOCKED, release = release)
            }
            publish(epoch, next)
        }
    }

    fun installPermissionIntent(): Intent? =
        if (_state.value is UpdateUiState.PermissionRequired) installer.permissionIntent() else null

    fun onAppResumed() {
        if (session == null) return
        refreshInstallStatus()
        val current = _state.value
        if (current is UpdateUiState.PermissionRequired && installer.canRequestInstalls()) {
            // Leaving for Android settings can lock MyFinHub. Never launch an
            // installation automatically on resume, before local unlock.
            _state.value = UpdateUiState.ReadyToInstall(current.release, current.file)
        }
    }

    private fun refreshInstallStatus() {
        val currentRelease = when (val current = _state.value) {
            is UpdateUiState.Installing -> current.release
            is UpdateUiState.PermissionRequired -> current.release
            is UpdateUiState.ReadyToInstall -> current.release
            is UpdateUiState.Available -> current.release
            is UpdateUiState.Failure -> current.release
            else -> null
        }
        if (currentRelease != null) {
            recordedFailure(currentRelease)?.let { _state.value = it }
        }
        // Keep version-scoped platform outcome across lock/restart. In
        // particular a blocked APK must not become an ordinary available update.
    }

    override fun onCleared() {
        beginOperation()
        session = null
        autoCheckedUserId = null
        super.onCleared()
    }
}

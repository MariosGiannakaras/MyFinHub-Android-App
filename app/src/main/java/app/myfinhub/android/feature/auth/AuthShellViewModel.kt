package app.myfinhub.android.feature.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.myfinhub.android.core.auth.AuthAppState
import app.myfinhub.android.core.auth.AuthFailureKind
import app.myfinhub.android.core.auth.AuthFactor
import app.myfinhub.android.core.auth.AuthResult
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.AuthSessionCoordinator
import app.myfinhub.android.core.auth.SupabaseAuthGateway
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.network.AndroidConnectivityObserver
import app.myfinhub.android.core.network.NetworkClientFactory
import app.myfinhub.android.core.network.NetworkStatus
import app.myfinhub.android.core.network.SharedAppLockApi
import app.myfinhub.android.core.network.SharedAppLockConfiguration
import app.myfinhub.android.core.network.SharedAppLockResult
import app.myfinhub.android.core.network.SharedAppLockFailure
import app.myfinhub.android.core.network.SharedBiometricEnrollment
import app.myfinhub.android.core.network.SharedBiometricStatus
import app.myfinhub.android.core.network.SharedAppLockVerification
import app.myfinhub.android.core.network.productionSharedAppLockAuthority
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.AndroidKeystorePinVerifier
import app.myfinhub.android.core.security.DataStoreEncryptedSessionStore
import app.myfinhub.android.core.security.DataStorePinAttemptLimiter
import app.myfinhub.android.core.security.LocalPinVerifier
import app.myfinhub.android.core.security.PinAttemptLimiter
import app.myfinhub.android.core.security.PinAttemptStatus
import app.myfinhub.android.core.security.BiometricCapability
import app.myfinhub.android.core.security.SharedBiometricKeyStore
import app.myfinhub.android.core.security.SharedBiometricPrompt
import java.security.Signature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import app.myfinhub.android.core.ui.UserNotice
import app.myfinhub.android.core.ui.authFailureMessage
import app.myfinhub.android.core.ui.offlineUserNotice
import app.myfinhub.android.core.ui.toUserNotice
import app.myfinhub.android.core.ui.unexpectedUserNotice
import app.myfinhub.android.feature.bankalert.BankSmsInboxStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Presentation only; no status ever authorizes finance access. */
enum class SharedBiometricUnavailable { DEVICE_NOT_ENROLLED, DEVICE_UNAVAILABLE, SERVER_UNAVAILABLE }

internal data class SharedBiometricOptions(
    val canEnroll: Boolean = false,
    val canUnlock: Boolean = false,
    val unavailable: SharedBiometricUnavailable? = null,
)

internal fun resolveSharedBiometricOptions(
    capability: BiometricCapability,
    status: SharedBiometricStatus?,
    localKeyPresent: Boolean,
    settingUpPin: Boolean = false,
): SharedBiometricOptions = when {
    capability == BiometricCapability.NOT_ENROLLED ->
        SharedBiometricOptions(unavailable = SharedBiometricUnavailable.DEVICE_NOT_ENROLLED)
    capability != BiometricCapability.AVAILABLE ->
        SharedBiometricOptions(unavailable = SharedBiometricUnavailable.DEVICE_UNAVAILABLE)
    // The existing status endpoint requires a configured shared PIN. Setup is
    // an opt-in intent only; we re-read availability before enrollment.
    settingUpPin -> SharedBiometricOptions(canEnroll = true)
    status?.available != true ->
        SharedBiometricOptions(unavailable = SharedBiometricUnavailable.SERVER_UNAVAILABLE)
    else -> SharedBiometricOptions(canEnroll = true, canUnlock = requireNotNull(status).enrolled && localKeyPresent)
}

sealed interface AuthShellUiState {
    data object Loading : AuthShellUiState
    data class Unconfigured(val message: String) : AuthShellUiState
    data class Login(val message: String? = null) : AuthShellUiState
    data class Mfa(
        val session: AuthSession,
        val factor: AuthFactor,
        val message: String? = null,
    ) : AuthShellUiState
    data class PinEnrollment(
        val session: AuthSession,
        val message: String? = null,
    ) : AuthShellUiState
    data class Locked(
        val session: AuthSession,
        val showPin: Boolean,
        val pinStatus: PinAttemptStatus,
        val message: String? = null,
        // Transient identity; production assigns a new value at every lock.
        val challengeId: Long = 0L,
        val pinVerificationBusy: Boolean = false,
    ) : AuthShellUiState

    /** No finance authority until a server-issued shared unlock ticket is verified. */
    data class SharedLocked(
        val session: AuthSession,
        val requiresPin: Boolean = false,
        val retryAfterMillis: Long = 0,
        val busy: Boolean = false,
        val message: String? = null,
        val requiresSetup: Boolean = false,
        // Setup is allowed after fresh password/MFA or one-time legacy local authentication.
        val setupAuthorized: Boolean = false,
        val challengeId: Long = 0L,
        val canEnrollBiometric: Boolean = false,
        val canUnlockBiometric: Boolean = false,
        val biometricPrompt: SharedBiometricPrompt? = null,
        val biometricUnavailable: SharedBiometricUnavailable? = null,
    ) : AuthShellUiState {
        override fun toString() = "SharedLocked(<redacted>)"
    }

    /**
     * [offline] means the owner passed local PIN/biometric unlock but the stored server session has
     * not yet been revalidated because network/server validation is unavailable. Product reads may use encrypted cached
     * data, while network writes remain disabled until this returns to false.
     */
    data class Ready(
        val session: AuthSession,
        val offline: Boolean = false,
    ) : AuthShellUiState
}

/**
 * Reconcile capture consent before publishing a definitive authentication owner.
 * Loading is intentionally not an owner change: PIN unlock/refresh can be
 * transient, and same-owner locked/offline capture remains explicitly allowed.
 */
internal fun reconcileBankSmsAuthenticationState(
    next: AuthShellUiState,
    reconcileOwner: (String?) -> Unit,
) {
    val owner = when (next) {
        AuthShellUiState.Loading -> return
        is AuthShellUiState.Login, is AuthShellUiState.Unconfigured -> null
        is AuthShellUiState.Ready -> next.session.userId
        is AuthShellUiState.Locked -> next.session.userId
        is AuthShellUiState.SharedLocked -> next.session.userId
        is AuthShellUiState.PinEnrollment -> next.session.userId
        is AuthShellUiState.Mfa -> next.session.userId
    }
    reconcileOwner(owner)
}

/**
 * A reconnect response belongs only to the offline-ready owner and auth generation
 * which started it. A logout or session transition must never re-open the finance UI.
 */
internal fun mayPublishOfflineRevalidation(
    expectedSession: AuthSession,
    currentState: AuthShellUiState,
    attemptEpoch: Long,
    currentEpoch: Long,
): Boolean {
    val ready = currentState as? AuthShellUiState.Ready ?: return false
    return attemptEpoch == currentEpoch && ready.offline && ready.session == expectedSession
}

/** A locked PIN/biometric completion may only act on the same visible locked session. */
internal fun mayResumeLockedAuth(
    expectedSession: AuthSession,
    state: AuthShellUiState,
    startedEpoch: Long,
    currentEpoch: Long,
): Boolean = startedEpoch == currentEpoch &&
    (state as? AuthShellUiState.Locked)?.session == expectedSession

internal enum class SharedUnlockDestination { SHARED_PIN, SETUP, LEGACY_PROOF, FRESH_LOGIN }

/** A disabled status is never Ready. Setup needs fresh account or legacy local proof. */
internal fun sharedUnlockDestination(
    enabled: Boolean,
    setupAuthorized: Boolean,
    legacyPinEnrolled: Boolean,
): SharedUnlockDestination = when {
    enabled -> SharedUnlockDestination.SHARED_PIN
    setupAuthorized -> SharedUnlockDestination.SETUP
    legacyPinEnrolled -> SharedUnlockDestination.LEGACY_PROOF
    else -> SharedUnlockDestination.FRESH_LOGIN
}

/** A callback must belong to the lock challenge that launched it. */
internal fun currentLocalLockChallenge(
    state: AuthShellUiState,
    challengeId: Long,
    foreground: Boolean,
): AuthShellUiState.Locked? = (state as? AuthShellUiState.Locked)
    ?.takeIf { foreground && it.challengeId == challengeId }

internal fun currentSharedLockChallenge(
    state: AuthShellUiState,
    challengeId: Long,
    foreground: Boolean,
): AuthShellUiState.SharedLocked? = (state as? AuthShellUiState.SharedLocked)
    ?.takeIf { foreground && it.challengeId == challengeId && !it.busy }

/** Loading is the only valid destination of a pending initial server session validation. */
internal fun mayPublishInitialUnlock(
    state: AuthShellUiState,
    startedEpoch: Long,
    currentEpoch: Long,
): Boolean = startedEpoch == currentEpoch && state is AuthShellUiState.Loading

/** PIN enrollment cannot unlock a different owner or a session which has logged out. */
internal fun mayFinishPinEnrollment(
    expectedSession: AuthSession,
    state: AuthShellUiState,
    startedEpoch: Long,
    currentEpoch: Long,
): Boolean = startedEpoch == currentEpoch &&
    (state as? AuthShellUiState.PinEnrollment)?.session == expectedSession

class AuthShellViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val configuration = AppConfiguration.fromBuildConfig()
    private val connectivityObserver = AndroidConnectivityObserver(application)
    private val httpClient = NetworkClientFactory.create()
    private val authGateway = SupabaseAuthGateway(configuration, httpClient)
    private val sharedLockApi = SharedAppLockApi(configuration, httpClient)
    private val biometricKeys = SharedBiometricKeyStore(application)
    private data class PendingBiometric(
        val request: SharedBiometricPrompt,
        val session: AuthSession,
        val epoch: Long,
        val pinProof: SharedAppLockVerification.Verified? = null,
        val pinStartedAt: Long = 0L,
    )
    private var pendingBiometric: PendingBiometric? = null
    private val sharedAuthority = productionSharedAppLockAuthority
    private val sharedMutex = Mutex()
    internal val sharedLockRevision = sharedAuthority.revision
    internal fun canPresentSharedLock(session: AuthSession) = sharedAuthority.canPresent(session)
    internal fun currentSharedReady() = (mutableState.value as? AuthShellUiState.Ready)
        ?.takeIf { sharedAuthority.canPresent(it.session) }
    private val bankSmsInbox = BankSmsInboxStore(application)
    private val sessionStore = DataStoreEncryptedSessionStore(
        context = application,
        cipher = AndroidKeystoreCipher("myfinhub.auth-session.aes.v1"),
        onCredentialOwnerChange = { owner -> reconcileBankSmsOwner(owner) },
    )
    private val pinVerifier: LocalPinVerifier = AndroidKeystorePinVerifier(application)
    private val pinLimiter: PinAttemptLimiter = DataStorePinAttemptLimiter(application)
    private val coordinator = AuthSessionCoordinator(
        configuration = configuration,
        authGateway = authGateway,
        sessionStore = sessionStore,
    )

    private val mutableState = MutableStateFlow<AuthShellUiState>(AuthShellUiState.Loading)
    val state: StateFlow<AuthShellUiState> = mutableState.asStateFlow()

    // All transitions use the same synchronous owner boundary, independent of
    // whether a Compose ReceiptImportHost is alive or scheduling its effects.
    private var publishedAuthState: AuthShellUiState
        get() = mutableState.value
        set(next) {
            reconcileBankSmsAuthenticationState(next, ::reconcileBankSmsOwner)
            mutableState.value = next
        }

    private val mutableNotices = MutableSharedFlow<UserNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<UserNotice> = mutableNotices.asSharedFlow()

    private var offlineValidationInFlight = false
    private var offlineValidationJob: Job? = null
    private var initialUnlockJob: Job? = null
    private var authenticationJob: Job? = null
    private var sharedJob: Job? = null
    private var leaseJob: Job? = null
    private var touchJob: Job? = null
    private var authTransitionEpoch = 0L
    private var nextLocalLockChallenge = 0L
    private var nextSharedLockChallenge = 0L
    // Do not release this gate on ON_STOP: a suspended verifier/throttle edit
    // must finish before the next challenge can start another PIN verification.
    private val localPinAttempt = LocalUnlockAttemptGate()
    private var appForeground = true
    private var validatingUnlockSession: AuthSession? = null

    private fun reconcileBankSmsOwner(owner: String?) {
        try {
            bankSmsInbox.reconcileOwner(owner)
        } catch (_: Exception) {
            // A local storage failure must not block authentication or sign-out;
            // it is not evidence that the durable SMS consent was revoked.
            mutableNotices.tryEmit(UserNotice(
                message = "Δεν επιβεβαιώθηκε η ενημέρωση της συγκατάθεσης λήψης SMS.",
                details = "Ενέργεια: Αλλαγή συνεδρίας\nΚατηγορία: LOCAL_SMS_CONSENT_UPDATE_FAILED",
                diagnosticCode = "MFH-AUTH-SMS-CONSENT-UPDATE",
            ))
        }
    }

    /** Only an established owner, including a local-unlock recheck, can resume product UI. */
    internal fun productContinuationOwner(state: AuthShellUiState = mutableState.value): String? =
        when (state) {
            is AuthShellUiState.Ready -> state.session.userId
            is AuthShellUiState.Locked -> state.session.userId
            is AuthShellUiState.SharedLocked -> state.session.userId
            AuthShellUiState.Loading -> validatingUnlockSession?.userId
            else -> null
        }

    private fun invalidateOfflineRevalidation() {
        authTransitionEpoch += 1
        pendingBiometric?.let { pending ->
            pendingBiometric = null
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                // Session-wide lock must queue before any later verification.
                pending.pinProof?.let { proof ->
                    sharedMutex.withLock { sharedLockApi.lock(pending.session, proof.ticket) }
                }
                withContext(Dispatchers.IO) { biometricKeys.discard(pending.request) }
            }
        }
        offlineValidationJob?.cancel()
        offlineValidationJob = null
        offlineValidationInFlight = false
        initialUnlockJob?.cancel()
        initialUnlockJob = null
        validatingUnlockSession = null
        authenticationJob?.cancel()
        authenticationJob = null
        sharedJob?.cancel()
        sharedJob = null
        leaseJob?.cancel()
        leaseJob = null
        touchJob?.cancel()
        touchJob = null
    }

    init {
        initialize()
        viewModelScope.launch {
            connectivityObserver.status.drop(1).collect { status ->
                val waiting = mutableState.value as? AuthShellUiState.SharedLocked
                if (status == NetworkStatus.ONLINE && waiting != null && !waiting.busy &&
                    !waiting.requiresPin && !waiting.requiresSetup) {
                    retrySharedStatus(waiting.challengeId)
                    return@collect
                }
                val current = mutableState.value as? AuthShellUiState.Ready ?: return@collect
                if (status != NetworkStatus.ONLINE) {
                    // A live server PIN ticket cannot establish offline authorization.
                    if (sharedAuthority.requestGrant(current.session)?.ticket != null) {
                        dropSharedAuthority(current.session)
                        lockAfterSharedLoss(current.session)
                    } else if (!current.offline) {
                        // Reconnect must re-check server PIN status before any sync;
                        // an offline grant cannot send protected requests.
                        lockForUnavailableSharedStatus(current.session)
                    }
                    return@collect
                }
                if (current.offline) validateOfflineReadySession(current.session)
            }
        }
        viewModelScope.launch {
            sharedAuthority.revision.collect {
                val current = mutableState.value as? AuthShellUiState.Ready ?: return@collect
                if (!sharedAuthority.canPresent(current.session)) lockAfterSharedLoss(current.session)
            }
        }
    }

    fun initialize() {
        invalidateOfflineRevalidation()
        sharedAuthority.clear()
        val epoch = authTransitionEpoch
        publishedAuthState = AuthShellUiState.Loading
        viewModelScope.launch {
            try {
                val result = coordinator.initialize()
                if (!mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch)) return@launch
                when (result) {
                    is AuthAppState.Unconfigured -> publishedAuthState = AuthShellUiState.Unconfigured(
                        "Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.",
                    )
                    AuthAppState.LoginRequired -> publishedAuthState = AuthShellUiState.Login()
                    is AuthAppState.Locked -> beginSharedUnlock(result.session)
                    is AuthAppState.Ready -> routeReady(result.session) {
                        mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch)
                    }
                    is AuthAppState.MfaRequired -> publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    is AuthAppState.Failure -> {
                        reportAuthFailure(result.failure, "Αρχικοποίηση συνεδρίας")
                        publishedAuthState = AuthShellUiState.Login(authFailureMessage(result.failure.kind))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch)) {
                    publishedAuthState = AuthShellUiState.Login("Η ασφαλής συνεδρία δεν μπόρεσε να αρχικοποιηθεί.")
                    mutableNotices.emit(
                        unexpectedUserNotice(
                            operation = "Αρχικοποίηση ασφαλούς συνεδρίας",
                            throwable = error,
                            message = "Η ασφαλής συνεδρία δεν μπόρεσε να αρχικοποιηθεί.",
                        ),
                    )
                }
            }
        }
    }

    fun signIn(email: String, password: CharArray) {
        val current = mutableState.value as? AuthShellUiState.Login ?: run {
            password.fill('\u0000')
            return
        }
        val passwordCopy = password.copyOf()
        password.fill('\u0000')
        if (connectivityObserver.current() != NetworkStatus.ONLINE) {
            passwordCopy.fill('\u0000')
            publishedAuthState = current.copy(message = "Δεν υπάρχει σύνδεση για νέα σύνδεση λογαριασμού.")
            mutableNotices.tryEmit(offlineUserNotice("Σύνδεση"))
            return
        }
        invalidateOfflineRevalidation()
        val epoch = authTransitionEpoch
        publishedAuthState = AuthShellUiState.Loading
        authenticationJob = viewModelScope.launch {
            fun stillCurrent() = mayPublishInitialUnlock(
                mutableState.value, epoch, authTransitionEpoch,
            )
            try {
                val result = coordinator.signIn(email.trim(), passwordCopy)
                if (!stillCurrent()) return@launch
                when (result) {
                    is AuthAppState.Ready -> routeReady(result.session, ::stillCurrent)
                    is AuthAppState.MfaRequired -> publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    AuthAppState.LoginRequired -> publishedAuthState = AuthShellUiState.Login()
                    is AuthAppState.Unconfigured -> publishedAuthState = AuthShellUiState.Unconfigured(
                        "Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.",
                    )
                    is AuthAppState.Failure -> {
                        reportAuthFailure(result.failure, "Σύνδεση")
                        if (stillCurrent()) publishedAuthState = AuthShellUiState.Login(authFailureMessage(result.failure.kind))
                    }
                    is AuthAppState.Locked -> {
                        val locked = lockedState(result.session)
                        if (stillCurrent()) publishedAuthState = locked
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillCurrent()) {
                    publishedAuthState = AuthShellUiState.Login("Η σύνδεση δεν ολοκληρώθηκε.")
                    mutableNotices.emit(unexpectedUserNotice("Σύνδεση", error, "Η σύνδεση δεν ολοκληρώθηκε."))
                }
            } finally {
                passwordCopy.fill('\u0000')
                if (authTransitionEpoch == epoch) authenticationJob = null
            }
        }
    }

    fun submitTotp(code: CharArray) {
        val current = mutableState.value as? AuthShellUiState.Mfa ?: run {
            code.fill('\u0000')
            return
        }
        val codeCopy = code.copyOf()
        code.fill('\u0000')
        if (connectivityObserver.current() != NetworkStatus.ONLINE) {
            codeCopy.fill('\u0000')
            publishedAuthState = current.copy(message = "Δεν υπάρχει σύνδεση για επαλήθευση δύο παραγόντων.")
            mutableNotices.tryEmit(offlineUserNotice("Επαλήθευση δύο παραγόντων"))
            return
        }
        invalidateOfflineRevalidation()
        val epoch = authTransitionEpoch
        publishedAuthState = AuthShellUiState.Loading
        authenticationJob = viewModelScope.launch {
            fun stillCurrent() = mayPublishInitialUnlock(
                mutableState.value, epoch, authTransitionEpoch,
            )
            try {
                val result = coordinator.completeTotp(
                    session = current.session,
                    factorId = current.factor.id,
                    code = codeCopy,
                )
                if (!stillCurrent()) return@launch
                when (result) {
                    is AuthAppState.Ready -> routeReady(result.session, ::stillCurrent)
                    is AuthAppState.Failure -> {
                        reportAuthFailure(result.failure, "Επαλήθευση δύο παραγόντων")
                        if (stillCurrent()) {
                            publishedAuthState = current.copy(message = authFailureMessage(result.failure.kind))
                        }
                    }
                    AuthAppState.LoginRequired -> publishedAuthState = AuthShellUiState.Login()
                    is AuthAppState.MfaRequired -> publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    is AuthAppState.Unconfigured -> publishedAuthState = AuthShellUiState.Unconfigured(
                        "Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.",
                    )
                    is AuthAppState.Locked -> {
                        val locked = lockedState(result.session)
                        if (stillCurrent()) publishedAuthState = locked
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillCurrent()) {
                    publishedAuthState = current.copy(message = "Η επαλήθευση δεν ολοκληρώθηκε.")
                    mutableNotices.emit(
                        unexpectedUserNotice(
                            operation = "Επαλήθευση δύο παραγόντων",
                            throwable = error,
                            message = "Η επαλήθευση δεν ολοκληρώθηκε.",
                        ),
                    )
                }
            } finally {
                codeCopy.fill('\u0000')
                if (authTransitionEpoch == epoch) authenticationJob = null
            }
        }
    }

    fun onAppForegrounded() {
        appForeground = true
        val current = mutableState.value as? AuthShellUiState.SharedLocked ?: return
        if (!current.busy && !current.requiresPin && !current.requiresSetup) retrySharedStatus(current.challengeId)
    }

    private fun beginSharedUnlock(session: AuthSession) {
        val checking = AuthShellUiState.SharedLocked(session, challengeId = ++nextSharedLockChallenge)
        publishedAuthState = checking
        if (appForeground) retrySharedStatus(checking.challengeId)
    }

    /** Revoke finance access synchronously on host Activity stop; do not clear encrypted data. */
    fun onAppBackgrounded() {
        appForeground = false
        val session = when (val current = mutableState.value) {
            is AuthShellUiState.Ready -> current.session
            is AuthShellUiState.Locked -> current.session
            is AuthShellUiState.SharedLocked -> current.session
            AuthShellUiState.Loading -> validatingUnlockSession
            else -> null
        } ?: return
        // Invalidate any PIN/biometric completion or server revalidation racing ON_STOP.
        invalidateOfflineRevalidation()
        validatingUnlockSession = null
        // Block first; the server revocation is best effort and serialized with
        // verification/touch so a later local verification cannot race an old lock.
        dropSharedAuthority(session, rememberDisabled = true)
        // A stored session must first discover the canonical shared lock, not
        // prompt for the legacy local PIN before asking for the same app's PIN.
        publishedAuthState = AuthShellUiState.SharedLocked(
            session, challengeId = ++nextSharedLockChallenge,
        )
    }

    fun requestPinFallback(challengeId: Long) {
        val current = currentLocalLockChallenge(mutableState.value, challengeId, appForeground) ?: return
        if (!localPinAttempt.isBusy) publishedAuthState = current.copy(showPin = true, message = null)
    }

    fun biometricSucceeded(challengeId: Long) {
        val current = currentLocalLockChallenge(mutableState.value, challengeId, appForeground) ?: return
        if (localPinAttempt.isBusy) return
        validateUnlockedSession(current.session)
    }

    fun verifyPin(challengeId: Long, pin: CharArray) {
        val current = currentLocalLockChallenge(mutableState.value, challengeId, appForeground)
        if (current == null) {
            pin.fill('\u0000')
            return
        }
        val attempt = localPinAttempt.begin() ?: run {
            pin.fill('\u0000')
            return
        }
        val epoch = authTransitionEpoch
        val pinCopy = pin.copyOf()
        pin.fill('\u0000')
        val busyState = current.copy(pinVerificationBusy = true, message = null)
        publishedAuthState = busyState
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            fun stillLocked() = currentLocalLockChallenge(
                mutableState.value, challengeId, appForeground,
            ) != null && mayResumeLockedAuth(
                current.session, mutableState.value, epoch, authTransitionEpoch,
            )
            try {
                if (!stillLocked()) return@launch
                val now = System.currentTimeMillis()
                val status = pinLimiter.status(now)
                if (!stillLocked()) return@launch
                if (!status.allowed) {
                    publishedAuthState = busyState.copy(
                        showPin = true,
                        pinStatus = status,
                        message = lockMessage(status),
                    )
                    return@launch
                }

                if (pinVerifier.verify(pinCopy)) {
                    if (!stillLocked()) return@launch
                    pinLimiter.recordSuccess()
                    if (stillLocked()) validateUnlockedSession(current.session)
                } else {
                    // A real wrong-PIN verification counts even if ON_STOP
                    // invalidated its UI meanwhile. It can never reopen finance
                    // or reset the penalty; skipping it would permit evasion.
                    val next = pinLimiter.recordFailure(System.currentTimeMillis())
                    if (stillLocked()) {
                        publishedAuthState = busyState.copy(
                            showPin = true,
                            pinStatus = next,
                            message = if (next.allowed) {
                                "Λάθος PIN. Απομένουν ${next.attemptsRemaining} προσπάθειες."
                            } else {
                                lockMessage(next)
                            },
                        )
                    } else {
                        // This device's penalty is still authoritative for the
                        // replacement lock, but its old result/message is not.
                        val replacement = mutableState.value as? AuthShellUiState.Locked
                        if (replacement?.pinVerificationBusy == true) {
                            publishedAuthState = replacement.copy(pinStatus = next)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillLocked()) {
                    publishedAuthState = busyState.copy(showPin = true, message = "Το τοπικό ξεκλείδωμα δεν ολοκληρώθηκε.")
                    mutableNotices.emit(
                        unexpectedUserNotice(
                            operation = "Έλεγχος τοπικού PIN",
                            throwable = error,
                            message = "Το τοπικό ξεκλείδωμα δεν ολοκληρώθηκε.",
                        ),
                    )
                }
            } finally {
                pinCopy.fill('\u0000')
                localPinAttempt.finish(attempt)
                // A new lock may already be visible while the old attempt was
                // draining. Release its busy indicator, never its authority.
                val locked = mutableState.value as? AuthShellUiState.Locked
                if (locked?.pinVerificationBusy == true) {
                    publishedAuthState = locked.copy(pinVerificationBusy = false)
                }
            }
        }
    }

    fun enrollPin(pin: CharArray, confirmation: CharArray) {
        val current = mutableState.value as? AuthShellUiState.PinEnrollment ?: run {
            pin.fill('\u0000')
            confirmation.fill('\u0000')
            return
        }
        val epoch = authTransitionEpoch
        val pinCopy = pin.copyOf()
        val confirmationCopy = confirmation.copyOf()
        pin.fill('\u0000')
        confirmation.fill('\u0000')
        viewModelScope.launch {
            fun stillEnrolling() = mayFinishPinEnrollment(
                current.session, mutableState.value, epoch, authTransitionEpoch,
            )
            try {
                if (!stillEnrolling()) return@launch
                if (!pinCopy.contentEquals(confirmationCopy)) {
                    publishedAuthState = current.copy(message = "Τα PIN δεν ταιριάζουν.")
                    return@launch
                }
                if (pinCopy.size !in 4..12 || pinCopy.any { !it.isDigit() }) {
                    publishedAuthState = current.copy(message = "Το PIN πρέπει να έχει 4–12 ψηφία.")
                    return@launch
                }
                pinVerifier.enroll(pinCopy)
                if (!stillEnrolling()) return@launch
                pinLimiter.recordSuccess()
                if (stillEnrolling()) routeSharedReady(current.session, ::stillEnrolling)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillEnrolling()) {
                    publishedAuthState = current.copy(message = "Η ασφαλής αποθήκευση του PIN δεν ολοκληρώθηκε.")
                    mutableNotices.emit(
                        unexpectedUserNotice(
                            operation = "Ρύθμιση τοπικού PIN",
                            throwable = error,
                            message = "Η ασφαλής αποθήκευση του PIN δεν ολοκληρώθηκε.",
                        ),
                    )
                }
            } finally {
                pinCopy.fill('\u0000')
                confirmationCopy.fill('\u0000')
            }
        }
    }

    fun logout() {
        reconcileBankSmsOwner(null)
        val session = when (val current = mutableState.value) {
            is AuthShellUiState.Ready -> current.session
            is AuthShellUiState.Locked -> current.session
            is AuthShellUiState.PinEnrollment -> current.session
            is AuthShellUiState.SharedLocked -> current.session
            is AuthShellUiState.Mfa -> current.session
            else -> null
        }
        // Revoke visible finance access synchronously, before asynchronous server sign-out.
        // Cancel the reconnect check: its stale result must not restore Ready after logout.
        invalidateOfflineRevalidation()
        if (session != null) dropSharedAuthority(session) else sharedAuthority.clear()
        publishedAuthState = AuthShellUiState.Loading
        viewModelScope.launch {
            try {
                coordinator.logout(session)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableNotices.emit(
                    unexpectedUserNotice(
                        operation = "Αποσύνδεση",
                        throwable = error,
                        message = "Η αποσύνδεση ολοκληρώθηκε τοπικά, αλλά ο καθαρισμός της συνεδρίας χρειάζεται έλεγχο.",
                    ),
                )
            } finally {
                publishedAuthState = AuthShellUiState.Login()
            }
        }
    }

    private fun validateUnlockedSession(session: AuthSession) {
        if ((mutableState.value as? AuthShellUiState.Locked)?.session != session) return
        // Enter Loading and invalidate prior work before a potentially long server check.
        invalidateOfflineRevalidation()
        val epoch = authTransitionEpoch
        validatingUnlockSession = session
        publishedAuthState = AuthShellUiState.Loading
        initialUnlockJob = viewModelScope.launch {
            fun stillCurrent() = mayPublishInitialUnlock(
                mutableState.value, epoch, authTransitionEpoch,
            )
            try {
                if (!stillCurrent()) return@launch
                if (connectivityObserver.current() != NetworkStatus.ONLINE) {
                    lockForUnavailableSharedStatus(session)
                    return@launch
                }
                val result = coordinator.revalidateStoredSession(session)
                if (!stillCurrent()) return@launch
                when (result) {
                    is AuthAppState.Ready -> {
                        if (result.session.userId == session.userId) routeReady(result.session, ::stillCurrent)
                        else publishedAuthState = AuthShellUiState.Login("Η συνεδρία δεν αντιστοιχεί στην προηγούμενη πρόσβαση.")
                    }
                    AuthAppState.LoginRequired -> publishedAuthState = AuthShellUiState.Login(
                        "Η προηγούμενη συνεδρία έληξε. Συνδέσου ξανά.",
                    )
                    is AuthAppState.Failure -> {
                        reportAuthFailure(result.failure, "Έλεγχος συνεδρίας μετά το ξεκλείδωμα")
                        if (stillCurrent()) {
                            lockForUnavailableSharedStatus(result.recoverableSession ?: session)
                        }
                    }
                    is AuthAppState.MfaRequired -> publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    is AuthAppState.Unconfigured -> publishedAuthState = AuthShellUiState.Unconfigured(
                        "Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.",
                    )
                    is AuthAppState.Locked -> {
                        val locked = lockedState(result.session)
                        if (stillCurrent()) publishedAuthState = locked
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillCurrent()) {
                    lockForUnavailableSharedStatus(session)
                    mutableNotices.emit(
                        unexpectedUserNotice(
                            operation = "Έλεγχος συνεδρίας μετά το ξεκλείδωμα",
                            throwable = error,
                            message = "Η επαλήθευση της συνεδρίας δεν ολοκληρώθηκε. Απαιτείται νέος έλεγχος του κοινού PIN.",
                        ),
                    )
                }
            } finally {
                if (authTransitionEpoch == epoch) {
                    initialUnlockJob = null
                    validatingUnlockSession = null
                }
            }
        }
    }

    private fun validateOfflineReadySession(session: AuthSession) {
        val epoch = authTransitionEpoch
        if (offlineValidationInFlight ||
            !mayPublishOfflineRevalidation(session, mutableState.value, epoch, authTransitionEpoch)
        ) return
        offlineValidationInFlight = true
        offlineValidationJob = viewModelScope.launch {
            fun stillCurrent() = mayPublishOfflineRevalidation(
                session, mutableState.value, epoch, authTransitionEpoch,
            )
            try {
                val result = coordinator.revalidateStoredSession(session)
                if (!stillCurrent()) return@launch
                when (result) {
                    is AuthAppState.Ready -> routeReady(result.session, ::stillCurrent)
                    AuthAppState.LoginRequired -> publishedAuthState = AuthShellUiState.Login(
                        "Η προηγούμενη συνεδρία έληξε. Συνδέσου ξανά.",
                    )
                    is AuthAppState.MfaRequired -> publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    is AuthAppState.Unconfigured -> publishedAuthState = AuthShellUiState.Unconfigured(
                        "Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.",
                    )
                    is AuthAppState.Locked -> {
                        val locked = lockedState(result.session)
                        if (stillCurrent()) publishedAuthState = locked
                    }
                    is AuthAppState.Failure -> {
                        reportAuthFailure(result.failure, "Επαλήθευση συνεδρίας μετά την επανασύνδεση")
                        if (stillCurrent()) {
                            lockForUnavailableSharedStatus(result.recoverableSession ?: session)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (stillCurrent()) {
                    lockForUnavailableSharedStatus(session)
                    mutableNotices.emit(
                        unexpectedUserNotice(
                            operation = "Επαλήθευση συνεδρίας μετά την επανασύνδεση",
                            throwable = error,
                            message = "Η επαλήθευση της συνεδρίας δεν ολοκληρώθηκε. Απαιτείται νέος έλεγχος του κοινού PIN.",
                        ),
                    )
                }
            } finally {
                if (authTransitionEpoch == epoch) {
                    offlineValidationInFlight = false
                    offlineValidationJob = null
                }
            }
        }
    }

    private suspend fun routeReady(
        session: AuthSession,
        stillAuthorized: () -> Boolean = { true },
    ) {
        if (!stillAuthorized()) return
        if (!appForeground) {
            publishedAuthState = AuthShellUiState.SharedLocked(session, challengeId = ++nextSharedLockChallenge)
        } else routeSharedReady(session, stillAuthorized, setupAuthorized = true)
    }

    // Shared PIN is now required; a disabled/unknown server state is not an
    // offline unlock credential. Legacy local authentication is migration-only.
    private fun lockForUnavailableSharedStatus(session: AuthSession) {
        sharedAuthority.clear()
        publishedAuthState = AuthShellUiState.SharedLocked(
            session, message = "Συνδέσου στο διαδίκτυο για έλεγχο του κοινού PIN.",
            challengeId = ++nextSharedLockChallenge,
        )
    }

    private fun stillShared(state: AuthShellUiState.SharedLocked, epoch: Long) =
        appForeground && epoch == authTransitionEpoch && mutableState.value === state

    private suspend fun routeSharedReady(
        session: AuthSession,
        stillAuthorized: () -> Boolean,
        setupAuthorized: Boolean = true,
    ) {
        if (!appForeground || !stillAuthorized()) return
        val checking = AuthShellUiState.SharedLocked(
            session, busy = true, setupAuthorized = setupAuthorized,
            challengeId = ++nextSharedLockChallenge,
        )
        val epoch = authTransitionEpoch
        publishedAuthState = checking
        sharedAuthority.clear()
        try {
            val result = sharedMutex.withLock { sharedLockApi.status(session) }
            if (!stillShared(checking, epoch)) return
            when (result) {
                is SharedAppLockResult.Success -> {
                    val enrolled = !result.value.enabled && !setupAuthorized && pinVerifier.isEnrolled()
                    if (!stillShared(checking, epoch)) return
                    when (sharedUnlockDestination(result.value.enabled, setupAuthorized, enrolled)) {
                        SharedUnlockDestination.SHARED_PIN -> {
                            val options = biometricOptions(session)
                            if (stillShared(checking, epoch)) publishedAuthState = checking.copy(
                                busy = false, requiresPin = true, setupAuthorized = false,
                                retryAfterMillis = result.value.retryAfterMs,
                                canEnrollBiometric = options.canEnroll, canUnlockBiometric = options.canUnlock,
                                biometricUnavailable = options.unavailable,
                            )
                        }
                        SharedUnlockDestination.SETUP -> {
                            val options = resolveSharedBiometricOptions(
                                biometricKeys.capability(), null, false, settingUpPin = true,
                            )
                            if (stillShared(checking, epoch)) publishedAuthState = checking.copy(
                                busy = false, requiresSetup = true, canEnrollBiometric = options.canEnroll,
                                biometricUnavailable = options.unavailable,
                            )
                        }
                        SharedUnlockDestination.LEGACY_PROOF -> {
                            val locked = lockedState(session, message =
                                "Επιβεβαίωσε μία φορά την τοπική πρόσβαση για τη ρύθμιση του κοινού PIN.")
                            if (stillShared(checking, epoch)) publishedAuthState = locked
                        }
                        SharedUnlockDestination.FRESH_LOGIN -> publishedAuthState = checking.copy(
                            busy = false, message = "Για να ορίσεις κοινό PIN, αποσυνδέσου και συνδέσου ξανά με κωδικό και TOTP.",
                        )
                    }
                }
                is SharedAppLockResult.Failure -> publishedAuthState = checking.copy(
                    busy = false, message = sharedFailureMessage(result.kind),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (stillShared(checking, epoch)) publishedAuthState = checking.copy(
                busy = false, message = "Δεν ολοκληρώθηκε ο έλεγχος του κοινού PIN.",
            )
        }
    }

    fun retrySharedStatus(challengeId: Long) {
        val current = currentSharedLockChallenge(mutableState.value, challengeId, appForeground) ?: return
        if (connectivityObserver.current() != NetworkStatus.ONLINE) {
            publishedAuthState = current.copy(message = "Συνδέσου στο διαδίκτυο για έλεγχο του κοινού PIN.")
            return
        }
        val checking = current.copy(busy = true, message = null, requiresSetup = false, requiresPin = false)
        val epoch = authTransitionEpoch
        publishedAuthState = checking
        sharedJob = viewModelScope.launch {
            try {
                when (val auth = coordinator.revalidateStoredSession(current.session)) {
                    is AuthAppState.Ready -> routeSharedReady(auth.session, { stillShared(checking, epoch) }, current.setupAuthorized && auth.session == current.session)
                    AuthAppState.LoginRequired -> if (stillShared(checking, epoch)) {
                        publishedAuthState = AuthShellUiState.Login("Η προηγούμενη συνεδρία έληξε. Συνδέσου ξανά.")
                    }
                    is AuthAppState.MfaRequired -> if (stillShared(checking, epoch)) {
                        publishedAuthState = AuthShellUiState.Mfa(auth.session, auth.factor)
                    }
                    else -> if (stillShared(checking, epoch)) {
                        publishedAuthState = checking.copy(busy = false, message = "Δεν ήταν δυνατός ο έλεγχος συνεδρίας.")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (stillShared(checking, epoch)) publishedAuthState = checking.copy(
                    busy = false, message = "Δεν ήταν δυνατός ο έλεγχος συνεδρίας.",
                )
            }
        }
    }

    fun configureSharedPin(challengeId: Long, pin: CharArray, confirmation: CharArray, enrollBiometric: Boolean = false) {
        val current = currentSharedLockChallenge(mutableState.value, challengeId, appForeground)
        if (current == null || !current.requiresSetup || !current.setupAuthorized ||
            pin.size != 4 || pin.any { it !in '0'..'9' } || !pin.contentEquals(confirmation)) {
            pin.fill('\u0000'); confirmation.fill('\u0000')
            return
        }
        val copy = pin.copyOf()
        pin.fill('\u0000'); confirmation.fill('\u0000')
        val checking = current.copy(busy = true, message = null)
        val epoch = authTransitionEpoch
        publishedAuthState = checking
        sharedJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val configuration = sharedMutex.withLock {
                    if (!stillShared(checking, epoch)) return@withLock null
                    sharedLockApi.configure(current.session, copy)
                } ?: return@launch
                if (!stillShared(checking, epoch)) return@launch
                when (configuration) {
                    is SharedAppLockResult.Failure -> publishedAuthState = checking.copy(
                        busy = false, message = sharedFailureMessage(configuration.kind),
                    )
                    is SharedAppLockResult.Success -> {
                        val status = when (val value = configuration.value) {
                            is SharedAppLockConfiguration.Configured -> value.status
                            is SharedAppLockConfiguration.AlreadyConfigured -> value.status
                        }
                        val options = biometricOptions(current.session)
                        if (!stillShared(checking, epoch)) return@launch
                        val locked = checking.copy(
                            busy = false, requiresSetup = false, requiresPin = true, setupAuthorized = false,
                            retryAfterMillis = status.retryAfterMs,
                            canEnrollBiometric = options.canEnroll, canUnlockBiometric = options.canUnlock,
                            biometricUnavailable = options.unavailable,
                        )
                        publishedAuthState = locked
                        // Only the just-configured value can be submitted without
                        // another user entry. Verify still requires a genuine server ticket.
                        if (configuration.value is SharedAppLockConfiguration.Configured) {
                            if (enrollBiometric && !options.canEnroll) mutableNotices.tryEmit(biometricEnrollmentNotice())
                            verifySharedPin(locked.challengeId, copy, enrollBiometric && options.canEnroll)
                        }
                    }
                }
            } finally { copy.fill('\u0000') }
        }
    }

    /** Availability never grants access; a valid server PIN/biometric lease is mandatory. */
    private suspend fun biometricOptions(session: AuthSession): SharedBiometricOptions {
        val capability = biometricKeys.capability()
        if (capability != BiometricCapability.AVAILABLE) {
            return resolveSharedBiometricOptions(capability, null, false)
        }
        val status = sharedMutex.withLock { sharedLockApi.biometricStatus(session) }
        val value = (status as? SharedAppLockResult.Success)?.value
        val localKey = value?.enrolled == true && withContext(Dispatchers.IO) {
            biometricKeys.hasKey(session.userId)
        }
        return resolveSharedBiometricOptions(capability, value, localKey)
    }

    private fun publishSharedProof(
        checking: AuthShellUiState.SharedLocked, proof: SharedAppLockVerification.Verified, startedAt: Long,
    ): Boolean {
        if (!sharedAuthority.publishVerified(checking.session, proof, startedAt)) {
            publishedAuthState = checking.copy(busy = false, biometricPrompt = null, message = "Απαιτείται νέο ξεκλείδωμα.")
            return false
        }
        publishedAuthState = AuthShellUiState.Ready(checking.session)
        watchSharedLease(checking.session)
        return true
    }

    private fun rejectSharedPin(checking: AuthShellUiState.SharedLocked, value: SharedAppLockVerification.Rejected) {
        publishedAuthState = checking.copy(
            busy = false, requiresPin = value.status.enabled,
            retryAfterMillis = value.status.retryAfterMs,
            message = when (value.reason) {
                SharedAppLockVerification.Rejection.WRONG_PIN -> "Λάθος κοινό PIN."
                SharedAppLockVerification.Rejection.RATE_LIMITED -> "Πολλές προσπάθειες. Δοκίμασε ξανά σε λίγο."
                SharedAppLockVerification.Rejection.NOT_CONFIGURED -> "Η ρύθμιση άλλαξε. Έλεγξε ξανά την κατάσταση."
            },
        )
    }

    fun verifySharedPin(challengeId: Long, pin: CharArray, enrollBiometric: Boolean = false) {
        val current = currentSharedLockChallenge(mutableState.value, challengeId, appForeground)
        if (current == null || !current.requiresPin || (enrollBiometric && !current.canEnrollBiometric)) {
            pin.fill('\u0000')
            return
        }
        val copy = pin.copyOf()
        pin.fill('\u0000')
        val checking = current.copy(busy = true, message = null)
        val epoch = authTransitionEpoch
        publishedAuthState = checking
        sharedJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // Let an already-sent verification drain. If ON_STOP wins, revoke
                // its exact ticket before releasing the mutation mutex.
                withContext(NonCancellable) {
                    sharedMutex.withLock {
                        if (!stillShared(checking, epoch)) return@withLock
                        val startedAt = monotonicMillis()
                        val result = if (enrollBiometric) sharedLockApi.beginBiometricEnrollment(current.session, copy)
                        else when (val verified = sharedLockApi.verify(current.session, copy)) {
                            is SharedAppLockResult.Failure -> verified
                            is SharedAppLockResult.Success -> SharedAppLockResult.Success(
                                SharedBiometricEnrollment(verified.value, null),
                            )
                        }
                        copy.fill('\u0000')
                        when (result) {
                            is SharedAppLockResult.Failure -> if (stillShared(checking, epoch)) {
                                publishedAuthState = checking.copy(busy = false, message = sharedFailureMessage(result.kind))
                            }
                            is SharedAppLockResult.Success -> when (val proof = result.value.verification) {
                                is SharedAppLockVerification.Rejected -> if (stillShared(checking, epoch)) rejectSharedPin(checking, proof)
                                is SharedAppLockVerification.Verified -> {
                                    if (!stillShared(checking, epoch)) {
                                        sharedLockApi.lock(current.session, proof.ticket)
                                        return@withLock
                                    }
                                    val nonce = result.value.nonce
                                    val request = if (enrollBiometric && nonce != null) withContext(Dispatchers.IO) {
                                        biometricKeys.prepareEnrollment(current.session.userId, nonce)
                                    } else null
                                    if (!stillShared(checking, epoch)) {
                                        request?.let { withContext(Dispatchers.IO) { biometricKeys.discard(it) } }
                                        sharedLockApi.lock(current.session, proof.ticket)
                                    } else if (request != null) {
                                        pendingBiometric = PendingBiometric(request, current.session, epoch, proof, startedAt)
                                        publishedAuthState = checking.copy(biometricPrompt = request)
                                    } else {
                                        if (enrollBiometric) mutableNotices.tryEmit(biometricEnrollmentNotice())
                                        if (!publishSharedProof(checking, proof, startedAt)) sharedLockApi.lock(current.session, proof.ticket)
                                    }
                                }
                            }
                        }
                    }
                }
            } finally { copy.fill('\u0000') }
        }
    }

    fun beginSharedBiometric(challengeId: Long) {
        val current = currentSharedLockChallenge(mutableState.value, challengeId, appForeground) ?: return
        if (!current.requiresPin || !current.canUnlockBiometric) return
        val checking = current.copy(busy = true, message = null)
        val epoch = authTransitionEpoch
        publishedAuthState = checking
        sharedJob = viewModelScope.launch {
            val result = sharedMutex.withLock {
                if (!stillShared(checking, epoch)) return@withLock null
                sharedLockApi.beginBiometricUnlock(current.session)
            }
            if (!stillShared(checking, epoch)) return@launch
            val nonce = (result as? SharedAppLockResult.Success)?.value
            val request = nonce?.let { withContext(Dispatchers.IO) { biometricKeys.prepareUnlock(current.session.userId, it) } }
            if (!stillShared(checking, epoch)) return@launch
            if (request == null) {
                val options = biometricOptions(current.session)
                if (!stillShared(checking, epoch)) return@launch
                publishedAuthState = checking.copy(
                    busy = false, canEnrollBiometric = options.canEnroll, canUnlockBiometric = false,
                    biometricUnavailable = options.unavailable,
                    message = "Χρησιμοποίησε το κοινό PIN για να συνεχίσεις.",
                )
            } else {
                pendingBiometric = PendingBiometric(request, current.session, epoch)
                publishedAuthState = checking.copy(biometricPrompt = request)
            }
        }
    }

    fun finishSharedBiometric(request: SharedBiometricPrompt, authenticated: Signature?) {
        val pending = pendingBiometric ?: return
        val current = mutableState.value as? AuthShellUiState.SharedLocked ?: return
        if (pending.request !== request || current.biometricPrompt !== request ||
            current.session != pending.session || !stillShared(current, pending.epoch)) return
        // Consume the local callback before any async work. Only this CryptoObject
        // can produce the one-time signature; a boolean success is insufficient.
        pendingBiometric = null
        val checking = current.copy(biometricPrompt = null)
        publishedAuthState = checking
        val signature = request.proof(authenticated)
        sharedJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                sharedMutex.withLock {
                    if (request.enrollment) {
                        val pinProof = requireNotNull(pending.pinProof)
                        val enrolled = if (signature != null && stillShared(checking, pending.epoch)) {
                            sharedLockApi.completeBiometricEnrollment(
                                pending.session, request.nonce, signature, requireNotNull(request.chain),
                            ) is SharedAppLockResult.Success
                        } else false
                        val accepted = enrolled && stillShared(checking, pending.epoch) &&
                            withContext(Dispatchers.IO) { biometricKeys.acceptEnrollment(pending.session.userId, request) }
                        if (!accepted) withContext(Dispatchers.IO) { biometricKeys.discard(request) }
                        if (stillShared(checking, pending.epoch)) {
                            if (!publishSharedProof(checking, pinProof, pending.pinStartedAt)) {
                                sharedLockApi.lock(pending.session, pinProof.ticket)
                            } else if (!accepted && signature != null) {
                                // Enrollment failure never blocks the already verified PIN.
                                mutableNotices.tryEmit(biometricEnrollmentNotice())
                            }
                        } else sharedLockApi.lock(pending.session, pinProof.ticket)
                    } else {
                        if (!stillShared(checking, pending.epoch)) return@withLock
                        val startedAt = monotonicMillis()
                        val result = signature?.let {
                            sharedLockApi.completeBiometricUnlock(pending.session, request.nonce, it)
                        }
                        val proof = (result as? SharedAppLockResult.Success)?.value
                        if (!stillShared(checking, pending.epoch)) {
                            proof?.let { sharedLockApi.lock(pending.session, it.ticket) }
                        } else if (proof != null) {
                            if (!publishSharedProof(checking, proof, startedAt)) sharedLockApi.lock(pending.session, proof.ticket)
                        } else {
                            publishedAuthState = checking.copy(
                                busy = false, canUnlockBiometric = signature == null,
                                message = "Δεν ολοκληρώθηκαν τα βιομετρικά. Χρησιμοποίησε το κοινό PIN.",
                            )
                        }
                    }
                }
            }
        }
    }

    fun recoverSharedPin(challengeId: Long, email: String, password: CharArray, code: CharArray, newPin: CharArray) {
        val current = currentSharedLockChallenge(mutableState.value, challengeId, appForeground)
        if (current == null || !current.requiresPin) {
            password.fill('\u0000'); code.fill('\u0000'); newPin.fill('\u0000')
            return
        }
        val passwordCopy = password.copyOf()
        val codeCopy = code.copyOf()
        val pinCopy = newPin.copyOf()
        password.fill('\u0000'); code.fill('\u0000'); newPin.fill('\u0000')
        val checking = current.copy(busy = true, message = null)
        val epoch = authTransitionEpoch
        publishedAuthState = checking
        sharedJob = viewModelScope.launch {
            try {
                val result = sharedMutex.withLock {
                    if (!stillShared(checking, epoch)) return@withLock null
                    sharedLockApi.recover(current.session, email, passwordCopy, codeCopy, pinCopy)
                } ?: return@launch
                if (!stillShared(checking, epoch)) return@launch
                // Recovery revokes server tickets; it is never an unlock.
                sharedAuthority.clear()
                publishedAuthState = when (result) {
                    is SharedAppLockResult.Success -> checking.copy(
                        busy = false, retryAfterMillis = 0L,
                        message = "Το κοινό PIN άλλαξε. Ξεκλείδωσε με το νέο PIN.",
                    )
                    is SharedAppLockResult.Failure -> checking.copy(
                        busy = false, message = sharedFailureMessage(result.kind),
                    )
                }
            } finally {
                passwordCopy.fill('\u0000'); codeCopy.fill('\u0000'); pinCopy.fill('\u0000')
            }
        }
    }

    fun onUserInteraction() {
        if (!appForeground || touchJob?.isActive == true) return
        val current = mutableState.value as? AuthShellUiState.Ready ?: return
        val grant = sharedAuthority.beginTouch(current.session) ?: return
        val ticket = grant.ticket ?: return
        touchJob = viewModelScope.launch {
            sharedMutex.withLock {
                if (!appForeground || !sharedAuthority.isCurrent(grant)) return@withLock
                val startedAt = monotonicMillis()
                val result = sharedLockApi.touch(current.session, ticket)
                if (result is SharedAppLockResult.Success) {
                    if (!sharedAuthority.renew(grant, startedAt)) sharedAuthority.reject(grant)
                } else sharedAuthority.reject(grant)
            }
        }
    }

    private fun watchSharedLease(session: AuthSession) {
        leaseJob?.cancel()
        leaseJob = viewModelScope.launch {
            while ((mutableState.value as? AuthShellUiState.Ready)?.session == session) {
                delay(500)
                if (sharedAuthority.expireIfNeeded(session)) return@launch
            }
        }
    }

    private fun lockAfterSharedLoss(session: AuthSession) {
        if ((mutableState.value as? AuthShellUiState.Ready)?.session != session) return
        invalidateOfflineRevalidation()
        beginSharedUnlock(session)
    }

    private fun dropSharedAuthority(session: AuthSession, rememberDisabled: Boolean = false) {
        val ticket = sharedAuthority.clear(rememberDisabled) ?: return
        if (ticket.valueFor(session) == null) return
        viewModelScope.launch {
            sharedMutex.withLock { sharedLockApi.lock(session, ticket) }
        }
    }

    private fun biometricEnrollmentNotice() = UserNotice(
        message = "Δεν ενεργοποιήθηκαν τα βιομετρικά. Το κοινό PIN παραμένει ενεργό.",
        details = "Η εγγραφή κλειδιού δεν επιβεβαιώθηκε από τον server.",
        diagnosticCode = "MFH-AUTH-BIOMETRIC-ENROLL",
    )

    private fun sharedFailureMessage(kind: SharedAppLockFailure): String = when (kind) {
        SharedAppLockFailure.INVALID_INPUT -> "Έλεγξε τα στοιχεία που πληκτρολόγησες."
        SharedAppLockFailure.RATE_LIMITED -> "Πολλές προσπάθειες. Δοκίμασε αργότερα."
        SharedAppLockFailure.AUTH_REQUIRED, SharedAppLockFailure.MFA_REQUIRED, SharedAppLockFailure.FORBIDDEN ->
            "Δεν επιβεβαιώθηκε η ασφαλής πρόσβαση. Έλεγξε ξανά τη συνεδρία."
        else -> "Η προστασία του κοινού PIN δεν είναι διαθέσιμη. Δοκίμασε ξανά."
    }

    private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000

    override fun onCleared() {
        sharedAuthority.clear()
        super.onCleared()
    }

    private suspend fun lockedState(
        session: AuthSession,
        showPin: Boolean = false,
        message: String? = null,
    ): AuthShellUiState.Locked = AuthShellUiState.Locked(
        session = session,
        showPin = showPin,
        pinStatus = pinLimiter.status(System.currentTimeMillis()),
        message = message,
        challengeId = ++nextLocalLockChallenge,
        pinVerificationBusy = localPinAttempt.isBusy,
    )

    private suspend fun reportAuthFailure(failure: AuthResult.Failure, operation: String) {
        if (failure.kind.shouldNotify()) {
            mutableNotices.emit(failure.toUserNotice(operation))
        }
    }

    private fun AuthFailureKind.shouldNotify(): Boolean = when (this) {
        AuthFailureKind.INVALID_CREDENTIALS,
        AuthFailureKind.INVALID_MFA_CODE,
        AuthFailureKind.MFA_REQUIRED -> false
        else -> true
    }

    private fun lockMessage(status: PinAttemptStatus): String {
        val seconds = ((status.retryAfterMillis + 999) / 1_000).coerceAtLeast(1)
        return "Το PIN κλειδώθηκε προσωρινά. Δοκίμασε ξανά σε ${seconds}″."
    }
}

package app.myfinhub.android.feature.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.myfinhub.android.core.auth.AuthAppState
import app.myfinhub.android.core.auth.AuthFailureKind
import app.myfinhub.android.core.auth.AuthFactor
import app.myfinhub.android.core.auth.AuthResult
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSessionCoordinator
import app.myfinhub.android.core.auth.SupabaseAuthGateway
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.network.AndroidConnectivityObserver
import app.myfinhub.android.core.network.NetworkClientFactory
import app.myfinhub.android.core.network.NetworkStatus
import app.myfinhub.android.core.network.NativeAppLockApi
import app.myfinhub.android.core.network.NativeAppLockResult
import app.myfinhub.android.core.network.NativeAppLockFailure
import app.myfinhub.android.core.network.productionNativeAppLockAuthority
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.AndroidKeystorePinVerifier
import app.myfinhub.android.core.security.DataStoreEncryptedSessionStore
import app.myfinhub.android.core.security.DataStorePinAttemptLimiter
import app.myfinhub.android.core.security.LocalPinVerifier
import app.myfinhub.android.core.security.PinAttemptLimiter
import app.myfinhub.android.core.security.PinAttemptStatus
import app.myfinhub.android.core.security.NativeAppIdentityKeyStore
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

    /** Local proof alone does not grant online access. Never ask for a Web PIN. */
    data class NativeUnavailable(
        val session: AuthSession, val message: String, val requiresSignIn: Boolean = false,
    ) : AuthShellUiState {
        override fun toString() = "NativeUnavailable(<redacted>)"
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
        is AuthShellUiState.NativeUnavailable -> next.session.userId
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

internal enum class LocalPinDestination { UNLOCK, ENROLL, REAUTHENTICATE }

/** Existing local PIN survives an upgrade. An ambient stored AAL2 session
 * without the previous verifier cannot enroll a new PIN. */
internal fun localPinDestination(enrolled: Boolean, freshAuthentication: Boolean, foreground: Boolean) = when {
    enrolled -> LocalPinDestination.UNLOCK
    freshAuthentication && foreground -> LocalPinDestination.ENROLL
    else -> LocalPinDestination.REAUTHENTICATE
}

/** A callback must belong to the lock challenge that launched it. */
internal fun currentLocalLockChallenge(
    state: AuthShellUiState,
    challengeId: Long,
    foreground: Boolean,
): AuthShellUiState.Locked? = (state as? AuthShellUiState.Locked)
    ?.takeIf { foreground && it.challengeId == challengeId }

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
    private val nativeLockApi = NativeAppLockApi(configuration, httpClient)
    private val identityKeys = NativeAppIdentityKeyStore(application)
    private val nativeAuthority = productionNativeAppLockAuthority
    private val nativeMutex = Mutex()
    internal val nativeLockRevision = nativeAuthority.revision
    internal fun canPresentNativeLock(session: AuthSession) = nativeAuthority.canPresent(session)
    internal fun currentNativeReady() = (mutableState.value as? AuthShellUiState.Ready)
        ?.takeIf { nativeAuthority.canPresent(it.session) }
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
            val previousReady = mutableState.value as? AuthShellUiState.Ready
            val nextReady = next as? AuthShellUiState.Ready
            if (nextReady == null || previousReady?.session?.userId != nextReady.session.userId) {
                app.myfinhub.android.feature.utilities.AmountVisibilityPreference.reset(getApplication<Application>())
            }
            reconcileBankSmsAuthenticationState(next, ::reconcileBankSmsOwner)
            mutableState.value = next
        }

    private val mutableNotices = MutableSharedFlow<UserNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<UserNotice> = mutableNotices.asSharedFlow()

    private var offlineValidationInFlight = false
    private var offlineValidationJob: Job? = null
    private var initialUnlockJob: Job? = null
    private var authenticationJob: Job? = null
    private var leaseJob: Job? = null
    private var touchJob: Job? = null
    private var authTransitionEpoch = 0L
    private var nextLocalLockChallenge = 0L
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
            is AuthShellUiState.NativeUnavailable -> state.session.userId
            AuthShellUiState.Loading -> validatingUnlockSession?.userId
            else -> null
        }

    private fun invalidateOfflineRevalidation() {
        authTransitionEpoch += 1
        offlineValidationJob?.cancel()
        offlineValidationJob = null
        offlineValidationInFlight = false
        initialUnlockJob?.cancel()
        initialUnlockJob = null
        validatingUnlockSession = null
        authenticationJob?.cancel()
        authenticationJob = null
        leaseJob?.cancel()
        leaseJob = null
        touchJob?.cancel()
        touchJob = null
    }

    init {
        initialize()
        viewModelScope.launch {
            connectivityObserver.status.drop(1).collect { status ->
                val current = mutableState.value as? AuthShellUiState.Ready ?: return@collect
                if (status != NetworkStatus.ONLINE) {
                    if (!current.offline) lockNow(current.session)
                    return@collect
                }
                if (current.offline) validateOfflineReadySession(current.session)
            }
        }
        viewModelScope.launch {
            nativeAuthority.revision.collect {
                val current = mutableState.value as? AuthShellUiState.Ready ?: return@collect
                if (!nativeAuthority.canPresent(current.session)) lockNow(current.session)
            }
        }
    }

    fun initialize() {
        invalidateOfflineRevalidation()
        nativeAuthority.clear()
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
                    is AuthAppState.Locked -> routeStoredLock(result.session) {
                        mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch)
                    }
                    is AuthAppState.Ready -> routeStoredLock(result.session) {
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
                    is AuthAppState.Ready -> routeFreshLogin(result.session, ::stillCurrent)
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
                    is AuthAppState.Ready -> routeFreshLogin(result.session, ::stillCurrent)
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
    }

    /** Hide finance synchronously and invalidate every prior unlock callback. */
    fun onAppBackgrounded() {
        appForeground = false
        val session = when (val current = mutableState.value) {
            is AuthShellUiState.Ready -> current.session
            is AuthShellUiState.Locked -> current.session
            is AuthShellUiState.NativeUnavailable -> current.session
            is AuthShellUiState.PinEnrollment -> current.session
            AuthShellUiState.Loading -> validatingUnlockSession
            else -> null
        } ?: return
        lockNow(session)
    }

    private fun lockNow(session: AuthSession) {
        invalidateOfflineRevalidation()
        dropNativeAuthority(session)
        val epoch = authTransitionEpoch
        validatingUnlockSession = session
        publishedAuthState = AuthShellUiState.Loading
        initialUnlockJob = viewModelScope.launch {
            try {
                routeStoredLock(session) { mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch)) {
                    publishedAuthState = AuthShellUiState.NativeUnavailable(session, "Δεν ολοκληρώθηκε ο έλεγχος του τοπικού PIN.")
                }
            } finally {
                if (authTransitionEpoch == epoch) {
                    initialUnlockJob = null
                    validatingUnlockSession = null
                }
            }
        }
    }

    fun retryLocalUnlock() {
        val current = mutableState.value as? AuthShellUiState.NativeUnavailable ?: return
        if (appForeground && !current.requiresSignIn) lockNow(current.session)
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
        if (!appForeground) {
            pin.fill('\u0000')
            confirmation.fill('\u0000')
            return
        }
        val attempt = localPinAttempt.begin() ?: run {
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
            fun stillEnrolling() = appForeground && mayFinishPinEnrollment(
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
                if (stillEnrolling()) validateEnrolledSession(current.session)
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
                localPinAttempt.finish(attempt)
            }
        }
    }

    fun logout() = logoutInternal(resetPin = false)

    fun resetLocalPin() {
        if (!appForeground || localPinAttempt.isBusy || mutableState.value !is AuthShellUiState.Locked) return
        logoutInternal(resetPin = true)
    }

    private fun logoutInternal(resetPin: Boolean) {
        reconcileBankSmsOwner(null)
        val session = when (val current = mutableState.value) {
            is AuthShellUiState.Ready -> current.session
            is AuthShellUiState.Locked -> current.session
            is AuthShellUiState.PinEnrollment -> current.session
            is AuthShellUiState.NativeUnavailable -> current.session
            is AuthShellUiState.Mfa -> current.session
            else -> null
        }
        // Revoke visible finance access synchronously, before asynchronous server sign-out.
        // Cancel the reconnect check: its stale result must not restore Ready after logout.
        invalidateOfflineRevalidation()
        if (session != null) dropNativeAuthority(session) else nativeAuthority.clear()
        publishedAuthState = AuthShellUiState.Loading
        viewModelScope.launch {
            try {
                coordinator.logout(session)
                if (session != null) withContext(Dispatchers.IO) { identityKeys.clear(session) }
                if (resetPin) {
                    pinVerifier.clear()
                    pinLimiter.recordSuccess()
                }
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

    private fun validateEnrolledSession(session: AuthSession) {
        if ((mutableState.value as? AuthShellUiState.PinEnrollment)?.session != session) return
        validateLocalProof(session)
    }

    private fun validateUnlockedSession(session: AuthSession) {
        if ((mutableState.value as? AuthShellUiState.Locked)?.session != session) return
        validateLocalProof(session)
    }

    private fun validateLocalProof(session: AuthSession) {
        if (!appForeground) return
        invalidateOfflineRevalidation()
        val epoch = authTransitionEpoch
        validatingUnlockSession = session
        publishedAuthState = AuthShellUiState.Loading
        initialUnlockJob = viewModelScope.launch {
            fun stillCurrent() = appForeground && mayPublishInitialUnlock(mutableState.value, epoch, authTransitionEpoch)
            try {
                if (!stillCurrent()) return@launch
                if (connectivityObserver.current() != NetworkStatus.ONLINE) {
                    publishOffline(session, ::stillCurrent)
                    return@launch
                }
                when (val result = coordinator.revalidateStoredSession(session)) {
                    is AuthAppState.Ready -> if (stillCurrent()) {
                        if (result.session.userId == session.userId) issueNativeLease(result.session, ::stillCurrent)
                        else publishedAuthState = AuthShellUiState.Login("Η συνεδρία δεν αντιστοιχεί στην προηγούμενη πρόσβαση.")
                    }
                    AuthAppState.LoginRequired -> if (stillCurrent()) publishedAuthState = AuthShellUiState.Login("Η προηγούμενη συνεδρία έληξε. Συνδέσου ξανά.")
                    is AuthAppState.Failure -> if (stillCurrent()) {
                        reportAuthFailure(result.failure, "Έλεγχος συνεδρίας μετά το ξεκλείδωμα")
                        if (stillCurrent()) {
                            if (result.failure.kind == AuthFailureKind.NETWORK) publishOffline(session, ::stillCurrent)
                            else unavailable(session, "Δεν επιβεβαιώθηκε η συνεδρία.")
                        }
                    }
                    is AuthAppState.MfaRequired -> if (stillCurrent()) publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    is AuthAppState.Unconfigured -> if (stillCurrent()) publishedAuthState = AuthShellUiState.Unconfigured("Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.")
                    is AuthAppState.Locked -> routeStoredLock(result.session, ::stillCurrent)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (stillCurrent()) unavailable(session, "Δεν ολοκληρώθηκε η επαλήθευση της συνεδρίας.")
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
        if (offlineValidationInFlight || !mayPublishOfflineRevalidation(session, mutableState.value, epoch, authTransitionEpoch)) return
        offlineValidationInFlight = true
        offlineValidationJob = viewModelScope.launch {
            fun stillCurrent() = appForeground && mayPublishOfflineRevalidation(session, mutableState.value, epoch, authTransitionEpoch)
            try {
                when (val result = coordinator.revalidateStoredSession(session)) {
                    is AuthAppState.Ready -> if (stillCurrent()) issueNativeLease(result.session, ::stillCurrent)
                    AuthAppState.LoginRequired -> if (stillCurrent()) {
                        nativeAuthority.clear()
                        publishedAuthState = AuthShellUiState.Login("Η προηγούμενη συνεδρία έληξε. Συνδέσου ξανά.")
                    }
                    is AuthAppState.MfaRequired -> if (stillCurrent()) {
                        nativeAuthority.clear()
                        publishedAuthState = AuthShellUiState.Mfa(result.session, result.factor)
                    }
                    is AuthAppState.Unconfigured -> if (stillCurrent()) {
                        nativeAuthority.clear()
                        publishedAuthState = AuthShellUiState.Unconfigured("Η έκδοση της εφαρμογής δεν έχει έγκυρη public client configuration.")
                    }
                    is AuthAppState.Locked -> if (stillCurrent()) {
                        nativeAuthority.clear()
                        routeStoredLock(result.session, ::stillCurrent)
                    }
                    is AuthAppState.Failure -> if (stillCurrent()) {
                        reportAuthFailure(result.failure, "Επαλήθευση συνεδρίας μετά την επανασύνδεση")
                        if (stillCurrent() && result.failure.kind != AuthFailureKind.NETWORK) unavailable(session, "Δεν επιβεβαιώθηκε η συνεδρία.")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (stillCurrent()) unavailable(session, "Δεν ολοκληρώθηκε η επαλήθευση της συνεδρίας.")
            } finally {
                if (authTransitionEpoch == epoch) {
                    offlineValidationInFlight = false
                    offlineValidationJob = null
                }
            }
        }
    }

    private suspend fun routeStoredLock(session: AuthSession, stillAuthorized: () -> Boolean) =
        routeLocalPin(session, freshAuthentication = false, stillAuthorized = stillAuthorized)

    private suspend fun routeFreshLogin(session: AuthSession, stillAuthorized: () -> Boolean) =
        routeLocalPin(session, freshAuthentication = true, stillAuthorized = stillAuthorized)

    private suspend fun routeLocalPin(
        session: AuthSession, freshAuthentication: Boolean, stillAuthorized: () -> Boolean,
    ) {
        val enrolled = pinVerifier.isEnrolled()
        if (!stillAuthorized()) return
        when (localPinDestination(enrolled, freshAuthentication, appForeground)) {
            LocalPinDestination.REAUTHENTICATE -> publishedAuthState = AuthShellUiState.NativeUnavailable(
                session, "Για να ορίσεις τοπικό PIN, συνδέσου ξανά με κωδικό και TOTP.", requiresSignIn = true,
            )
            LocalPinDestination.ENROLL -> publishedAuthState = AuthShellUiState.PinEnrollment(session)
            LocalPinDestination.UNLOCK -> {
                val locked = lockedState(session)
                if (stillAuthorized()) publishedAuthState = locked
            }
        }
    }

    private fun publishOffline(session: AuthSession, stillAuthorized: () -> Boolean) {
        if (!appForeground || !stillAuthorized()) return
        if (nativeAuthority.publishOffline(session)) publishedAuthState = AuthShellUiState.Ready(session, offline = true)
        else unavailable(session, "Απαιτείται πλήρης σύνδεση λογαριασμού.", requiresSignIn = true)
    }

    private fun unavailable(session: AuthSession, message: String, requiresSignIn: Boolean = false) {
        dropNativeAuthority(session)
        publishedAuthState = AuthShellUiState.NativeUnavailable(session, message, requiresSignIn)
    }

    /** Local proof succeeded; establish only the independent native app lease.
     * A stale completion is revoked inside the non-cancellable response path. */
    private suspend fun issueNativeLease(session: AuthSession, stillAuthorized: () -> Boolean) {
        if (!appForeground || !stillAuthorized()) return
        if (session.assuranceLevel != AssuranceLevel.AAL2) {
            unavailable(session, "Απαιτείται πλήρης σύνδεση λογαριασμού.", requiresSignIn = true)
            return
        }
        nativeMutex.withLock {
            if (!appForeground || !stillAuthorized()) return@withLock
            val begin = nativeLockApi.begin(session)
            if (!appForeground || !stillAuthorized()) return@withLock
            val challenge = (begin as? NativeAppLockResult.Success)?.value
            if (challenge == null) {
                val kind = (begin as? NativeAppLockResult.Failure)?.kind
                unavailable(session, "Η ασφαλής πρόσβαση του Android δεν είναι διαθέσιμη. Δοκίμασε ξανά.",
                    requiresSignIn = kind == NativeAppLockFailure.AUTH_REQUIRED)
                return@withLock
            }
            val proof = withContext(Dispatchers.IO) { identityKeys.prepare(session, challenge) }
            if (!appForeground || !stillAuthorized()) return@withLock
            if (proof == null) {
                unavailable(session, "Δεν επιβεβαιώθηκε το κλειδί ασφαλείας της εφαρμογής.",
                    requiresSignIn = challenge.mode == "unlock")
                return@withLock
            }
            val startedAt = monotonicMillis()
            withContext(NonCancellable) {
                val result = nativeLockApi.complete(session, challenge, proof.signature, proof.chain)
                val ticket = (result as? NativeAppLockResult.Success)?.value
                if (!appForeground || !stillAuthorized()) {
                    if (ticket != null) nativeLockApi.revoke(session, ticket)
                    return@withContext
                }
                if (ticket != null && nativeAuthority.publishVerified(session, ticket, startedAt)) {
                    publishedAuthState = AuthShellUiState.Ready(session)
                    watchNativeLease(session)
                    viewModelScope.launch(Dispatchers.IO) { identityKeys.retireLegacySharedBiometricKeys() }
                } else {
                    if (ticket != null) nativeLockApi.revoke(session, ticket)
                    if (appForeground && stillAuthorized()) {
                        unavailable(session, "Η ασφαλής πρόσβαση του Android δεν επιβεβαιώθηκε. Δοκίμασε ξανά.")
                    }
                }
            }
        }
    }

    fun onUserInteraction() {
        if (!appForeground || touchJob?.isActive == true) return
        val current = mutableState.value as? AuthShellUiState.Ready ?: return
        val grant = nativeAuthority.beginTouch(current.session) ?: return
        val ticket = grant.ticket ?: return
        touchJob = viewModelScope.launch {
            nativeMutex.withLock {
                if (!appForeground || !nativeAuthority.isCurrent(grant)) return@withLock
                val startedAt = monotonicMillis()
                val result = nativeLockApi.touch(current.session, ticket)
                if (result is NativeAppLockResult.Success) {
                    if (!nativeAuthority.renew(grant, startedAt)) nativeAuthority.reject(grant)
                } else nativeAuthority.reject(grant)
            }
        }
    }

    private fun watchNativeLease(session: AuthSession) {
        leaseJob?.cancel()
        leaseJob = viewModelScope.launch {
            while ((mutableState.value as? AuthShellUiState.Ready)?.session == session) {
                delay(500)
                if (nativeAuthority.expireIfNeeded(session)) return@launch
            }
        }
    }

    private fun dropNativeAuthority(session: AuthSession) {
        app.myfinhub.android.feature.utilities.AmountVisibilityPreference.reset(getApplication<Application>())
        val ticket = nativeAuthority.clear() ?: return
        if (ticket.valueFor(session) == null) return
        viewModelScope.launch {
            nativeMutex.withLock { nativeLockApi.revoke(session, ticket) }
        }
    }

    private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000

    override fun onCleared() {
        app.myfinhub.android.feature.utilities.AmountVisibilityPreference.reset(getApplication<Application>())
        nativeAuthority.clear()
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

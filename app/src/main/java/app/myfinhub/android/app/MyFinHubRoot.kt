package app.myfinhub.android.app

import android.app.Activity
import app.myfinhub.android.core.network.reviewableAccountIbanRevision
import app.myfinhub.android.feature.utilities.AmountVisibilityPreference
import app.myfinhub.android.feature.receipt.ReceiptImportHost
import android.content.Context
import androidx.compose.foundation.background
import android.os.SystemClock
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.myfinhub.android.BuildConfig
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.matchesSensitiveUiSession
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.network.NetworkStatus
import app.myfinhub.android.core.network.NetworkClientFactory
import app.myfinhub.android.core.network.OkHttpMyFinHubApi
import app.myfinhub.android.core.network.productionNativeAppLockAuthority
import app.myfinhub.android.core.network.AccountMetadataRecord
import app.myfinhub.android.core.network.ApiResult
import app.myfinhub.android.core.network.WebAccountSecurityChange
import app.myfinhub.android.core.ui.PrivacySafeNoticeHistoryStore
import app.myfinhub.android.core.ui.PrivacySafeNoticeRecord
import app.myfinhub.android.core.ui.UserNotice
import app.myfinhub.android.core.ui.shouldPresentNotice
import app.myfinhub.android.core.update.LocalUpdateController
import app.myfinhub.android.core.update.UpdateController
import app.myfinhub.android.core.update.UpdateViewModel
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubPrimaryAction
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.auth.AuthShellScreen
import app.myfinhub.android.feature.auth.AuthShellUiState
import app.myfinhub.android.feature.auth.AuthShellViewModel
import app.myfinhub.android.feature.money.CardCreateRequest
import app.myfinhub.android.feature.money.CardSecretCleanupUiState
import app.myfinhub.android.feature.money.CardSecretUiState
import app.myfinhub.android.feature.money.CardSecretViewModel
import app.myfinhub.android.feature.utilities.AppAppearance
import app.myfinhub.android.feature.utilities.AppAppearancePreference
import app.myfinhub.android.feature.utilities.AppDiagnosticsSnapshot
import java.net.URI
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.merge

/**
 * A server read started for one owner/bearer may only publish into that same online
 * authenticated session. The network call may complete after Compose effect cancellation;
 * checking the ViewModel's live state avoids using the stale snapshot captured by the effect.
 */
internal fun mayPublishRootServerSnapshot(
    expectedSession: AuthSession,
    currentAuth: AuthShellUiState,
): Boolean {
    val ready = currentAuth as? AuthShellUiState.Ready ?: return false
    return !ready.offline && matchesSensitiveUiSession(expectedSession, ready.session)
}

/**
 * Production application root.
 *
 * Local biometric/PIN success is handled by [AuthShellViewModel]. A locally unlocked offline Ready
 * session may render only the encrypted device cache; finance network writes remain disabled until
 * AuthShell revalidates the server session. Card-secret and updater controllers are also detached
 * while the session is offline-only so no network-sensitive capability can use an unvalidated token.
 */
@Composable
fun MyFinHubRoot(
    authViewModel: AuthShellViewModel = viewModel(),
    financeViewModel: FinanceProductViewModel = viewModel(),
    cardSecretViewModel: CardSecretViewModel = viewModel(),
    updateViewModel: UpdateViewModel = viewModel(),
    bankInboxRequested: Boolean = false,
    onBankInboxOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val appearancePreferences = remember(context) {
        context.applicationContext.getSharedPreferences(AppAppearancePreference.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    var appearance by remember(context) { mutableStateOf(AppAppearancePreference.read(context)) }
    DisposableEffect(appearancePreferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
            if (key == AppAppearancePreference.KEY) {
                appearance = AppAppearance.fromStorage(preferences.getString(key, null))
            }
        }
        appearancePreferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { appearancePreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    DisposableEffect(lifecycleOwner, authViewModel, financeViewModel, cardSecretViewModel, updateViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> authViewModel.onAppForegrounded()
                Lifecycle.Event.ON_RESUME -> updateViewModel.onAppResumed()
                Lifecycle.Event.ON_STOP -> {
                    authViewModel.onAppBackgrounded()
                    // ON_STOP also stops collection; capture/clear immediately rather than
                    // relying on a later auth recomposition after returning to the foreground.
                    authViewModel.productContinuationOwner()?.let(financeViewModel::suspendForLock)
                    cardSecretViewModel.clear()
                    updateViewModel.clearSession()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            authViewModel.onAppForegrounded()
        }
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            updateViewModel.onAppResumed()
        }
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (appearance) {
        AppAppearance.SYSTEM -> systemDark
        AppAppearance.LIGHT -> false
        AppAppearance.DARK -> true
    }
    // The manual appearance preference must control system-bar glyph contrast as well as Compose.
    // enableEdgeToEdge() by itself only reacts to the phone's system theme.
    SideEffect {
        (context as? Activity)?.let { activity ->
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .isAppearanceLightStatusBars = !darkTheme
        }
    }

    val accountMetadataScope = rememberCoroutineScope()
    var accountMetadataWriteJob by remember { mutableStateOf<Job?>(null) }
    var accountMetadataSaving by remember { mutableStateOf(false) }
    val accountMetadataApi = remember {
        OkHttpMyFinHubApi(AppConfiguration.fromBuildConfig(), NetworkClientFactory.create(), productionNativeAppLockAuthority)
    }
    var accountMetadata by remember { mutableStateOf<Map<String, AccountMetadataRecord>>(emptyMap()) }
    var accountMetadataLoaded by remember { mutableStateOf(false) }
    var metadataSessionKey by remember { mutableStateOf<AuthSession?>(null) }
    var serverHistory by remember {
        mutableStateOf<app.myfinhub.android.core.network.ServerFinanceHistorySummary?>(null)
    }
    var serverHistoryLoaded by remember { mutableStateOf(false) }
    var serverHistorySessionKey by remember { mutableStateOf<AuthSession?>(null) }
    var serverHistoryRefresh by remember { mutableStateOf(0) }
    var securityWriteJob by remember { mutableStateOf<Job?>(null) }
    var securitySaving by remember { mutableStateOf(false) }
    var securityFeedback by remember { mutableStateOf<String?>(null) }

    val observedAuthState by authViewModel.state.collectAsStateWithLifecycle()
    val nativeLockRevision by authViewModel.nativeLockRevision.collectAsStateWithLifecycle()
    // Observe the request authority independently of the asynchronous auth ViewModel
    // transition so revoked credentials cannot paint another finance frame.
    val authState = remember(observedAuthState, nativeLockRevision) {
        val ready = observedAuthState as? AuthShellUiState.Ready
        if (ready != null && !authViewModel.canPresentNativeLock(ready.session)) {
            AuthShellUiState.NativeUnavailable(ready.session, message = "Απαιτείται νέο τοπικό ξεκλείδωμα.")
        } else observedAuthState
    }
    val continuationOwner = authViewModel.productContinuationOwner(authState)
    val productStateHolder = rememberOwnerProductStateHolder(continuationOwner)
    val networkStatus by financeViewModel.networkStatus.collectAsStateWithLifecycle()
    val observedFinanceState by financeViewModel.state.collectAsStateWithLifecycle()
    val initialReadRetryAvailable by financeViewModel.initialReadRetryAvailable.collectAsStateWithLifecycle()
    val startupPhase by financeViewModel.startupPhase.collectAsStateWithLifecycle()
    val attachedFinanceOnlineAuthority by financeViewModel.presentationOnlineAuthority.collectAsStateWithLifecycle()
    val financialProviderCatalog by financeViewModel.financialProviderCatalog.collectAsStateWithLifecycle()
    val recurringServiceAssets by financeViewModel.recurringServiceAssets.collectAsStateWithLifecycle()
    val deviceSessions by financeViewModel.deviceSessions.collectAsStateWithLifecycle()
    val observedCardSecretState by cardSecretViewModel.state.collectAsStateWithLifecycle()
    val observedCardSecretCleanupState by cardSecretViewModel.cleanupState.collectAsStateWithLifecycle()
    // LaunchedEffect(session) attaches ViewModels AFTER this frame was composed.
    // Do not expose the old owner's finance, PAN/CVV or pending vault cleanup
    // even for one frame while a new owner/bearer/AAL has become authenticated.
    val activeAuthenticatedSession = (authState as? AuthShellUiState.Ready)?.session
    val financeSessionAuthorized = (authState as? AuthShellUiState.Ready)?.let { ready ->
        // Attached online/offline authority is observable separately: if the
        // cache was already offline, attaching the same bearer must still
        // recompose this gate after failed online session revalidation.
        attachedFinanceOnlineAuthority == !ready.offline &&
            financeViewModel.matchesSensitivePresentationSession(
                ready.session, allowAutomaticSync = !ready.offline,
            )
    } == true
    val vaultSessionAuthorized = cardVaultServerAccessAllowed(authState, networkStatus) &&
        cardVaultPresentationAllowed(
            authState,
            activeAuthenticatedSession != null &&
                cardSecretViewModel.matchesSensitivePresentationSession(activeAuthenticatedSession),
        )
    val financeState = visibleFinanceStateForSession(financeSessionAuthorized, observedFinanceState)
    val cardSecretState = visibleCardSecretsForSession(vaultSessionAuthorized, observedCardSecretState)
    val cardSecretCleanupState = visibleCardCleanupForSession(
        vaultSessionAuthorized, observedCardSecretCleanupState,
    )
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    val lastSuccessfulSync by financeViewModel.lastSuccessfulSync.collectAsStateWithLifecycle()
    val latestFinanceState by rememberUpdatedState(financeState)
    val snackbarHostState = remember { SnackbarHostState() }
    val noticeHistoryStore = remember(context) { PrivacySafeNoticeHistoryStore(context) }
    val recentNoticePresentation = remember { mutableMapOf<String, Long>() }
    var noticeHistory by remember { mutableStateOf<List<PrivacySafeNoticeRecord>>(emptyList()) }
    var detailNotice by remember { mutableStateOf<UserNotice?>(null) }
    var lastDiagnosticCode by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(noticeHistoryStore) {
        noticeHistory = noticeHistoryStore.load()
    }
    val snackbarBottomPadding = if (
        authState is AuthShellUiState.Ready && financeState is FinanceProductState.Ready
    ) MyFinHubDesignMetrics.productSnackbarBottomClearance else MyFinHubSpacing.sm

    // No disk/cache persistence. A changed, offline or locked session instantly clears values.
    // LaunchedEffect cancels stale network work on session changes.
    LaunchedEffect(authState) {
        securityWriteJob?.cancel()
        securityWriteJob = null
        securitySaving = false
        securityFeedback = null
        accountMetadataWriteJob?.cancel()
        accountMetadataWriteJob = null
        accountMetadataSaving = false
        accountMetadata = emptyMap()
        accountMetadataLoaded = false
        metadataSessionKey = null
        val ready = authState as? AuthShellUiState.Ready
        if (ready != null && !ready.offline) {
            when (val result = accountMetadataApi.loadAccountMetadata(ready.session)) {
                is ApiResult.Success -> {
                    if (authViewModel.canPresentNativeLock(ready.session) &&
                        mayPublishRootServerSnapshot(ready.session, authViewModel.state.value)) {
                        accountMetadata = result.value
                        metadataSessionKey = ready.session
                        accountMetadataLoaded = true
                    }
                }
                is ApiResult.Failure -> Unit
            }
        }
    }

    // This history is an owner+AAL2 read-only server snapshot; never persisted, and
    // cancellation on auth/session change prevents cross-account display of history.
    LaunchedEffect(authState, serverHistoryRefresh) {
        serverHistory = null
        serverHistoryLoaded = false
        serverHistorySessionKey = null
        val ready = authState as? AuthShellUiState.Ready
        if (ready != null && !ready.offline) {
            when (val result = accountMetadataApi.loadServerFinanceHistory(ready.session)) {
                is ApiResult.Success -> {
                    if (authViewModel.canPresentNativeLock(ready.session) &&
                        mayPublishRootServerSnapshot(ready.session, authViewModel.state.value)) {
                        serverHistory = result.value
                        serverHistorySessionKey = ready.session
                        serverHistoryLoaded = true
                    }
                }
                is ApiResult.Failure -> Unit
            }
        }
    }

    LaunchedEffect(authState) {
        when (val state = authState) {
            is AuthShellUiState.Ready -> {
                financeViewModel.attachSession(
                    session = state.session,
                    allowAutomaticSync = !state.offline,
                )
                if (state.offline) {
                    updateViewModel.clearSession()
                } else {
                    updateViewModel.attachSession(state.session)
                }
            }
            else -> {
                // A lock retains owner-scoped UI inputs only; logout/auth rejection discards them.
                if (continuationOwner != null) financeViewModel.suspendForLock(continuationOwner)
                else financeViewModel.clear()
                updateViewModel.clearSession()
            }
        }
    }
    // Network loss can occur while the auth shell remains online Ready. Independently
    // revoke the remote vault and any revealed PAN/CVV when connectivity is not
    // validated; reconnect never auto-reveals the old card.
    LaunchedEffect(authState, networkStatus) {
        when (val state = authState) {
            is AuthShellUiState.Ready -> cardSecretViewModel.attachSession(
                state.session,
                allowServerAccess = cardVaultServerAccessAllowed(state, networkStatus),
            )
            else -> cardSecretViewModel.clear()
        }
    }
    // The server-saved finance marker survives process death. Resume vault cleanup only with
    // an online authenticated session and a freshly confirmed profile deletion.
    LaunchedEffect(
        authState, financeState, cardSecretCleanupState,
        financeSessionAuthorized, vaultSessionAuthorized,
    ) {
        // The auth shell can advance before either ViewModel attachment effect.
        // Never initiate cleanup using a prior owner's server-confirmed marker.
        if (mayRunCardVaultCleanupForAuth(
                authState, financeSessionAuthorized, vaultSessionAuthorized,
            )
        ) {
            val pendingIds = financeViewModel.serverConfirmedPendingSecretCleanupIds()
            when (val cleanup = cardSecretCleanupState) {
                is CardSecretCleanupUiState.Complete -> {
                    if (cleanup.cardId in pendingIds) {
                        financeViewModel.acknowledgeCompletedCardSecretCleanup(cleanup.cardId)
                    } else {
                        pendingIds.firstOrNull()?.let(cardSecretViewModel::purgeCard)
                    }
                }
                CardSecretCleanupUiState.Idle ->
                    pendingIds.firstOrNull()?.let(cardSecretViewModel::purgeCard)
                is CardSecretCleanupUiState.Cleaning,
                is CardSecretCleanupUiState.Failure -> Unit
            }
        }
    }

    LaunchedEffect(financeState, cardSecretState) {
        if (shouldLogoutForProductAuthRejection(financeState, cardSecretState)) {
            financeViewModel.clear()
            cardSecretViewModel.clear()
            authViewModel.logout()
        }
    }
    LaunchedEffect(authViewModel, financeViewModel, cardSecretViewModel) {
        merge(
            authViewModel.notices,
            financeViewModel.notices,
            cardSecretViewModel.notices,
        ).collect { notice ->
            lastDiagnosticCode = notice.diagnosticCode
            val issue = (latestFinanceState as? FinanceProductState.Ready)?.issue
            val duplicateOfSaveIssue = issue != null &&
                notice.details.contains("Ενέργεια: Αποθήκευση οικονομικών δεδομένων")
            if (duplicateOfSaveIssue) return@collect
            if (!shouldPresentNotice(notice, recentNoticePresentation, SystemClock.elapsedRealtime())) return@collect

            noticeHistory = noticeHistoryStore.append(notice, System.currentTimeMillis())
            val result = snackbarHostState.showSnackbar(
                message = notice.message,
                actionLabel = "Λεπτομέρειες",
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                detailNotice = notice
            }
        }
    }

    val configuration = remember { AppConfiguration.fromBuildConfig() }
    val diagnostics = AppDiagnosticsSnapshot(
        versionName = BuildConfig.VERSION_NAME,
        buildType = BuildConfig.BUILD_TYPE,
        environment = environmentLabel(configuration.myFinHubApiBaseUrl),
        apiHost = runCatching { URI(configuration.myFinHubApiBaseUrl).host }.getOrNull().orEmpty().ifBlank { "Μη ρυθμισμένο" },
        networkStatus = networkStatusLabel(networkStatus),
        apiStatus = financeDiagnosticStatus(financeState),
        sessionStatus = authDiagnosticStatus(authState),
        lastSuccessfulSync = if (financeSessionAuthorized) lastSuccessfulSync else null,
        lastDiagnosticCode = lastDiagnosticCode,
    )
    fun currentUpdateSession() = authViewModel.currentNativeReady()
        ?.takeUnless { it.offline }?.session
    fun updateActionAuthorized() = currentUpdateSession()?.let(updateViewModel::matchesSession) == true
    val updateController = UpdateController(
        state = updateState,
        check = { if (updateActionAuthorized()) updateViewModel.checkForUpdates() },
        download = { if (updateActionAuthorized()) updateViewModel.downloadAvailableUpdate() },
        install = {
            val authorized = currentUpdateSession()
            if (authorized != null && updateViewModel.matchesSession(authorized)) {
                updateViewModel.installReadyUpdate { currentUpdateSession() == authorized }
            }
        },
        openInstallPermission = {
            if (updateActionAuthorized()) {
                updateViewModel.installPermissionIntent()?.let { intent -> context.startActivity(intent) }
            }
        },
    )

    // An account switch or token refresh must never render a previous session's private IBAN,
    // including the single Compose frame before LaunchedEffect clears the stale response.
    val activeMetadataSession = authState as? AuthShellUiState.Ready
    val metadataAuthorized = metadataSessionKey?.let {
        mayPublishRootServerSnapshot(it, authState)
    } == true
    val historyEnabled = activeMetadataSession != null && !activeMetadataSession.offline
    val historyAuthorized = serverHistorySessionKey?.let {
        mayPublishRootServerSnapshot(it, authState)
    } == true

    val bankSmsOwner = (authState as? AuthShellUiState.Ready)?.session?.userId
        ?.takeIf { financeSessionAuthorized && financeState is FinanceProductState.Ready }
    val confirmedBankSmsIds = bankSmsOwner?.let(financeViewModel::confirmedBankSmsEvents).orEmpty()
    LaunchedEffect(bankSmsOwner, confirmedBankSmsIds) {
        val owner = bankSmsOwner
        if (owner != null && confirmedBankSmsIds.isNotEmpty()) {
            val confirmed = confirmedBankSmsIds
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    app.myfinhub.android.feature.bankalert.BankSmsInboxStore(context).reconcileConfirmed(owner, confirmed)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { /* Still visible, but event ID prevents duplicate creation. */ }
        }
    }

    MyFinHubTheme(darkTheme = darkTheme) {
        CompositionLocalProvider(LocalUpdateController provides updateController) {
            ReceiptImportHost(
                auth = authState,
                continuationOwner = continuationOwner,
                bankInboxRequested = bankInboxRequested,
                onBankInboxOpened = onBankInboxOpened,
                existingBankEventIds = (financeState as? FinanceProductState.Ready)?.projection?.document
                    ?.financeEvents()?.map { it.id }?.toSet().orEmpty(),
                activeBankDraftId = (financeState as? FinanceProductState.Ready)?.projection
                    ?.quickEntryState?.activeBankSmsDraftId,
                currentBankSmsMayHandle = { pending ->
                    val finance = financeViewModel.state.value as? FinanceProductState.Ready
                    finance != null && finance.projection.quickEntryState.activeBankSmsDraftId != pending.id &&
                        finance.projection.document.financeEvents().none { it.id == pending.eventId }
                },
                authorized = financeSessionAuthorized && (financeState as? FinanceProductState.Ready)?.let {
                    !it.saving && it.issue == null
                } == true,
                activityItems = (financeState as? FinanceProductState.Ready)?.projection?.activityState?.items.orEmpty(),
                categoryOptions = (financeState as? FinanceProductState.Ready)?.projection?.activityState?.expenseCategories.orEmpty(),
                currentReceiptPurchaseMayAssociate = { anchor ->
                    val finance = financeViewModel.state.value as? FinanceProductState.Ready
                    finance != null && !finance.saving && finance.issue == null &&
                        app.myfinhub.android.feature.receipt.receiptAssociationMatches(anchor, finance.projection.activityState.items)
                },
                currentOwnerMayEdit = { owner ->
                    val current = authViewModel.currentNativeReady()
                    val finance = financeViewModel.state.value as? FinanceProductState.Ready
                    current != null && current.session.userId == owner &&
                        finance != null && !finance.saving && finance.issue == null &&
                        financeViewModel.matchesSensitivePresentationSession(
                            current.session, allowAutomaticSync = !current.offline,
                        )
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .statusBarsPadding(),
                ) {
                    // Capture the rendered challenge, never the current VM state
                    // at the later time when a platform callback arrives.
                    val localLockChallenge = (authState as? AuthShellUiState.Locked)?.challengeId
                    AuthShellScreen(
                        state = authState,
                        onSignIn = authViewModel::signIn,
                        onSubmitTotp = authViewModel::submitTotp,
                        onEnrollPin = authViewModel::enrollPin,
                        onVerifyPin = { pin ->
                            if (localLockChallenge != null) authViewModel.verifyPin(localLockChallenge, pin)
                            else pin.fill('\u0000')
                        },
                        onBiometricSuccess = {
                            localLockChallenge?.let(authViewModel::biometricSucceeded)
                        },
                        onPinFallbackRequested = {
                            localLockChallenge?.let(authViewModel::requestPinFallback)
                        },
                        onRetryLocalUnlock = authViewModel::retryLocalUnlock,
                        onLogout = authViewModel::logout,
                        onResetLocalPin = authViewModel::resetLocalPin,
                        readyContent = {
                            FinanceProductSurface(
                                state = financeState,
                                productStateHolder = productStateHolder,
                                accountMetadata = if (metadataAuthorized) accountMetadata else emptyMap(),
                                accountMetadataLoaded = metadataAuthorized && accountMetadataLoaded,
                                financialProviderCatalog = if (metadataAuthorized)
                                    financialProviderCatalog else emptyList(),
                                recurringServiceAssets = if (metadataAuthorized)
                                    recurringServiceAssets else emptyList(),
                                deviceSessions = if (metadataAuthorized) deviceSessions
                                    else DeviceSessionsUiSnapshot(),
                                serverHistory = if (historyAuthorized) serverHistory else null,
                                serverHistoryEnabled = historyEnabled,
                                serverHistoryLoaded = historyAuthorized && serverHistoryLoaded,
                                onRefreshServerHistory = { serverHistoryRefresh += 1 },
                                accountSecurityEnabled = historyEnabled &&
                                    activeMetadataSession?.session?.assuranceLevel ==
                                        app.myfinhub.android.core.auth.AssuranceLevel.AAL2,
                                accountSecuritySaving = securitySaving,
                                accountSecurityFeedback = securityFeedback,
                                onChangeAccountSecurity = { change ->
                                    val authorized = authViewModel.currentNativeReady()
                                    if (!securitySaving && authorized != null && !authorized.offline &&
                                        authorized.session.assuranceLevel ==
                                            app.myfinhub.android.core.auth.AssuranceLevel.AAL2) {
                                        val original = authorized.session
                                        securitySaving = true
                                        securityFeedback = null
                                        securityWriteJob = accountMetadataScope.launch {
                                            val reply = accountMetadataApi.changeAccountSecurity(original, change)
                                            val active = authViewModel.currentNativeReady()
                                                ?: return@launch
                                            if (active.offline || active.session.userId != original.userId ||
                                                active.session.accessToken != original.accessToken) return@launch
                                            securitySaving = false
                                            securityFeedback = when (reply) {
                                                is ApiResult.Success -> when (change) {
                                                    is WebAccountSecurityChange.Email ->
                                                        if (reply.value.emailPendingConfirmation)
                                                            "Ζητήθηκε αλλαγή email. Ελέγξτε το νέο email για επιβεβαίωση."
                                                        else "Το email ενημερώθηκε στον server."
                                                    is WebAccountSecurityChange.Password ->
                                                        "Ο κωδικός ενημερώθηκε στον server. Συνδεθείτε ξανά αν ζητηθεί."
                                                }
                                                is ApiResult.Failure ->
                                                    "Η υπηρεσία δεν επιβεβαίωσε την αλλαγή. Επαληθεύστε τη συνεδρία και δοκιμάστε ξανά."
                                            }
                                        }
                                    }
                                },
                                onRevokeDeviceSession = financeViewModel::revokeConfirmedOtherDeviceSession,
                                onRenameDeviceSession = financeViewModel::renameConfirmedDeviceSession,
                                cardSecretState = cardSecretState,
                                cardSecretAccessAllowed = vaultSessionAuthorized,
                                cardSecretCleanupState = cardSecretCleanupState,
                                onRetryLoad = financeViewModel::retryLoad,
                                loadingRetryAvailable = financeSessionAuthorized && initialReadRetryAvailable,
                                loadingPhase = if (financeSessionAuthorized) startupPhase else FinanceStartupPhase.ATTACH,
                                onRetryMutation = financeViewModel::retryPendingMutation,
                                onUndoPendingChange = financeViewModel::undoLatestPendingMutation,
                                onLogout = authViewModel::logout,
                                onHomeAction = financeViewModel::onHomeAction,
                                onActivityAction = financeViewModel::onActivityAction,
                                onQuickEntryAction = financeViewModel::onQuickEntryAction,
                                onSaveBudget = financeViewModel::saveOverallBudget,
                                onPlanAction = financeViewModel::onPlanAction,
                                onSaveCategoryBudget = financeViewModel::saveCategoryBudget,
                                onDeleteCategoryBudget = financeViewModel::deleteCategoryBudget,
                                onSaveSubcategoryBudget = financeViewModel::saveSubcategoryBudget,
                                onDeleteSubcategoryBudget = financeViewModel::deleteSubcategoryBudget,
                                onDeleteOverallBudget = financeViewModel::deleteOverallBudget,
                                onSaveMonthlySavingsRate = financeViewModel::saveMonthlySavingsRate,
                                onToggleTransactionRule = financeViewModel::setTransactionRuleEnabled,
                                onSaveTransactionRule = financeViewModel::saveTransactionRule,
                                onSaveCounterparty = financeViewModel::saveCounterparty,
                                onSaveManagedAccount = financeViewModel::saveManagedAccount,
                                onDeleteUnusedCustomCashAccount = financeViewModel::deleteUnusedCustomCashAccount,
                                onReorderCategoryTaxonomy = financeViewModel::reorderCategoryTaxonomy,
                                onAddCategoryTaxonomy = financeViewModel::addCategoryTaxonomy,
                                onRenameCategoryTaxonomy = financeViewModel::renameCategoryTaxonomy,
                                onMoveSubcategoryTaxonomy = financeViewModel::moveSubcategoryTaxonomy,
                                onRetireCategoryTaxonomy = financeViewModel::retireCategoryTaxonomy,
                                onSetCategoryIconColor = financeViewModel::setCategoryIconColor,
                                onSetCategoryIconPack = financeViewModel::setCategoryIconPack,
                                onSetCategoryIconGlyph = financeViewModel::setCategoryIconGlyph,
                                onSetDefaultManagedAccount = financeViewModel::setDefaultManagedAccount,
                                onLinkActivityCounterparty = financeViewModel::linkActivityCounterparty,
                                onDeleteTransactionRule = financeViewModel::deleteTransactionRule,
                                onReorderTransactionRule = financeViewModel::reorderTransactionRule,
                                onSetRecurringStatus = financeViewModel::setRecurringStatus,
                                onCreateRecurring = financeViewModel::createRecurring,
                                onEditRecurring = financeViewModel::editRecurring,
                                onEditRecurringPrice = financeViewModel::editRecurringPrice,
                                onEditRecurringDefinition = financeViewModel::editRecurringDefinition,
                                onEditExpenseAnalysis = financeViewModel::editExpenseAnalysis,
                                onCreateScheduled = financeViewModel::createScheduled,
                                onCompleteScheduled = financeViewModel::completeScheduled,
                                onCloseScheduled = financeViewModel::closeScheduled,
                                onRecordLoanPayment = financeViewModel::recordLoanPayment,
                                onManageLoanLiability = financeViewModel::manageLoanLiability,
                                onSaveLoanMetadata = financeViewModel::saveLoanMetadata,
                                onConfirmLendingPlan = financeViewModel::confirmLendingPlan,
                                onWriteOffLending = financeViewModel::writeOffLending,
                                onSetLendingArchive = financeViewModel::setLendingArchive,
                                onSaveSavingsGoal = financeViewModel::saveSavingsGoal,
                                onDeleteSavingsGoal = financeViewModel::deleteSavingsGoal,
                                onSaveAccountIban = { id, rawIban, reviewedRevision ->
                                    val sessionReady = authViewModel.currentNativeReady()
                                    val ready = financeViewModel.state.value as? FinanceProductState.Ready
                                    val account = ready?.projection?.moneyState?.accounts?.singleOrNull { it.id == id }
                                    val sessionAuthorized = sessionReady != null && !sessionReady.offline &&
                                        metadataSessionKey?.let {
                                            mayPublishRootServerSnapshot(it, sessionReady)
                                        } == true
                                    val currentRevision = reviewableAccountIbanRevision(
                                        account?.id, account?.canonicalKind, accountMetadata[id],
                                        accountMetadataLoaded, AmountVisibilityPreference.read(context),
                                        sessionAuthorized, accountMetadataSaving,
                                    )
                                    if (sessionReady != null && currentRevision == reviewedRevision) {
                                        val session = sessionReady.session
                                        accountMetadataSaving = true
                                        accountMetadataWriteJob = accountMetadataScope.launch {
                                            val response = accountMetadataApi.updateAccountIban(
                                                session, id, rawIban, reviewedRevision,
                                            )
                                            val fresh = authViewModel.currentNativeReady()
                                                ?: return@launch
                                            if (!mayPublishRootServerSnapshot(session, fresh) ||
                                                metadataSessionKey?.let {
                                                    matchesSensitiveUiSession(it, session)
                                                } != true) return@launch
                                            accountMetadataSaving = false
                                            when (response) {
                                                is ApiResult.Success -> {
                                                    accountMetadata = accountMetadata + (id to response.value)
                                                    snackbarHostState.showSnackbar("Το IBAN ενημερώθηκε με επιβεβαίωση server.")
                                                }
                                                is ApiResult.Failure -> {
                                                    // Revision conflict or ambiguous write: no optimistic value.
                                                    accountMetadataLoaded = false
                                                    accountMetadata = emptyMap()
                                                    val reload = accountMetadataApi.loadAccountMetadata(session)
                                                    val check = authViewModel.currentNativeReady()
                                                    if (check != null &&
                                                        mayPublishRootServerSnapshot(session, check)) {
                                                        if (reload is ApiResult.Success) {
                                                            accountMetadata = reload.value
                                                            accountMetadataLoaded = true
                                                            snackbarHostState.showSnackbar(
                                                                "Η αλλαγή δεν επιβεβαιώθηκε. Τα στοιχεία ανανεώθηκαν.")
                                                        } else {
                                                            snackbarHostState.showSnackbar(
                                                                "Η αλλαγή δεν επιβεβαιώθηκε και τα στοιχεία δεν ανανεώθηκαν. Δοκίμασε ξανά μετά την επανασύνδεση.")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else if (sessionAuthorized) {
                                        accountMetadataScope.launch {
                                            snackbarHostState.showSnackbar(
                                                "Τα στοιχεία ή η πρόσβαση άλλαξαν. Άνοιξε ξανά τη φόρμα IBAN.")
                                        }
                                    }
                                },
                                accountMetadataSaving = accountMetadataSaving,
                                onCardDetailOpened = cardSecretViewModel::openCard,
                                onCardDetailClosed = cardSecretViewModel::closeCard,
                                onRevealCardSecrets = cardSecretViewModel::reveal,
                                onHideCardSecrets = cardSecretViewModel::hideSecrets,
                                onSaveEditedCardSecrets = cardSecretViewModel::saveEditedSecrets,
                                onSaveCardDetails = cardSecretViewModel::saveCardDetailsForCard,
                                onRetryCardSecretCleanup = cardSecretViewModel::retryPurgeCard,
                                onDeleteCard = financeViewModel::deleteCard,
                                onRestoreCard = financeViewModel::restoreCard,
                                onCreateCard = financeViewModel::createCard,
                                onSaveCardProfile = financeViewModel::saveCardProfile,
                                onSaveCreditBillingSettings = financeViewModel::saveCreditBillingSettings,
                                onAddCreditRateVersion = financeViewModel::addCreditRateVersion,
                                diagnostics = diagnostics,
                                noticeHistory = noticeHistory,
                            )
                        },
                    )
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = MyFinHubSpacing.md)
                            .padding(bottom = snackbarBottomPadding),
                    )
                }

                detailNotice?.let { notice ->
                    UserNoticeDetailsDialog(
                        notice = notice,
                        onDismiss = { detailNotice = null },
                    )
                }
            }
        }
    }
}

@Composable
internal fun UserNoticeDetailsDialog(
    notice: UserNotice,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Λεπτομέρειες σφάλματος") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
                Text(notice.details)
                Text(
                    "Κωδικός: ${notice.diagnosticCode}",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Κλείσιμο")
            }
        },
    )
}

@Composable
private fun FinanceProductSurface(
    state: FinanceProductState,
    productStateHolder: SaveableStateHolder,
    accountMetadata: Map<String, AccountMetadataRecord>,
    accountMetadataLoaded: Boolean,
    financialProviderCatalog: List<app.myfinhub.android.core.network.FinancialProviderRecord>,
    recurringServiceAssets: List<app.myfinhub.android.core.network.RecurringServiceAssetRecord>,
    deviceSessions: DeviceSessionsUiSnapshot,
    serverHistory: app.myfinhub.android.core.network.ServerFinanceHistorySummary?,
    serverHistoryEnabled: Boolean,
    serverHistoryLoaded: Boolean,
    onRefreshServerHistory: () -> Unit,
    accountSecurityEnabled: Boolean,
    accountSecuritySaving: Boolean,
    accountSecurityFeedback: String?,
    onChangeAccountSecurity: (WebAccountSecurityChange) -> Unit,
    onRevokeDeviceSession: (String) -> Unit,
    onRenameDeviceSession: (String, String) -> Unit,
    cardSecretState: CardSecretUiState,
    cardSecretAccessAllowed: Boolean,
    cardSecretCleanupState: CardSecretCleanupUiState,
    onRetryLoad: () -> Unit,
    loadingRetryAvailable: Boolean,
    loadingPhase: FinanceStartupPhase,
    onRetryMutation: () -> Unit,
    onUndoPendingChange: () -> Unit,
    onLogout: () -> Unit,
    onHomeAction: (app.myfinhub.android.feature.home.HomeAction) -> Unit,
    onActivityAction: (app.myfinhub.android.feature.activity.ActivityAction) -> Unit,
    onQuickEntryAction: (app.myfinhub.android.feature.quickentry.QuickEntryAction) -> Unit,
    onSaveBudget: (String, String) -> Unit,
    onPlanAction: (app.myfinhub.android.feature.plan.PlanAction) -> Unit,
    onSaveCategoryBudget: (app.myfinhub.android.feature.plan.CategoryBudgetEditRequest) -> Unit,
    onDeleteCategoryBudget: (String) -> Unit,
    onSaveSubcategoryBudget: (app.myfinhub.android.feature.plan.SubcategoryBudgetEditRequest) -> Unit,
    onDeleteSubcategoryBudget: (String) -> Unit,
    onDeleteOverallBudget: (String) -> Unit,
    onSaveMonthlySavingsRate: (String) -> Unit,
    onToggleTransactionRule: (String, Boolean) -> Unit,
    onSaveTransactionRule: (app.myfinhub.android.feature.utilities.TransactionRuleEditRequest) -> Unit,
    onSaveCounterparty: (app.myfinhub.android.feature.utilities.CanonicalCounterpartyEditRequest) -> Unit,
    onSaveManagedAccount: (app.myfinhub.android.feature.utilities.ManagedAccountEditRequest) -> Unit,
    onDeleteUnusedCustomCashAccount: (String) -> Unit,
    onReorderCategoryTaxonomy: (String, String, String?, Int) -> Unit,
    onAddCategoryTaxonomy: (String, String, String?) -> Unit,
    onRenameCategoryTaxonomy: (String, String, String?, String) -> Unit,
    onMoveSubcategoryTaxonomy: (String, String, String, String) -> Unit,
    onRetireCategoryTaxonomy: (String, String, String?) -> Unit,
    onSetCategoryIconColor: (String, String, String?, String?) -> Unit,
    onSetCategoryIconPack: (String) -> Unit,
    onSetCategoryIconGlyph: (String, String, String?, String?) -> Unit,
    onSetDefaultManagedAccount: (String, String) -> Unit,
    onLinkActivityCounterparty: (String, String?) -> Unit,
    onDeleteTransactionRule: (String) -> Unit,
    onReorderTransactionRule: (String, Int) -> Unit,
    onSetRecurringStatus: (String, String) -> Unit,
    onCreateRecurring: (app.myfinhub.android.feature.plan.RecurringCreateRequest) -> Unit,
    onEditRecurring: (String, app.myfinhub.android.feature.plan.RecurringCreateRequest) -> Unit,
    onEditRecurringPrice: (app.myfinhub.android.feature.plan.RecurringPriceEditRequest) -> Unit,
    onEditRecurringDefinition: (app.myfinhub.android.feature.plan.RecurringDefinitionEditRequest) -> Unit,
    onEditExpenseAnalysis: (app.myfinhub.android.core.data.ExpenseAnalysisEditRequest) -> Unit,
    onCreateScheduled: (app.myfinhub.android.feature.plan.ScheduledCreateRequest) -> Unit,
    onCompleteScheduled: (app.myfinhub.android.feature.plan.ScheduledCompletionRequest) -> Unit,
    onCloseScheduled: (String, String) -> Unit,
    onRecordLoanPayment: (String, String, String, Int, Double?, String?) -> Unit,
    onManageLoanLiability: (LoanLiabilityEditorReview, LoanLiabilityEditorAction) -> Unit,
    onSaveLoanMetadata: (app.myfinhub.android.feature.money.LoanMetadataEditRequest) -> Unit,
    onConfirmLendingPlan: (app.myfinhub.android.core.data.CanonicalLendingPlanReview) -> Unit,
    onWriteOffLending: (app.myfinhub.android.core.data.CanonicalLendingWriteOffReview, String) -> Unit,
    onSetLendingArchive: (app.myfinhub.android.core.data.CanonicalLendingArchiveReview) -> Unit,
    onSaveSavingsGoal: (String?, String, String, String?) -> Unit,
    onDeleteSavingsGoal: (String) -> Unit,
    onSaveAccountIban: (String, String?, Long) -> Unit,
    accountMetadataSaving: Boolean,
    onCardDetailOpened: (String) -> Unit,
    onCardDetailClosed: (String) -> Unit,
    onRevealCardSecrets: () -> Unit,
    onHideCardSecrets: () -> Unit,
    onSaveEditedCardSecrets: (String, CharArray?, CharArray?, CharArray?) -> Unit,
    onSaveCardDetails: (String, CharArray, CharArray, CharArray) -> Unit,
    onRetryCardSecretCleanup: (String) -> Unit,
    onDeleteCard: (String) -> Unit,
    onRestoreCard: (String) -> Unit,
    onCreateCard: (CardCreateRequest) -> Unit,
    onSaveCardProfile: (app.myfinhub.android.feature.money.CardProfileEditRequest) -> Unit,
    onSaveCreditBillingSettings: (app.myfinhub.android.feature.money.CreditBillingSettingsRequest) -> Unit,
    onAddCreditRateVersion: (app.myfinhub.android.feature.money.CreditRateVersionRequest) -> Unit,
    diagnostics: AppDiagnosticsSnapshot,
    noticeHistory: List<PrivacySafeNoticeRecord>,
) {
    when (state) {
        FinanceProductState.Idle,
        FinanceProductState.Loading,
        FinanceProductState.AuthRejected -> FinanceLoadingScreen(
            retryAvailable = state == FinanceProductState.Loading && loadingRetryAvailable,
            onRetry = onRetryLoad,
            phase = loadingPhase,
            onLogout = onLogout,
        )

        is FinanceProductState.Failure -> FinanceFailureScreen(
            message = state.message,
            retryable = state.retryable,
            onRetry = onRetryLoad,
            onLogout = onLogout,
        )

        is FinanceProductState.Ready -> {
            val projection = state.projection
            val pendingBalancesBlocked = state.backupPendingChangeCount > 0
            val runningBalances = remember(projection.document, projection.activityState.items, pendingBalancesBlocked) {
                AsyncCanonicalRunningBalances(projection.document, projection.activityState.items,
                    pendingChanges = pendingBalancesBlocked)
            }
            val runningBalanceLookup = remember(runningBalances) { runningBalances::after }
            Box(modifier = Modifier.fillMaxSize()) {
                productStateHolder.SaveableStateProvider("product") {
                    MyFinHubAppContent(
                        homeState = projection.homeState,
                        accountMetadata = accountMetadata,
                        accountMetadataLoaded = accountMetadataLoaded,
                        onSaveAccountIban = onSaveAccountIban,
                        accountMetadataSaving = accountMetadataSaving,
                        financialProviderCatalog = financialProviderCatalog,
                        recurringServiceAssets = recurringServiceAssets,
                        backupFinanceDocument = projection.document.raw,
                        backupPendingChangeCount = state.backupPendingChangeCount,
                        backupMutationBlocked = state.saving || state.issue != null,
                        backupOffline = state.offline,
                        deviceSessions = deviceSessions,
                        serverHistory = serverHistory,
                        serverHistoryEnabled = serverHistoryEnabled,
                        serverHistoryLoaded = serverHistoryLoaded,
                        onRefreshServerHistory = onRefreshServerHistory,
                        accountSecurityEnabled = accountSecurityEnabled,
                        accountSecuritySaving = accountSecuritySaving,
                        accountSecurityFeedback = accountSecurityFeedback,
                        onChangeAccountSecurity = onChangeAccountSecurity,
                        onRevokeDeviceSession = onRevokeDeviceSession,
                        onRenameDeviceSession = onRenameDeviceSession,
                        onHomeAction = onHomeAction,
                        activityState = projection.activityState,
                        activityRunningBalanceLookup = runningBalanceLookup,
                        onActivityAction = onActivityAction,
                        activityMutationInFlight = state.saving,
                        activityMutationBlocked = state.saving || state.issue != null,
                        expenseCorrectionCompletion = state.expenseCorrectionCompletion,
                        quickEntryState = projection.quickEntryState,
                        onQuickEntryAction = onQuickEntryAction,
                        quickEntryMutationInFlight = state.saving,
                        quickEntryMutationBlocked = state.issue != null,
                        moneyState = projection.moneyState,
                        cardSecretState = cardSecretState,
                        cardSecretAccessAllowed = cardSecretAccessAllowed,
                        cardSecretCleanupState = cardSecretCleanupState,
                        onCardDetailOpened = onCardDetailOpened,
                        onCardDetailClosed = onCardDetailClosed,
                        onRevealCardSecrets = onRevealCardSecrets,
                        onHideCardSecrets = onHideCardSecrets,
                        onSaveEditedCardSecrets = onSaveEditedCardSecrets,
                        onSaveCardDetails = onSaveCardDetails,
                        onRetryCardSecretCleanup = onRetryCardSecretCleanup,
                        onDeleteCard = onDeleteCard,
                        onRestoreCard = onRestoreCard,
                        onCreateCard = onCreateCard,
                        onSaveCardProfile = onSaveCardProfile,
                        onSaveCreditBillingSettings = onSaveCreditBillingSettings,
                        onAddCreditRateVersion = onAddCreditRateVersion,
                        planState = projection.planState,
                        onSaveBudget = onSaveBudget,
                        onPlanAction = onPlanAction,
                        onSaveCategoryBudget = onSaveCategoryBudget,
                        onDeleteCategoryBudget = onDeleteCategoryBudget,
                        onSaveSubcategoryBudget = onSaveSubcategoryBudget,
                        onDeleteSubcategoryBudget = onDeleteSubcategoryBudget,
                        onDeleteOverallBudget = onDeleteOverallBudget,
                        onSaveMonthlySavingsRate = onSaveMonthlySavingsRate,
                        onToggleTransactionRule = onToggleTransactionRule,
                        onSaveTransactionRule = onSaveTransactionRule,
                        onSaveCounterparty = onSaveCounterparty,
                        onSaveManagedAccount = onSaveManagedAccount,
                        onDeleteUnusedCustomCashAccount = onDeleteUnusedCustomCashAccount,
                        onReorderCategoryTaxonomy = onReorderCategoryTaxonomy,
                        onAddCategoryTaxonomy = onAddCategoryTaxonomy,
                        onRenameCategoryTaxonomy = onRenameCategoryTaxonomy,
                        onMoveSubcategoryTaxonomy = onMoveSubcategoryTaxonomy,
                        onRetireCategoryTaxonomy = onRetireCategoryTaxonomy,
                        onSetCategoryIconColor = onSetCategoryIconColor,
                        onSetCategoryIconPack = onSetCategoryIconPack,
                        onSetCategoryIconGlyph = onSetCategoryIconGlyph,
                        onSetDefaultManagedAccount = onSetDefaultManagedAccount,
                        onLinkActivityCounterparty = onLinkActivityCounterparty,
                        onDeleteTransactionRule = onDeleteTransactionRule,
                        onReorderTransactionRule = onReorderTransactionRule,
                        onSetRecurringStatus = onSetRecurringStatus,
                        onCreateRecurring = onCreateRecurring,
                        onEditRecurring = onEditRecurring,
                        onEditRecurringPrice = onEditRecurringPrice.takeIf {
                            app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED
                        },
                        onEditRecurringDefinition = onEditRecurringDefinition.takeIf {
                            app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED
                        },
                        onCreateScheduled = onCreateScheduled,
                        onCompleteScheduled = onCompleteScheduled,
                        onCloseScheduled = onCloseScheduled,
                        onRecordLoanPayment = onRecordLoanPayment,
                        onManageLoanLiability = onManageLoanLiability,
                        onSaveLoanMetadata = onSaveLoanMetadata,
                        onConfirmLendingPlan = onConfirmLendingPlan,
                        onWriteOffLending = onWriteOffLending,
                        onSetLendingArchive = onSetLendingArchive,
                        onSaveSavingsGoal = onSaveSavingsGoal,
                        onDeleteSavingsGoal = onDeleteSavingsGoal,
                        planMutationInFlight = state.saving,
                        planMutationBlocked = state.issue != null,
                        insightsState = projection.insightsState,
                        onEditExpenseAnalysis = onEditExpenseAnalysis.takeIf {
                            app.myfinhub.android.core.data.EXPENSE_ANALYSIS_WRITES_ENABLED
                        },
                        diagnostics = diagnostics,
                        noticeHistory = noticeHistory,
                        onLogout = onLogout,
                    )
                }
                if (state.saving) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).statusBarsPadding(),
                    )
                }
                if (state.latestPendingChange != null || state.issue != null) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(horizontal = MyFinHubSpacing.md, vertical = MyFinHubSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
                    ) {
                        state.latestPendingChange?.let { latest ->
                            PendingChangesBanner(
                                changeCount = state.pendingChangeCount,
                                latest = latest,
                                onUndoLatest = onUndoPendingChange,
                            )
                        }
                        state.issue?.let { issue ->
                            FinanceSyncIssueBanner(
                                issue = issue,
                                onRetryMutation = onRetryMutation,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PendingChangesBanner(
    changeCount: Int,
    latest: PendingChangeUi,
    onUndoLatest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = MyFinHubDesignMetrics.cardElevation,
        shadowElevation = MyFinHubDesignMetrics.cardElevation,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MyFinHubSpacing.md, vertical = MyFinHubSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.micro)) {
                Text(
                    if (changeCount == 1) "1 αλλαγή σε αναμονή" else "$changeCount αλλαγές σε αναμονή",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "${latest.label} · ${latest.statusLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (latest.canUndo) {
                TextButton(onClick = onUndoLatest) { Text("Αναίρεση") }
            }
        }
    }
}

@Composable
private fun FinanceSyncIssueBanner(
    issue: FinanceSyncIssue,
    onRetryMutation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = when (issue.kind) {
        FinanceSyncIssueKind.REVISION_CONFLICT -> "Χρειάζεται νέος συγχρονισμός"
        FinanceSyncIssueKind.WAITING_FOR_NETWORK -> "Αναμονή σύνδεσης"
        FinanceSyncIssueKind.SAVE_FAILED -> "Εκκρεμεί ασφαλής συγχρονισμός"
    }
    val retryLabel = when (issue.kind) {
        FinanceSyncIssueKind.REVISION_CONFLICT -> "Φόρτωση και επανάληψη"
        FinanceSyncIssueKind.WAITING_FOR_NETWORK -> "Δοκιμή ξανά"
        FinanceSyncIssueKind.SAVE_FAILED -> "Επανάληψη με έλεγχο"
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = MyFinHubDesignMetrics.cardElevation,
        shadowElevation = MyFinHubDesignMetrics.cardElevation,
    ) {
        Column(
            modifier = Modifier.padding(MyFinHubSpacing.md),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                issue.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetryMutation) {
                Text(retryLabel)
            }
            Text(
                "Οι τοπικές αλλαγές παραμένουν ορατές ως εκκρεμείς μέχρι να επιβεβαιωθεί ο συγχρονισμός.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun environmentLabel(apiBaseUrl: String): String = when {
    apiBaseUrl.isBlank() -> "Μη ρυθμισμένο"
    apiBaseUrl.contains("localhost", ignoreCase = true) || apiBaseUrl.contains("127.0.0.1") -> "Τοπικό public client"
    else -> "Production public client"
}

private fun networkStatusLabel(status: NetworkStatus): String = when (status) {
    NetworkStatus.ONLINE -> "Συνδεδεμένο"
    NetworkStatus.OFFLINE -> "Χωρίς σύνδεση"
    NetworkStatus.UNKNOWN -> "Μη επιβεβαιωμένη σύνδεση"
}

private fun financeDiagnosticStatus(state: FinanceProductState): String = when (state) {
    FinanceProductState.Idle -> "Δεν έχει ξεκινήσει"
    FinanceProductState.Loading -> "Συγχρονισμός"
    FinanceProductState.AuthRejected -> "Απαιτεί νέα σύνδεση"
    is FinanceProductState.Failure -> "Μη διαθέσιμο"
    is FinanceProductState.Ready -> when {
        state.saving -> "Αποθήκευση"
        state.issue != null -> "Απαιτεί ανάκτηση"
        state.offline -> "Offline cache · ${state.pendingTransactionCount} εκκρεμείς"
        state.pendingTransactionCount > 0 -> "Συγχρονισμός · ${state.pendingTransactionCount} εκκρεμείς"
        else -> "Συγχρονισμένο"
    }
}

private fun authDiagnosticStatus(state: AuthShellUiState): String = when (state) {
    AuthShellUiState.Loading -> "Έλεγχος"
    is AuthShellUiState.Unconfigured -> "Μη ρυθμισμένο"
    is AuthShellUiState.Login -> "Απαιτεί σύνδεση"
    is AuthShellUiState.Mfa -> "Απαιτεί επαλήθευση λογαριασμού"
    is AuthShellUiState.PinEnrollment -> "Ρύθμιση τοπικού PIN"
    is AuthShellUiState.Locked -> "Η εφαρμογή είναι κλειδωμένη"
    is AuthShellUiState.NativeUnavailable -> "Απαιτείται ασφαλής πρόσβαση Android"
    is AuthShellUiState.Ready -> if (state.offline) {
        "Τοπικά διαθέσιμη · αναμονή επαλήθευσης σύνδεσης"
    } else {
        "Ενεργή και επαληθευμένη"
    }
}

@Composable
internal fun FinanceLoadingScreen(
    retryAvailable: Boolean,
    onRetry: () -> Unit,
    slowAfterMillis: Long = 8_000L,
    phase: FinanceStartupPhase = FinanceStartupPhase.ATTACH,
    onLogout: (() -> Unit)? = null,
) {
    var attempt by remember { mutableStateOf(0) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        slow = false
        delay(slowAfterMillis)
        slow = true
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(MyFinHubSpacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
            ) {
                CircularProgressIndicator()
                Text(
                    "Φόρτωση των οικονομικών δεδομένων…",
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                if (slow) {
                    Text(
                        "Η φόρτωση αργεί περισσότερο από το αναμενόμενο.",
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                    )
                    Text(phase.label, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
                    if (retryAvailable) {
                        Text(
                            "Μπορείς να επαναλάβεις την ανάγνωση χωρίς να διαγραφούν τα τοπικά δεδομένα.",
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        MyFinHubPrimaryAction(
                            label = "Δοκιμή ξανά",
                            onClick = {
                                slow = false
                                attempt += 1
                                onRetry()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            icon = null,
                        )
                    }
                    if (onLogout != null) TextButton(onClick = onLogout) { Text("Αποσύνδεση") }
                }
            }
        }
    }
}

@Composable
private fun FinanceFailureScreen(
    message: String,
    retryable: Boolean,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(MyFinHubSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
        ) {
            Text("Δεν ήταν δυνατή η φόρτωση", style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
            Text(message, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
            if (retryable) {
                MyFinHubPrimaryAction(
                    label = "Δοκιμή ξανά",
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                    icon = null,
                )
            }
            TextButton(onClick = onLogout) {
                Text("Αποσύνδεση")
            }
        }
    }
}

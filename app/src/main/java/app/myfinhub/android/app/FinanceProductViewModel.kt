package app.myfinhub.android.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.matchesSensitiveUiSession
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.data.UNSUPPORTED_CANONICAL_EVENT_MESSAGE
import app.myfinhub.android.core.data.LOAN_PAYMENT_READ_ONLY_MESSAGE
import app.myfinhub.android.core.data.AtomicSharedPurchaseMutation
import app.myfinhub.android.core.data.nextPendingReplayBatch
import app.myfinhub.android.core.data.pendingBatchReceiptMatches
import app.myfinhub.android.core.data.reviewedAtomicSaveRecipeOrNull
import app.myfinhub.android.core.data.AppendCanonicalEvent
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalFinanceMutation
import app.myfinhub.android.core.data.CreateCanonicalCard
import app.myfinhub.android.core.data.EditCanonicalCardProfile
import app.myfinhub.android.core.data.UpsertCanonicalCounterparty
import app.myfinhub.android.core.data.UpsertCanonicalManagedAccount
import app.myfinhub.android.core.data.DeleteCanonicalCustomCashAccount
import app.myfinhub.android.core.data.ReorderCanonicalCategoryTaxonomy
import app.myfinhub.android.core.data.AddCanonicalCategoryTaxonomy
import app.myfinhub.android.core.data.RenameCanonicalCategoryTaxonomy
import app.myfinhub.android.core.data.MoveCanonicalSubcategoryTaxonomy
import app.myfinhub.android.core.data.RetireCanonicalCategoryTaxonomy
import app.myfinhub.android.core.data.SetCanonicalCategoryIconColor
import app.myfinhub.android.core.data.SetCanonicalCategoryIconPreference
import app.myfinhub.android.core.data.CANONICAL_CATEGORY_ICON_PACKS
import app.myfinhub.android.core.data.canonicalNativeIconsForPack
import app.myfinhub.android.core.data.categoryRetirementBlockers
import app.myfinhub.android.core.data.canonicalCategoryTaxonomy
import app.myfinhub.android.core.data.customCashAccountCanBeDeleted
import app.myfinhub.android.core.data.SetCanonicalDefaultAccount
import app.myfinhub.android.feature.utilities.ManagedAccountEditRequest
import app.myfinhub.android.core.data.LinkCanonicalEventCounterparty
import app.myfinhub.android.core.data.canonicalCounterpartyKindForEvent
import app.myfinhub.android.feature.utilities.CanonicalCounterpartyEditRequest
import app.myfinhub.android.core.data.SetCanonicalCreditBillingSettings
import app.myfinhub.android.core.data.AddCanonicalCreditRateVersion
import app.myfinhub.android.feature.money.CreditBillingSettingsRequest
import app.myfinhub.android.feature.money.CreditRateVersionRequest
import app.myfinhub.android.feature.money.CardProfileEditRequest
import app.myfinhub.android.core.data.DeactivateCanonicalCard
import app.myfinhub.android.core.data.confirmedPendingCardSecretCleanupIds
import app.myfinhub.android.core.data.CompleteCanonicalCardSecretCleanup
import app.myfinhub.android.core.data.RestoreCanonicalCard
import app.myfinhub.android.core.data.DeleteCanonicalActivity
import app.myfinhub.android.core.data.EditCanonicalActivity
import app.myfinhub.android.core.data.CanonicalLinkedFeeGroup
import app.myfinhub.android.core.data.EncryptedFinanceLocalStore
import app.myfinhub.android.core.data.FinanceLocalRestoreException
import app.myfinhub.android.core.data.FinanceLocalSnapshot
import app.myfinhub.android.core.data.FinanceRepository
import app.myfinhub.android.core.data.FinanceSyncState
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.PendingMutationKind
import app.myfinhub.android.core.data.PendingMutationSyncState
import app.myfinhub.android.core.data.reconcileSatisfiedPendingMutations
import app.myfinhub.android.core.data.projectPendingMutationPrefix
import app.myfinhub.android.core.data.undoLatestNeverSentPendingMutation
import app.myfinhub.android.core.data.UpsertOverallBudget
import app.myfinhub.android.core.data.UpsertCategoryBudget
import app.myfinhub.android.core.data.UpsertCanonicalSubcategoryBudget
import app.myfinhub.android.core.data.DeleteCanonicalSubcategoryBudget
import app.myfinhub.android.core.data.webSubcategoryBudgetStableId
import app.myfinhub.android.core.data.webBudgetCategoryKey
import app.myfinhub.android.feature.plan.SubcategoryBudgetEditRequest
import app.myfinhub.android.core.data.DeleteCategoryBudget
import app.myfinhub.android.core.data.DeleteCanonicalOverallBudget
import app.myfinhub.android.core.data.SetCanonicalSavingsTargetRate
import app.myfinhub.android.core.data.SetCanonicalTransactionRuleEnabled
import app.myfinhub.android.core.data.UpsertCanonicalTransactionRule
import app.myfinhub.android.core.data.UpsertCanonicalLoanMetadata
import app.myfinhub.android.core.data.hasUniqueLoanMetadataPayer
import app.myfinhub.android.feature.money.LoanMetadataEditRequest
import app.myfinhub.android.core.data.DeleteCanonicalTransactionRule
import app.myfinhub.android.core.data.ReorderCanonicalTransactionRule
import app.myfinhub.android.core.data.obj
import app.myfinhub.android.feature.utilities.TransactionRuleEditRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import app.myfinhub.android.core.data.bool
import app.myfinhub.android.core.data.webCategoryBudgetStableId
import app.myfinhub.android.core.data.webOverallBudgetStableId
import app.myfinhub.android.core.data.settingsObject
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.CanonicalLendingPlanReview
import app.myfinhub.android.core.data.CanonicalLendingWriteOffReview
import app.myfinhub.android.core.data.ConfirmCanonicalLendingPlan
import app.myfinhub.android.core.data.CanonicalLendingArchiveReview
import app.myfinhub.android.core.data.SetCanonicalLendingArchive
import app.myfinhub.android.core.data.createLendingWriteOff
import app.myfinhub.android.core.data.string
import app.myfinhub.android.feature.plan.CategoryBudgetEditRequest
import kotlinx.serialization.json.JsonObject
import app.myfinhub.android.core.data.SetCanonicalRecurringStatus
import app.myfinhub.android.core.data.CreateCanonicalRecurring
import app.myfinhub.android.core.data.EditCanonicalRecurring
import app.myfinhub.android.core.data.canonicalRecurringEditSource
import app.myfinhub.android.core.data.CanonicalRecurringCreateDraft
import app.myfinhub.android.feature.plan.RecurringCreateRequest
import app.myfinhub.android.core.data.CompleteCanonicalScheduledTransaction
import app.myfinhub.android.core.data.CreateCanonicalScheduledTransaction
import app.myfinhub.android.core.data.CanonicalScheduledDraft
import app.myfinhub.android.feature.plan.ScheduledCreateRequest
import app.myfinhub.android.core.data.CloseCanonicalScheduledTransaction
import app.myfinhub.android.core.data.canonicalScheduled
import app.myfinhub.android.core.data.canonicalAccounts

import app.myfinhub.android.core.data.createCanonicalLoanPaymentMutation
import app.myfinhub.android.core.data.UpsertCanonicalSavingsGoal
import app.myfinhub.android.core.data.DeleteCanonicalSavingsGoal
import app.myfinhub.android.core.data.allCanonicalRecurringItems
import app.myfinhub.android.core.data.canonicalCards
import app.myfinhub.android.core.network.AndroidConnectivityObserver
import app.myfinhub.android.core.network.ApiFailureKind
import app.myfinhub.android.core.network.ApiResult
import app.myfinhub.android.core.network.FinancialProviderRecord
import app.myfinhub.android.core.network.RecurringServiceAssetRecord
import app.myfinhub.android.core.network.DeviceSessionRecord
import app.myfinhub.android.core.network.revocableDeviceSession
import app.myfinhub.android.core.network.NetworkClientFactory
import app.myfinhub.android.core.network.NetworkStatus
import app.myfinhub.android.core.network.OkHttpMyFinHubApi
import app.myfinhub.android.core.network.productionNativeAppLockAuthority
import app.myfinhub.android.core.ui.UserNotice
import app.myfinhub.android.core.ui.apiFailureMessage
import app.myfinhub.android.core.ui.offlineUserNotice
import app.myfinhub.android.core.ui.toUserNotice
import app.myfinhub.android.core.ui.unexpectedUserNotice
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.reduceActivity
import app.myfinhub.android.feature.activity.selectOverviewMonth
import app.myfinhub.android.feature.home.HomeAction
import app.myfinhub.android.feature.home.reduceHomeState
import app.myfinhub.android.feature.money.CardCreateRequest
import app.myfinhub.android.feature.plan.PlanAction
import app.myfinhub.android.feature.plan.reducePlan
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.reduceQuickEntry
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DeviceSessionsUiSnapshot(
    val loaded: Boolean = false,
    val devices: List<DeviceSessionRecord> = emptyList(),
    val revokingSessionId: String? = null,
    val renamingSessionId: String? = null,
)

sealed interface FinanceProductState {
    data object Idle : FinanceProductState
    data object Loading : FinanceProductState
    data class Ready(
        val projection: CanonicalProductProjection,
        val saving: Boolean = false,
        val issue: FinanceSyncIssue? = null,
        val offline: Boolean = false,
        val pendingTransactionCount: Int = 0,
        val pendingChangeCount: Int = 0,
        val latestPendingChange: PendingChangeUi? = null,
        val pendingReviewCount: Int = 0,
        /** Always reflects the durable queue, even when pending UI is intentionally hidden online. */
        val backupPendingChangeCount: Int = 0,
        val expenseCorrectionCompletion: Long = 0,
        /** Number of intents represented by this projection (not the durable queue size). */
        val appliedPendingCount: Int = 0,
    ) : FinanceProductState
    data class Failure(
        val message: String,
        val retryable: Boolean,
    ) : FinanceProductState
    data object AuthRejected : FinanceProductState
}

/**
 * UI banners may hide transient connected writes, but backup eligibility must
 * always account for every unresolved durable mutation exactly once.
 */
internal data class FinancePendingCounts(
    val visibleChangeCount: Int,
    val visibleReviewCount: Int,
    val blockingBackupCount: Int,
)

internal fun financePendingCounts(
    total: Int,
    needsReview: Int,
    exposePending: Boolean,
): FinancePendingCounts {
    require(total >= 0 && needsReview in 0..total)
    return FinancePendingCounts(
        visibleChangeCount = if (exposePending) total else 0,
        visibleReviewCount = if (exposePending) needsReview else 0,
        blockingBackupCount = total,
    )
}

/** Cached finance cannot be presented as freshly server-confirmed while disconnected
 * or during the first GET after reconnect. Only a successful accepted GET or write
 * can end this provisional presentation while online authority is still valid.
 */
internal fun financeSnapshotRequiresRevalidation(
    previousOffline: Boolean,
    networkStatus: NetworkStatus,
): Boolean = previousOffline || networkStatus != NetworkStatus.ONLINE

/** Only previously authenticated owner cache may survive non-auth server read failures. */
internal fun financeReadFailureMayUseCache(kind: ApiFailureKind): Boolean = when (kind) {
    ApiFailureKind.AUTH_REQUIRED, ApiFailureKind.MFA_REQUIRED, ApiFailureKind.FORBIDDEN,
    ApiFailureKind.APP_LOCK_REQUIRED,
    ApiFailureKind.BUILD_NOT_CONFIGURED,
    ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE -> false
    else -> true
}

enum class FinanceSyncIssueKind { REVISION_CONFLICT, SAVE_FAILED, WAITING_FOR_NETWORK }

data class FinanceSyncIssue(
    val kind: FinanceSyncIssueKind,
    val message: String,
)

data class PendingChangeUi(
    val label: String,
    val statusLabel: String,
    val canUndo: Boolean,
)

/**
 * Production finance controller with a server-canonical, offline-first read/write boundary.
 *
 * The encrypted device cache contains the last server-accepted canonical document plus a separate
 * ordered queue of stable canonical mutation intents. Every supported finance mutation can be
 * applied optimistically offline and survives process death. Reconnect always loads the newest
 * server revision first. Only intents known never to have been sent replay automatically; an intent
 * is persisted as NEEDS_REVIEW before crossing the write boundary so ambiguous failures are never
 * blindly retried.
 */
class FinanceProductViewModel(application: Application) : AndroidViewModel(application) {
    private val connectivityObserver = AndroidConnectivityObserver(application)
    val networkStatus: StateFlow<NetworkStatus> = connectivityObserver.status.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = connectivityObserver.current(),
    )

    private val providerAwareApi = OkHttpMyFinHubApi(
        configuration = AppConfiguration.fromBuildConfig(),
        client = NetworkClientFactory.create(),
        appLockAuthority = productionNativeAppLockAuthority,
    )
    private val repository = FinanceRepository(providerAwareApi)
    private val mutableDeviceSessions = MutableStateFlow(DeviceSessionsUiSnapshot())
    /** Sensitive per-session metadata is not cached to disk or included in finance revisions. */
    val deviceSessions: StateFlow<DeviceSessionsUiSnapshot> = mutableDeviceSessions.asStateFlow()
    private val mutableFinancialProviderCatalog = MutableStateFlow<List<FinancialProviderRecord>>(emptyList())
    private val mutableRecurringServiceAssets = MutableStateFlow<List<RecurringServiceAssetRecord>>(emptyList())
    private var recurringServiceAssetsLoaded = false
    /** Owner+AAL2 session-only service artwork metadata, never saved in FinanceData. */
    val recurringServiceAssets: StateFlow<List<RecurringServiceAssetRecord>> =
        mutableRecurringServiceAssets.asStateFlow()
    /** In-memory, per-auth-session read-only provider metadata. Never persisted as finance data. */
    val financialProviderCatalog: StateFlow<List<FinancialProviderRecord>> =
        mutableFinancialProviderCatalog.asStateFlow()
    private val localStore = EncryptedFinanceLocalStore(application)

    private val mutableLastSuccessfulSync = MutableStateFlow<String?>(null)
    val lastSuccessfulSync: StateFlow<String?> = mutableLastSuccessfulSync.asStateFlow()

    private val mutableState = MutableStateFlow<FinanceProductState>(FinanceProductState.Idle)
    val state: StateFlow<FinanceProductState> = mutableState.asStateFlow()

    private val mutableNotices = MutableSharedFlow<UserNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<UserNotice> = mutableNotices.asSharedFlow()

    /** Only confirmed *permanent* deletions may remove card vault secrets.
     * Ordinary reversible archives/restores must retain encrypted card details.
     */
    private var currentSession: AuthSession? = null
    private var lockedPresentation: LockedProductPresentation? = null
    private var automaticSyncAllowed = true
    // Observe authority changes even when Ready was already offline and its
    // StateFlow value would not change during auth revalidation failure.
    private val mutablePresentationOnlineAuthority = MutableStateFlow<Boolean?>(null)
    val presentationOnlineAuthority: StateFlow<Boolean?> =
        mutablePresentationOnlineAuthority.asStateFlow()
    private var lastServerDocument: CanonicalFinanceDocument? = null
    private var pendingMutations: List<PendingCanonicalMutationIntent> = emptyList()
    private var reloadWhenOnline = false
    /** A rejected canonical GET blocks remote money writes until a fresh validated GET. */
    private var serverReadBlocked = false
    private var mutationLaunchInFlight = false
    // Preparation has neither persisted an intent nor started a network write.
    private var mutationPreparationInFlight = false
    private var expenseCorrectionCompletion = 0L
    private var loadJob: Job? = null
    private var initialReadJob: Job? = null
    private val mutableStartupPhase = MutableStateFlow(FinanceStartupPhase.ATTACH)
    internal val startupPhase: StateFlow<FinanceStartupPhase> = mutableStartupPhase.asStateFlow()
    private val mutableInitialReadRetryAvailable = MutableStateFlow(false)
    val initialReadRetryAvailable: StateFlow<Boolean> = mutableInitialReadRetryAvailable.asStateFlow()
    private var mutationJob: Job? = null
    private var providerCatalogJob: Job? = null
    private var recurringServiceAssetsJob: Job? = null
    private var deviceSessionsJob: Job? = null
    private var deviceRevokeJob: Job? = null
    /** Invalidates late metadata/device callbacks across offline and bearer ABA transitions. */
    private var serverMetadataAuthorityEpoch = 0L

    /** Check both the bearer identity and whether this attachment is online-validated. */
    fun matchesSensitivePresentationSession(
        session: AuthSession,
        allowAutomaticSync: Boolean = true,
    ): Boolean = productionNativeAppLockAuthority.canPresent(session) && financePresentationMatchesAuthority(
        currentSession, session, automaticSyncAllowed, allowAutomaticSync,
    )

    init {
        viewModelScope.launch {
            networkStatus.drop(1).collect { status ->
                if (status != NetworkStatus.ONLINE) {
                    if (currentSession != null && automaticSyncAllowed) {
                        // Connectivity loss makes the last accepted snapshot a cache,
                        // not a fresh server read. Keep in-flight money writes blocked
                        // by their existing saving state and require a verified GET.
                        reloadWhenOnline = true
                        val existing = mutableState.value as? FinanceProductState.Ready
                        if (existing != null && !existing.offline) {
                            mutableState.value = readyForProjection(
                                projection = existing.projection,
                                saving = existing.saving,
                                offline = true,
                                issue = existing.issue,
                                appliedPendingCount = existing.appliedPendingCount.coerceAtMost(pendingMutations.size),
                            )
                        }
                    }
                    return@collect
                }
                if (!automaticSyncAllowed || currentSession == null) return@collect
                val ready = mutableState.value as? FinanceProductState.Ready
                if (mutableFinancialProviderCatalog.value.isEmpty()) {
                    currentSession?.let(::refreshFinancialProviderCatalog)
                }
                if (!recurringServiceAssetsLoaded)
                    currentSession?.let(::refreshRecurringServiceAssets)
                if (!mutableDeviceSessions.value.loaded) currentSession?.let(::refreshDeviceSessions)
                if (reloadWhenOnline || ready?.offline == true || pendingMutations.any { it.syncState == PendingMutationSyncState.NEVER_SENT }) {
                    loadFresh(preserveUi = true)
                }
            }
        }
    }

    fun attachSession(session: AuthSession, allowAutomaticSync: Boolean = true) {
        lockedPresentation = lockedPresentation?.forOwner(session.userId)
        val previous = currentSession
        val onlineAuthorityRevoked = financeValidatedOnlineAuthorityRevoked(
            previous, session, automaticSyncAllowed, allowAutomaticSync,
        )
        val metadataAuthorityChanged = financeServerMetadataAuthorityChanged(
            previous, session, automaticSyncAllowed, allowAutomaticSync,
        )
        // A refreshed bearer for the SAME owner is still a new authorization
        // boundary. An old in-flight GET/POST must never satisfy or block the
        // new token's load. Stable queued writes are already stored locally;
        // an interrupted network write remains NEEDS_REVIEW until reconciled.
        if (financeSessionAuthorizationChanged(previous, session)) {
            cancelOperations()
            repository.clear()
            reloadWhenOnline = true
            // Revoke the previous bearer/AAL presentation synchronously, even
            // for the same owner: attachment advances currentSession before
            // asynchronous cache/server loading replaces the old UI state.
            mutableState.value = financePresentationAfterAuthorizationChange(
                previous, session, mutableState.value,
            )
            mutableLastSuccessfulSync.value = null
        }
        if (previous != null && previous.userId != session.userId) {
            lastServerDocument = null
            pendingMutations = emptyList()
            serverReadBlocked = false
            repository.clear()
        }
        if (metadataAuthorityChanged && !financeSessionAuthorizationChanged(previous, session)) {
            // A failed server revalidation can revoke an online session without
            // changing the bearer or connectivity. Drop stale device/metadata
            // snapshots and abort a pending device revoke (never auto-replay it).
            invalidateServerScopedMetadata()
        }
        currentSession = session
        automaticSyncAllowed = allowAutomaticSync
        mutablePresentationOnlineAuthority.value = allowAutomaticSync
        if (onlineAuthorityRevoked) {
            // Auth revalidation can fail without Android losing connectivity.
            // Revoke the old online provenance even for the SAME bearer/AAL.
            reloadWhenOnline = true
            val existing = mutableState.value as? FinanceProductState.Ready
            if (existing != null && !existing.offline) {
                mutableState.value = readyForProjection(
                    projection = existing.projection,
                    saving = existing.saving,
                    offline = true,
                    issue = existing.issue,
                    appliedPendingCount = existing.appliedPendingCount.coerceAtMost(pendingMutations.size),
                )
            }
        }
        if (previous?.userId != session.userId || previous.accessToken != session.accessToken ||
            mutableFinancialProviderCatalog.value.isEmpty()) {
            refreshFinancialProviderCatalog(session)
        }
        if (previous?.userId != session.userId || previous.accessToken != session.accessToken ||
            !recurringServiceAssetsLoaded) refreshRecurringServiceAssets(session)
        if (previous?.userId != session.userId || previous.accessToken != session.accessToken ||
            !mutableDeviceSessions.value.loaded) refreshDeviceSessions(session)

        val ready = mutableState.value as? FinanceProductState.Ready
        if (previous?.userId == session.userId && ready != null) {
            if (hasOnlineSession() && (ready.offline || reloadWhenOnline || pendingMutations.isNotEmpty())) {
                loadFresh(preserveUi = true)
            }
            return
        }
        loadFresh(preserveUi = false)
    }

    /** Local/shared lock revokes the same authority as clear(), but keeps unsaved owner UI inputs. */
    internal fun suspendForLock(owner: String) {
        lockedPresentation = lockedPresentation?.forOwner(owner)
        val ready = mutableState.value as? FinanceProductState.Ready
        if (currentSession?.userId == owner && ready != null) {
            lockedPresentation = LockedProductPresentation.capture(
                owner, ready.projection,
                writeInFlight = (mutationLaunchInFlight || mutationJob?.isActive == true) &&
                    !mutationPreparationInFlight,
            )
        }
        clearController()
    }

    /** Definitive session exit discards even the volatile presentation continuation. */
    fun clear() {
        lockedPresentation = null
        clearController()
    }

    /** The encrypted cache survives lock/relaunch by design. */
    private fun clearController() {
        cancelOperations()
        currentSession = null
        automaticSyncAllowed = true
        mutablePresentationOnlineAuthority.value = null
        lastServerDocument = null
        pendingMutations = emptyList()
        reloadWhenOnline = false
        serverReadBlocked = false
        mutableLastSuccessfulSync.value = null
        repository.clear()
        mutableState.value = FinanceProductState.Idle
    }

    fun retryLoad() {
        val session = currentSession ?: return
        if (!productionNativeAppLockAuthority.canPresent(session) || mutationJob?.isActive == true) return
        val active = loadJob
        if (active?.isActive == true) {
            // Only interrupt the initial read, never cache restoration, persistence,
            // reconciliation or an in-flight replay/write. The epoch fences late GETs.
            if (initialReadJob !== active || mutableState.value != FinanceProductState.Loading) return
            initialReadJob = null
            mutableInitialReadRetryAvailable.value = false
            active.cancel()
            repository.clear()
            loadJob = null
        }
        loadFresh(preserveUi = false)
    }

    /** Explicit recovery for ambiguous queued work. A fresh server load always happens first. */
    fun retryPendingMutation() {
        if (currentSession?.let(productionNativeAppLockAuthority::canPresent) != true) return
        if (!canUseServer()) {
            if (serverReadBlocked && hasOnlineSession()) {
                // Explicit retry revalidates the canonical snapshot before considering a write.
                loadFresh(preserveUi = true, includeNeedsReview = true)
            } else {
                mutableNotices.tryEmit(offlineUserNotice("Συγχρονισμός εκκρεμών αλλαγών"))
            }
            return
        }
        if (pendingMutations.isEmpty()) {
            loadFresh(preserveUi = true)
            return
        }
        loadFresh(preserveUi = true, includeNeedsReview = true)
    }

    fun discardPendingAndReload() {
        // Do not silently discard durable offline work. This route now means "reload/reconcile".
        reloadWhenOnline = false
        loadFresh(preserveUi = false)
    }

    fun undoLatestPendingMutation() {
        if (currentSession?.let(productionNativeAppLockAuthority::canPresent) != true) return
        if (canUseServer()) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Η αναίρεση εκκρεμούς αλλαγής είναι διαθέσιμη μόνο για αλλαγές που αποθηκεύτηκαν offline.",
                    details = "Ενέργεια: Αναίρεση αλλαγής\nΚατηγορία: OFFLINE_ONLY_UNDO\nΟι online αλλαγές αποστέλλονται άμεσα στον server.",
                    diagnosticCode = "MFH-OFFLINE-UNDO-ONLY",
                ),
            )
            return
        }
        val latest = pendingMutations.lastOrNull() ?: return
        if (latest.syncState != PendingMutationSyncState.NEVER_SENT) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Η τελευταία αλλαγή έχει ήδη περάσει στο στάδιο επιβεβαίωσης.",
                    details = "Ενέργεια: Αναίρεση αλλαγής\nΚατηγορία: RECONCILIATION_REQUIRED\nΘα φορτωθεί πρώτα η τρέχουσα κατάσταση του server.",
                    diagnosticCode = "MFH-OFFLINE-UNDO-RECONCILE",
                ),
            )
            return
        }
        if (loadJob?.isActive == true || mutationJob?.isActive == true) return

        val session = currentSession ?: return
        val document = lastServerDocument ?: return
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || mutationLaunchInFlight) return
        val originalQueue = pendingMutations
        val queue = undoLatestNeverSentPendingMutation(originalQueue)
        mutationLaunchInFlight = true
        mutationJob = viewModelScope.launch {
            try {
                mutableState.value = ready.copy(saving = true)
                val encrypted = try {
                    prepareMutationLocalSnapshot(session, document, queue)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failUnconfirmedLocalSnapshot(session)
                    return@launch
                }
                if (!matchesSensitiveUiSession(currentSession, session) ||
                    !productionNativeAppLockAuthority.canPresent(session) ||
                    lastServerDocument !== document || pendingMutations !== originalQueue) return@launch
                if (!commitPreparedMutationStage(session, queue, encrypted)) return@launch
                renderLocalState(
                    previous = ready.projection,
                    offline = !canUseServer(),
                    issue = reviewIssueOrNull(),
                )
                mutableNotices.emit(
                    UserNotice(
                        message = "Η τελευταία εκκρεμής αλλαγή αναιρέθηκε.",
                        details = "Ενέργεια: Αναίρεση αλλαγής\nΚατηγορία: LOCAL_PENDING_UNDONE",
                        diagnosticCode = "MFH-OFFLINE-PENDING-UNDONE",
                    ),
                )
            } finally {
                if (matchesSensitiveUiSession(currentSession, session)) mutationLaunchInFlight = false
            }
        }
    }

    fun onHomeAction(action: HomeAction) {
        updateReady { ready ->
            ready.copy(projection = ready.projection.copy(homeState = reduceHomeState(ready.projection.homeState, action)))
        }
    }

    /**
     * Guard the durable canonical mutation boundary, not just the Compose row
     * or preview reducer. Duplicated import IDs can otherwise edit/delete more
     * than one original history entry through a deep link or stale back stack.
     */
    private fun canMutateActivity(ready: FinanceProductState.Ready, id: String): Boolean {
        val activity = ready.projection.activityState
        if (activity.uniqueItem(id)?.isUnsupportedCanonicalEvent == true) {
            mutableNotices.tryEmit(UserNotice(
                message = if (activity.uniqueItem(id)?.canonicalKind == "loan_payment")
                    LOAN_PAYMENT_READ_ONLY_MESSAGE else UNSUPPORTED_CANONICAL_EVENT_MESSAGE,
                details = "Απαιτείται συμβατή έκδοση της εφαρμογής.",
                diagnosticCode = "MFH-APP-UNSUPPORTED-EVENT-READ-ONLY",
            ))
            return false
        }
        if (activity.uniqueItem(id)?.isCanonicalCreditHistory == true) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η πιστωτική κίνηση είναι διαθέσιμη μόνο στο ιστορικό της κάρτας.",
                details = "Η γενική επεξεργασία ή διαγραφή δεν υποστηρίζεται.",
                diagnosticCode = "MFH-APP-CREDIT-HISTORY-READ-ONLY",
            ))
            return false
        }
        if (activity.uniqueItem(id)?.recurringCycleProtected == true) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η πληρωμή χρειάζεται τον ειδικό επεξεργαστή κύκλου παγίου.",
                details = "Η γενική επεξεργασία δεν επιτρέπεται.",
                diagnosticCode = "MFH-APP-RECURRING-CYCLE-READ-ONLY",
            ))
            return false
        }
        if (activity.uniqueItem(id)?.sharedPurchaseReadOnly == true) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η ομαδοποιημένη πληρωμή είναι μόνο για προβολή σε αυτή την έκδοση.",
                details = "Χρειάζεται ενιαία επεξεργασία της ομάδας.",
                diagnosticCode = "MFH-APP-SHARED-PURCHASE-READ-ONLY",
            ))
            return false
        }
        if (activity.isUniqueMutationTarget(id) &&
            activity.uniqueItem(id)?.linkedFeeInvalid != true) return true
        mutableNotices.tryEmit(
            UserNotice(
                message = "Η κίνηση δεν μπορεί να τροποποιηθεί με ασφάλεια.",
                details = "Το αναγνωριστικό δεν αντιστοιχεί σε ακριβώς μία διαθέσιμη κίνηση.",
                diagnosticCode = "MFH-APP-AMBIGUOUS-ACTIVITY-ID",
            ),
        )
        return false
    }

    fun onActivityAction(action: ActivityAction) {
        when (action) {
            is ActivityAction.SaveEdit -> {
                val ready = mutableState.value as? FinanceProductState.Ready ?: return
                if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
                if (!canMutateActivity(ready, action.id)) return
                applyMutation(
                    EditCanonicalActivity(
                        transactionId = action.id,
                        note = action.note,
                        category = action.category,
                        nowIso = Instant.now().toString(),
                        date = action.date,
                        subcategory = action.subcategory,
                        legacyType = action.legacy?.type,
                        legacyAmount = action.legacy?.amount,
                        legacyAccountId = action.legacy?.accountId,
                        legacyFromAccountId = action.legacy?.fromAccountId,
                        legacyToAccountId = action.legacy?.toAccountId,
                        expenseCorrection = action.expenseCorrection,
                        expectedLinkedFee = action.expectedLinkedFee,
                        eventCorrection = action.eventCorrection,
                        linkedFeeCorrection = action.linkedFeeCorrection,
                    ),
                )
            }
            is ActivityAction.Delete -> deleteTransaction(action.id, action.expectedLinkedFee)
            is ActivityAction.ManageSharedPurchase -> manageSharedPurchase(action)
            is ActivityAction.ManageRecurringCycle -> manageRecurringCycle(action)
            is ActivityAction.NavigateOverviewMonth -> {
                if (action.delta !in setOf(-1, 1)) return
                updateReady { ready ->
                    val state = ready.projection.activityState
                    if (state.isAnalyticsScope) return@updateReady ready
                    val target = runCatching {
                        YearMonth.parse(state.monthOverview?.month ?: "")
                            .plusMonths(action.delta.toLong())
                    }.getOrNull() ?: return@updateReady ready
                    val overview = projectCanonicalActivityMonthOverview(ready.projection.document, target)
                    ready.copy(projection = ready.projection.copy(
                        activityState = state.selectOverviewMonth(overview),
                    ))
                }
            }
            else -> updateReady { ready ->
                ready.copy(projection = ready.projection.copy(activityState = reduceActivity(ready.projection.activityState, action)))
            }
        }
    }

    private fun manageSharedPurchase(action: ActivityAction.ManageSharedPurchase) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (!app.myfinhub.android.core.data.SHARED_PURCHASE_WRITES_ENABLED) {
            mutableNotices.tryEmit(UserNotice(
                message = app.myfinhub.android.core.data.SHARED_PURCHASE_DEPLOYMENT_PENDING,
                details = "Η κοινή παραγωγική σύμβαση δεν έχει επιβεβαιωθεί.",
                diagnosticCode = "MFH-APP-SHARED-PURCHASE-DEPLOYMENT",
            ))
            return
        }
        // Never allow an alias, stale review, ambiguous ID or pending row to
        // submit a mutation. The recipe also revalidates the fresh raw closure.
        val item = ready.projection.activityState.uniqueItem(action.targetId)
        if (item == null || item.pendingSync || item.sharedPurchaseReview == null ||
            !app.myfinhub.android.core.data.sameExpenseSnapshot(item.sharedPurchaseReview, action.expectedReview)) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η ομάδα έχει αλλάξει. Άνοιξε ξανά την κίνηση για έλεγχο.",
                details = "Η αναθεωρημένη ομάδα δεν είναι πλέον η ίδια.",
                diagnosticCode = "MFH-APP-SHARED-PURCHASE-STALE",
            ))
            return
        }
        val mutation = runCatching {
            createSharedPurchaseActivityMutation(ready.projection.document, action,
                "evt-android-${UUID.randomUUID()}",Instant.now().toString())
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Η αλλαγή της ομάδας δεν μπορεί να εφαρμοστεί με ασφάλεια.",
                details = "Έλεγξε τα ποσά, τις συνδέσεις και τις ημερομηνίες.",
                diagnosticCode = "MFH-APP-SHARED-PURCHASE-INVALID",
            ))
            return
        }
        applyMutation(mutation)
    }

    private fun manageRecurringCycle(action: ActivityAction.ManageRecurringCycle) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (!app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED) {
            mutableNotices.tryEmit(UserNotice(
                message = app.myfinhub.android.core.data.RECURRING_CYCLE_DEPLOYMENT_PENDING,
                details = "Η κοινή παραγωγική σύμβαση δεν έχει επιβεβαιωθεί.",
                diagnosticCode = "MFH-APP-RECURRING-CYCLE-DEPLOYMENT",
            ))
            return
        }
        val item = ready.projection.activityState.uniqueItem(action.targetId)
        if (item == null || item.pendingSync || item.recurringCycleReview == null ||
            !app.myfinhub.android.core.data.sameExpenseSnapshot(item.recurringCycleReview,action.expectedReview)) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η πληρωμή άλλαξε. Άνοιξε ξανά την κίνηση για έλεγχο.",
                details = "Η επιβεβαίωση δεν αντιστοιχεί στην τρέχουσα πληρωμή.",
                diagnosticCode = "MFH-APP-RECURRING-CYCLE-STALE",
            ))
            return
        }
        val mutation = runCatching {
            createRecurringCycleActivityMutation(ready.projection.document,action,Instant.now().toString())
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Η αλλαγή της πληρωμής δεν μπορεί να εφαρμοστεί με ασφάλεια.",
                details = "Έλεγξε τον κύκλο, τον λογαριασμό, την ημερομηνία και το ποσό.",
                diagnosticCode = "MFH-APP-RECURRING-CYCLE-INVALID",
            ))
            return
        }
        applyMutation(mutation)
    }

    private fun deleteTransaction(transactionId: String, expectedLinkedFee: CanonicalLinkedFeeGroup?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val id = transactionId.trim()
        if (!canMutateActivity(ready, id)) return
        applyMutation(DeleteCanonicalActivity(id, Instant.now().toString(), expectedLinkedFee))
    }

    /** Future purchase cycle configuration: already stored statement IDs are immutable. */
    fun saveCreditBillingSettings(request: CreditBillingSettingsRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (request.closingDay !in 1..31 || request.dueDay !in 1..31 ||
            request.boundaryRule !in setOf("next-cycle", "include-closing-day")) return
        val original = ready.projection.document.state.array("cards")
            .mapNotNull { it as? JsonObject }
            .filter { it.string("id") == request.cardId }
            .singleOrNull() ?: return
        if (original.string("kind") != "credit" || original.bool("active") == false) return
        if (original.number("statementClosingDay") == request.closingDay.toDouble() &&
            original.number("statementDueDay") == request.dueDay.toDouble() &&
            original.string("statementBoundaryRule") == request.boundaryRule) return
        applyMutation(SetCanonicalCreditBillingSettings(
            cardId = request.cardId,
            closingDay = request.closingDay,
            dueDay = request.dueDay,
            boundaryRule = request.boundaryRule,
            expected = original,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Record only a dated bank-disclosed nominal rate; no modeled interest becomes a transaction. */
    fun addCreditRateVersion(request: CreditRateVersionRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val effective = runCatching { LocalDate.parse(request.effectiveFrom) }.getOrNull()
            ?: return
        val earliest = LocalDate.now()
        val scaled = request.annualPercent * 10_000.0
        if (effective.isBefore(earliest) || !request.annualPercent.isFinite() ||
            request.annualPercent !in 0.0..100.0 ||
            kotlin.math.abs(kotlin.math.round(scaled) - scaled) >= 0.00001) return
        val original = ready.projection.document.state.array("cards")
            .mapNotNull { it as? JsonObject }
            .filter { it.string("id") == request.cardId }
            .singleOrNull() ?: return
        if (original.string("kind") != "credit" || original.bool("active") == false) return
        if (original.array("creditRateHistory")
            .filterIsInstance<JsonObject>()
            .any { it.string("effectiveFrom") == request.effectiveFrom }) return
        applyMutation(AddCanonicalCreditRateVersion(
            cardId = request.cardId,
            annualPercent = request.annualPercent,
            effectiveFrom = request.effectiveFrom,
            earliestAllowedDate = earliest.toString(),
            expected = original,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Canonical card-profile editing. Does not modify the encrypted secret vault. */
    fun saveCardProfile(request: CardProfileEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val rows = ready.projection.document.state.array("cards")
            .mapNotNull { it as? JsonObject }
            .filter { it.string("id") == request.cardId }
        val expected = rows.singleOrNull() ?: return
        if (expected.bool("active") == false) return
        if (request.nickname.trim().isEmpty() ||
            request.nickname.trim().length > 500 || request.bankId.isBlank() ||
            request.bankId.length > 100 ||
            request.network !in setOf("visa", "mastercard", "other") ||
            request.formFactor !in setOf("physical", "virtual")) return
        val kind = expected.string("kind")
        if (kind !in setOf("debit", "prepaid", "credit")) return
        if (request.creditLimit != null &&
            (kind != "credit" || !request.creditLimit.isFinite() ||
                request.creditLimit <= 0.0)) return
        // Keep source-row and kind identity; only the permitted profile fields change.
        applyMutation(EditCanonicalCardProfile(
            cardId = request.cardId,
            bankId = request.bankId,
            nickname = request.nickname,
            network = request.network,
            formFactor = request.formFactor,
            creditLimit = request.creditLimit,
            expected = expected,
            nowIso = Instant.now().toString(),
        ))
    }

    fun createCard(request: CardCreateRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (ready.projection.document.canonicalCards().any { it.id == request.cardId }) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Η κάρτα δεν μπόρεσε να προστεθεί με ασφάλεια.",
                    details = "Ενέργεια: Προσθήκη κάρτας\nΚατηγορία: DUPLICATE_CARD_ID",
                    diagnosticCode = "MFH-APP-DUPLICATE-CARD-ID",
                ),
            )
            return
        }
        applyMutation(
            CreateCanonicalCard(
                cardId = request.cardId,
                bankId = request.bankId,
                nickname = request.nickname,
                kind = request.kind,
                network = request.network,
                formFactor = request.formFactor,
                last4 = request.last4,
                creditLimit = request.creditLimit,
                nowIso = Instant.now().toString(),
            ),
        )
    }

    /**
     * Only server-accepted profiles with a durable pending secret-deletion marker may trigger
     * vault cleanup. Never infer cleanup from an optimistic offline finance projection.
     */
    fun serverConfirmedPendingSecretCleanupIds(): List<String> {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return emptyList()
        if (!canUseServer() || currentSession?.assuranceLevel != AssuranceLevel.AAL2 ||
            ready.saving || ready.offline || ready.issue != null ||
            mutationLaunchInFlight || pendingMutations.isNotEmpty()
        ) return emptyList()
        val server = lastServerDocument ?: return emptyList()
        return confirmedPendingCardSecretCleanupIds(server)
    }

    /** Called ONLY once both owner+AAL2 server and legacy local vault deletion succeeded. */
    fun acknowledgeCompletedCardSecretCleanup(cardId: String) {
        val normalized = cardId.trim()
        if (normalized !in serverConfirmedPendingSecretCleanupIds()) return
        applyMutation(CompleteCanonicalCardSecretCleanup(normalized, Instant.now().toString()))
    }

    fun deleteCard(cardId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val normalizedCardId = cardId.trim()
        if (normalizedCardId.isBlank() || ready.projection.document.canonicalCards().none { it.id == normalizedCardId && it.active }) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Η κάρτα δεν είναι πλέον διαθέσιμη για αρχειοθέτηση.",
                    details = "Ενέργεια: Αρχειοθέτηση κάρτας\nΚατηγορία: INVALID_CARD_STATE",
                    diagnosticCode = "MFH-APP-INVALID_CARD_STATE",
                ),
            )
            return
        }
        applyMutation(
            DeactivateCanonicalCard(
                cardId = normalizedCardId,
                nowIso = Instant.now().toString(),
            ),
        )
    }

    fun restoreCard(cardId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val normalized = cardId.trim()
        if (normalized.isBlank() ||
            ready.projection.document.canonicalCards().none { it.id == normalized && !it.active }
        ) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η αρχειοθετημένη κάρτα δεν είναι πλέον διαθέσιμη.",
                details = "Ενέργεια: Επαναφορά κάρτας\\nΚατηγορία: INVALID_CARD_STATE",
                diagnosticCode = "MFH-APP-INVALID_CARD_STATE",
            ))
            return
        }
        applyMutation(RestoreCanonicalCard(cardId = normalized, nowIso = Instant.now().toString()))
    }

    internal fun confirmedBankSmsEvents(owner: String): Set<String> =
        if (currentSession?.userId == owner) lastServerDocument?.financeEvents()?.map { it.id }?.toSet().orEmpty()
        else emptySet()

    fun onQuickEntryAction(action: QuickEntryAction) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        // A sync issue blocks finance writes, not safe local edits to the draft.
        // Otherwise editable fields silently ignore input while Save still looks actionable.
        if (ready.saving || mutationLaunchInFlight) return
        if (action != QuickEntryAction.Save) {
            mutableState.value = ready.copy(
                projection = ready.projection.copy(
                    quickEntryState = reduceQuickEntryWithCanonicalStatements(
                        document = ready.projection.document,
                        state = ready.projection.quickEntryState,
                        action = action,
                        today = LocalDate.now(),
                    ),
                ),
            )
            return
        }

        if (ready.issue != null || loadJob?.isActive == true) return

        // A valid preview is still an unsaved draft, including a prefilled draft that
        // was not manually edited. Do not trigger the local-success navigation fallback.
        val preview = reduceQuickEntry(ready.projection.quickEntryState, QuickEntryAction.Save).let {
            if (it.validationMessage == null) it.copy(dirty = true) else it
        }
        mutableState.value = ready.copy(projection = ready.projection.copy(quickEntryState = preview))
        if (preview.validationMessage != null) return

        val inboxId = preview.bankSmsInboxId
        // A pending SMS has one stable random event ID. Never append it twice, including
        // after a process restart or an offline enqueue awaiting server confirmation.
        val eventId = inboxId?.let { "evt-android-$it" } ?: "evt-android-${UUID.randomUUID()}"
        if (inboxId != null && ready.projection.document.financeEvents().any { it.id == eventId }) {
            setQuickEntryError("Η τραπεζική κίνηση έχει ήδη καταχωριστεί ή περιμένει συγχρονισμό.")
            return
        }
        val now = Instant.now().toString()
        val mutation = runCatching {
            createQuickEntryCanonicalMutation(
                document = ready.projection.document,
                state = preview,
                eventId = eventId,
                nowIso = now,
            )
        }.getOrElse {
            setQuickEntryError("Η κίνηση δεν είναι έγκυρη.")
            mutableNotices.tryEmit(
                unexpectedUserNotice(
                    operation = "Δημιουργία κίνησης",
                    throwable = it,
                    message = "Η κίνηση δεν μπόρεσε να προετοιμαστεί.",
                ),
            )
            return
        }
        applyMutation(mutation)
    }

    /** Mutates the canonical recurring record through the guarded/offline replay pipeline. */
    /** Savings goals are server-authoritative metadata, never a transfer of funds. */
    fun saveSavingsGoal(goalId: String?, name: String, amountText: String, deadline: String?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val amount = amountText.replace(',', '.').toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 } ?: return
        if (name.trim().isBlank() || name.length > 500) return
        val previous = ready.projection.moneyState.savingsGoalItems.firstOrNull { it.id == goalId }
        if (goalId != null && previous == null) return
        val asOf = LocalDate.now()
        val date = deadline?.trim()?.takeIf(String::isNotEmpty)
        if (date != null) {
            val parsed = runCatching { LocalDate.parse(date) }.getOrNull() ?: return
            if (parsed.isBefore(asOf) && previous?.targetDate != date) return
        }
        applyMutation(UpsertCanonicalSavingsGoal(
            goalId = goalId ?: "goal-android-${UUID.randomUUID()}",
            name = name.trim(),
            targetAmount = amount,
            targetDate = date,
            asOf = asOf.toString(),
            nowIso = Instant.now().toString(),
        ))
    }

    fun deleteSavingsGoal(goalId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (ready.projection.moneyState.savingsGoalItems.none { it.id == goalId }) return
        applyMutation(DeleteCanonicalSavingsGoal(goalId, Instant.now().toString()))
    }

    /**
     * Ordinary-loan metadata only: never creates a payment, funding event,
     * transfer or silently rewrites historical installment totals.
     */
    fun saveLoanMetadata(request: LoanMetadataEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val document = ready.projection.document
        if (request.name.trim().isEmpty() || request.name.length > 500 ||
            request.kind !in setOf("loan", "installment") ||
            request.installments !in 1..1200 ||
            !request.total.isFinite() || request.total <= 0.0 ||
            !request.installment.isFinite() || request.installment <= 0.0 ||
            !document.hasUniqueLoanMetadataPayer(request.defaultAccountId)) return
        if (Regex("\\bHELP\\b|ΒΟΗΘΕΙΑ", RegexOption.IGNORE_CASE)
                .containsMatchIn(request.name + " " + request.provider)) return
        fun validMoney(value: Double): Boolean {
            val scaled = value * 100.0
            return scaled.isFinite() && kotlin.math.abs(kotlin.math.round(scaled) -
                scaled) < 0.00001
        }
        if (!validMoney(request.total) || !validMoney(request.installment) ||
            (request.firstExpectedDate.isNotBlank() &&
                runCatching { LocalDate.parse(request.firstExpectedDate) }.isFailure)) return

        val taxonomy = ready.projection.planState.budgetCategories
        val seeded = document.seed.array("loans").filterIsInstance<JsonObject>()
        val custom = document.state.array("customLoans").filterIsInstance<JsonObject>()
        val id = request.id ?: "loan-android-${UUID.randomUUID()}"
        if (id.isBlank()) return
        val seedMatches = seeded.filter { it.string("id") == id }
        val customMatches = custom.filter { it.string("id") == id }
        if (seedMatches.size + customMatches.size > 1) return
        val source = if (seedMatches.isNotEmpty()) "seed" else "custom"
        val existing = when (source) {
            "seed" -> {
                (document.state.obj("loanOverrides")[id] as? JsonObject)
                    ?: seedMatches.singleOrNull()
            }
            else -> customMatches.singleOrNull()
        }
        if (request.id != null && existing == null) return
        if (request.id == null && existing != null) return
        if (existing != null) {
            if (existing.string("kind") != request.kind ||
                existing.string("source") == "self-loan") return
        }
        val expectedCategory = existing?.string("expenseCategory")
        if (request.expenseCategory.isBlank() ||
            (taxonomy.isNotEmpty() && request.expenseCategory !in taxonomy &&
                request.expenseCategory != expectedCategory)) return

        val now = Instant.now().toString()
        val metadata = mapOf(
            "id" to JsonPrimitive(id),
            "name" to JsonPrimitive(request.name.trim()),
            "provider" to JsonPrimitive(request.provider.trim()),
            "kind" to JsonPrimitive(request.kind),
            "total" to JsonPrimitive(request.total),
            "installment" to JsonPrimitive(request.installment),
            "installments" to JsonPrimitive(request.installments),
            "firstExpectedDate" to JsonPrimitive(request.firstExpectedDate),
            "defaultAccountId" to JsonPrimitive(request.defaultAccountId),
            "expenseCategory" to JsonPrimitive(request.expenseCategory),
            "updatedAt" to JsonPrimitive(now),
        )
        val row = if (existing != null) {
            JsonObject(existing + metadata)
        } else {
            JsonObject(mapOf(
                "source" to JsonPrimitive("user"),
                "paidCount" to JsonPrimitive(0),
                "forgivenAmount" to JsonPrimitive(0),
                "accountingMode" to JsonPrimitive("expense-per-installment"),
                "day" to JsonPrimitive(""),
                "schedule" to JsonArray(emptyList()),
                "longTermRecurring" to JsonPrimitive(
                    request.kind == "loan" && request.longTermRecurring
                ),
                "createdAt" to JsonPrimitive(now),
            ) + metadata)
        }
        applyMutation(UpsertCanonicalLoanMetadata(
            source = source,
            loan = row,
            expected = existing,
            nowIso = now,
        ))
    }

    /** User-confirmed loan payment uses the existing strict canonical mutation and offline replay. */
    fun recordLoanPayment(
        loanId: String, accountId: String, date: String, installments: Int,
        actualAmount: Double?, savingsAccountId: String?,
    ) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val mutation = runCatching {
            createCanonicalLoanPaymentMutation(
                document = ready.projection.document,
                loanId = loanId, date = date, accountId = accountId,
                eventId = "evt-android-${UUID.randomUUID()}",
                nowIso = Instant.now().toString(),
                requestedInstallments = installments,
                actualAmount = actualAmount,
                savingsAccountId = savingsAccountId,
            )
        }.getOrElse {
            mutableNotices.tryEmit(unexpectedUserNotice(
                operation = "Καταχώριση πληρωμής δανείου",
                throwable = it,
                message = "Η πληρωμή δεν μπόρεσε να προετοιμαστεί.",
            ))
            return
        }
        applyMutation(mutation)
    }

    /** Exact reviewed loan closure, through the same session-fenced mutation boundary. */
    internal fun manageLoanLiability(review: LoanLiabilityEditorReview, action: LoanLiabilityEditorAction) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (!app.myfinhub.android.core.data.LOAN_LIABILITY_WRITES_ENABLED) {
            mutableNotices.tryEmit(UserNotice(
                message = app.myfinhub.android.core.data.LOAN_LIABILITY_DEPLOYMENT_PENDING,
                details = "Η κοινή παραγωγική σύμβαση δεν έχει επιβεβαιωθεί.",
                diagnosticCode = "MFH-APP-LOAN-LIABILITY-DEPLOYMENT",
            ))
            return
        }
        val mutation = runCatching {
            createLoanLiabilityEditorMutation(ready.projection.document, review, action, Instant.now().toString())
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Η πληρωμή δανείου δεν μπορεί να εφαρμοστεί με ασφάλεια.",
                details = "Έλεγξε ξανά την κατανομή και την τρέχουσα κατάσταση του δανείου.",
                diagnosticCode = "MFH-APP-LOAN-LIABILITY-INVALID",
            ))
            return
        }
        applyMutation(mutation)
    }

    /** Reviewed lending actions use the same durable, session-fenced finance mutation path. */
    fun confirmLendingPlan(review: CanonicalLendingPlanReview) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (review.asOf != LocalDate.now().toString()) return
        val id = review.previous?.string("id") ?: "lending-plan-android-${UUID.randomUUID()}"
        applyMutation(ConfirmCanonicalLendingPlan(review, id, Instant.now().toString()))
    }

    fun setLendingArchive(review: CanonicalLendingArchiveReview) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        // Do not recapture newer archive metadata behind a reviewed user action.
        applyMutation(SetCanonicalLendingArchive(review, Instant.now().toString()))
    }

    fun writeOffLending(review: CanonicalLendingWriteOffReview, note: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (review.asOf != LocalDate.now().toString()) return
        val mutation = runCatching {
            ready.projection.document.createLendingWriteOff(
                review, note, "evt-android-${UUID.randomUUID()}", Instant.now().toString(),
            )
        }.getOrElse {
            mutableNotices.tryEmit(unexpectedUserNotice(
                operation = "Διαγραφή απαίτησης", throwable = it,
                message = "Η διαγραφή δεν μπόρεσε να προετοιμαστεί. Έλεγξε ξανά την απαίτηση.",
            ))
            return
        }
        applyMutation(mutation)
    }

    /** Saving a future schedule does not yet create a ledger event. */
    fun createScheduled(request: ScheduledCreateRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        applyMutation(CreateCanonicalScheduledTransaction(
            scheduledId = "sch-android-${UUID.randomUUID()}",
            nowIso = Instant.now().toString(),
            draft = CanonicalScheduledDraft(
                kind = request.kind, dueDate = request.dueDate,
                amount = request.amount, note = request.note,
                accountId = request.accountId,
                fromAccountId = request.fromAccountId,
                toAccountId = request.toAccountId,
            ),
        ))
    }

    /** A user-confirmed schedule closes the same canonical event it creates. */
    fun completeScheduled(request: app.myfinhub.android.feature.plan.ScheduledCompletionRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val scheduled = ready.projection.document.canonicalScheduled()
            .filter { it.id == request.id }.singleOrNull()
            ?.takeIf { it.status == "pending" } ?: return
        val valid = app.myfinhub.android.feature.plan.scheduledCompletionAccountIsValid(
            scheduled.kind,ready.projection.document.canonicalAccounts()
                .filter { it.kind != "credit" }.mapTo(mutableSetOf()) { it.id },
            request.accountId,request.fromAccountId,request.toAccountId,
        )
        if (!valid) return
        applyMutation(CompleteCanonicalScheduledTransaction(
            scheduledId = request.id,
            eventId = "evt-android-${UUID.randomUUID()}",
            date = request.date,
            nowIso = Instant.now().toString(),
            amount = request.amount,
            accountId = request.accountId,
            fromAccountId = request.fromAccountId,
            toAccountId = request.toAccountId,
        ))
    }

    /** Skipping/cancelling never writes money and uses durable offline replay. */
    fun closeScheduled(id: String, status: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            status !in setOf("skipped","cancelled")) return
        if (ready.projection.document.canonicalScheduled().filter { it.id == id }
                .singleOrNull()?.status != "pending") return
        applyMutation(CloseCanonicalScheduledTransaction(
            scheduledId = id, status = status, nowIso = Instant.now().toString(),
        ))
    }

    /** Only an explicit Save queues this canonical plan metadata; never book a payment. */
    fun createRecurring(request: RecurringCreateRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        applyMutation(CreateCanonicalRecurring(
            recurringId = "rec-android-${UUID.randomUUID()}",
            nowIso = Instant.now().toString(),
            draft = CanonicalRecurringCreateDraft(
                name = request.name, amount = request.amount,
                accountId = request.accountId, category = request.category,
                subcategory = request.subcategory,
                amountMode = request.amountMode,
                estimateMin = request.estimateMin, estimateMax = request.estimateMax,
                recurrenceUnit = request.recurrenceUnit,
                recurrenceInterval = request.recurrenceInterval,
                day = request.day,
                firstExpectedDate = request.firstExpectedDate,
                endDate = request.endDate,
            ),
        ))
    }

    /** Guarded edit: compare the original canonical row at every offline/revision replay. */
    fun editRecurring(recurringId: String, request: RecurringCreateRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val source = ready.projection.document.canonicalRecurringEditSource(recurringId) ?: return
        applyMutation(EditCanonicalRecurring(
            recurringId = recurringId,
            expected = source.row,
            nowIso = Instant.now().toString(),
            draft = CanonicalRecurringCreateDraft(
                name = request.name, amount = request.amount,
                accountId = request.accountId, category = request.category,
                subcategory = request.subcategory,
                amountMode = request.amountMode,
                estimateMin = request.estimateMin, estimateMax = request.estimateMax,
                recurrenceUnit = request.recurrenceUnit,
                recurrenceInterval = request.recurrenceInterval,
                day = request.day, firstExpectedDate = request.firstExpectedDate,
                endDate = request.endDate,
            ),
        ))
    }

    fun editRecurringPrice(request: app.myfinhub.android.feature.plan.RecurringPriceEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (!app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η αποθήκευση χρονολογημένων τιμών δεν είναι ακόμη διαθέσιμη.",
                details = "Η κοινή παραγωγική σύμβαση δεν έχει επιβεβαιωθεί.",
                diagnosticCode = "MFH-APP-RECURRING-PRICE-DEPLOYMENT",
            ))
            return
        }
        val current = ready.projection.planState.recurringManageItems.singleOrNull { it.id == request.recurringId }
        val source = current?.priceEditSource
        if (current == null || source == null || source.seeded != request.source.seeded ||
            !app.myfinhub.android.core.data.sameExpenseSnapshot(source.row,request.source.row) ||
            current.priceReviewAsOf != request.draft.asOfDate) {
            mutableNotices.tryEmit(UserNotice(
                message = "Το πάγιο άλλαξε. Άνοιξε ξανά την τιμή.",
                details = "Η επιβεβαίωση δεν αντιστοιχεί στην τρέχουσα κατάσταση.",
                diagnosticCode = "MFH-APP-RECURRING-PRICE-STALE",
            ))
            return
        }
        val mutation = runCatching {
            app.myfinhub.android.core.data.ReviewedRecurringPriceEdit.prepare(
                ready.projection.document, request.recurringId, request.source, request.draft, Instant.now().toString(),
            )
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Δεν ήταν δυνατή η αλλαγή τιμής παγίου.",
                details = "Έλεγξε την ημερομηνία, το ποσό και το ιστορικό.",
                diagnosticCode = "MFH-APP-RECURRING-PRICE-INVALID",
            ))
            return
        }
        applyMutation(mutation)
    }

    fun editRecurringDefinition(request: app.myfinhub.android.feature.plan.RecurringDefinitionEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (!app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED) {
            mutableNotices.tryEmit(UserNotice(
                message = "Η αποθήκευση των νέων στοιχείων παγίων δεν είναι ακόμη διαθέσιμη.",
                details = "Η κοινή παραγωγική σύμβαση δεν έχει επιβεβαιωθεί.",
                diagnosticCode = "MFH-APP-RECURRING-DEFINITION-DEPLOYMENT",
            ))
            return
        }
        val current = ready.projection.planState.recurringManageItems.singleOrNull { it.id == request.recurringId }
        val source = current?.priceEditSource
        if (source == null || source.seeded != request.source.seeded ||
            !app.myfinhub.android.core.data.sameExpenseSnapshot(source.row,request.source.row)) {
            mutableNotices.tryEmit(UserNotice(
                message = "Το πάγιο άλλαξε. Άνοιξε ξανά τα στοιχεία.",
                details = "Η επιβεβαίωση δεν αντιστοιχεί στην τρέχουσα κατάσταση.",
                diagnosticCode = "MFH-APP-RECURRING-DEFINITION-STALE",
            ))
            return
        }
        val mutation = runCatching {
            app.myfinhub.android.core.data.ReviewedRecurringDefinitionEdit.prepare(
                ready.projection.document,request.recurringId,request.source,request.change,Instant.now().toString(),
            )
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Δεν ήταν δυνατή η αλλαγή στοιχείων παγίου.",
                details = "Έλεγξε τον λογαριασμό, την επανάληψη και τις ημερομηνίες.",
                diagnosticCode = "MFH-APP-RECURRING-DEFINITION-INVALID",
            ))
            return
        }
        applyMutation(mutation)
    }

    fun editExpenseAnalysis(request: app.myfinhub.android.core.data.ExpenseAnalysisEditRequest) {
        val session = currentSession ?: return
        if (!productionNativeAppLockAuthority.canPresent(session)) return
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (!app.myfinhub.android.core.data.EXPENSE_ANALYSIS_WRITES_ENABLED) {
            mutableNotices.tryEmit(UserNotice(
                message = app.myfinhub.android.core.data.EXPENSE_ANALYSIS_DEPLOYMENT_PENDING,
                details = "Η κοινή παραγωγική σύμβαση δεν έχει επιβεβαιωθεί.",
                diagnosticCode = "MFH-APP-EXPENSE-ANALYSIS-DEPLOYMENT",
            ))
            return
        }
        val document = ready.projection.document
        val now = Instant.now().toString()
        val recipe = runCatching {
            when (request) {
                is app.myfinhub.android.core.data.ExpenseAnalysisEditRequest.Category -> {
                    val reviewed = request.reviewed
                    app.myfinhub.android.core.data.ReviewedExpenseAnalysisEdit.category(
                        document, reviewed.identityId, reviewed.identity, reviewed.explicit, request.choice, now,
                    )
                }
                is app.myfinhub.android.core.data.ExpenseAnalysisEditRequest.Allocation -> {
                    require(request.reviewed.editable)
                    app.myfinhub.android.core.data.ReviewedExpenseAnalysisEdit.allocation(
                        document, request.month, request.asOf, request.reviewed, request.choice, now,
                    )
                }
            }
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Η ταξινόμηση ή η συναλλαγή έχει αλλάξει. Φόρτωσε ξανά τα στοιχεία.",
                details = "Δεν αποθηκεύτηκε καμία αλλαγή.",
                diagnosticCode = "MFH-APP-EXPENSE-ANALYSIS-STALE",
            ))
            return
        }
        if (!recipe.candidateSatisfiedBy(document)) applyMutation(recipe)
    }

    fun setRecurringStatus(recurringId: String, status: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (status !in setOf("active", "paused", "stopped")) return
        val recurring = ready.projection.document.allCanonicalRecurringItems()
            .filter { it.id == recurringId }.singleOrNull() ?: return
        if (recurring.effectiveStatus == status) return
        val source = ready.projection.document.canonicalRecurringEditSource(recurringId)
            ?: return
        // Carry the exact source row through durable pending replay. Without this
        // expected snapshot an offline status action could overwrite remote edits.
        applyMutation(SetCanonicalRecurringStatus(
            recurringId = recurringId,
            status = status,
            nowIso = Instant.now().toString(),
            expected = source.row,
        ))
    }

    /** Owner-selected identity link for a single canonical event, never an inferred OCR match. */
    fun linkActivityCounterparty(eventId: String, counterpartyId: String?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            eventId.isBlank()) return
        if (!canMutateActivity(ready, eventId)) return
        val document = ready.projection.document
        val events = document.state.array("events")
            .mapNotNull { it as? JsonObject }.filter { it.string("id") == eventId }
        val event = events.singleOrNull() ?: return
        val kind = canonicalCounterpartyKindForEvent(event.string("kind").orEmpty()) ?: return
        if (counterpartyId != null) {
            val matches = document.state.array("counterparties")
                .mapNotNull { it as? JsonObject }
                .filter { it.string("id") == counterpartyId }
            if (matches.size != 1 || matches.single().string("kind") != kind) return
        }
        if (event.string("counterpartyId") == counterpartyId) return
        applyMutation(LinkCanonicalEventCounterparty(
            eventId = eventId, counterpartyId = counterpartyId,
            expected = event, nowIso = Instant.now().toString(),
        ))
    }

    /** Web account settings: seed overrides or custom account identities, never balance edits. */
    fun saveManagedAccount(request: ManagedAccountEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val doc = ready.projection.document
        val accountId = request.id ?: "account-" +
            (if (request.mode == "cash") "cash" else request.providerId.orEmpty()) +
            "-${UUID.randomUUID()}"
        val seeded = doc.seed.array("accounts").filterIsInstance<JsonObject>()
            .filter { it.string("id") == accountId }
        val custom = doc.settingsObject().array("customAccounts")
            .filterIsInstance<JsonObject>().filter { it.string("id") == accountId }
        val source = if (request.id == null) "new"
            else if (seeded.size == 1 && custom.isEmpty()) "seed"
            else if (custom.size == 1 && seeded.isEmpty()) "custom" else return
        val expected = when (source) {
            "seed" -> doc.settingsObject().obj("accountOverrides")[accountId] as? JsonObject
            "custom" -> custom.singleOrNull()
            else -> null
        }
        if (ready.projection.planState.managedAccounts.any {
            it.id == accountId
        } && request.id == null) return
        if (request.id != null &&
            ready.projection.planState.managedAccounts.count { it.id == accountId } != 1) return
        if (request.mode == "bank" &&
            (request.providerId.isNullOrBlank() ||
                request.bankCategory !in setOf(
                    "payroll", "current", "savings", "term", "payment", "other",
                ))) return
        if (request.mode == "cash" &&
            request.cashType !in setOf("cash", "reserve", "other")) return
        applyMutation(UpsertCanonicalManagedAccount(
            accountId = accountId,
            source = source,
            name = request.name,
            mode = request.mode,
            providerId = request.providerId,
            providerName = request.providerName,
            bankCategory = request.bankCategory,
            cashType = request.cashType,
            expected = expected,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Safe delete: only unused custom cash profiles with no protected IBAN metadata. */
    fun deleteUnusedCustomCashAccount(accountId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            accountId.isBlank()) return
        val document = ready.projection.document
        if (!document.customCashAccountCanBeDeleted(accountId)) return
        val expected = document.settingsObject().array("customAccounts")
            .filterIsInstance<JsonObject>().filter { it.string("id") == accountId }
            .singleOrNull() ?: return
        applyMutation(DeleteCanonicalCustomCashAccount(
            accountId = accountId, expected = expected, nowIso = Instant.now().toString(),
        ))
    }

    /** Web icon-family selection stored in canonical settings with full-settings CAS. */
    fun setCategoryIconPack(pack: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            pack !in CANONICAL_CATEGORY_ICON_PACKS) return
        val settings = ready.projection.document.settingsObject()
        if (settings.string("categoryIconPack") == pack) return
        applyMutation(SetCanonicalCategoryIconPreference(
            pack = pack, kind = null, category = null, subcategory = null,
            semanticKey = null, expectedSettings = settings,
            nowIso = Instant.now().toString(),
        ))
    }

    /** A native local glyph selection is written to Web's per-pack preference contract. */
    fun setCategoryIconGlyph(kind: String, category: String, subcategory: String?, glyph: String?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || category.isBlank()) return
        val settings = ready.projection.document.settingsObject()
        val pack = settings.string("categoryIconPack")?.takeIf {
            it in CANONICAL_CATEGORY_ICON_PACKS
        } ?: "lucide"
        if (glyph != null && glyph !in canonicalNativeIconsForPack(pack)) return
        applyMutation(SetCanonicalCategoryIconPreference(
            pack = pack, kind = kind, category = category, subcategory = subcategory,
            semanticKey = glyph, expectedSettings = settings,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Web icon-color preference; no glyph/pack inference and no finance event edit. */
    fun setCategoryIconColor(kind: String, category: String, subcategory: String?, color: String?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || category.isBlank()) return
        val normalized = color?.trim()?.takeIf(String::isNotEmpty)
        if (normalized != null && !Regex("^#[0-9a-fA-F]{6}$").matches(normalized)) return
        val settings = ready.projection.document.settingsObject()
        val field = if (subcategory == null) "categoryIconColors" else "subcategoryIconColors"
        val key = kind + ":" + category + if (subcategory == null) "" else ":" + subcategory
        if (settings.obj(field).string(key) == normalized?.uppercase(java.util.Locale.ROOT) ||
            (normalized == null && settings.obj(field).string(key) == null)) return
        applyMutation(SetCanonicalCategoryIconColor(
            kind = kind, category = category, subcategory = subcategory,
            color = normalized, expectedSettings = settings, nowIso = Instant.now().toString(),
        ))
    }

    /** Never retire a category while a future rule, budget, scheduled entry or recurring uses it. */
    fun retireCategoryTaxonomy(kind: String, category: String, subcategory: String?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || category.isBlank()) return
        val asOf = java.time.LocalDate.now().toString()
        val document = ready.projection.document
        val dependencies = runCatching {
            document.categoryRetirementBlockers(kind, category, subcategory, asOf)
        }.getOrElse {
            mutableNotices.tryEmit(UserNotice(
                message = "Η απόσυρση κατηγορίας δεν είναι ασφαλής.",
                details = it.message ?: "Η ταυτότητα κατηγορίας δεν είναι μοναδική.",
                diagnosticCode = "MFH-TAXONOMY-RETIRE-BLOCKED",
            ))
            return
        }
        if (dependencies.isNotEmpty()) {
            mutableNotices.tryEmit(UserNotice(
                message = "Υπάρχουν ενεργές εξαρτήσεις της κατηγορίας.",
                details = dependencies.take(10).joinToString("\n"),
                diagnosticCode = "MFH-TAXONOMY-DEPENDENCY-BLOCK",
            ))
            return
        }
        applyMutation(RetireCanonicalCategoryTaxonomy(
            kind = kind, category = category, subcategory = subcategory,
            asOf = asOf, expectedSettings = document.settingsObject(),
            nowIso = Instant.now().toString(),
        ))
    }

    /** Move only the owner's explicit subcategory, preserving identity and parent aliases. */
    fun moveSubcategoryTaxonomy(kind: String, sourceCategory: String,
        subcategory: String, targetCategory: String,
    ) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || sourceCategory.isBlank() ||
            subcategory.isBlank() || targetCategory.isBlank() ||
            sourceCategory == targetCategory) return
        val document = ready.projection.document
        val rows = document.canonicalCategoryTaxonomy(kind)
        val source = rows.singleOrNull { it.name == sourceCategory } ?: return
        if (source.subcategories.count { it == subcategory } != 1 ||
            rows.count { it.name == targetCategory } != 1) return
        applyMutation(MoveCanonicalSubcategoryTaxonomy(
            kind = kind, sourceCategory = sourceCategory, subcategory = subcategory,
            targetCategory = targetCategory,
            expectedSettings = document.settingsObject(),
            nowIso = Instant.now().toString(),
        ))
    }

    /** Web taxonomy rename keeps stable identity IDs and historical aliases. */
    fun renameCategoryTaxonomy(kind: String, category: String, subcategory: String?, newLabel: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || category.isBlank() ||
            newLabel.isBlank() || newLabel.length > 120) return
        val document = ready.projection.document
        val tree = document.canonicalCategoryTaxonomy(kind)
        val parent = tree.singleOrNull { it.name == category } ?: return
        if (subcategory != null && parent.subcategories.count { it == subcategory } != 1) return
        if (subcategory == null && parent.name == newLabel.trim()) return
        if (subcategory != null && subcategory == newLabel.trim()) return
        applyMutation(RenameCanonicalCategoryTaxonomy(
            kind = kind, category = category, subcategory = subcategory,
            newLabel = newLabel, expectedSettings = document.settingsObject(),
            nowIso = Instant.now().toString(),
        ))
    }

    /** Append only the owner's explicitly chosen category label. */
    fun addCategoryTaxonomy(kind: String, label: String, parentCategory: String?) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || label.isBlank() ||
            label.length > 120 || parentCategory?.isBlank() == true) return
        applyMutation(AddCanonicalCategoryTaxonomy(
            kind = kind, label = label, parentCategory = parentCategory,
            expectedSettings = ready.projection.document.settingsObject(),
            nowIso = Instant.now().toString(),
        ))
    }

    /** Web taxonomy reorder changes labels' display order, not stable identities or events. */
    fun reorderCategoryTaxonomy(
        kind: String, category: String, subcategory: String?, direction: Int,
    ) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            kind !in setOf("expense", "income") || direction !in setOf(-1, 1) ||
            category.isBlank()) return
        val key = if (kind == "expense") "expenseCategoryTree" else "incomeCategoryTree"
        val tree = ready.projection.document.settingsObject().array(key)
        if (tree.isEmpty()) return
        applyMutation(ReorderCanonicalCategoryTaxonomy(
            kind = kind,
            category = category,
            subcategory = subcategory,
            direction = direction,
            expectedTree = JsonArray(tree),
            nowIso = Instant.now().toString(),
        ))
    }

    /** Safe owner-selected defaults cannot point to reserves or term deposits. */
    fun setDefaultManagedAccount(role: String, accountId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (role !in setOf("defaultExpenseAccount", "defaultIncomeAccount",
                "defaultLoanAccount")) return
        val matches = ready.projection.document.canonicalAccounts()
            .filter { it.id == accountId }
        if (matches.size != 1 || matches.single().kind == "credit" ||
            matches.single().excludeFromAvailable ||
            !matches.single().showInQuickChoices) return
        val current = ready.projection.document.settingsObject().string(role)
        if (current == accountId) return
        applyMutation(SetCanonicalDefaultAccount(
            role = role, accountId = accountId, expectedAccountId = current,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Web counterparty identity directory: financial events and past notes stay unchanged. */
    fun saveCounterparty(request: CanonicalCounterpartyEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val rows = ready.projection.document.state.array("counterparties")
            .mapNotNull { it as? JsonObject }
        val matches = rows.filter { it.string("id") == request.id }
        if (request.id != null && matches.size != 1) return
        if (request.id == null && rows.size >= 2000) return
        val original = matches.singleOrNull()
        val kind = original?.string("kind") ?: request.kind
        val now = Instant.now().toString()
        val id = original?.string("id") ?: "cp-${UUID.randomUUID()}"
        if (kind !in setOf("merchant", "beneficiary") ||
            (original != null && request.kind != kind)) return
        applyMutation(UpsertCanonicalCounterparty(
            counterpartyId = id,
            kind = kind,
            displayName = request.displayName,
            aliases = request.aliases,
            createdAt = original?.string("createdAt") ?: now,
            expected = original,
            nowIso = now,
        ))
    }

    /** Web-shaped rule authoring through the only guarded finance mutation pipeline. */
    fun saveTransactionRule(request: TransactionRuleEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val document = ready.projection.document
        val rows = document.state.array("transactionRules").mapNotNull { it as? JsonObject }
        val matches = rows.filter { it.string("id") == request.id }
        if (request.id != null && matches.size != 1) return
        if (request.id == null && rows.size >= 10_000) return
        val existing = matches.singleOrNull()
        val name = request.name.trim()
        val description = request.matchDescription.trim()
        val merchant = request.matchMerchant.trim()
        val account = request.matchAccountId.trim()
        val category = request.actionCategory.trim()
        val subcategory = request.actionSubcategory.trim()
        val note = request.actionNote.trim()
        val scopeOrder = listOf("manual", "imported", "review")
        val scopes = scopeOrder.filter { it in request.scopes }
        if (name.isEmpty() || name.length > 500 ||
            listOf(description, merchant, account).all(String::isEmpty) ||
            listOf(category, subcategory, note).all(String::isEmpty) ||
            scopes.isEmpty() || request.scopes.any { it !in scopeOrder } ||
            request.matchMode !in setOf("contains", "equals")
        ) return
        // Existing missing taxonomy references remain editable as Web historical exceptions.
        val allowedCategories = ready.projection.planState.budgetCategories
        if (category.isNotEmpty() && allowedCategories.isNotEmpty() &&
            category !in allowedCategories && category != existing?.obj("action")?.string("category")) return
        if (subcategory.isNotEmpty() && category.isEmpty()) return
        if (subcategory.isNotEmpty() &&
            subcategory !in ready.projection.planState.ruleSubcategories[category].orEmpty() &&
            !(subcategory == existing?.obj("action")?.string("subcategory") &&
              category == existing?.obj("action")?.string("category"))
        ) return
        val allowedAccounts = document.canonicalAccounts().filter { it.kind != "credit" }.map { it.id }
        if (account.isNotEmpty() && account !in allowedAccounts &&
            account != existing?.obj("match")?.string("accountId")) return

        val now = Instant.now().toString()
        val id = request.id ?: "rule-android-${UUID.randomUUID()}"
        val priority = existing?.number("priority")
            ?: ((rows.maxOfOrNull { it.number("priority") ?: 0.0 } ?: 0.0) + 100.0)
                .coerceIn(0.0, 1_000_000.0)
        fun withFields(original: JsonObject, pairs: Map<String, String?>): JsonObject {
            val values = original.toMutableMap()
            pairs.forEach { (key, value) ->
                if (value.isNullOrBlank()) values.remove(key) else values[key] = JsonPrimitive(value)
            }
            return JsonObject(values)
        }
        val match = withFields(existing?.obj("match") ?: JsonObject(emptyMap()), mapOf(
            "description" to description, "merchant" to merchant,
            "accountId" to account, "mode" to request.matchMode,
        ))
        val action = withFields(existing?.obj("action") ?: JsonObject(emptyMap()), mapOf(
            "category" to category, "subcategory" to subcategory, "note" to note,
        ))
        val rule = JsonObject((existing ?: JsonObject(emptyMap())) + mapOf(
            "id" to JsonPrimitive(id),
            "name" to JsonPrimitive(name),
            "enabled" to JsonPrimitive(existing?.bool("enabled") ?: true),
            "priority" to JsonPrimitive(priority.toInt()),
            "scopes" to JsonArray(scopes.map(::JsonPrimitive)),
            "match" to match,
            "action" to action,
            "createdAt" to JsonPrimitive(existing?.string("createdAt") ?: now),
            "updatedAt" to JsonPrimitive(now),
        ))
        applyMutation(UpsertCanonicalTransactionRule(rule, existing, now))
    }

    fun deleteTransactionRule(ruleId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight || ruleId.isBlank()) return
        val row = ready.projection.document.state.array("transactionRules")
            .mapNotNull { it as? JsonObject }.filter { it.string("id") == ruleId }
            .singleOrNull() ?: return
        applyMutation(DeleteCanonicalTransactionRule(ruleId, row, Instant.now().toString()))
    }

    fun reorderTransactionRule(ruleId: String, direction: Int) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            ruleId.isBlank() || direction !in setOf(-1, 1)) return
        val rows = ready.projection.document.state.array("transactionRules")
        val ids = rows.mapNotNull { (it as? JsonObject)?.string("id") }
        if (ids.size != rows.size || ids.distinct().size != ids.size ||
            ruleId !in ids || rows.size < 2) return
        applyMutation(ReorderCanonicalTransactionRule(
            ruleId = ruleId, direction = direction,
            expected = JsonArray(rows), nowIso = Instant.now().toString(),
        ))
    }

    /** Applies only to future transactions; source fields and past events are preserved. */
    fun setTransactionRuleEnabled(ruleId: String, enabled: Boolean) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight || ruleId.isBlank()) return
        val matches = ready.projection.document.state.array("transactionRules")
            .mapNotNull { it as? JsonObject }.filter { it.string("id") == ruleId }
        val existing = matches.singleOrNull() ?: return
        if (existing.bool("enabled") == enabled) return
        applyMutation(SetCanonicalTransactionRuleEnabled(
            ruleId = ruleId, enabled = enabled, expected = existing,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Web savingsTargetRate is canonical settings metadata, not a balance or transfer. */
    fun saveMonthlySavingsRate(percentText: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val value = percentText.replace(',', '.').toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return
        val rate = value / 100.0
        val existing = ready.projection.document.settingsObject().number("savingsTargetRate")
        if (existing == rate) return
        applyMutation(SetCanonicalSavingsTargetRate(
            rate = rate,
            expectedRate = existing,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Delete only the owner's confirmed current-month overall budget; no ledger effects. */
    /** Month selection is UI-only until a specific guarded budget is saved. */
    private fun selectedBudgetMonth(ready: FinanceProductState.Ready): String {
        val raw = ready.projection.planState.budgetSelectedMonthIso
        return runCatching { YearMonth.parse(raw).toString() }.getOrNull()
            ?: YearMonth.now().toString()
    }

    fun deleteOverallBudget(budgetId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            budgetId.isBlank()) return
        val month = selectedBudgetMonth(ready)
        val all = ready.projection.document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
        val candidates = all.filter { it.string("id") == budgetId }
        val current = candidates.singleOrNull() ?: return
        if (current.string("scope") != "overall" || current.string("month") != month ||
            all.count { it.string("scope") == "overall" && it.string("month") == month } != 1
        ) return
        applyMutation(DeleteCanonicalOverallBudget(
            budgetId = budgetId, month = month,
            expected = current, nowIso = Instant.now().toString(),
        ))
    }

    /** Delete only the explicitly selected source row; historical finance events remain intact. */
    fun deleteCategoryBudget(budgetId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight || budgetId.isBlank()) return
        val month = selectedBudgetMonth(ready)
        val candidates = ready.projection.document.state.array("budgets")
            .mapNotNull { it as? JsonObject }.filter { it.string("id") == budgetId }
        val current = candidates.singleOrNull() ?: return
        if (current.string("scope") != "category" || current.string("month") != month) return
        val category = current.string("category")?.takeIf { it.isNotBlank() } ?: return
        applyMutation(DeleteCategoryBudget(
            budgetId = budgetId,
            month = month,
            category = category,
            expected = current,
            nowIso = Instant.now().toString(),
        ))
    }

    /** Web subcategory budget metadata; no new expense or payment is posted. */
    fun saveSubcategoryBudget(request: SubcategoryBudgetEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val category = request.category.trim()
        val subcategory = request.subcategory.trim()
        val amount = request.monthlyLimitText.replace(',', '.').toDoubleOrNull()
        val threshold = request.alertThresholdText.toIntOrNull()
        if (category.isBlank() || subcategory.isBlank() || amount == null ||
            !amount.isFinite() || amount <= 0.0 || threshold == null || threshold !in 50..99) return
        val knownSubs = ready.projection.planState.ruleSubcategories
        val month = selectedBudgetMonth(ready)
        val rows = ready.projection.document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
        val scoped = rows.filter {
            it.string("month") == month && it.string("scope") == "subcategory" &&
                webBudgetCategoryKey(it.string("category").orEmpty()) ==
                    webBudgetCategoryKey(category) &&
                webBudgetCategoryKey(it.string("subcategory").orEmpty()) ==
                    webBudgetCategoryKey(subcategory)
        }
        if (scoped.size > 1) return
        val current = scoped.singleOrNull()
        if (request.budgetId == null) {
            if (current != null || category !in knownSubs ||
                subcategory !in knownSubs[category].orEmpty()) return
        } else {
            if (current?.string("id") != request.budgetId) return
        }
        applyMutation(UpsertCanonicalSubcategoryBudget(
            budgetId = request.budgetId ?: webSubcategoryBudgetStableId(
                month, category, subcategory),
            month = month, category = category, subcategory = subcategory,
            amount = amount, alertThreshold = threshold, carryover = request.carryover,
            expected = current, nowIso = Instant.now().toString(),
        ))
    }

    /** Delete only the exact user-confirmed subcategory row, never parent or ledger rows. */
    fun deleteSubcategoryBudget(budgetId: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight ||
            budgetId.isBlank()) return
        val month = selectedBudgetMonth(ready)
        val all = ready.projection.document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
        val row = all.filter { it.string("id") == budgetId }.singleOrNull() ?: return
        if (row.string("scope") != "subcategory" || row.string("month") != month) return
        val category = row.string("category")?.takeIf(String::isNotBlank) ?: return
        val subcategory = row.string("subcategory")?.takeIf(String::isNotBlank) ?: return
        applyMutation(DeleteCanonicalSubcategoryBudget(
            budgetId = budgetId, month = month,
            category = category, subcategory = subcategory,
            expected = row, nowIso = Instant.now().toString(),
        ))
    }

    fun saveCategoryBudget(request: CategoryBudgetEditRequest) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val category = request.category.trim()
        val amount = request.monthlyLimitText.replace(',', '.').toDoubleOrNull()
        val threshold = request.alertThresholdText.toIntOrNull()
        if (category.isEmpty() || amount == null || !amount.isFinite() ||
            amount <= 0.0 || threshold == null || threshold !in 50..99) return
        val month = selectedBudgetMonth(ready)
        val matches = ready.projection.document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
            .filter {
                it.string("month") == month && it.string("scope") == "category" &&
                    webBudgetCategoryKey(it.string("category").orEmpty()) ==
                        webBudgetCategoryKey(category)
            }
        if (matches.size > 1) return
        val current = matches.singleOrNull()
        // New category budgets use the configured Web taxonomy, never a free-form
        // Android-only synthetic category. Existing historical rows retain their identity.
        if (request.budgetId == null &&
            ready.projection.planState.budgetCategories.isNotEmpty() &&
            category !in ready.projection.planState.budgetCategories
        ) return
        // A new category must not silently overwrite an existing category.
        if (request.budgetId == null && current != null) return
        if (request.budgetId != null && current?.string("id") != request.budgetId) return
        applyMutation(UpsertCategoryBudget(
            month = month, category = category, amount = amount,
            alertThreshold = threshold,
            budgetId = request.budgetId ?: webCategoryBudgetStableId(month, category),
            expected = current,
            nowIso = Instant.now().toString(),
        ))
    }

    fun saveOverallBudget(monthlyLimitText: String, alertThresholdText: String) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        val amount = monthlyLimitText.replace(',', '.').toDoubleOrNull()
        val threshold = alertThresholdText.toIntOrNull()
        if (amount == null || amount <= 0.0 || threshold == null || threshold !in 50..99) return

        val month = selectedBudgetMonth(ready)
        val rows = ready.projection.document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
            .filter { it.string("month") == month && it.string("scope") == "overall" }
        if (rows.size > 1) return
        applyMutation(
            UpsertOverallBudget(
                month = month,
                amount = amount,
                alertThreshold = threshold,
                budgetId = webOverallBudgetStableId(month),
                nowIso = Instant.now().toString(),
                expected = rows.singleOrNull(),
                enforceExpected = true,
            ),
        )
    }

    fun onPlanAction(action: PlanAction) {
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight) return
        if (action is PlanAction.ShiftBudgetMonth ||
            action is PlanAction.SelectBudgetMonth
        ) {
            if (action is PlanAction.ShiftBudgetMonth &&
                action.delta !in setOf(-1, 1)) return
            if (action is PlanAction.SelectBudgetMonth &&
                runCatching {
                    YearMonth.parse(action.monthIso).toString() == action.monthIso
                }.getOrDefault(false).not()) return
            val current = ready.projection.planState
            val changed = reducePlan(current, action)
            val updated = projectCanonicalPlanState(
                document = ready.projection.document,
                today = LocalDate.now(),
                previous = changed,
            )
            mutableState.value = ready.copy(
                projection = ready.projection.copy(planState = updated),
            )
            return
        }
        if (action != PlanAction.SaveBudget) {
            mutableState.value = ready.copy(projection = ready.projection.copy(planState = reducePlan(ready.projection.planState, action)))
            return
        }
        val validated = reducePlan(ready.projection.planState, PlanAction.SaveBudget)
        mutableState.value = ready.copy(projection = ready.projection.copy(planState = validated))
        // Reuse the exact same guarded Web-ID mutation as the budget editor.
        // Never create an unsafe random-ID budget through a secondary PlanAction path.
        saveOverallBudget(
            validated.budget.monthlyLimitText,
            validated.budget.alertThresholdText,
        )
    }

    private fun loadFresh(
        preserveUi: Boolean,
        includeNeedsReview: Boolean = false,
    ) {
        val session = currentSession ?: return
        if (loadJob?.isActive == true || mutationJob?.isActive == true) return
        val previous = (mutableState.value as? FinanceProductState.Ready)?.projection.takeIf { preserveUi }

        loadJob = viewModelScope.launch {
            if (mutableState.value == FinanceProductState.AuthRejected) return@launch
            // Preserve the reviewed UI inputs while cache/worker preparation is
            // suspended. No editable intermediate frame may overwrite the draft.
            val existing = mutableState.value as? FinanceProductState.Ready
            mutableState.value = existing?.copy(saving = true) ?: FinanceProductState.Loading
            mutableStartupPhase.value = FinanceStartupPhase.RESTORE
            try {
                val cached = try {
                    withContext(Dispatchers.IO) { localStore.load(session.userId) }
                } catch (_: FinanceLocalRestoreException) {
                    // Do not continue to a fresh GET or persist a new snapshot over
                    // unreadable, potentially never-sent financial changes.
                    serverReadBlocked = true
                    reloadWhenOnline = false
                    // Remove any previous in-memory owner snapshot as well: otherwise
                    // an offline entry could skip localStore.load() and reach an
                    // unsafe persist attempt despite the durable recovery hold.
                    lastServerDocument = null
                    pendingMutations = emptyList()
                    mutableLastSuccessfulSync.value = null
                    repository.clear()
                    mutableState.value = FinanceProductState.Failure(
                        "Η κρυπτογραφημένη τοπική αποθήκευση δεν διαβάστηκε με ασφάλεια. Η εφαρμογή δεν διέγραψε τα δεδομένα, αλλά δεν έχει επιβεβαιωθεί ότι ανακτώνται. Μην διαγράψεις τα δεδομένα της εφαρμογής· απαιτείται έλεγχος πριν από νέο συγχρονισμό.",
                        retryable = false,
                    )
                    mutableNotices.emit(UserNotice(
                        message = "Απαιτείται ασφαλής ανάκτηση των τοπικών οικονομικών αλλαγών.",
                        details = "Ενέργεια: Ανάκτηση τοπικής αποθήκευσης\nΚατηγορία: OFFLINE_CACHE_RECOVERY_HOLD",
                        diagnosticCode = "MFH-OFFLINE-RECOVERY-HOLD",
                    ))
                    return@launch
                }
                if (!matchesSensitiveUiSession(currentSession, session) ||
                    !productionNativeAppLockAuthority.canPresent(session)) return@launch
                if (cached != null) {
                    lastServerDocument = cached.serverDocument
                    pendingMutations = cached.pendingMutations
                    mutableLastSuccessfulSync.value = cached.lastSuccessfulSync
                }

                if (!hasOnlineSession()) {
                    reloadWhenOnline = true
                    if (lastServerDocument != null) {
                        renderLocalState(previous = previous, offline = true)
                    } else {
                        mutableState.value = FinanceProductState.Failure(
                            message = "Δεν υπάρχει ακόμη αποθηκευμένο αντίγραφο οικονομικών δεδομένων για χρήση χωρίς σύνδεση.",
                            retryable = true,
                        )
                    }
                    return@launch
                }

                synchronizePendingFromServer(
                    session = session,
                    previousProjection = previous,
                    includeNeedsReview = includeNeedsReview,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!matchesSensitiveUiSession(currentSession, session) ||
                    !productionNativeAppLockAuthority.canPresent(session)) return@launch
                // Keep the durable queue intact. Never continue a write after an unexpected
                // restore/persist/projection failure and never report a fake empty ledger.
                serverReadBlocked = true
                reloadWhenOnline = false
                repository.clear()
                val code = "MFH-FINANCE-STARTUP-" + mutableStartupPhase.value.name
                val message = "Δεν ολοκληρώθηκε η φόρτωση. Κωδικός: $code"
                mutableState.value = FinanceProductState.Failure(message, retryable = true)
                mutableNotices.tryEmit(UserNotice(
                    message = message,
                    details = "Ενέργεια: Φόρτωση οικονομικών δεδομένων\nΚατηγορία: $code",
                    diagnosticCode = code,
                ))
            }
        }
    }

    private suspend fun synchronizePendingFromServer(
        session: AuthSession,
        previousProjection: CanonicalProductProjection?,
        includeNeedsReview: Boolean,
    ) {
        val previousOffline = (mutableState.value as? FinanceProductState.Ready)?.offline == true
        mutableState.value = if (previousProjection == null && lastServerDocument == null) {
            FinanceProductState.Loading
        } else {
            lastServerDocument?.let { document ->
                readyForPendingDocument(
                    serverDocument = document,
                    previous = previousProjection,
                    saving = true,
                    offline = financeSnapshotRequiresRevalidation(
                        previousOffline, connectivityObserver.current(),
                    ),
                ) ?: return
            } ?: FinanceProductState.Loading
        }

        mutableStartupPhase.value = FinanceStartupPhase.READ
        val readJob = currentCoroutineContext()[Job]
        if (mutableState.value == FinanceProductState.Loading && readJob != null) {
            initialReadJob = readJob
            mutableInitialReadRetryAvailable.value = true
        }
        try {
            repository.load(session)
        } finally {
            // A cancelled read must not clear the retry availability of its successor.
            if (initialReadJob === readJob) {
                initialReadJob = null
                mutableInitialReadRetryAvailable.value = false
            }
        }
        if (!matchesSensitiveUiSession(currentSession, session)) return
        when (val loaded = repository.state.value) {
            is FinanceSyncState.Ready -> {
                serverReadBlocked = false
                lastServerDocument = loaded.envelope.document
                recordSuccessfulSync(loaded.envelope.lastSavedAt)
                val disconnectedDuringRead = connectivityObserver.current() != NetworkStatus.ONLINE ||
                    !automaticSyncAllowed
                if (disconnectedDuringRead) reloadWhenOnline = true
                if (!reconcileCommittedPending(session, loaded.envelope.document)) return
                mutableStartupPhase.value = FinanceStartupPhase.PERSIST
                if (!persistLocalSnapshot(session)) return
                if (!matchesSensitiveUiSession(currentSession, session) ||
                    !productionNativeAppLockAuthority.canPresent(session)) return

                // Drain consecutive acknowledged batches without exposing an editable
                // frame between revisions. Each group has its own exact receipt; a stale
                // or ambiguous batch stops the entire causal suffix.
                var serverDocument = loaded.envelope.document
                while (matchesSensitiveUiSession(currentSession, session)) {
                    val eligible = nextPendingReplayBatch(pendingMutations, includeNeedsReview)
                    if (eligible.isEmpty() || !canUseServer()) {
                        renderLocalState(previous = previousProjection, offline = !canUseServer())
                        break
                    }
                    if (!replayPendingMutations(session, serverDocument, previousProjection, eligible)) break
                    serverDocument = lastServerDocument ?: break
                }
            }
            is FinanceSyncState.Error -> {
                if (lastServerDocument != null && financeReadFailureMayUseCache(loaded.failure.kind)) {
                    // Internet access does not imply an accepted server document (HTTP 400).
                    // Preserve the verified encrypted owner snapshot and pending edits, but
                    // never write money against an unvalidated revision.
                    serverReadBlocked = true
                    reloadWhenOnline = true
                    renderLocalState(previous = previousProjection, offline = true)
                    mutableNotices.emit(loaded.failure.toUserNotice("Φόρτωση οικονομικών δεδομένων"))
                } else {
                    handleLoadFailure(loaded.failure, "Φόρτωση οικονομικών δεδομένων")
                }
            }
            else -> failLoad("Δεν ήταν δυνατή η φόρτωση των οικονομικών δεδομένων.")
        }
    }

    private suspend fun replayPendingMutations(
        session: AuthSession,
        serverDocument: CanonicalFinanceDocument,
        previousProjection: CanonicalProductProjection?,
        eligible: List<PendingCanonicalMutationIntent>,
    ): Boolean {
        if (!matchesSensitiveUiSession(currentSession, session)) return false
        if (!canUseServer()) {
            renderLocalState(previousProjection, offline = true)
            return false
        }
        val originalQueue = pendingMutations
        val eligibleIds = eligible.map(PendingCanonicalMutationIntent::intentId).toSet()
        val baseline = (repository.state.value as? FinanceSyncState.Ready)?.envelope
        if (baseline == null || baseline.document != serverDocument) {
            renderLocalState(previousProjection, offline = false, issue = FinanceSyncIssue(
                FinanceSyncIssueKind.REVISION_CONFLICT,
                "Η κατάσταση του server άλλαξε. Οι εκκρεμείς αλλαγές διατηρήθηκαν για νέα φόρτωση.",
            ))
            return false
        }
        // A preflight conflict has not crossed the network boundary. Keep its
        // original NEVER_SENT/NEEDS_REVIEW distinction and the entire suffix.
        val (prepared, encryptedStage) = try {
            val batch = prepareFinanceReplayBatch(serverDocument, originalQueue, eligible)
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return false
            batch to prepareMutationLocalSnapshot(session, serverDocument, batch.stagedQueue)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return false
            renderLocalState(previousProjection, offline = !canUseServer())
            mutableNotices.emit(
                unexpectedUserNotice(
                    operation = "Προετοιμασία εκκρεμών αλλαγών",
                    throwable = error,
                    message = "Οι εκκρεμείς αλλαγές διατηρήθηκαν αλλά δεν μπόρεσαν να προετοιμαστούν για συγχρονισμό.",
                ),
            )
            return false
        }
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return false
        if (lastServerDocument !== serverDocument || pendingMutations !== originalQueue ||
            (repository.state.value as? FinanceSyncState.Ready)?.envelope != baseline) {
            serverReadBlocked = true
            reloadWhenOnline = true
            renderLocalState(previousProjection, offline = true, issue = FinanceSyncIssue(
                FinanceSyncIssueKind.REVISION_CONFLICT,
                "Η κατάσταση του server άλλαξε. Οι εκκρεμείς αλλαγές διατηρήθηκαν για νέα φόρτωση.",
            ))
            return false
        }
        // No transport has started. Do not mark the batch ambiguous if we
        // already lost online authority during background preparation.
        if (!canUseServer()) {
            renderLocalState(previousProjection, offline = true)
            return false
        }
        // Persist only the next actual write batch as ambiguous before transport.
        if (!commitPreparedMutationStage(session, prepared.stagedQueue, encryptedStage)) return false
        val candidateDocument = prepared.document
        val reviewedAtomicMutation = prepared.reviewedAtomicMutation
        if (!canUseServer()) {
            renderLocalState(previousProjection, offline = true)
            return false
        }

        mutableState.value = readyForPendingDocument(
            serverDocument = serverDocument,
            previous = previousProjection,
            saving = true,
            offline = false,
        ) ?: return false
        if (!canUseServer()) {
            renderLocalState(previousProjection, offline = true)
            return false
        }
        val saved = repository.save(session, candidateDocument, expectedBaseline = baseline,
            reviewedAtomicMutation = reviewedAtomicMutation)
        if (!matchesSensitiveUiSession(currentSession, session)) return false
        when (saved) {
            is FinanceSyncState.Ready -> {
                // A Ready state left by a non-started/superseded save is not a receipt.
                if (!pendingBatchReceiptMatches(baseline, candidateDocument, saved.envelope)) {
                    renderLocalState(previousProjection, offline = !hasOnlineSession(), issue = FinanceSyncIssue(
                        FinanceSyncIssueKind.SAVE_FAILED,
                        "Δεν επιβεβαιώθηκε η αποθήκευση. Οι εκκρεμείς αλλαγές διατηρήθηκαν για έλεγχο.",
                    ))
                    return false
                }
                pendingMutations = pendingMutations.filterNot { it.intentId in eligibleIds }
                lastServerDocument = saved.envelope.document
                recordSuccessfulSync(saved.envelope.lastSavedAt)
                val disconnectedDuringWrite = !hasOnlineSession()
                if (disconnectedDuringWrite) reloadWhenOnline = true
                if (!reconcileCommittedPending(session, saved.envelope.document)) return false
                if (!persistLocalSnapshot(session)) return false
                if (!hasOnlineSession() || disconnectedDuringWrite) {
                    reloadWhenOnline = true
                    renderLocalState(previousProjection, offline = true)
                    return false
                }
                return true
            }
            is FinanceSyncState.Conflict -> {
                // The exact pre-transport stage is already durable; retain it unchanged.
                if (!matchesSensitiveUiSession(currentSession, session)) return false
                renderLocalState(
                    previous = previousProjection,
                    offline = false,
                    issue = FinanceSyncIssue(
                        FinanceSyncIssueKind.REVISION_CONFLICT,
                        "Οι εκκρεμείς αλλαγές διατηρήθηκαν. Φόρτωσε τα νεότερα δεδομένα πριν επιλέξεις νέα επανάληψη.",
                    ),
                )
            }
            is FinanceSyncState.Error -> {
                // The exact pre-transport stage is already durable; retain it unchanged.
                if (!matchesSensitiveUiSession(currentSession, session)) return false
                if (saved.failure.kind.isAuthRejection()) {
                    mutableNotices.emit(saved.failure.toUserNotice("Συγχρονισμός εκκρεμών αλλαγών"))
                    if (!matchesSensitiveUiSession(currentSession, session)) return false
                    repository.clear()
                    mutableState.value = FinanceProductState.AuthRejected
                } else {
                    renderLocalState(
                        previous = previousProjection,
                        offline = saved.failure.kind == ApiFailureKind.NETWORK,
                        issue = FinanceSyncIssue(
                            FinanceSyncIssueKind.SAVE_FAILED,
                            "Οι εκκρεμείς αλλαγές διατηρήθηκαν στη συσκευή. Απαιτείται νέα φόρτωση του server πριν από ρητή επανάληψη.",
                        ),
                    )
                    mutableNotices.emit(saved.failure.toUserNotice("Συγχρονισμός εκκρεμών αλλαγών"))
                }
            }
            else -> {
                // The exact pre-transport stage is already durable; retain it unchanged.
                if (!matchesSensitiveUiSession(currentSession, session)) return false
                renderLocalState(
                    previous = previousProjection,
                    offline = !hasOnlineSession(),
                    issue = FinanceSyncIssue(
                        FinanceSyncIssueKind.SAVE_FAILED,
                        "Οι εκκρεμείς αλλαγές διατηρήθηκαν στη συσκευή και χρειάζονται ρητή επανάληψη.",
                    ),
                )
            }
        }
        return false
    }

    private fun applyMutation(mutation: CanonicalFinanceMutation) {
        val session = currentSession ?: return
        if (!productionNativeAppLockAuthority.canPresent(session)) return
        val ready = mutableState.value as? FinanceProductState.Ready ?: return
        if (ready.saving || ready.issue != null || mutationLaunchInFlight || loadJob?.isActive == true) return

        mutationLaunchInFlight = true
        mutationJob = viewModelScope.launch {
            try {
                if (!productionNativeAppLockAuthority.canPresent(session)) return@launch
                when (
                    mutationDeliveryMode(
                        serverAvailable = canUseServer(),
                        repositoryReady = repository.state.value is FinanceSyncState.Ready,
                        hasPendingMutations = pendingMutations.isNotEmpty(),
                    )
                ) {
                    MutationDeliveryMode.IMMEDIATE_SERVER -> commitOnlineMutation(
                        session = session,
                        mutation = mutation,
                        previousProjection = ready.projection,
                    )
                    MutationDeliveryMode.DURABLE_OFFLINE_QUEUE -> queueLocalMutation(
                        session = session,
                        mutation = mutation,
                        previousProjection = ready.projection,
                    )
                    MutationDeliveryMode.RECONCILE_PENDING_FIRST -> {
                        val queued = queueLocalMutation(
                            session = session,
                            mutation = mutation,
                            previousProjection = ready.projection,
                        )
                        if (queued && canUseServer()) {
                            synchronizePendingFromServer(
                                session = session,
                                previousProjection = (mutableState.value as? FinanceProductState.Ready)?.projection
                                    ?: ready.projection,
                                includeNeedsReview = false,
                            )
                        }
                    }
                }
            } finally {
                // A cancelled older bearer must not clear the new attachment's write guard.
                if (matchesSensitiveUiSession(currentSession, session)) {
                    mutationLaunchInFlight = false
                    if (mutation is EditCanonicalActivity &&
                        (mutation.expenseCorrection != null || mutation.expectedLinkedFee != null || mutation.eventCorrection != null)) {
                        expenseCorrectionCompletion++
                        val current = mutableState.value as? FinanceProductState.Ready
                        if (current != null) mutableState.value = current.copy(
                            expenseCorrectionCompletion = expenseCorrectionCompletion,
                        )
                    }
                }
            }
        }
    }

    /**
     * Fast connected path: one canonical save using the current server revision. The temporary
     * NEEDS_REVIEW intent is crash-safety only; it is hidden during a healthy online request and
     * removed immediately on acknowledgement. No Undo grace timer or pre-save reload is involved.
     */
    private suspend fun commitOnlineMutation(
        session: AuthSession,
        mutation: CanonicalFinanceMutation,
        previousProjection: CanonicalProductProjection,
    ) {
        if (!matchesSensitiveUiSession(currentSession, session)) return
        val serverDocument = lastServerDocument ?: previousProjection.document
        val baseline = (repository.state.value as? FinanceSyncState.Ready)?.envelope
        if (baseline == null || baseline.document != serverDocument) {
            // Do not author or send against a different, unreviewed server revision.
            serverReadBlocked = true
            reloadWhenOnline = true
            if (lastServerDocument == null) {
                failLoad("Η κατάσταση του server άλλαξε. Απαιτείται νέα φόρτωση πριν από καταχώριση.")
            } else {
                renderLocalState(previousProjection, offline = true, issue = FinanceSyncIssue(
                    FinanceSyncIssueKind.REVISION_CONFLICT,
                    "Η κατάσταση του server άλλαξε. Απαιτείται νέα φόρτωση πριν από καταχώριση.",
                ))
            }
            return
        }
        lastServerDocument = serverDocument
        val pendingBeforePreparation = pendingMutations
        val initialReady = mutableState.value as? FinanceProductState.Ready ?: return
        // Block additional edits while immutable preparation runs off Main. No intent
        // is persisted, and no transport is started, until preparation succeeds.
        mutationPreparationInFlight = true
        mutableState.value = initialReady.copy(saving = true)
        val inFlightIntent = PendingCanonicalMutationIntent.fromMutation(
            mutation = mutation,
            intentId = "mutation-online-${UUID.randomUUID()}",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )
        val stagedQueue = pendingBeforePreparation + inFlightIntent
        val (prepared, encryptedStage) = try {
            val candidate = prepareConnectedFinanceMutation(
                serverDocument, mutation, LocalDate.now(), previousProjection,
            )
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return
            candidate to prepareMutationLocalSnapshot(session, serverDocument, stagedQueue)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return
            mutationPreparationInFlight = false
            val current = mutableState.value as? FinanceProductState.Ready
            if (current != null) mutableState.value = current.copy(saving = false)
            mutableNotices.emit(
                unexpectedUserNotice(
                    operation = "Προετοιμασία online αλλαγής",
                    throwable = error,
                    message = "Η αλλαγή δεν μπόρεσε να εφαρμοστεί με ασφάλεια.",
                ),
            )
            return
        }
        // Authority or baseline may have changed while the worker was running.
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return
        if (lastServerDocument !== serverDocument || pendingMutations !== pendingBeforePreparation ||
            (repository.state.value as? FinanceSyncState.Ready)?.envelope != baseline) {
            mutationPreparationInFlight = false
            reloadWhenOnline = true
            serverReadBlocked = true
            renderLocalState(previousProjection, offline = true, issue = FinanceSyncIssue(
                FinanceSyncIssueKind.REVISION_CONFLICT,
                "Η κατάσταση του server άλλαξε. Απαιτείται νέα φόρτωση πριν από καταχώριση.",
            ))
            return
        }
        val candidateDocument = prepared.document
        val optimisticProjection = prepared.projection
        if (!commitPreparedMutationStage(session, stagedQueue, encryptedStage)) return

        if (!matchesSensitiveUiSession(currentSession, session)) return
        if (!canUseServer()) {
            reloadWhenOnline = true
            renderLocalState(previousProjection, offline = true)
            return
        }
        mutableState.value = readyForProjection(
            projection = optimisticProjection,
            saving = true,
            offline = false,
        )

        val saved = repository.save(session, candidateDocument, expectedBaseline = baseline,
            reviewedAtomicMutation = mutation.reviewedAtomicSaveRecipeOrNull())
        if (!matchesSensitiveUiSession(currentSession, session)) return
        when (saved) {
            is FinanceSyncState.Ready -> {
                // Only this attempt's exact candidate and next revision may acknowledge the intent.
                if (!pendingBatchReceiptMatches(baseline, candidateDocument, saved.envelope)) {
                    renderLocalState(previousProjection, offline = !hasOnlineSession(), issue = FinanceSyncIssue(
                        FinanceSyncIssueKind.SAVE_FAILED,
                        "Δεν επιβεβαιώθηκε η αποθήκευση. Η αλλαγή διατηρήθηκε για έλεγχο.",
                    ))
                    return
                }
                pendingMutations = pendingMutations.filterNot { it.intentId == inFlightIntent.intentId }
                lastServerDocument = saved.envelope.document
                recordSuccessfulSync(saved.envelope.lastSavedAt)
                val disconnectedDuringWrite = !hasOnlineSession()
                if (disconnectedDuringWrite) reloadWhenOnline = true
                if (!persistLocalSnapshot(session)) return

                var committedProjection = acknowledgedFinanceProjection(
                    prepared, saved.envelope.document, LocalDate.now(), previousProjection,
                )
                if (!matchesSensitiveUiSession(currentSession, session) ||
                    !productionNativeAppLockAuthority.canPresent(session)) return
                if (mutation is AppendCanonicalEvent || (mutation is AtomicSharedPurchaseMutation && mutation.isNewPurchase)) {
                    committedProjection = committedProjection.copy(
                        quickEntryState = committedProjection.quickEntryState.copy(
                            persisted = true,
                            pendingSync = false,
                            dirty = false,
                            validationMessage = null,
                        ),
                    )
                }
                val offlineAfterPersistence = disconnectedDuringWrite || !hasOnlineSession()
                if (offlineAfterPersistence) reloadWhenOnline = true
                mutableState.value = readyForProjection(
                    projection = committedProjection,
                    saving = false,
                    offline = offlineAfterPersistence,
                )
            }
            is FinanceSyncState.Conflict -> {
                // The exact pre-transport stage is already durable; retain it unchanged.
                if (!matchesSensitiveUiSession(currentSession, session)) return
                renderLocalState(
                    previous = previousProjection,
                    offline = false,
                    issue = FinanceSyncIssue(
                        FinanceSyncIssueKind.REVISION_CONFLICT,
                        "Η αλλαγή διατηρήθηκε με ασφάλεια. Φόρτωσε τα νεότερα δεδομένα πριν από ρητή επανάληψη.",
                    ),
                )
            }
            is FinanceSyncState.Error -> {
                // The exact pre-transport stage is already durable; retain it unchanged.
                if (!matchesSensitiveUiSession(currentSession, session)) return
                if (saved.failure.kind.isAuthRejection()) {
                    mutableNotices.emit(saved.failure.toUserNotice("Αποθήκευση αλλαγής"))
                    if (!matchesSensitiveUiSession(currentSession, session)) return
                    repository.clear()
                    mutableState.value = FinanceProductState.AuthRejected
                } else {
                    if (saved.failure.kind == ApiFailureKind.NETWORK) reloadWhenOnline = true
                    renderLocalState(
                        previous = previousProjection,
                        offline = saved.failure.kind == ApiFailureKind.NETWORK,
                        issue = FinanceSyncIssue(
                            if (saved.failure.kind == ApiFailureKind.NETWORK) {
                                FinanceSyncIssueKind.WAITING_FOR_NETWORK
                            } else {
                                FinanceSyncIssueKind.SAVE_FAILED
                            },
                            "Η αλλαγή διατηρήθηκε με ασφάλεια και θα συμφωνηθεί με την τρέχουσα κατάσταση του server πριν από οποιαδήποτε επανάληψη.",
                        ),
                    )
                    mutableNotices.emit(saved.failure.toUserNotice("Αποθήκευση αλλαγής"))
                }
            }
            else -> {
                // The exact pre-transport stage is already durable; retain it unchanged.
                if (!matchesSensitiveUiSession(currentSession, session)) return
                renderLocalState(
                    previous = previousProjection,
                    offline = !hasOnlineSession(),
                    issue = FinanceSyncIssue(
                        FinanceSyncIssueKind.SAVE_FAILED,
                        "Η αλλαγή διατηρήθηκε με ασφάλεια και χρειάζεται συμφωνία με τον server.",
                    ),
                )
            }
        }
    }

    private suspend fun queueLocalMutation(
        session: AuthSession,
        mutation: CanonicalFinanceMutation,
        previousProjection: CanonicalProductProjection,
    ): Boolean {
        if (!productionNativeAppLockAuthority.canPresent(session)) return false
        val serverDocument = lastServerDocument ?: try {
            localStore.load(session.userId)?.serverDocument
        } catch (_: FinanceLocalRestoreException) {
            mutableNotices.emit(UserNotice(
                message = "Οι τοπικές οικονομικές αλλαγές διατηρήθηκαν αλλά χρειάζονται ανάκτηση. Δεν επιτρέπεται νέα offline καταχώριση.",
                details = "Ενέργεια: Offline καταχώριση\nΚατηγορία: OFFLINE_CACHE_RECOVERY_HOLD",
                diagnosticCode = "MFH-OFFLINE-RECOVERY-HOLD",
            ))
            return false
        }
        if (serverDocument == null) {
            mutableNotices.emit(
                UserNotice(
                    message = "Δεν υπάρχει ασφαλές τοπικό αντίγραφο για αυτή την αλλαγή χωρίς σύνδεση.",
                    details = "Ενέργεια: Αποθήκευση offline αλλαγής\nΚατηγορία: OFFLINE_CACHE_MISSING",
                    diagnosticCode = "MFH-OFFLINE-CACHE-MISSING",
                ),
            )
            return false
        }
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return false
        lastServerDocument = serverDocument

        val previousQueue = pendingMutations
        val initialReady = mutableState.value as? FinanceProductState.Ready ?: return false
        // No queue mutation or persistence until the entire causal prefix, the
        // new serialized recipe and its presentation have been prepared.
        mutationPreparationInFlight = true
        mutableState.value = initialReady.copy(saving = true)
        val (prepared, encryptedStage) = try {
            val candidate = prepareOfflineFinanceMutation(
                serverDocument, previousQueue, mutation,
                "mutation-android-${UUID.randomUUID()}", LocalDate.now(), previousProjection,
            )
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return false
            candidate to prepareMutationLocalSnapshot(
                session, serverDocument, previousQueue + candidate.intent,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return false
            mutationPreparationInFlight = false
            val current = mutableState.value as? FinanceProductState.Ready
            if (current != null) mutableState.value = current.copy(saving = false)
            mutableNotices.emit(
                unexpectedUserNotice(
                    operation = "Προετοιμασία τοπικής αλλαγής",
                    throwable = error,
                    message = "Η αλλαγή δεν μπόρεσε να εφαρμοστεί με ασφάλεια. Οι προηγούμενες αλλαγές διατηρήθηκαν.",
                ),
            )
            return false
        }
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return false
        if (lastServerDocument !== serverDocument || pendingMutations !== previousQueue) {
            mutationPreparationInFlight = false
            renderLocalState(previousProjection, offline = !canUseServer(), issue = FinanceSyncIssue(
                FinanceSyncIssueKind.REVISION_CONFLICT,
                "Η τοπική κατάσταση άλλαξε. Απαιτείται νέα φόρτωση πριν από καταχώριση.",
            ))
            return false
        }

        // Preserve each user action, order and original delivery state until
        // confirmation. No successful UI state before durable persistence.
        if (!commitPreparedMutationStage(session, previousQueue + prepared.intent, encryptedStage)) return false
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return false

        var projection = prepared.projection
        if (mutation is AppendCanonicalEvent || (mutation is AtomicSharedPurchaseMutation && mutation.isNewPurchase)) {
            projection = projection.copy(
                quickEntryState = projection.quickEntryState.copy(
                    persisted = false,
                    dirty = false,
                    validationMessage = null,
                ),
            )
        }
        mutableState.value = readyForProjection(
            projection = projection,
            saving = false,
            offline = !canUseServer(),
        )

        if (!canUseServer()) {
            reloadWhenOnline = true
            mutableNotices.emit(
                UserNotice(
                    message = "Η αλλαγή αποθηκεύτηκε στη συσκευή και περιμένει συγχρονισμό.",
                    details = "Ενέργεια: Αποθήκευση offline αλλαγής\nΚατηγορία: PENDING_SYNC\nΘα φορτωθεί πρώτα η νεότερη κατάσταση από τον server πριν σταλεί η αλλαγή.",
                    diagnosticCode = "MFH-OFFLINE-PENDING-SYNC",
                ),
            )
        }
        return true
    }

    private suspend fun reconcileCommittedPending(
        session: AuthSession,
        serverDocument: CanonicalFinanceDocument,
    ): Boolean {
        val originalQueue = pendingMutations
        if (originalQueue.isEmpty()) return true
        val remaining = withContext(Dispatchers.Default) {
            reconcileSatisfiedPendingMutations(serverDocument, originalQueue)
        }
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session) ||
            lastServerDocument !== serverDocument || pendingMutations !== originalQueue) return false
        pendingMutations = remaining
        return true
    }

    private suspend fun renderLocalState(
        previous: CanonicalProductProjection?,
        offline: Boolean,
        issue: FinanceSyncIssue? = reviewIssueOrNull(),
    ) {
        val serverDocument = lastServerDocument ?: return
        mutableState.value = readyForPendingDocument(
            serverDocument = serverDocument,
            previous = previous,
            saving = false,
            offline = offline,
            issue = issue,
        ) ?: return
        // Only consume the continuation once a fresh/revalidated local projection is published;
        // the interim sync presentation may also need it, and failed loads may be retried.
        lockedPresentation = null
    }

    private suspend fun readyForPendingDocument(
        serverDocument: CanonicalFinanceDocument,
        previous: CanonicalProductProjection?,
        saving: Boolean,
        offline: Boolean,
        issue: FinanceSyncIssue? = null,
    ): FinanceProductState.Ready? {
        val session = currentSession ?: return null
        val pending = pendingMutations
        val continuation = lockedPresentation?.forOwner(session.userId)
        val today = LocalDate.now()
        // Initial and already-visible refresh/replay projections use the same
        // immutable worker inputs. Block draft edits across the new suspension.
        val existing = mutableState.value as? FinanceProductState.Ready
        if (existing != null && !existing.saving) {
            mutableState.value = existing.copy(saving = true)
        }
        if (mutableState.value == FinanceProductState.Loading ||
            mutableState.value == FinanceProductState.Idle) {
            mutableStartupPhase.value = FinanceStartupPhase.PROJECT
        }
        val prepared = prepareFinanceStartupProjection(
            serverDocument, pending, today, previous, continuation,
        )
        // Cancellation/owner change while the worker was running cannot publish a
        // stale document or restore a previously revoked native lock.
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session) ||
            lastServerDocument !== serverDocument || pendingMutations !== pending) return null
        val effectiveIssue = if (prepared.blockedIntentId != null) {
            FinanceSyncIssue(
                FinanceSyncIssueKind.REVISION_CONFLICT,
                "Μια εκκρεμής αλλαγή δεν ταιριάζει με τα τρέχοντα δεδομένα. Διατηρήθηκε για έλεγχο μαζί με τις επόμενες αλλαγές.",
            )
        } else issue
        return readyForProjection(
            projection = prepared.projection,
            saving = saving,
            // A disconnect/reconnect during worker preparation cannot turn
            // the old snapshot into a freshly validated server read.
            offline = offline || !canUseServer() || reloadWhenOnline,
            issue = effectiveIssue,
            appliedPendingCount = prepared.appliedCount,
            preparedPendingProjection = prepared.pendingProjection,
        )
    }

    private fun readyForProjection(
        projection: CanonicalProductProjection,
        saving: Boolean = false,
        offline: Boolean = false,
        issue: FinanceSyncIssue? = null,
        appliedPendingCount: Int = pendingMutations.size,
        preparedPendingProjection: CanonicalProductProjection? = null,
    ): FinanceProductState.Ready {
        val exposePending = offline || issue != null
        val counts = financePendingCounts(
            total = pendingMutations.size,
            needsReview = pendingMutations.count { it.syncState == PendingMutationSyncState.NEEDS_REVIEW },
            exposePending = exposePending,
        )
        return FinanceProductState.Ready(
            projection = if (exposePending) {
                preparedPendingProjection ?: markPendingTransactions(projection, appliedPendingCount)
            } else projection,
            saving = saving,
            issue = issue,
            offline = offline,
            pendingTransactionCount = if (exposePending) pendingTransactionIds().size else 0,
            pendingChangeCount = counts.visibleChangeCount,
            latestPendingChange = if (exposePending) latestPendingChangeUi() else null,
            pendingReviewCount = counts.visibleReviewCount,
            backupPendingChangeCount = counts.blockingBackupCount,
            expenseCorrectionCompletion = expenseCorrectionCompletion,
            appliedPendingCount = appliedPendingCount,
        )
    }

    private fun markPendingTransactions(
        projection: CanonicalProductProjection,
        appliedPendingCount: Int,
    ): CanonicalProductProjection =
        projectPendingUi(
            projection = projection,
            serverDocument = lastServerDocument,
            pending = pendingMutations,
            today = LocalDate.now(),
            appliedPendingCount = appliedPendingCount,
        )

    private fun pendingTransactionIds(): Set<String> =
        pendingMutations.flatMap(PendingCanonicalMutationIntent::affectedTransactionIds)
            .filter(String::isNotBlank)
            .toSet()

    private fun latestPendingChangeUi(): PendingChangeUi? = pendingMutations.lastOrNull()?.let { pending ->
        PendingChangeUi(
            label = when (pending.kind) {
                PendingMutationKind.APPEND_EVENT -> "Νέα κίνηση"
                PendingMutationKind.SHARED_PURCHASE -> "Ομαδοποιημένη πληρωμή"
                PendingMutationKind.LOAN_LIABILITY_PAYMENT -> "Πληρωμή δανείου"
                PendingMutationKind.RECURRING_CYCLE_PAYMENT -> "Πληρωμή κύκλου παγίου"
                PendingMutationKind.RECURRING_PRICE_EDIT -> "Αλλαγή τιμής παγίου"
                PendingMutationKind.RECURRING_DEFINITION_EDIT -> "Αλλαγή στοιχείων παγίου"
                PendingMutationKind.EXPENSE_ANALYSIS_EDIT -> "Αλλαγή ταξινόμησης εξόδων"
                PendingMutationKind.SET_LENDING_ARCHIVE -> "Αλλαγή αρχείου προσώπου"
                PendingMutationKind.CONFIRM_LENDING_PLAN -> "Επιβεβαίωση προγράμματος επιστροφής"
                PendingMutationKind.EDIT_ACTIVITY -> "Επεξεργασία κίνησης"
                PendingMutationKind.DELETE_ACTIVITY -> "Διαγραφή κίνησης"
                PendingMutationKind.UPSERT_OVERALL_BUDGET -> "Αλλαγή budget"
                PendingMutationKind.DELETE_OVERALL_BUDGET -> "Διαγραφή συνολικού budget"
                PendingMutationKind.UPSERT_CATEGORY_BUDGET -> "Όριο κατηγορίας"
                PendingMutationKind.UPSERT_SUBCATEGORY_BUDGET -> "Όριο υποκατηγορίας"
                PendingMutationKind.DELETE_SUBCATEGORY_BUDGET -> "Διαγραφή ορίου υποκατηγορίας"
                PendingMutationKind.DELETE_CATEGORY_BUDGET -> "Διαγραφή ορίου κατηγορίας"
                PendingMutationKind.SET_SAVINGS_TARGET_RATE -> "Αλλαγή στόχου αποταμίευσης"
                PendingMutationKind.SET_TRANSACTION_RULE_ENABLED -> "Κατάσταση αυτοματισμού"
                PendingMutationKind.UPSERT_TRANSACTION_RULE -> "Αποθήκευση αυτοματισμού"
                PendingMutationKind.UPSERT_COUNTERPARTY -> "Αποθήκευση αντισυμβαλλομένου"
                PendingMutationKind.UPSERT_MANAGED_ACCOUNT -> "Διαχείριση λογαριασμού"
                PendingMutationKind.DELETE_UNUSED_CASH_ACCOUNT -> "Διαγραφή αχρησιμοποίητων μετρητών"
                PendingMutationKind.REORDER_CATEGORY_TAXONOMY -> "Σειρά κατηγοριών"
                PendingMutationKind.ADD_CATEGORY_TAXONOMY -> "Προσθήκη κατηγορίας"
                PendingMutationKind.RENAME_CATEGORY_TAXONOMY -> "Μετονομασία κατηγορίας"
                PendingMutationKind.MOVE_SUBCATEGORY_TAXONOMY -> "Μεταφορά υποκατηγορίας"
                PendingMutationKind.RETIRE_CATEGORY_TAXONOMY -> "Απόσυρση κατηγορίας"
                PendingMutationKind.SET_CATEGORY_ICON_COLOR -> "Χρώμα εικονιδίου"
                PendingMutationKind.SET_CATEGORY_ICON_PREFERENCE -> "Επιλογή εικονιδίου"
                PendingMutationKind.SET_DEFAULT_ACCOUNT -> "Προεπιλεγμένος λογαριασμός"
                PendingMutationKind.LINK_EVENT_COUNTERPARTY -> "Σύνδεση κίνησης με αντισυμβαλλόμενο"
                PendingMutationKind.DELETE_TRANSACTION_RULE -> "Διαγραφή αυτοματισμού"
                PendingMutationKind.REORDER_TRANSACTION_RULE -> "Σειρά αυτοματισμών"
                PendingMutationKind.SET_RECURRING_STATUS -> "Αλλαγή κατάστασης παγίου"
                PendingMutationKind.CREATE_RECURRING -> "Προσθήκη παγίου"
                PendingMutationKind.EDIT_RECURRING -> "Επεξεργασία παγίου"
                PendingMutationKind.CREATE_SCHEDULED -> "Προγραμματισμός κίνησης"
                PendingMutationKind.COMPLETE_SCHEDULED -> "Ολοκλήρωση προγραμματισμένης κίνησης"
                PendingMutationKind.CLOSE_SCHEDULED -> "Παράλειψη ή ακύρωση προγραμματισμένης κίνησης"
                PendingMutationKind.UPSERT_LOAN_METADATA -> "Στοιχεία δανείου"
                PendingMutationKind.UPSERT_SAVINGS_GOAL -> "Αποθήκευση στόχου αποταμίευσης"
                PendingMutationKind.DELETE_SAVINGS_GOAL -> "Διαγραφή στόχου αποταμίευσης"
                PendingMutationKind.CREATE_CARD -> "Προσθήκη κάρτας"
                PendingMutationKind.EDIT_CARD_PROFILE -> "Αλλαγή προφίλ κάρτας"
                PendingMutationKind.SET_CREDIT_BILLING_SETTINGS -> "Ρυθμίσεις κύκλου πιστωτικής"
                PendingMutationKind.ADD_CREDIT_RATE_VERSION -> "Νέο επιτόκιο πιστωτικής"
                PendingMutationKind.DEACTIVATE_CARD -> "Αρχειοθέτηση κάρτας"
                PendingMutationKind.RESTORE_CARD -> "Επαναφορά κάρτας"
                PendingMutationKind.PERMANENTLY_DELETE_CARD -> "Οριστική διαγραφή κάρτας"
                PendingMutationKind.COMPLETE_CARD_SECRET_CLEANUP -> "Καθαρισμός ασφαλών στοιχείων κάρτας"
            },
            statusLabel = if (pending.syncState == PendingMutationSyncState.NEVER_SENT) {
                "Προς συγχρονισμό"
            } else {
                "Αναμονή επιβεβαίωσης από τον server"
            },
            canUndo = !canUseServer() && pending.syncState == PendingMutationSyncState.NEVER_SENT,
        )
    }

    private fun reviewIssueOrNull(): FinanceSyncIssue? =
        if (pendingMutations.any { it.syncState == PendingMutationSyncState.NEEDS_REVIEW }) {
            FinanceSyncIssue(
                FinanceSyncIssueKind.SAVE_FAILED,
                "Υπάρχουν αλλαγές που μπορεί να έχουν φτάσει στον server. Απαιτείται νέα φόρτωση πριν από ρητή επανάληψη.",
            )
        } else {
            null
        }

    private suspend fun prepareMutationLocalSnapshot(
        session: AuthSession,
        serverDocument: CanonicalFinanceDocument,
        queue: List<PendingCanonicalMutationIntent>,
    ): EncryptedFinanceLocalStore.PreparedSave = localStore.prepareSave(
        FinanceLocalSnapshot(
            userId = session.userId,
            serverDocument = serverDocument,
            pendingMutations = queue,
            lastSuccessfulSync = mutableLastSuccessfulSync.value,
        ),
    )

    /**
     * Called on Main after the session/baseline/queue guards. Keep draft
     * continuation until encryption completes; after this boundary the
     * existing ambiguous-durability semantics apply. Do not send or report
     * success when DataStore cannot confirm the write.
     */
    private suspend fun commitPreparedMutationStage(
        session: AuthSession,
        queue: List<PendingCanonicalMutationIntent>,
        encrypted: EncryptedFinanceLocalStore.PreparedSave,
    ): Boolean {
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session) ||
            encrypted.owner != session.userId) return false
        val previousQueue = pendingMutations
        mutationPreparationInFlight = false
        pendingMutations = queue
        try {
            localStore.savePrepared(encrypted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!matchesSensitiveUiSession(currentSession, session) ||
                !productionNativeAppLockAuthority.canPresent(session)) return false
            // Disk remains the recovery authority; never render an intent that
            // has not been confirmed durable or send it to the server.
            pendingMutations = previousQueue
            serverReadBlocked = true
            reloadWhenOnline = false
            repository.clear()
            val current = mutableState.value as? FinanceProductState.Ready
            val message = "Δεν επιβεβαιώθηκε η ασφαλής τοπική αποθήκευση. Απαιτείται νέα φόρτωση πριν από καταχώριση."
            if (current != null) mutableState.value = current.copy(
                saving = false,
                offline = true,
                issue = FinanceSyncIssue(FinanceSyncIssueKind.SAVE_FAILED, message),
            )
            mutableNotices.emit(UserNotice(
                message = message,
                details = "Ενέργεια: Ασφαλής αποθήκευση\nΚατηγορία: LOCAL_STAGE_UNCONFIRMED",
                diagnosticCode = "MFH-FINANCE-LOCAL-STAGE-UNCONFIRMED",
            ))
            return false
        }
        return matchesSensitiveUiSession(currentSession, session) &&
            productionNativeAppLockAuthority.canPresent(session)
    }

    /** Post-read/receipt persistence: the previous durable baseline stays
     * authoritative until the new owner snapshot is committed. Never send
     * a successor or acknowledge the UI if persistence cannot be confirmed.
     */
    private suspend fun persistLocalSnapshot(session: AuthSession): Boolean {
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return false
        val document = lastServerDocument ?: return false
        val queue = pendingMutations
        val timestamp = mutableLastSuccessfulSync.value
        fun stillCurrent(): Boolean =
            matchesSensitiveUiSession(currentSession, session) &&
                productionNativeAppLockAuthority.canPresent(session) &&
                lastServerDocument === document && pendingMutations === queue &&
                mutableLastSuccessfulSync.value == timestamp
        try {
            val encrypted = localStore.prepareSave(FinanceLocalSnapshot(
                userId = session.userId,
                serverDocument = document,
                pendingMutations = queue,
                lastSuccessfulSync = timestamp,
            ))
            if (!stillCurrent()) return false
            localStore.savePrepared(encrypted)
            return stillCurrent()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (stillCurrent()) failUnconfirmedLocalSnapshot(session)
            return false
        }
    }

    private fun failUnconfirmedLocalSnapshot(session: AuthSession) {
        if (!matchesSensitiveUiSession(currentSession, session) ||
            !productionNativeAppLockAuthority.canPresent(session)) return
        // Drop only unconfirmed in-memory state, never the encrypted owner
        // slot. Reload reads its actual durable contents before any new write.
        serverReadBlocked = true
        reloadWhenOnline = false
        repository.clear()
        lastServerDocument = null
        pendingMutations = emptyList()
        mutableLastSuccessfulSync.value = null
        val message = "Δεν επιβεβαιώθηκε η ασφαλής τοπική αποθήκευση. Απαιτείται νέα φόρτωση πριν από καταχώριση."
        mutableState.value = FinanceProductState.Failure(message, retryable = true)
        mutableNotices.tryEmit(UserNotice(
            message = message,
            details = "Ενέργεια: Ασφαλής αποθήκευση\nΚατηγορία: LOCAL_SNAPSHOT_UNCONFIRMED",
            diagnosticCode = "MFH-FINANCE-LOCAL-SNAPSHOT-UNCONFIRMED",
        ))
    }

    private suspend fun handleLoadFailure(failure: ApiResult.Failure, operation: String) {
        if (failure.kind == ApiFailureKind.NETWORK) reloadWhenOnline = true
        mutableNotices.emit(failure.toUserNotice(operation))
        if (failure.kind.isAuthRejection()) {
            repository.clear()
            mutableState.value = FinanceProductState.AuthRejected
        } else if (lastServerDocument != null && failure.kind == ApiFailureKind.NETWORK) {
            renderLocalState(
                previous = (mutableState.value as? FinanceProductState.Ready)?.projection,
                offline = true,
            )
        } else {
            mutableState.value = FinanceProductState.Failure(apiFailureMessage(failure.kind), failure.retryable)
        }
    }

    private suspend fun failLoad(message: String) {
        mutableState.value = FinanceProductState.Failure(message, true)
        mutableNotices.emit(
            UserNotice(
                message = message,
                details = "Ενέργεια: Φόρτωση οικονομικών δεδομένων\nΚατηγορία: UNEXPECTED_SYNC_STATE",
                diagnosticCode = "MFH-APP-UNEXPECTED_SYNC_STATE",
            ),
        )
    }

    private fun setQuickEntryError(message: String) {
        updateReady { ready ->
            ready.copy(
                projection = ready.projection.copy(
                    quickEntryState = ready.projection.quickEntryState.copy(
                        validationMessage = message,
                        savedSummary = null,
                        persisted = false,
                    ),
                ),
            )
        }
    }

    private fun invalidateServerScopedMetadata() {
        serverMetadataAuthorityEpoch += 1
        providerCatalogJob?.cancel()
        providerCatalogJob = null
        mutableFinancialProviderCatalog.value = emptyList()
        recurringServiceAssetsJob?.cancel()
        recurringServiceAssetsJob = null
        mutableRecurringServiceAssets.value = emptyList()
        recurringServiceAssetsLoaded = false
        deviceSessionsJob?.cancel()
        deviceSessionsJob = null
        deviceRevokeJob?.cancel()
        deviceRevokeJob = null
        mutableDeviceSessions.value = DeviceSessionsUiSnapshot()
    }

    private fun cancelOperations() {
        invalidateServerScopedMetadata()
        initialReadJob = null
        mutableInitialReadRetryAvailable.value = false
        mutableStartupPhase.value = FinanceStartupPhase.ATTACH
        loadJob?.cancel()
        mutationJob?.cancel()
        loadJob = null
        mutationJob = null
        mutationLaunchInFlight = false
        mutationPreparationInFlight = false
    }

    private fun recordSuccessfulSync(serverTimestamp: String) {
        mutableLastSuccessfulSync.value = serverTimestamp.takeIf(String::isNotBlank) ?: Instant.now().toString()
        reloadWhenOnline = false
    }

    private fun updateReady(transform: (FinanceProductState.Ready) -> FinanceProductState.Ready) {
        val current = mutableState.value as? FinanceProductState.Ready ?: return
        if (current.saving || current.issue != null) return
        mutableState.value = transform(current)
    }

    /**
     * Optional metadata transport is strictly bound to a single authenticated owner session.
     * A slow response for a prior user/token can never repopulate the next account's picker.
     */
    private fun refreshFinancialProviderCatalog(session: AuthSession) {
        providerCatalogJob?.cancel()
        mutableFinancialProviderCatalog.value = emptyList()
        if (!canUseServer() || session.assuranceLevel != AssuranceLevel.AAL2) return
        val epoch = serverMetadataAuthorityEpoch
        providerCatalogJob = viewModelScope.launch {
            val result = providerAwareApi.loadFinancialProviders(session)
            if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                !sessionScopedFinanceCallbackAuthorized(
                    currentSession, session, automaticSyncAllowed,
                )) return@launch
            mutableFinancialProviderCatalog.value =
                (result as? ApiResult.Success<List<FinancialProviderRecord>>)?.value.orEmpty()
        }
    }

    /** Never accept a delayed metadata response from a previous bearer or owner session. */
    private fun refreshRecurringServiceAssets(session: AuthSession) {
        recurringServiceAssetsJob?.cancel()
        mutableRecurringServiceAssets.value = emptyList()
        recurringServiceAssetsLoaded = false
        if (!canUseServer() || session.assuranceLevel != AssuranceLevel.AAL2) return
        val epoch = serverMetadataAuthorityEpoch
        recurringServiceAssetsJob = viewModelScope.launch {
            val result = providerAwareApi.loadRecurringServiceAssets(session)
            if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                !sessionScopedFinanceCallbackAuthorized(
                    currentSession, session, automaticSyncAllowed,
                )) return@launch
            recurringServiceAssetsLoaded = result is ApiResult.Success<*>
            mutableRecurringServiceAssets.value =
                (result as? ApiResult.Success<List<RecurringServiceAssetRecord>>)?.value.orEmpty()
        }
    }

    /** Never queues destructive auth actions offline or silently retries an uncertain POST. */
    fun revokeConfirmedOtherDeviceSession(targetSessionId: String) {
        val session = currentSession ?: return
        val snapshot = mutableDeviceSessions.value
        if (!canUseServer() || session.assuranceLevel != AssuranceLevel.AAL2 ||
            !snapshot.loaded || snapshot.revokingSessionId != null || snapshot.renamingSessionId != null ||
            deviceRevokeJob?.isActive == true) return
        val other = revocableDeviceSession(targetSessionId, snapshot.devices) ?: return
        deviceSessionsJob?.cancel()
        deviceSessionsJob = null
        mutableDeviceSessions.value = snapshot.copy(revokingSessionId = other.sessionId)
        val epoch = serverMetadataAuthorityEpoch
        deviceRevokeJob = viewModelScope.launch {
            val result = providerAwareApi.revokeOtherDeviceSession(session, other.sessionId)
            if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                !sessionScopedFinanceCallbackAuthorized(
                    currentSession, session, automaticSyncAllowed,
                )) return@launch
            when (result) {
                is ApiResult.Success -> {
                    if (result.value.any { it.sessionId == other.sessionId }) {
                        mutableDeviceSessions.value = DeviceSessionsUiSnapshot(
                            loaded = true, devices = result.value,
                        )
                        mutableNotices.tryEmit(UserNotice(
                            message = "Ο server δεν επιβεβαίωσε την αποσύνδεση της άλλης συσκευής.",
                            details = "Ενέργεια: Αποσύνδεση άλλης συσκευής\nΚατάσταση: SERVER_UNCONFIRMED",
                        diagnosticCode = "MFH-DEVICE-REVOKE-UNCONFIRMED",
                        ))
                        return@launch
                    }
                    mutableDeviceSessions.value = DeviceSessionsUiSnapshot(
                        loaded = true, devices = result.value,
                    )
                    mutableNotices.tryEmit(UserNotice(
                        message = "Η άλλη συσκευή αποσυνδέθηκε.",
                        details = "Ενέργεια: Αποσύνδεση άλλης συσκευής\nΚατάσταση: SERVER_CONFIRMED",
                        diagnosticCode = "MFH-DEVICE-REVOKED",
                    ))
                }
                is ApiResult.Failure -> {
                    // Never automatically retry the POST; GET safely reconciles an ambiguous result.
                    val reconciliation = providerAwareApi.loadDeviceSessions(session)
                    if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                        !sessionScopedFinanceCallbackAuthorized(
                            currentSession, session, automaticSyncAllowed,
                        )) return@launch
                    val records = (reconciliation as? ApiResult.Success<List<DeviceSessionRecord>>)?.value
                    mutableDeviceSessions.value = if (records != null) {
                        DeviceSessionsUiSnapshot(loaded = true, devices = records)
                    } else DeviceSessionsUiSnapshot()
                    mutableNotices.tryEmit(UserNotice(
                        message = "Η αποσύνδεση δεν επιβεβαιώθηκε. Έλεγξε ξανά τις συσκευές.",
                        details = "Ενέργεια: Αποσύνδεση άλλης συσκευής\nΚατάσταση: RECONCILIATION_REQUIRED",
                        diagnosticCode = "MFH-DEVICE-REVOKE-REVIEW",
                    ))
                }
            }
        }
    }

    /** Nicknames use the same owner/bearer epoch and single mutation job as revocation. */
    fun renameConfirmedDeviceSession(targetSessionId: String, nickname: String) {
        val session = currentSession ?: return
        val snapshot = mutableDeviceSessions.value
        if (!canUseServer() || session.assuranceLevel != AssuranceLevel.AAL2 ||
            !snapshot.loaded || snapshot.revokingSessionId != null || snapshot.renamingSessionId != null ||
            deviceRevokeJob?.isActive == true) return
        val target = snapshot.devices.singleOrNull {
            it.sessionId == targetSessionId && it.defaultLabel != null
        } ?: return
        val name = app.myfinhub.android.core.network.normalizedDeviceNickname(nickname) ?: return
        deviceSessionsJob?.cancel()
        deviceSessionsJob = null
        mutableDeviceSessions.value = snapshot.copy(renamingSessionId = target.sessionId)
        val epoch = serverMetadataAuthorityEpoch
        deviceRevokeJob = viewModelScope.launch {
            val result = providerAwareApi.renameDeviceSession(session, target.sessionId, name)
            if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                !sessionScopedFinanceCallbackAuthorized(
                    currentSession, session, automaticSyncAllowed,
                )) return@launch
            val records = (result as? ApiResult.Success<List<DeviceSessionRecord>>)?.value
            if (records != null) {
                mutableDeviceSessions.value = DeviceSessionsUiSnapshot(loaded = true, devices = records)
                return@launch
            }
            // Do not repeat a POST with an uncertain result; reconcile from a fresh GET.
            val reconciliation = providerAwareApi.loadDeviceSessions(session)
            if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                !sessionScopedFinanceCallbackAuthorized(
                    currentSession, session, automaticSyncAllowed,
                )) return@launch
            val reconciled = (reconciliation as? ApiResult.Success<List<DeviceSessionRecord>>)?.value
            mutableDeviceSessions.value = if (reconciled != null) {
                DeviceSessionsUiSnapshot(loaded = true, devices = reconciled)
            } else DeviceSessionsUiSnapshot()
            mutableNotices.tryEmit(UserNotice(
                message = "Η αλλαγή ονόματος δεν επιβεβαιώθηκε. Έλεγξε ξανά τις συσκευές.",
                details = "Ενέργεια: Μετονομασία συσκευής\nΚατάσταση: RECONCILIATION_REQUIRED",
                diagnosticCode = "MFH-DEVICE-RENAME-REVIEW",
            ))
        }
    }

    private fun refreshDeviceSessions(session: AuthSession) {
        deviceSessionsJob?.cancel()
        mutableDeviceSessions.value = DeviceSessionsUiSnapshot()
        if (!canUseServer() || session.assuranceLevel != AssuranceLevel.AAL2 ||
            deviceRevokeJob?.isActive == true) return
        val epoch = serverMetadataAuthorityEpoch
        deviceSessionsJob = viewModelScope.launch {
            val fetched = providerAwareApi.loadDeviceSessions(session)
            if (epoch != serverMetadataAuthorityEpoch || !currentCoroutineContext().isActive ||
                !sessionScopedFinanceCallbackAuthorized(
                    currentSession, session, automaticSyncAllowed,
                )) return@launch
            val records = (fetched as? ApiResult.Success<List<DeviceSessionRecord>>)?.value
            mutableDeviceSessions.value = if (records != null) {
                DeviceSessionsUiSnapshot(loaded = true, devices = records)
            } else DeviceSessionsUiSnapshot()
        }
    }

    private fun hasOnlineSession(): Boolean =
        automaticSyncAllowed && connectivityObserver.current() == NetworkStatus.ONLINE &&
            currentSession?.let(productionNativeAppLockAuthority::requestGrant) != null

    private fun canUseServer(): Boolean = hasOnlineSession() && !serverReadBlocked

    private fun offlineMutationNotice(message: String): UserNotice = UserNotice(
        message = message,
        details = "Ενέργεια: Offline συγχρονισμός\nΚατηγορία: CONNECTION_REQUIRED\nΟι τοπικές αλλαγές παραμένουν κρυπτογραφημένες στη συσκευή.",
        diagnosticCode = "MFH-OFFLINE-CONNECTION-REQUIRED",
    )

    private fun ApiFailureKind.isAuthRejection(): Boolean =
        this == ApiFailureKind.AUTH_REQUIRED || this == ApiFailureKind.MFA_REQUIRED ||
            this == ApiFailureKind.FORBIDDEN

}

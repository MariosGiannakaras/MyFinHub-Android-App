package app.myfinhub.android.core.data

import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.network.ApiFailureKind
import app.myfinhub.android.core.network.ApiResult
import app.myfinhub.android.core.network.MyFinHubApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface FinanceSyncState {
    data object Empty : FinanceSyncState
    data object Loading : FinanceSyncState
    data class Ready(val envelope: CanonicalFinanceEnvelope) : FinanceSyncState
    data class Conflict(
        val localDocument: CanonicalFinanceDocument,
        val expectedRevision: String,
    ) : FinanceSyncState
    data class Error(
        val failure: ApiResult.Failure,
        val recoverableEnvelope: CanonicalFinanceEnvelope? = null,
    ) : FinanceSyncState
}

data class FinanceRetryPolicy(
    val maxReadAttempts: Int = 2,
    val readRetryDelayMillis: Long = 150,
    val maxReadDurationMillis: Long = 65_000,
) {
    init {
        require(maxReadAttempts >= 1)
        require(readRetryDelayMillis >= 0)
        require(maxReadDurationMillis > 0)
    }
}

/** In-memory canonical state holder. The server remains the source of truth. */
class FinanceRepository(
    private val api: MyFinHubApi,
    private val retryPolicy: FinanceRetryPolicy = FinanceRetryPolicy(),
    private val validationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutableState = MutableStateFlow<FinanceSyncState>(FinanceSyncState.Empty)
    val state: StateFlow<FinanceSyncState> = mutableState.asStateFlow()

    /**
     * Guards the in-memory finance envelope against stale asynchronous responses.
     * Logout/owner change may call clear() while a read or write is suspended.
     * Only the latest operation started in this repository may publish a result.
     * Never store bearer credentials or finance records in this synchronization gate.
     */
    private val stateGate = Any()
    private var stateEpoch: Long = 0L
    private var activeWriteEpoch: Long? = null

    suspend fun load(session: AuthSession) {
        val epoch = synchronized(stateGate) {
            stateEpoch += 1
            mutableState.value = FinanceSyncState.Loading
            stateEpoch
        }
        // Bound the complete read/retry budget. The HTTP client also has its own
        // call timeout; no deadline is applied to an ambiguous money write here.
        val result = withTimeoutOrNull(retryPolicy.maxReadDurationMillis) { loadWithRetry(session) }
            ?: ApiResult.Failure(ApiFailureKind.NETWORK, retryable = true)
        val nextState = when (result) {
            is ApiResult.Success -> withContext(validationDispatcher) {
                if (CanonicalDataIntegrity.validateEnvelope(result.value) == null) {
                    FinanceSyncState.Ready(result.value)
                } else {
                    FinanceSyncState.Error(ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE))
                }
            }
            is ApiResult.Failure -> FinanceSyncState.Error(result)
        }
        synchronized(stateGate) {
            // A newer load, save, clear or owner transition takes precedence.
            if (stateEpoch == epoch) mutableState.value = nextState
        }
    }

    /** Return this attempt's published outcome, never a Ready value from another operation.
     * A stale expected baseline, overlapping write, or superseded generation returns null.
     * A caller must keep its durable intent until an exact, acknowledged receipt arrives. */
    suspend fun save(
        session: AuthSession,
        document: CanonicalFinanceDocument,
        expectedBaseline: CanonicalFinanceEnvelope? = null,
        reviewedAtomicMutation: CanonicalFinanceMutation? = null,
    ): FinanceSyncState? {
        // Compare the reviewed baseline under the same gate that reserves the write.
        // No overlapping write may reuse an optimistic revision.
        val started = synchronized(stateGate) {
            val ready = mutableState.value as? FinanceSyncState.Ready
            if (ready == null || activeWriteEpoch != null ||
                (expectedBaseline != null && ready.envelope != expectedBaseline)) null else {
                stateEpoch += 1
                activeWriteEpoch = stateEpoch
                stateEpoch to ready.envelope
            }
        } ?: return null
        val (epoch, baseline) = started
        try {
            // All canonical validation uses immutable inputs from the reserved
            // revision. It can be expensive even for a single new transaction.
            val valid = withContext(validationDispatcher) {
                CanonicalDataIntegrity.validateDocument(document) == null &&
                    runCatching {
                        // The mutable API sends only state + updatedAt. Recheck against the
                        // actual authoritative baseline, including candidates that bypassed
                        // an ordinary mutation helper or were rebuilt during reconnect.
                        require(document.seed == baseline.document.seed)
                        when (reviewedAtomicMutation) {
                            null -> {
                                document.requireValidChangedLegacyAllocations(baseline.document)
                                // Ordinary writes must preserve protected groups even after activation.
                                requireUnchangedSharedPurchaseRows(
                                    baseline.document.state.array("events"), document.state.array("events"),
                                )
                            }
                            is AtomicSharedPurchaseMutation -> {
                                require(expectedBaseline != null && SHARED_PURCHASE_WRITES_ENABLED) {
                                    SHARED_PURCHASE_DEPLOYMENT_PENDING
                                }
                                requireExactReviewedAtomicSave(baseline.document, document, reviewedAtomicMutation)
                            }
                            is AtomicLoanLiabilityMutation -> {
                                require(expectedBaseline != null && LOAN_LIABILITY_WRITES_ENABLED) {
                                    LOAN_LIABILITY_DEPLOYMENT_PENDING
                                }
                                requireExactReviewedAtomicSave(baseline.document, document, reviewedAtomicMutation)
                            }
                            is ReviewedRecurringCyclePayment, is ReviewedRecurringPriceEdit,
                            is ReviewedRecurringDefinitionEdit -> {
                                require(expectedBaseline != null && RECURRING_CYCLE_WRITES_ENABLED) {
                                    RECURRING_CYCLE_DEPLOYMENT_PENDING
                                }
                                requireExactReviewedAtomicSave(baseline.document, document, reviewedAtomicMutation)
                            }
                            is ReviewedExpenseAnalysisEdit -> {
                                require(expectedBaseline != null && EXPENSE_ANALYSIS_WRITES_ENABLED) {
                                    EXPENSE_ANALYSIS_DEPLOYMENT_PENDING
                                }
                                requireExactReviewedAtomicSave(baseline.document, document, reviewedAtomicMutation)
                            }
                            else -> error("Only a dedicated atomic finance recipe can authorize protected changes.")
                        }
                    }.isSuccess
            }
            // Clear/reload may have superseded the reservation while validation
            // was running. Never start a stale transport in that case.
            if (!synchronized(stateGate) { stateEpoch == epoch && activeWriteEpoch == epoch }) return null
            val nextState: FinanceSyncState =
                if (!valid) {
                    FinanceSyncState.Error(
                        failure = ApiResult.Failure(ApiFailureKind.INVALID_DATA),
                        recoverableEnvelope = baseline,
                    )
                } else {
                    // Exactly one transport attempt. Ambiguous responses must be reconciled by
                    // loading the server; never retry a possibly accepted money write.
                    when (val result = safeApiCall {
                        api.saveMutableState(session, document, baseline.revision)
                    }) {
                        is ApiResult.Success -> {
                            val envelope = CanonicalFinanceEnvelope(
                                document = document,
                                revision = result.value.revision,
                                lastSavedAt = result.value.lastSavedAt,
                            )
                            withContext(validationDispatcher) {
                                if (CanonicalDataIntegrity.validateEnvelope(envelope) == null &&
                                    pendingBatchReceiptMatches(baseline, document, envelope)) {
                                    FinanceSyncState.Ready(envelope)
                                } else {
                                    FinanceSyncState.Error(
                                        failure = ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE),
                                        recoverableEnvelope = baseline,
                                    )
                                }
                            }
                        }
                        is ApiResult.Failure -> {
                            if (result.kind == ApiFailureKind.REVISION_CONFLICT) {
                                FinanceSyncState.Conflict(
                                    localDocument = document,
                                    expectedRevision = baseline.revision,
                                )
                            } else {
                                FinanceSyncState.Error(result, recoverableEnvelope = baseline)
                            }
                        }
                    }
                }
            return synchronized(stateGate) {
                // Ignore an old account's or old generation's response after clear/reload.
                if (stateEpoch == epoch && activeWriteEpoch == epoch) {
                    mutableState.value = nextState
                    nextState
                } else null
            }
        } finally {
            synchronized(stateGate) {
                if (activeWriteEpoch == epoch) activeWriteEpoch = null
            }
        }
    }

    fun clear() {
        synchronized(stateGate) {
            stateEpoch += 1
            activeWriteEpoch = null
            mutableState.value = FinanceSyncState.Empty
        }
    }

    private suspend fun loadWithRetry(session: AuthSession): ApiResult<CanonicalFinanceEnvelope> {
        var attempt = 1
        while (true) {
            val result = safeApiCall { api.loadFinanceData(session) }
            if (result !is ApiResult.Failure || !result.isSafeReadRetry() || attempt >= retryPolicy.maxReadAttempts) {
                return result
            }
            if (retryPolicy.readRetryDelayMillis > 0) retryDelay(retryPolicy.readRetryDelayMillis)
            attempt += 1
        }
    }

    private fun ApiResult.Failure.isSafeReadRetry(): Boolean = retryable &&
        (kind == ApiFailureKind.NETWORK || kind == ApiFailureKind.SERVER)

    private suspend fun <T> safeApiCall(block: suspend () -> ApiResult<T>): ApiResult<T> = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ApiResult.Failure(ApiFailureKind.SERVER, retryable = true)
    }
}

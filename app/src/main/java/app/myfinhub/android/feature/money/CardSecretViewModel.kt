package app.myfinhub.android.feature.money

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.matchesSensitiveUiSession
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.network.ApiFailureKind
import app.myfinhub.android.core.network.ApiResult
import app.myfinhub.android.core.network.MyFinHubApi
import app.myfinhub.android.core.network.NetworkClientFactory
import app.myfinhub.android.core.network.OkHttpMyFinHubApi
import app.myfinhub.android.core.network.productionSharedAppLockAuthority
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.CardDetailsVault
import app.myfinhub.android.core.security.DataStoreEncryptedCardDetailsVault
import app.myfinhub.android.core.security.CvvVault
import app.myfinhub.android.core.security.DataStoreEncryptedCvvVault
import app.myfinhub.android.core.ui.UserNotice
import app.myfinhub.android.core.ui.unexpectedUserNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface CardSecretUiState {
    data class Hidden(val cardId: String? = null) : CardSecretUiState
    open class Loading(val cardId: String) : CardSecretUiState
    class Saving(cardId: String) : Loading(cardId)

    data class Revealed(
        val cardId: String,
        val pan: String?,
        val expiry: String?,
        val cvv: String?,
        val message: String? = null,
    ) : CardSecretUiState {
        override fun toString(): String =
            "Revealed(cardId=$cardId, pan=<redacted>, expiry=<redacted>, cvv=<redacted>, message=$message)"
    }

    data class Failure(
        val cardId: String,
        val message: String,
        val retryable: Boolean,
    ) : CardSecretUiState

    data object AuthRejected : CardSecretUiState
}

sealed interface CardSecretCleanupUiState {
    data object Idle : CardSecretCleanupUiState
    data class Cleaning(val cardId: String) : CardSecretCleanupUiState
    data class Complete(val cardId: String) : CardSecretCleanupUiState
    data class Failure(
        val cardId: String,
        val serverCleanupPending: Boolean,
        val localCleanupPending: Boolean,
    ) : CardSecretCleanupUiState
}

private data class PendingCardSecretCleanup(
    val cardId: String,
    val serverCleanupPending: Boolean,
    val localCleanupPending: Boolean,
)

/**
 * Production Android card-details controller.
 *
 * PAN/expiry/CVV are authoritative in the shared owner+AAL2 server-side encrypted card vault.
 * The legacy Android Keystore vaults remain only as a one-time migration source for values saved
 * by older builds. Full values never enter finance JSON, logs, diagnostics or backups.
 */
class CardSecretViewModel internal constructor(
    application: Application,
    private val api: MyFinHubApi,
    private val cvvVault: CvvVault,
    private val cardDetailsVault: CardDetailsVault,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        api = OkHttpMyFinHubApi(
            configuration = AppConfiguration.fromBuildConfig(),
            client = NetworkClientFactory.create(),
            appLockAuthority = productionSharedAppLockAuthority,
        ),
        cvvVault = DataStoreEncryptedCvvVault(
            context = application,
            cipher = AndroidKeystoreCipher(CVV_KEY_ALIAS),
        ),
        cardDetailsVault = DataStoreEncryptedCardDetailsVault(
            context = application,
            cipher = AndroidKeystoreCipher(CARD_DETAILS_KEY_ALIAS),
        ),
    )

    private val mutableState = MutableStateFlow<CardSecretUiState>(CardSecretUiState.Hidden())
    val state: StateFlow<CardSecretUiState> = mutableState.asStateFlow()

    private val mutableCleanupState = MutableStateFlow<CardSecretCleanupUiState>(CardSecretCleanupUiState.Idle)
    val cleanupState: StateFlow<CardSecretCleanupUiState> = mutableCleanupState.asStateFlow()

    private val mutableNotices = MutableSharedFlow<UserNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<UserNotice> = mutableNotices.asSharedFlow()

    private var currentSession: AuthSession? = null
    // Offline-ready is not a validated authority for the remote PAN/CVV vault.
    private var serverAccessAllowed = false
    private var currentCardId: String? = null
    private var pendingCleanup: PendingCardSecretCleanup? = null
    private var cleanupGeneration = 0L
    // Each card read/navigation transition revokes all older in-flight sensitive callbacks.
    private var detailRequestGeneration = 0L

    /** Never reveal prior PAN/CVV while an offline or new auth frame awaits attachment. */
    fun matchesSensitivePresentationSession(session: AuthSession): Boolean =
        serverAccessAllowed && matchesSensitiveUiSession(currentSession, session)

    fun attachSession(session: AuthSession, allowServerAccess: Boolean = true) {
        val previous = currentSession
        val ownerChanged = previous != null && previous.userId != session.userId
        val vaultAuthorityChanged = previous != null &&
            (ownerChanged ||
                previous.accessToken != session.accessToken ||
                previous.assuranceLevel != session.assuranceLevel)
        val serverAuthorityChanged = previous != null && serverAccessAllowed != allowServerAccess
        currentSession = session
        serverAccessAllowed = allowServerAccess
        if (vaultAuthorityChanged || serverAuthorityChanged) {
            detailRequestGeneration += 1
            // A pending secure cleanup is bound to the authenticated bearer.
            // Invalidate the older asynchronous deletion before it can remove
            // local values under a different session authority.
            cleanupGeneration += 1
            if (!ownerChanged && mutableCleanupState.value is CardSecretCleanupUiState.Cleaning) {
                // We cannot infer whether the old server request committed. Require
                // a deliberate idempotent server confirmation before local removal.
                val retry = pendingCleanup?.copy(
                    serverCleanupPending = true,
                    localCleanupPending = true,
                )
                pendingCleanup = retry
                if (retry != null) {
                    mutableCleanupState.value = CardSecretCleanupUiState.Failure(
                        cardId = retry.cardId,
                        serverCleanupPending = true,
                        localCleanupPending = true,
                    )
                }
            }
            // A previous AAL2 read cannot stay visible during bearer rotation or
            // assurance downgrade, even when the account owner ID stays the same.
            mutableState.value = CardSecretUiState.Hidden(currentCardId)
            if (ownerChanged) {
                currentCardId = null
                // The hidden state must not retain the prior owner's card ID.
                mutableState.value = CardSecretUiState.Hidden()
                pendingCleanup = null
                mutableCleanupState.value = CardSecretCleanupUiState.Idle
            } else if (vaultAuthorityChanged && allowServerAccess &&
                session.assuranceLevel == AssuranceLevel.AAL2) {
                // Re-read only when a freshly validated bearer changes.
                // Offline -> online retains Hidden until the user reopens the card.
                currentCardId?.let(::loadServerDetails)
            }
        }
        if (!allowServerAccess) {
            mutableState.value = CardSecretUiState.Hidden(currentCardId)
            return
        }
        if (session.assuranceLevel != AssuranceLevel.AAL2) {
            mutableState.value = CardSecretUiState.AuthRejected
        }
    }

    fun clear() {
        currentSession = null
        serverAccessAllowed = false
        currentCardId = null
        detailRequestGeneration += 1
        cleanupGeneration += 1
        pendingCleanup = null
        mutableState.value = CardSecretUiState.Hidden()
        mutableCleanupState.value = CardSecretCleanupUiState.Idle
    }

    fun openCard(cardId: String) {
        val normalized = cardId.trim()
        if (!CARD_ID_REGEX.matches(normalized)) {
            emitInvalidCardNotice("Άνοιγμα στοιχείων κάρτας")
            return
        }
        if (currentCardId == normalized && (mutableState.value is CardSecretUiState.Revealed ||
                mutableState.value is CardSecretUiState.Loading)) return
        currentCardId = normalized
        loadServerDetails(normalized)
    }

    fun closeCard(cardId: String) {
        if (currentCardId != cardId.trim()) return
        // Nav disposal must drop previously revealed secrets, not merely the card pointer.
        currentCardId = null
        detailRequestGeneration += 1
        mutableState.value = CardSecretUiState.Hidden()
    }

    /**
     * Internal reset hook for session/navigation transitions. Normal card presentation no longer
     * hides values behind a reveal interaction.
     */
    fun hideSecrets() {
        detailRequestGeneration += 1
        mutableState.value = CardSecretUiState.Hidden(currentCardId)
    }

    /**
     * Runs only after the canonical card deactivation has committed. At that point the card is no
     * longer active in finance state, so cleanup removes the local encrypted PAN/expiry/CVV and any
     * legacy server-vault residue. A partial cleanup never restores the canonical card and is reported once.
     */
    fun purgeCard(cardId: String) {
        if (!serverAccessAllowed || currentSession?.assuranceLevel != AssuranceLevel.AAL2) return
        val normalized = cardId.trim()
        if (!CARD_ID_REGEX.matches(normalized)) {
            emitInvalidCardNotice("Καθαρισμός ασφαλών στοιχείων κάρτας")
            return
        }
        // The finance server marker will still be present after a crash or a failed cleanup.
        // Do not restart the same purge on every Compose state emission; failures require
        // an explicit retry or a new authenticated session.
        when (val current = mutableCleanupState.value) {
            is CardSecretCleanupUiState.Cleaning -> if (current.cardId == normalized) return
            is CardSecretCleanupUiState.Complete -> if (current.cardId == normalized) return
            is CardSecretCleanupUiState.Failure -> if (current.cardId == normalized) return
            CardSecretCleanupUiState.Idle -> Unit
        }
        if (currentCardId == normalized) {
            currentCardId = null
            detailRequestGeneration += 1
            mutableState.value = CardSecretUiState.Hidden()
        }
        val request = PendingCardSecretCleanup(
            cardId = normalized,
            serverCleanupPending = true,
            localCleanupPending = true,
        )
        pendingCleanup = request
        cleanupGeneration += 1
        launchCleanup(request, cleanupGeneration)
    }

    /** Retries only the secret stores that failed after canonical card deactivation. */
    fun retryPurgeCard(cardId: String) {
        val normalized = cardId.trim()
        val request = pendingCleanup?.takeIf { it.cardId == normalized } ?: return
        if (mutableCleanupState.value is CardSecretCleanupUiState.Cleaning) return
        // A server-confirmed cleanup cannot be retried under a downgraded
        // session; the pending record remains available after reauthentication.
        if (!serverAccessAllowed || currentSession?.assuranceLevel != AssuranceLevel.AAL2) return
        cleanupGeneration += 1
        launchCleanup(request, cleanupGeneration)
    }

    private fun launchCleanup(request: PendingCardSecretCleanup, generation: Long) {
        mutableCleanupState.value = CardSecretCleanupUiState.Cleaning(request.cardId)
        viewModelScope.launch {
            if (generation != cleanupGeneration) return@launch
            var serverFailure: ApiResult.Failure? = null
            if (request.serverCleanupPending) {
                val session = currentSession
                if (session == null || session.assuranceLevel != AssuranceLevel.AAL2) {
                    serverFailure = ApiResult.Failure(ApiFailureKind.AUTH_REQUIRED)
                } else {
                    when (val result = safeApiCall { api.deleteCommittedCardSecrets(session, request.cardId) }) {
                        is ApiResult.Success -> Unit
                        is ApiResult.Failure -> serverFailure = result
                    }
                }
            }

            // Never delete a device-local secret for a stale/wrong user after the server
            // refused to confirm the committed removal or the session changed mid-flight.
            if (generation != cleanupGeneration) return@launch
            var localFailure: Exception? = null
            if (request.localCleanupPending && serverFailure == null) {
                try {
                    cardDetailsVault.delete(request.cardId)
                    // A bearer rotation may have occurred while the first
                    // encrypted store was deleting. Never touch the second store
                    // under a revoked cleanup generation.
                    if (generation != cleanupGeneration) return@launch
                    cvvVault.delete(request.cardId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    localFailure = error
                }
            }

            val nextRequest = PendingCardSecretCleanup(
                cardId = request.cardId,
                serverCleanupPending = serverFailure != null,
                localCleanupPending = request.localCleanupPending && (serverFailure != null || localFailure != null),
            )
            if (generation != cleanupGeneration) return@launch
            if (!nextRequest.serverCleanupPending && !nextRequest.localCleanupPending) {
                pendingCleanup = null
                mutableCleanupState.value = CardSecretCleanupUiState.Complete(request.cardId)
            } else {
                pendingCleanup = nextRequest
                mutableCleanupState.value = CardSecretCleanupUiState.Failure(
                    cardId = request.cardId,
                    serverCleanupPending = nextRequest.serverCleanupPending,
                    localCleanupPending = nextRequest.localCleanupPending,
                )
                val failedParts = buildList {
                    if (serverFailure != null) add("server card vault")
                    if (localFailure != null) add("legacy τοπικά στοιχεία κάρτας")
                }.joinToString(" και ")
                mutableNotices.emit(
                    UserNotice(
                        message = "Η κάρτα αφαιρέθηκε, αλλά ο καθαρισμός ασφαλών στοιχείων δεν ολοκληρώθηκε.",
                        details = buildString {
                            append("Ενέργεια: Καθαρισμός ασφαλών στοιχείων κάρτας\n")
                            append("Δεν καθαρίστηκε: $failedParts")
                            serverFailure?.let { failure ->
                                append("\nΚατηγορία server: ${failure.kind}")
                                failure.statusCode?.let { append("\nHTTP: $it") }
                            }
                            if (localFailure != null) append("\nΚατηγορία συσκευής: LOCAL_CARD_DETAILS_CLEANUP_FAILED")
                            append("\nΔεν εμφανίζονται ευαίσθητα δεδομένα.")
                        },
                        diagnosticCode = when {
                            serverFailure != null -> "MFH-CARD-SECRET-CLEANUP-${serverFailure.kind}"
                            else -> "MFH-CARD-LOCAL-DETAILS-CLEANUP"
                        },
                    ),
                )
            }
        }
    }

    fun reveal() {
        if (mutableState.value is CardSecretUiState.Loading) return
        val cardId = currentCardId ?: run {
            emitInvalidCardNotice("Προβολή στοιχείων κάρτας")
            return
        }
        loadServerDetails(cardId)
    }

    /** One guarded update for the selected card; null means that field was not edited. */
    fun saveEditedSecrets(cardId: String, pan: CharArray?, expiry: CharArray?, cvv: CharArray?) {
        val normalizedPan = try { pan?.concatToString()?.let(CardVaultWriteContract::normalizePan) }
            finally { pan?.fill('\u0000') }
        val normalizedExpiry = try { expiry?.concatToString()?.let { CardVaultWriteContract.normalizeExpiry(it) } }
            finally { expiry?.fill('\u0000') }
        val normalizedCvv = try { cvv?.concatToString()?.let(CardVaultWriteContract::normalizeCvv) }
            finally { cvv?.fill('\u0000') }
        val session = currentSession
        val current = mutableState.value as? CardSecretUiState.Revealed
        if (
            session == null || !serverAccessAllowed || session.assuranceLevel != AssuranceLevel.AAL2 ||
            cardId != currentCardId || current == null || current.cardId != cardId || !CARD_ID_REGEX.matches(cardId)
        ) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Τα στοιχεία δεν αποθηκεύτηκαν επειδή η ασφαλής συνεδρία ή η κάρτα δεν είναι πλέον διαθέσιμη.",
                    details = "Ενέργεια: Αποθήκευση στοιχείων κάρτας\nΚατηγορία: STALE_CARD_STATE",
                    diagnosticCode = "MFH-APP-STALE_CARD_STATE",
                ),
            )
            return
        }
        if (pan == null && expiry == null && cvv == null) return
        if ((pan != null && normalizedPan == null) ||
            (expiry != null && normalizedExpiry == null) ||
            (cvv != null && normalizedCvv == null)
        ) {
            mutableState.value = current.copy(message = "Έλεγξε τον αριθμό, τη λήξη και το CVV που άλλαξες.")
            return
        }

        val update = app.myfinhub.android.core.network.CardSecretUpdate(
            pan = normalizedPan, expiry = normalizedExpiry, cvv = normalizedCvv,
        )
        val generation = ++detailRequestGeneration
        mutableState.value = CardSecretUiState.Saving(cardId)
        viewModelScope.launch {
            if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
            val result = safeApiCall { api.saveCardSecrets(session, cardId, update) }
            if (!stillCurrent(session, cardId) ||
                generation != detailRequestGeneration ||
                mutableState.value !is CardSecretUiState.Saving
            ) return@launch
            when (result) {
                is ApiResult.Success -> {
                    // Only delete a legacy store when the corresponding complete values
                    // were confirmed written. The subsequent read handles other migration.
                    if (normalizedPan != null && normalizedExpiry != null) {
                        runCatching { cardDetailsVault.delete(cardId) }
                    }
                    if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
                    if (normalizedCvv != null) runCatching { cvvVault.delete(cardId) }
                    if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
                    loadServerDetails(cardId, "Οι αλλαγές συγχρονίστηκαν στο ασφαλές card vault.")
                }
                is ApiResult.Failure -> handleServerFailure(cardId, result, "Δεν επιβεβαιώθηκε η αποθήκευση των στοιχείων κάρτας. Έλεγξε ξανά τα ασφαλή στοιχεία πριν επαναλάβεις την αλλαγή.")
            }
        }
    }

    fun saveCardDetailsForCard(cardId: String, pan: CharArray, expiry: CharArray, cvv: CharArray) {
        val session = currentSession
        val normalizedCardId = cardId.trim()
        val panCopy = pan.copyOf()
        val expiryCopy = expiry.copyOf()
        val cvvCopy = cvv.copyOf()
        pan.fill('\u0000')
        expiry.fill('\u0000')
        cvv.fill('\u0000')

        val normalizedPan = try { CardVaultWriteContract.normalizePan(panCopy.concatToString()) } finally { panCopy.fill('\u0000') }
        val normalizedExpiry = try { CardVaultWriteContract.normalizeExpiry(expiryCopy.concatToString()) } finally { expiryCopy.fill('\u0000') }
        val normalizedCvv = try { CardVaultWriteContract.normalizeCvv(cvvCopy.concatToString()) } finally { cvvCopy.fill('\u0000') }

        if (
            session == null || !serverAccessAllowed || session.assuranceLevel != AssuranceLevel.AAL2 ||
            !CARD_ID_REGEX.matches(normalizedCardId) ||
            normalizedPan == null ||
            normalizedExpiry == null ||
            normalizedCvv == null
        ) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Έλεγξε τα στοιχεία της κάρτας ή την ασφαλή συνεδρία.",
                    details = "Ενέργεια: Αποθήκευση νέας κάρτας\nΚατηγορία: INVALID_OR_UNAVAILABLE_CARD_DETAILS",
                    diagnosticCode = "MFH-APP-INVALID-CARD-DETAILS",
                ),
            )
            return
        }

        val generation = detailRequestGeneration
        viewModelScope.launch {
            val result = safeApiCall {
                api.saveCardSecrets(
                    session,
                    normalizedCardId,
                    app.myfinhub.android.core.network.CardSecretUpdate(
                        pan = normalizedPan,
                        expiry = normalizedExpiry,
                        cvv = normalizedCvv,
                    ),
                )
            }
            if (!matchesVaultAuthority(session, generation)) return@launch
            when (result) {
                is ApiResult.Success -> {
                    deleteLegacyLocalCopies(normalizedCardId) {
                        matchesVaultAuthority(session, generation)
                    }
                    if (matchesVaultAuthority(session, generation) &&
                        currentCardId == normalizedCardId
                    ) {
                        loadServerDetails(normalizedCardId, "Τα στοιχεία της κάρτας συγχρονίστηκαν στο ασφαλές card vault.")
                    }
                }
                is ApiResult.Failure -> {
                    mutableNotices.emit(
                        UserNotice(
                            message = "Η κάρτα δημιουργήθηκε, αλλά τα πλήρη στοιχεία δεν συγχρονίστηκαν.",
                            details = "Ενέργεια: Αποθήκευση νέας κάρτας\nΚατηγορία: ${result.kind}",
                            diagnosticCode = "MFH-CARD-SECRET-SAVE-${result.kind}",
                        ),
                    )
                }
            }
        }
    }

    private fun loadServerDetails(cardId: String, message: String? = null) {
        val generation = ++detailRequestGeneration
        val session = currentSession
        if (!serverAccessAllowed) {
            mutableState.value = CardSecretUiState.Hidden(cardId)
            return
        }
        if (session == null || session.assuranceLevel != AssuranceLevel.AAL2) {
            mutableState.value = CardSecretUiState.AuthRejected
            return
        }
        mutableState.value = CardSecretUiState.Loading(cardId)
        viewModelScope.launch {
            when (val result = safeApiCall { api.loadCardSecrets(session, cardId) }) {
                is ApiResult.Success -> {
                    if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
                    val server = result.value
                    val migrated = migrateMissingLegacyValues(
                        session = session,
                        cardId = cardId,
                        generation = generation,
                        serverPan = server.pan,
                        serverExpiry = server.expiry,
                        serverCvv = server.cvv,
                    )
                    if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
                    mutableState.value = CardSecretUiState.Revealed(
                        cardId = cardId,
                        pan = migrated.first,
                        expiry = migrated.second,
                        cvv = migrated.third,
                        message = message,
                    )
                }
                is ApiResult.Failure -> {
                    if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
                    // The Web vault's exact HTTP 404 CARD_SECRET_NOT_FOUND
                    // response is the sole authority for creating a missing
                    // server record from legacy encrypted local secrets.
                    // Validation errors (400/422) or unrelated 404s may not write.
                    if (result.kind == ApiFailureKind.INVALID_DATA &&
                        result.statusCode == 404 &&
                        result.serverCode == "CARD_SECRET_NOT_FOUND"
                    ) {
                        val migrated = migrateMissingLegacyValues(session, cardId, generation, null, null, null)
                        if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) return@launch
                        mutableState.value = CardSecretUiState.Revealed(
                            cardId = cardId,
                            pan = migrated.first,
                            expiry = migrated.second,
                            cvv = migrated.third,
                            message = if (migrated.first != null || migrated.second != null || migrated.third != null)
                                "Τα παλιά τοπικά στοιχεία κάρτας φορτώθηκαν. Ο συγχρονισμός τους ίσως χρειάζεται έλεγχο."
                            else message,
                        )
                    } else {
                        handleServerFailure(cardId, result, "Τα ασφαλή στοιχεία κάρτας δεν είναι διαθέσιμα.")
                    }
                }
            }
        }
    }

    private suspend fun migrateMissingLegacyValues(
        session: AuthSession,
        cardId: String,
        generation: Long,
        serverPan: String?,
        serverExpiry: String?,
        serverCvv: String?,
    ): Triple<String?, String?, String?> {
        if (serverPan != null && serverExpiry != null && serverCvv != null) {
            deleteLegacyLocalCopies(cardId) {
                stillCurrent(session, cardId) && generation == detailRequestGeneration
            }
            return Triple(serverPan, serverExpiry, serverCvv)
        }

        val localDetails = runCatching { cardDetailsVault.load(cardId) }.getOrNull()
        val localCvv = runCatching { cvvVault.load(cardId) }.getOrNull()
        val localPan = try { localDetails?.pan?.concatToString() } finally { localDetails?.pan?.fill('\u0000') }
        val localExpiry = try { localDetails?.expiry?.concatToString() } finally { localDetails?.expiry?.fill('\u0000') }
        val localCvvText = try { localCvv?.concatToString() } finally { localCvv?.fill('\u0000') }

        // Legacy migration performs a second protected write. A route disposal or
        // token rotation while reading encrypted local values must veto that write.
        if (!stillCurrent(session, cardId) || generation != detailRequestGeneration) {
            return Triple(serverPan, serverExpiry, serverCvv)
        }
        val update = app.myfinhub.android.core.network.CardSecretUpdate(
            pan = if (serverPan == null) localPan else null,
            expiry = if (serverExpiry == null) localExpiry else null,
            cvv = if (serverCvv == null) localCvvText else null,
        )
        if (update.pan == null && update.expiry == null && update.cvv == null) {
            return Triple(serverPan, serverExpiry, serverCvv)
        }

        // Legacy encrypted values are READABLE, but NOT necessarily legal for
        // the v1.7 server's NEW WRITE contract. Never attempt a doomed upload,
        // and crucially never delete local secrets if only part of the source
        // could have been uploaded. Manual correction remains possible.
        if (!CardVaultWriteContract.isValidNewWrite(update)) {
            mutableNotices.tryEmit(
                UserNotice(
                    message = "Παλιά στοιχεία κάρτας υπάρχουν μόνο στη συσκευή. Για συγχρονισμό χρειάζονται νέα έγκυρα στοιχεία.",
                    details = "Ενέργεια: Μεταφορά παλιών στοιχείων κάρτας\nΚατηγορία: LEGACY_CARD_SECRET_WRITE_INCOMPATIBLE",
                    diagnosticCode = "MFH-CARD-LEGACY-WRITE-INCOMPATIBLE",
                ),
            )
            return Triple(serverPan ?: localPan, serverExpiry ?: localExpiry, serverCvv ?: localCvvText)
        }

        return when (safeApiCall { api.saveCardSecrets(session, cardId, update) }) {
            is ApiResult.Success -> {
                if (stillCurrent(session, cardId) && generation == detailRequestGeneration) {
                    val migratedPan = serverPan ?: localPan
                    val migratedExpiry = serverExpiry ?: localExpiry
                    val migratedCvv = serverCvv ?: localCvvText
                    // A partial successful server write proves only the fields it
                    // included. Keep any unreadable local cipher (or a missing
                    // counterpart of the PAN/expiry pair) until those fields
                    // are independently confirmed present on the server.
                    if (migratedPan != null && migratedExpiry != null) {
                        runCatching { cardDetailsVault.delete(cardId) }
                    }
                    // The details deletion above may suspend; navigation,
                    // offline transition or token rotation must revoke the
                    // second local deletion even after a successful server PUT.
                    if (migratedCvv != null &&
                        stillCurrent(session, cardId) &&
                        generation == detailRequestGeneration
                    ) {
                        runCatching { cvvVault.delete(cardId) }
                    }
                    Triple(migratedPan, migratedExpiry, migratedCvv)
                } else Triple(serverPan, serverExpiry, serverCvv)
            }
            is ApiResult.Failure -> Triple(serverPan ?: localPan, serverExpiry ?: localExpiry, serverCvv ?: localCvvText)
        }
    }

    private suspend fun deleteLegacyLocalCopies(
        cardId: String,
        stillAuthorized: () -> Boolean,
    ) {
        if (!stillAuthorized()) return
        runCatching { cardDetailsVault.delete(cardId) }
        // The first DataStore mutation can suspend. Never touch the second
        // encrypted store after owner/auth/navigation authority was revoked.
        if (!stillAuthorized()) return
        runCatching { cvvVault.delete(cardId) }
    }

    private fun matchesVaultAuthority(session: AuthSession, generation: Long): Boolean =
        serverAccessAllowed &&
            generation == detailRequestGeneration &&
            currentSession?.userId == session.userId &&
            currentSession?.accessToken == session.accessToken &&
            currentSession?.assuranceLevel == AssuranceLevel.AAL2 &&
            session.assuranceLevel == AssuranceLevel.AAL2

    private fun handleServerFailure(cardId: String, failure: ApiResult.Failure, message: String) {
        if (failure.kind == ApiFailureKind.AUTH_REQUIRED || failure.kind == ApiFailureKind.MFA_REQUIRED) {
            mutableState.value = CardSecretUiState.AuthRejected
            return
        }
        mutableState.value = CardSecretUiState.Failure(
            cardId = cardId,
            message = message,
            retryable = failure.retryable,
        )
        mutableNotices.tryEmit(
            UserNotice(
                message = message,
                details = buildString {
                    append("Ενέργεια: Card vault\n")
                    append("Κατηγορία: ${failure.kind}")
                    failure.statusCode?.let { append("\nHTTP: $it") }
                },
                diagnosticCode = "MFH-CARD-SECRET-${failure.kind}",
            ),
        )
    }

    private suspend fun <T> safeApiCall(block: suspend () -> ApiResult<T>): ApiResult<T> = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ApiResult.Failure(ApiFailureKind.SERVER, retryable = true)
    }

    private fun emitInvalidCardNotice(operation: String) {
        mutableNotices.tryEmit(
            UserNotice(
                message = "Η κάρτα δεν είναι διαθέσιμη.",
                details = "Ενέργεια: $operation\nΚατηγορία: INVALID_CARD_ID",
                diagnosticCode = "MFH-APP-INVALID_CARD_ID",
            ),
        )
    }

    private fun stillCurrent(session: AuthSession, cardId: String): Boolean =
        serverAccessAllowed && currentSession?.userId == session.userId &&
            currentSession?.accessToken == session.accessToken &&
            currentSession?.assuranceLevel == AssuranceLevel.AAL2 &&
            session.assuranceLevel == AssuranceLevel.AAL2 &&
            currentCardId == cardId

    private companion object {
        const val CVV_KEY_ALIAS = "myfinhub_cvv_v1"
        const val CARD_DETAILS_KEY_ALIAS = "myfinhub_card_details_v1"
        val CARD_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,159}$")
    }
}

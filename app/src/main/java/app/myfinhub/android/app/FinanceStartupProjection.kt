package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalDataIntegrity
import app.myfinhub.android.core.data.CanonicalFinanceMutation
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.projectPendingMutationPrefix
import app.myfinhub.android.core.data.applyValidatedPendingMutations
import app.myfinhub.android.core.data.PendingMutationSyncState
import app.myfinhub.android.core.data.reviewedAtomicSaveRecipeOrNull
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Non-sensitive startup phase; no owner ID, finance content, bearer or ticket. */
internal enum class FinanceStartupPhase(val label: String) {
    ATTACH("Σύνδεση ασφαλούς συνεδρίας"),
    RESTORE("Ανάγνωση τοπικής αποθήκευσης"),
    READ("Ανάκτηση από τον server"),
    PERSIST("Ασφαλής αποθήκευση"),
    PROJECT("Επεξεργασία οικονομικών δεδομένων"),
}

internal data class PreparedFinanceStartupProjection(
    val projection: CanonicalProductProjection,
    val appliedCount: Int,
    val blockedIntentId: String?,
    val pendingProjection: CanonicalProductProjection,
)

internal fun buildFinanceStartupProjection(
    document: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
    today: LocalDate,
    previous: CanonicalProductProjection?,
    continuation: LockedProductPresentation?,
): PreparedFinanceStartupProjection {
    val result = projectPendingMutationPrefix(document, pending)
    val projection = projectCanonicalProduct(result.document, today, previous, continuation)
    return PreparedFinanceStartupProjection(
        projection,
        result.appliedCount,
        result.blockedIntentId,
        // Prepare both presentation variants on the worker. Connectivity may
        // change while suspended; select the appropriate one on Main later.
        projectPendingUi(projection, document, pending, today, result.appliedCount),
    )
}

internal suspend fun prepareFinanceStartupProjection(
    document: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
    today: LocalDate,
    previous: CanonicalProductProjection?,
    continuation: LockedProductPresentation?,
): PreparedFinanceStartupProjection = withContext(Dispatchers.Default) {
    buildFinanceStartupProjection(document, pending, today, previous, continuation)
}

/** Pure preparation of a connected write; no transport, queue or presentation side effects. */
internal data class PreparedConnectedFinanceMutation(
    val document: CanonicalFinanceDocument,
    val projection: CanonicalProductProjection,
    val date: LocalDate,
)

internal suspend fun prepareConnectedFinanceMutation(
    serverDocument: CanonicalFinanceDocument,
    mutation: CanonicalFinanceMutation,
    today: LocalDate,
    previous: CanonicalProductProjection,
): PreparedConnectedFinanceMutation = withContext(Dispatchers.Default) {
    val candidate = mutation.apply(serverDocument)
    require(CanonicalDataIntegrity.validateDocument(candidate) == null) {
        "Μη έγκυρη οικονομική αλλαγή."
    }
    PreparedConnectedFinanceMutation(candidate, projectCanonicalProduct(candidate, today, previous), today)
}

/** Called only after the repository's exact next-revision receipt has been checked. */
internal suspend fun acknowledgedFinanceProjection(
    prepared: PreparedConnectedFinanceMutation,
    acknowledgedDocument: CanonicalFinanceDocument,
    today: LocalDate,
    previous: CanonicalProductProjection,
): CanonicalProductProjection = withContext(Dispatchers.Default) {
    require(acknowledgedDocument == prepared.document)
    if (today == prepared.date) prepared.projection
    else projectCanonicalProduct(acknowledgedDocument, today, previous)
}

/** Prepare an offline edit from an immutable queue without replaying its prefix twice. */
internal data class PreparedOfflineFinanceMutation(
    val intent: PendingCanonicalMutationIntent,
    val projection: CanonicalProductProjection,
)

internal suspend fun prepareOfflineFinanceMutation(
    serverDocument: CanonicalFinanceDocument,
    previousQueue: List<PendingCanonicalMutationIntent>,
    mutation: CanonicalFinanceMutation,
    intentId: String,
    today: LocalDate,
    previous: CanonicalProductProjection,
): PreparedOfflineFinanceMutation = withContext(Dispatchers.Default) {
    val prefix = applyValidatedPendingMutations(serverDocument, previousQueue)
    // Keep both the direct authoring preflight and the validated roundtrip of
    // the serialized intent; only the roundtripped document is presented.
    mutation.apply(prefix)
    val intent = PendingCanonicalMutationIntent.fromMutation(mutation, intentId)
    val candidate = applyValidatedPendingMutations(prefix, listOf(intent))
    PreparedOfflineFinanceMutation(intent, projectCanonicalProduct(candidate, today, previous))
}

/** Prepare only the selected causal batch; never stage an unsent successor. */
internal data class PreparedFinanceReplayBatch(
    val document: CanonicalFinanceDocument,
    val reviewedAtomicMutation: CanonicalFinanceMutation?,
    val stagedQueue: List<PendingCanonicalMutationIntent>,
)

internal suspend fun prepareFinanceReplayBatch(
    serverDocument: CanonicalFinanceDocument,
    queue: List<PendingCanonicalMutationIntent>,
    eligible: List<PendingCanonicalMutationIntent>,
): PreparedFinanceReplayBatch = withContext(Dispatchers.Default) {
    require(eligible.isNotEmpty() && queue.take(eligible.size) == eligible)
    val candidate = applyValidatedPendingMutations(serverDocument, eligible)
    val recipe = eligible.singleOrNull()?.asMutation()?.reviewedAtomicSaveRecipeOrNull()
    val staged = eligible.map { it.copy(syncState = PendingMutationSyncState.NEEDS_REVIEW) } +
        queue.drop(eligible.size)
    PreparedFinanceReplayBatch(candidate, recipe, staged)
}

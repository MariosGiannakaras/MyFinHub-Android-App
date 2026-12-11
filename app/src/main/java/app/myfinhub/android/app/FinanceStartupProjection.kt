package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.projectPendingMutationPrefix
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
)

internal fun buildFinanceStartupProjection(
    document: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
    today: LocalDate,
    previous: CanonicalProductProjection?,
    continuation: LockedProductPresentation?,
): PreparedFinanceStartupProjection {
    val result = projectPendingMutationPrefix(document, pending)
    return PreparedFinanceStartupProjection(
        projectCanonicalProduct(result.document, today, previous, continuation),
        result.appliedCount,
        result.blockedIntentId,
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

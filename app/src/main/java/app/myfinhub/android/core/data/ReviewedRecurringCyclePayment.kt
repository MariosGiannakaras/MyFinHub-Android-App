package app.myfinhub.android.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Isolated #713 candidate only. No ordinary writer, queue intent, or repository
 * authorization may use this until a separate reviewed production path exists. */
internal data class RecurringCyclePaymentDraft(
    val recurringId: String,
    val postingDate: String,
    val dueDate: String,
    val settled: Boolean,
    val accountId: String,
    val amount: Double,
    val note: String = "",
    val duplicateConfirmed: Boolean = false,
)

private fun monthDistance(from: LocalDate, to: LocalDate): Int =
    (to.year - from.year) * 12 + to.monthValue - from.monthValue

/** A date selects a cycle month, not the bank's posting date. Historical
 * evidence may survive cadence changes. Without an anchor do not invent one. */
internal fun CanonicalFinanceDocument.requireKnownRecurringCycle(
    item: CanonicalRecurringItem, due: LocalDate,
) {
    val history = canonicalAttributedRecurringPayments(item.id)
    require(history.none { it.invalidCycle }) { "Το ιστορικό κύκλων χρειάζεται έλεγχο." }
    if (history.any { it.effectiveCycleDate?.let { day -> YearMonth.from(day) == YearMonth.from(due) } == true }) return
    val anchor = item.firstExpectedDate?.let(::strictRecurringDate) ?: return
    val distance = monthDistance(anchor, due)
    require(distance >= 0 && distance % item.recurrenceMonths == 0) {
        "Η ημερομηνία δεν αντιστοιχεί σε γνωστό κύκλο του παγίου."
    }
}

private fun CanonicalAttributedRecurringPayment.matchesReviewedCycle(
    item: CanonicalRecurringItem, due: LocalDate,
): Boolean {
    val day = effectiveCycleDate ?: return false
    val distance = monthDistance(due, day)
    return if (hasCycleMetadata) distance == 0 else distance in 0 until item.recurrenceMonths
}

/** As on Web, warning for a settled selected cycle OR same cash day and amount.
 * Partial payments of distinct amounts remain independent actual expenses. */
internal fun CanonicalFinanceDocument.recurringCycleDuplicateWarning(
    item: CanonicalRecurringItem, due: LocalDate, posting: LocalDate, cents: Long,
): Boolean = canonicalAttributedRecurringPayments(item.id).any {
    (it.settlesCycle && it.matchesReviewedCycle(item, due)) ||
        (it.date == posting && it.amount?.let(::exactCanonicalMoneyCentsOrNull) == cents)
}

private fun CanonicalFinanceDocument.hasRecurringPaymentLegacyId(id: String): Boolean =
    (seed.array("transactions") + state.array("customTransactions")).filterIsInstance<JsonObject>()
        .any { it.string("id") == id } || effectiveLegacyTransactions().any { it.id == id }

private fun CanonicalFinanceDocument.buildCyclePaymentEvent(
    draft: RecurringCyclePaymentDraft, eventId: String, nowIso: String,
): JsonObject {
    require(eventId.isNotBlank() && eventId == eventId.trim())
    require(!hasRecurringPaymentLegacyId(eventId) && eventId !in sharedPurchaseProtectedEventIds())
    Instant.parse(nowIso)
    val posting = requireNotNull(strictRecurringDate(draft.postingDate))
    val due = requireNotNull(strictRecurringDate(draft.dueDate))
    val cents = requireNotNull(exactCanonicalMoneyCentsOrNull(draft.amount)).also { require(it > 0) }
    val item = requireNotNull(allCanonicalRecurringItems().singleOrNull { it.id == draft.recurringId })
    require(item.effectiveStatus == "active") { "Το πάγιο δεν είναι ενεργό." }
    requireKnownRecurringCycle(item, due)
    require(draft.duplicateConfirmed || !recurringCycleDuplicateWarning(item, due, posting, cents)) {
        "Υπάρχει πιθανή διπλή πληρωμή. Χρειάζεται ρητή επιβεβαίωση."
    }
    val ordinary = createCanonicalTransactionEntryMutation(this, CanonicalTransactionEntryDraft(
        kind = "expense", date = draft.postingDate, amount = centsToMoney(cents),
        note = draft.note.trim().ifBlank { "Πληρωμή: ${item.name}" },
        accountId = draft.accountId, category = item.category, subcategory = item.subcategory,
        recurringId = item.id,
    ), eventId, nowIso) as AppendCanonicalEvent
    // Rules must not retarget an explicitly reviewed payment or change its cash movement.
    val event = ordinary.event
    require(ordinary.linkedFee == null && event.string("kind") == "expense" &&
        event.string("id") == eventId && event.string("recurringId") == item.id &&
        event.string("accountId") == draft.accountId && event.string("date") == draft.postingDate &&
        event.number("amount")?.let(::exactCanonicalMoneyCentsOrNull) == cents)
    require(event.array("legs").size == 1 && (event.array("legs").single() as? JsonObject)?.let {
        it.string("accountId") == draft.accountId &&
            it.number("amount")?.let(::exactCanonicalMoneyCentsOrNull) == -cents
    } == true)
    require(listOf("funding", "parts", "sharedPurchaseGroupId", "repaymentForEventId",
        "loanId", "feeForEventId", "recurringCycle").none { it in event })
    return event.updated("recurringCycle", JsonObject(mapOf(
        "dueDate" to JsonPrimitive(draft.dueDate), "settled" to JsonPrimitive(draft.settled),
    )))
}

/** Keep the exact reviewed source and all attributed history. A changed definition
 * or a concurrent payment cannot silently reuse the previous approval.
 * This is a pure candidate, NOT a CanonicalFinanceMutation and NOT persisted. */
internal class ReviewedRecurringCyclePayment private constructor(
    private val draft: RecurringCyclePaymentDraft,
    private val eventId: String,
    private val nowIso: String,
    private val expectedSource: CanonicalRecurringEditSource,
    private val expectedPayments: List<CanonicalAttributedRecurringPayment>,
    val event: JsonObject,
) {
    fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean {
        if (document.hasRecurringPaymentLegacyId(eventId) ||
            eventId in document.sharedPurchaseProtectedEventIds() ||
            (document.state["events"] != null && document.state["events"] !is JsonArray)) return false
        val rows = document.state.array("events").filterIsInstance<JsonObject>()
            .filter { it.string("id") == eventId }
        return rows.singleOrNull()?.let { sameExpenseSnapshot(it, event) } == true
    }

    fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        if (candidateSatisfiedBy(document)) return document
        require(document.state["events"] == null || document.state["events"] is JsonArray)
        require(document.state.array("events").none { (it as? JsonObject)?.string("id") == eventId })
        require(document.canonicalRecurringEditSource(draft.recurringId) == expectedSource &&
            document.canonicalAttributedRecurringPayments(draft.recurringId) == expectedPayments) {
            "Το πάγιο ή οι πληρωμές του άλλαξαν. Έλεγξε ξανά."
        }
        // Re-run the exact recipe so account/rule changes cannot alter the approved posting.
        require(document.buildCyclePaymentEvent(draft, eventId, nowIso) == event)
        return document.copy(raw = document.raw.updated("state",
            document.state.updated("events", JsonArray(document.state.array("events") + event)))
            .updated("updatedAt", JsonPrimitive(nowIso))).also {
            require(candidateSatisfiedBy(it))
        }
    }

    companion object {
        internal fun prepare(
            document: CanonicalFinanceDocument, draft: RecurringCyclePaymentDraft,
            eventId: String, nowIso: String,
        ): ReviewedRecurringCyclePayment {
            require(document.state["events"] == null || document.state["events"] is JsonArray)
            require(document.state.array("events").none { (it as? JsonObject)?.string("id") == eventId })
            val source = requireNotNull(document.canonicalRecurringEditSource(draft.recurringId))
            require(source.row.string("id") == draft.recurringId)
            val history = document.canonicalAttributedRecurringPayments(draft.recurringId)
            val event = document.buildCyclePaymentEvent(draft, eventId, nowIso)
            return ReviewedRecurringCyclePayment(draft,eventId,nowIso,source,history,event)
        }
    }
}

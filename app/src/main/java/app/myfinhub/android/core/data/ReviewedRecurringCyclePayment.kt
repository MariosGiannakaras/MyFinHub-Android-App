package app.myfinhub.android.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Explicit cycle writes require their own deployment gate, separate from ordinary
 * expense appends and the two earlier atomic finance contracts. */
internal const val RECURRING_CYCLE_WRITES_ENABLED = false
internal const val RECURRING_CYCLE_DEPLOYMENT_PENDING =
    "Η καταχώριση κύκλων παγίων δεν είναι ακόμη διαθέσιμη για αποθήκευση."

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
        .any { it.string("id") == id } || legacyAllocationRows(includeDeleted = true).any { it.string("id") == id } ||
        id in state.obj("overrides") || id in state.obj("reviewDecisions") ||
        effectiveLegacyTransactions().any { it.id == id }

private fun CanonicalFinanceDocument.buildCyclePaymentEvent(
    draft: RecurringCyclePaymentDraft, eventId: String, nowIso: String,
): JsonObject {
    require(eventId.isNotBlank() && eventId == eventId.trim())
    require(!hasRecurringPaymentLegacyId(eventId) && eventId !in sharedPurchaseProtectedEventIds() &&
        !hasCyclePaymentReverseReference(eventId))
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

private fun CanonicalFinanceDocument.hasCyclePaymentReverseReference(id: String): Boolean =
    state.array("events").filterIsInstance<JsonObject>().any { it.string("feeForEventId") == id } ||
        state.array("scheduled").filterIsInstance<JsonObject>().any {
            it.string("completedEventId") == id || it.string("eventId") == id
        }

private fun JsonObject.cycleText(key: String): String =
    requireNotNull((get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content)

private fun JsonObject.cycleBoolean(key: String): Boolean =
    when ((get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.content) {
        "true" -> true
        "false" -> false
        else -> throw IllegalArgumentException("Invalid cycle boolean.")
    }

private fun RecurringCyclePaymentDraft.toWire() = JsonObject(mapOf(
    "recurringId" to JsonPrimitive(recurringId), "postingDate" to JsonPrimitive(postingDate),
    "dueDate" to JsonPrimitive(dueDate), "settled" to JsonPrimitive(settled),
    "accountId" to JsonPrimitive(accountId), "amount" to JsonPrimitive(amount),
    "note" to JsonPrimitive(note), "duplicateConfirmed" to JsonPrimitive(duplicateConfirmed),
))

private fun JsonObject.toCycleDraft(): RecurringCyclePaymentDraft {
    require(keys == setOf("recurringId","postingDate","dueDate","settled","accountId","amount","note","duplicateConfirmed"))
    require((get("amount") as? JsonPrimitive)?.isString == false)
    val amount = requireNotNull(number("amount"))
    require((exactCanonicalMoneyCentsOrNull(amount) ?: 0L) > 0L)
    return RecurringCyclePaymentDraft(cycleText("recurringId"),cycleText("postingDate"),cycleText("dueDate"),
        cycleBoolean("settled"),cycleText("accountId"),amount,cycleText("note"),cycleBoolean("duplicateConfirmed"))
}

/** Fence both the effective definition and actual attributed history. Include
 * complete raw linked event rows rather than only their rounded projections. */
internal fun CanonicalFinanceDocument.cyclePaymentReview(recurringId: String): JsonObject {
    val source = requireNotNull(canonicalRecurringEditSource(recurringId))
    require(source.row.string("id") == recurringId)
    val raw = state.array("events")
    require("events" !in state || state["events"] is JsonArray)
    require(raw.all { it is JsonObject })
    val linked = raw.filterIsInstance<JsonObject>().filter { it.string("recurringId") == recurringId }
    val ids = linked.map { it.string("id") }
    require(ids.all { !it.isNullOrBlank() } && ids.distinct().size == ids.size &&
        ids.all { id -> raw.count { (it as JsonObject).string("id") == id } == 1 })
    val attributed = canonicalAttributedRecurringPayments(recurringId)
    require(attributed.none { it.invalidCycle })
    return JsonObject(mapOf(
        "source" to source.row, "seeded" to JsonPrimitive(source.seeded),
        "linked" to JsonArray(linked),
        "payments" to JsonArray(attributed.map { payment -> JsonObject(buildMap {
            put("id", JsonPrimitive(payment.id))
            put("date", JsonPrimitive(payment.date.toString()))
            put("createdAt", JsonPrimitive(payment.createdAt))
            payment.amount?.let { put("amount", JsonPrimitive(it)) }
            payment.legacyTransactionId?.let { put("legacyTransactionId", JsonPrimitive(it)) }
            put("hasCycleMetadata", JsonPrimitive(payment.hasCycleMetadata))
            payment.cycleDueDate?.let { put("cycleDueDate", JsonPrimitive(it.toString())) }
            payment.cycleSettled?.let { put("cycleSettled", JsonPrimitive(it)) }
        }) }),
    ))
}

/** One durable exact reviewed append. A serialized recipe is never a generic
 * raw save. Candidate methods are available for isolated tests while the
 * production apply and receipt remain closed. */
internal class ReviewedRecurringCyclePayment private constructor(
    val payload: JsonObject,
) : CanonicalFinanceMutation {
    private val draft = (payload["draft"] as JsonObject).toCycleDraft()
    val eventId = payload.cycleText("eventId")
    private val nowIso = payload.cycleText("nowIso")
    private val before = payload["before"] as JsonObject
    val event = payload["event"] as JsonObject
    override val description = "Πληρωμή κύκλου παγίου"

    init {
        require(payload.keys == setOf("draft","eventId","nowIso","before","event"))
        require(before.keys == setOf("source","seeded","linked","payments"))
        require((before["source"] as JsonObject).cycleText("id") == draft.recurringId)
        before.cycleBoolean("seeded")
        require(before["linked"] is JsonArray && before["payments"] is JsonArray)
        require(eventId.isNotBlank() && eventId == eventId.trim() && draft.recurringId.isNotBlank())
        Instant.parse(nowIso)
        require(strictRecurringDate(draft.postingDate) != null && strictRecurringDate(draft.dueDate) != null)
        require(event.cycleText("id") == eventId && event.cycleText("kind") == "expense" &&
            event.cycleText("date") == draft.postingDate && event.cycleText("recurringId") == draft.recurringId &&
            event.cycleText("accountId") == draft.accountId && event.cycleText("createdAt") == nowIso &&
            event.cycleText("updatedAt") == nowIso)
        val cents = requireNotNull(exactCanonicalMoneyCentsOrNull(draft.amount))
        require(event.strictAllocationCents() == cents && event.array("legs").size == 1)
        val leg = event.array("legs").single() as JsonObject
        require(leg.cycleText("accountId") == draft.accountId && leg.strictAllocationCents() == -cents)
        val cycle = event["recurringCycle"] as JsonObject
        require(cycle.keys == setOf("dueDate","settled") && cycle.cycleText("dueDate") == draft.dueDate &&
            cycle.cycleBoolean("settled") == draft.settled)
        require(listOf("funding","parts","sharedPurchaseGroupId","repaymentForEventId","loanId","feeForEventId")
            .none { it in event })
    }

    fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        require(!document.hasRecurringPaymentLegacyId(eventId) && !document.hasCyclePaymentReverseReference(eventId) &&
            eventId !in document.sharedPurchaseProtectedEventIds())
        val rows = document.state.array("events").filterIsInstance<JsonObject>()
            .filter { it.string("id") == eventId }
        rows.singleOrNull()?.let { sameExpenseSnapshot(it, event) } == true
    }.getOrDefault(false)

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        RECURRING_CYCLE_WRITES_ENABLED && candidateSatisfiedBy(document)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(RECURRING_CYCLE_WRITES_ENABLED) { RECURRING_CYCLE_DEPLOYMENT_PENDING }
        return applyCandidate(document)
    }

    fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        if (candidateSatisfiedBy(document)) return document
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        require(document.state.array("events").none { (it as? JsonObject)?.string("id") == eventId })
        require(sameExpenseSnapshot(document.cyclePaymentReview(draft.recurringId), before)) {
            "Το πάγιο ή οι πληρωμές του άλλαξαν. Έλεγξε ξανά."
        }
        // Validate existing historical links; this candidate can only append
        // the single checked event, never edit definitions, groups or other rows.
        document.requireValidChangedLegacyAllocations(document)
        require(sameExpenseSnapshot(document.buildCyclePaymentEvent(draft, eventId, nowIso), event))
        return document.copy(raw = document.raw.updated("state",
            document.state.updated("events", JsonArray(document.state.array("events") + event)))
            .updated("updatedAt", JsonPrimitive(nowIso))).also {
            require(candidateSatisfiedBy(it))
        }
    }

    companion object {
        internal fun fromPayload(payload: JsonObject) = ReviewedRecurringCyclePayment(payload)
        internal fun prepare(
            document: CanonicalFinanceDocument, draft: RecurringCyclePaymentDraft,
            eventId: String, nowIso: String,
        ): ReviewedRecurringCyclePayment {
            require(CanonicalDataIntegrity.validateDocument(document) == null)
            require(document.state.array("events").none { (it as? JsonObject)?.string("id") == eventId })
            val before = document.cyclePaymentReview(draft.recurringId)
            val event = document.buildCyclePaymentEvent(draft, eventId, nowIso)
            return ReviewedRecurringCyclePayment(JsonObject(mapOf(
                "draft" to draft.toWire(), "eventId" to JsonPrimitive(eventId),
                "nowIso" to JsonPrimitive(nowIso), "before" to before, "event" to event,
            ))).also { it.applyCandidate(document) }
        }
    }
}

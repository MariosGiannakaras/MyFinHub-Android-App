package app.myfinhub.android.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Web #702 deployed the #713 recurring cycle and dated-price contract in
 * v1.7.6 at f0441fd31fb60b0b8bd82a83ef9588c86489c876. Only the dedicated
 * reviewed recipes may change protected cycles, prices and definitions. */
internal const val RECURRING_CYCLE_WRITES_ENABLED = true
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
    editingId: String? = null,
): Boolean = canonicalAttributedRecurringPayments(item.id).any {
    it.id != editingId && ((it.settlesCycle && it.matchesReviewedCycle(item, due)) ||
        (it.date == posting && it.amount?.let(::exactCanonicalMoneyCentsOrNull) == cents))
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

/** Only a structurally proven, explicitly linked ordinary cash expense can be
 * corrected here. Unknown top-level metadata is preserved, not reinterpreted. */
private fun JsonObject.existingCycleDraft(): RecurringCyclePaymentDraft {
    require(cycleText("kind") == "expense")
    require(listOf("funding","parts","sharedPurchaseGroupId","repaymentForEventId",
        "loanId","feeForEventId","statementId","cardId","fromAccountId","toAccountId").none { it in this })
    val id = cycleText("id")
    require(id.isNotBlank() && id == id.trim())
    val account = cycleText("accountId")
    require(account.isNotBlank() && account == account.trim() && account != CREDIT_ACCOUNT_ID)
    val cents = requireNotNull(strictAllocationCents()).also { require(it > 0) }
    val legs = this["legs"] as JsonArray
    val leg = legs.single() as JsonObject
    require(leg.keys == setOf("accountId","amount") &&
        leg.cycleText("accountId") == account && leg.strictAllocationCents() == -cents)
    require(listOf("savingAmount","receivableDelta","creditDelta").all {
        it !in this || strictZero(it)
    })
    val cycle = this["recurringCycle"] as JsonObject
    require(cycle.keys == setOf("dueDate","settled"))
    val due = cycle.cycleText("dueDate")
    val posting = cycleText("date")
    require(strictRecurringDate(due) != null && strictRecurringDate(posting) != null)
    val recurringId = cycleText("recurringId")
    require(recurringId.isNotBlank() && recurringId == recurringId.trim())
    Instant.parse(cycleText("createdAt"))
    Instant.parse(string("updatedAt") ?: cycleText("createdAt"))
    return RecurringCyclePaymentDraft(recurringId,posting,due,cycle.cycleBoolean("settled"),
        account,centsToMoney(cents),string("note").orEmpty())
}

private fun JsonObject.strictZero(key: String) =
    (get(key) as? JsonPrimitive)?.isString == false && number(key) == 0.0

internal fun CanonicalFinanceDocument.requireCycleTarget(expected: JsonObject): RecurringCyclePaymentDraft {
    val draft = expected.existingCycleDraft()
    val id = expected.cycleText("id")
    require(!hasRecurringPaymentLegacyId(id) && !hasCyclePaymentReverseReference(id) &&
        id !in sharedPurchaseProtectedEventIds())
    val actual = state.array("events").filterIsInstance<JsonObject>().singleOrNull { it.string("id") == id }
    require(actual != null && sameExpenseSnapshot(actual,expected)) { "Η πληρωμή άλλαξε. Έλεγξε ξανά." }
    require(allCanonicalRecurringItems().count { it.id == draft.recurringId } == 1)
    return draft
}

/** Capture only an actionable explicit expense; malformed or ambiguous rows
 * remain read-only. Complete reviewed history is retained for stale UI checks. */
internal fun CanonicalFinanceDocument.captureRecurringCycleActivityReview(id: String): JsonObject? = runCatching {
    val event = state.array("events").filterIsInstance<JsonObject>().single { it.string("id") == id }
    val draft = requireCycleTarget(event)
    cyclePaymentReview(draft.recurringId).updated("selectedEvent",event)
}.getOrNull()

private fun CanonicalFinanceDocument.correctCycleEvent(
    expected: JsonObject, draft: RecurringCyclePaymentDraft, nowIso: String,
): JsonObject {
    val old = requireCycleTarget(expected)
    require(draft.recurringId == old.recurringId)
    require(Instant.parse(nowIso) > Instant.parse(expected.string("updatedAt") ?: expected.cycleText("createdAt")))
    val posting = requireNotNull(strictRecurringDate(draft.postingDate))
    val due = requireNotNull(strictRecurringDate(draft.dueDate))
    val cents = requireNotNull(exactCanonicalMoneyCentsOrNull(draft.amount)).also { require(it > 0) }
    val item = allCanonicalRecurringItems().single { it.id == draft.recurringId }
    // A confirmed historical target remains valid after schedule/lifecycle changes.
    if (due.toString() != old.dueDate) requireKnownRecurringCycle(item,due)
    require(draft.duplicateConfirmed || !recurringCycleDuplicateWarning(item,due,posting,cents,expected.cycleText("id"))) {
        "Υπάρχει πιθανή διπλή πληρωμή. Χρειάζεται ρητή επιβεβαίωση."
    }
    require(draft.accountId == old.accountId || (draft.accountId != CREDIT_ACCOUNT_ID &&
        canonicalAccounts().singleOrNull { it.id == draft.accountId }?.kind?.let { it != "credit" } == true))
    return correctedCycleRow(expected,draft,nowIso)
}

/** Rebuild owned fields identically when validating a restored queue recipe.
 * An already-present receipt cannot authorize modified unowned metadata. */
private fun correctedCycleRow(
    expected: JsonObject, draft: RecurringCyclePaymentDraft, nowIso: String,
): JsonObject {
    val cents = requireNotNull(exactCanonicalMoneyCentsOrNull(draft.amount)).also { require(it > 0) }
    val corrected = expected.updated("date",JsonPrimitive(draft.postingDate))
        .updated("amount",JsonPrimitive(centsToMoney(cents)))
        .updated("accountId",JsonPrimitive(draft.accountId))
        .updated("note",JsonPrimitive(draft.note.trim()))
        .updated("legs",JsonArray(listOf(JsonObject(mapOf(
            "accountId" to JsonPrimitive(draft.accountId),"amount" to JsonPrimitive(-centsToMoney(cents)),
        )))))
        .updated("recurringCycle",JsonObject(mapOf(
            "dueDate" to JsonPrimitive(draft.dueDate),"settled" to JsonPrimitive(draft.settled),
        ))).updated("updatedAt",JsonPrimitive(nowIso))
    corrected.existingCycleDraft()
    return corrected
}

/** One durable exact reviewed append, correction or removal. A serialized recipe is never a generic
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
    private val operation = payload.string("operation") ?: "append"
    private val expected = payload["expected"] as? JsonObject
    val isRemoval get() = operation == "remove"
    override val description = when (operation) {
        "remove" -> "Διαγραφή πληρωμής παγίου"
        "correct" -> "Διόρθωση πληρωμής παγίου"
        else -> "Πληρωμή κύκλου παγίου"
    }

    init {
        require(operation in setOf("append","correct","remove"))
        require(payload.keys == setOf("draft","eventId","nowIso","before","event") +
            (if (operation == "append") emptySet() else setOf("operation","expected")))
        require((operation == "append") == (expected == null))
        require(before.keys == setOf("source","seeded","linked","payments"))
        require((before["source"] as JsonObject).cycleText("id") == draft.recurringId)
        before.cycleBoolean("seeded")
        require(before["linked"] is JsonArray && before["payments"] is JsonArray)
        require(eventId.isNotBlank() && eventId == eventId.trim() && draft.recurringId.isNotBlank())
        Instant.parse(nowIso)
        require(strictRecurringDate(draft.postingDate) != null && strictRecurringDate(draft.dueDate) != null)
        require(event.cycleText("id") == eventId && event.cycleText("kind") == "expense" &&
            event.cycleText("date") == draft.postingDate && event.cycleText("recurringId") == draft.recurringId &&
            event.cycleText("accountId") == draft.accountId)
        if (expected == null) {
            require(event.cycleText("createdAt") == nowIso && event.cycleText("updatedAt") == nowIso)
        } else {
            val old = expected.existingCycleDraft()
            require(expected.cycleText("id") == eventId && old.recurringId == draft.recurringId)
            require((before["linked"] as JsonArray).filterIsInstance<JsonObject>()
                .singleOrNull { it.string("id") == eventId }?.let { sameExpenseSnapshot(it,expected) } == true)
            require(Instant.parse(nowIso) > Instant.parse(expected.string("updatedAt") ?: expected.cycleText("createdAt")))
            if (isRemoval) require(sameExpenseSnapshot(event,expected) && draft == old)
            else require(sameExpenseSnapshot(correctedCycleRow(expected,draft,nowIso),event))
        }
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
        if (isRemoval) {
            // Absence alone is not a receipt: require the reviewed remaining
            // linked history and service source, with no identity collision.
            val remaining = before.updated("linked",JsonArray((before["linked"] as JsonArray)
                .filterNot { (it as JsonObject).string("id") == eventId }))
                .updated("payments",JsonArray((before["payments"] as JsonArray)
                    .filterNot { (it as JsonObject).string("id") == eventId }))
            rows.isEmpty() && sameExpenseSnapshot(document.cyclePaymentReview(draft.recurringId),remaining)
        } else rows.singleOrNull()?.let { sameExpenseSnapshot(it, event) } == true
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
        require(sameExpenseSnapshot(document.cyclePaymentReview(draft.recurringId), before)) {
            "Το πάγιο ή οι πληρωμές του άλλαξαν. Έλεγξε ξανά."
        }
        document.requireValidChangedLegacyAllocations(document)
        val rows = document.state.array("events")
        val next = if (expected == null) {
            require(rows.none { (it as? JsonObject)?.string("id") == eventId })
            require(sameExpenseSnapshot(document.buildCyclePaymentEvent(draft,eventId,nowIso),event))
            rows + event
        } else {
            document.requireCycleTarget(expected)
            if (isRemoval) rows.filterNot { (it as? JsonObject)?.string("id") == eventId }
            else {
                require(sameExpenseSnapshot(document.correctCycleEvent(expected,draft,nowIso),event))
                rows.map { if ((it as? JsonObject)?.string("id") == eventId) event else it }
            }
        }
        return document.copy(raw = document.raw.updated("state",
            document.state.updated("events", JsonArray(next)))
            .updated("updatedAt", JsonPrimitive(nowIso))).also {
            require(candidateSatisfiedBy(it))
        }
    }

    companion object {
        internal fun fromPayload(payload: JsonObject) = ReviewedRecurringCyclePayment(payload)

        internal fun correct(document: CanonicalFinanceDocument, expected: JsonObject,
                             draft: RecurringCyclePaymentDraft, nowIso: String): ReviewedRecurringCyclePayment {
            val event = document.correctCycleEvent(expected,draft,nowIso)
            return existing(document,expected,draft,nowIso,"correct",event)
        }

        internal fun remove(document: CanonicalFinanceDocument, expected: JsonObject,
                            nowIso: String): ReviewedRecurringCyclePayment {
            val draft = document.requireCycleTarget(expected)
            return existing(document,expected,draft,nowIso,"remove",expected)
        }

        private fun existing(document: CanonicalFinanceDocument, expected: JsonObject,
                             draft: RecurringCyclePaymentDraft, nowIso: String,
                             operation: String, event: JsonObject): ReviewedRecurringCyclePayment =
            ReviewedRecurringCyclePayment(JsonObject(mapOf(
                "draft" to draft.toWire(), "eventId" to JsonPrimitive(expected.cycleText("id")),
                "nowIso" to JsonPrimitive(nowIso),"before" to document.cyclePaymentReview(draft.recurringId),
                "event" to event,"operation" to JsonPrimitive(operation),"expected" to expected,
            ))).also { it.applyCandidate(document) }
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

package app.myfinhub.android.core.data

import java.time.LocalDate
import java.text.Collator
import java.util.Locale
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

data class CanonicalReconciliationCandidate(
    val id: String,
    val date: String,
    val note: String,
    val amountCents: Long,
    val origin: String,
    val sameAmount: Boolean,
)

data class CanonicalReconciliationPreview(
    val accountId: String,
    val date: String,
    val expectedBalanceCents: Long,
    val verifiedBalanceCents: Long? = null,
    val statementMovementCents: Long? = null,
    val differenceCents: Long? = null,
    val duplicateOnDate: Boolean = false,
    val candidates: List<CanonicalReconciliationCandidate> = emptyList(),
    val matchingCandidates: Int = 0,
) {
    fun problem(confirmed: Boolean): String? = when {
        duplicateOnDate -> "Υπάρχει ήδη διόρθωση για αυτόν τον λογαριασμό και την ημέρα."
        differenceCents == null -> "Συμπλήρωσε έγκυρο πραγματικό υπόλοιπο."
        differenceCents == 0L -> "Δεν υπάρχει διαφορά υπολοίπου. Δεν δημιουργείται κίνηση."
        !confirmed -> "Επιβεβαίωσε ότι έλεγξες το πραγματικό υπόλοιπο και τις υπάρχουσες κινήσεις."
        else -> null
    }

    /** Immutable local intent evidence, not fields in the shared FinanceEvent. */
    internal fun toJson(): JsonObject = JsonObject(buildMap {
        put("accountId", JsonPrimitive(accountId))
        put("date", JsonPrimitive(date))
        put("expectedBalanceCents", JsonPrimitive(expectedBalanceCents))
        verifiedBalanceCents?.let { put("verifiedBalanceCents", JsonPrimitive(it)) }
        statementMovementCents?.let { put("statementMovementCents", JsonPrimitive(it)) }
        differenceCents?.let { put("differenceCents", JsonPrimitive(it)) }
        put("duplicateOnDate", JsonPrimitive(duplicateOnDate))
        put("matchingCandidates", JsonPrimitive(matchingCandidates))
        put("candidates", JsonArray(candidates.map { row ->
            JsonObject(mapOf("id" to JsonPrimitive(row.id), "date" to JsonPrimitive(row.date),
                "note" to JsonPrimitive(row.note), "amountCents" to JsonPrimitive(row.amountCents),
                "origin" to JsonPrimitive(row.origin), "sameAmount" to JsonPrimitive(row.sameAmount)))
        }))
    })
}

/** Web manualReconciliation.ts: as-of balance and review evidence, never automatic matching. */
fun CanonicalFinanceDocument.manualReconciliationPreview(
    accountId: String,
    date: String,
    verifiedBalanceCents: Long? = null,
    statementMovementCents: Long? = null,
    editingEventId: String? = null,
): CanonicalReconciliationPreview {
    val asOf = LocalDate.parse(date)
    require(date.matches(Regex("""\d{4}-\d{2}-\d{2}""")) && asOf.toString() == date)
    require(accountId.isNotBlank() && accountId == accountId.trim() && accountId != CREDIT_ACCOUNT_ID &&
        canonicalAccounts().singleOrNull { it.id == accountId }?.kind?.let { it != "credit" } == true)
    require(verifiedBalanceCents == null || verifiedBalanceCents in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS)
    require(statementMovementCents == null || statementMovementCents in 1..MAX_SAFE_CANONICAL_CENTS)
    val rawEvents = state.array("events")
    val considered = if (editingEventId == null) this else {
        require(rawEvents.filterIsInstance<JsonObject>().singleOrNull { it.string("id") == editingEventId }
            ?.string("kind") == "reconciliation" &&
            effectiveLegacyTransactions().none { it.id == editingEventId })
        copy(raw = raw.updated("state", state.updated("events",
            JsonArray(rawEvents.filterNot { (it as? JsonObject)?.string("id") == editingEventId }))))
    }
    val expected = moneyToCents(considered.accountBalances(date)[accountId] ?: 0.0)
    val difference = verifiedBalanceCents?.minus(expected)
    require(difference == null || difference in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS)
    val from = asOf.minusDays(7).toString()
    val candidates = mutableListOf<CanonicalReconciliationCandidate>()
    fun candidate(id: String, day: String, note: String, cents: Long?, origin: String) {
        if (cents == null || cents == 0L || cents !in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS) return
        candidates += CanonicalReconciliationCandidate(id, day, note.take(100), cents, origin,
            statementMovementCents != null && abs(cents) == statementMovementCents)
    }
    for (event in considered.canonicalEvents().filter { it.date in from..date }) {
        val delta = runCatching {
            event.legs.filter { it.accountId == accountId }.fold(0L) { total, leg ->
                Math.addExact(total, moneyToCents(leg.amount))
            }
        }.getOrNull()
        candidate(event.id, event.date, event.note.ifEmpty { event.kind }, delta, "event")
    }
    for (tx in considered.effectiveLegacyTransactions().filter { it.date in from..date }) {
        val amount = when {
            tx.type == "transfer" && tx.toAccountId == accountId -> tx.amount
            tx.type == "transfer" && tx.fromAccountId == accountId -> -tx.amount
            tx.type != "transfer" && tx.accountId == accountId -> if (tx.type == "expense") -tx.amount else tx.amount
            else -> 0.0
        }
        candidate(tx.id, tx.date, tx.note.ifEmpty { tx.type }, runCatching { moneyToCents(amount) }.getOrNull(), "legacy")
    }
    val collator = Collator.getInstance(Locale.US)
    val sorted = candidates.sortedWith(compareByDescending<CanonicalReconciliationCandidate> { it.sameAmount }
        .thenByDescending { it.date }.thenComparator { a, b -> collator.compare(a.id, b.id) })
    val duplicate = considered.canonicalEvents().any {
        it.kind == "reconciliation" && it.accountId == accountId && it.date == date
    }
    return CanonicalReconciliationPreview(accountId, date, expected, verifiedBalanceCents,
        statementMovementCents, difference, duplicate, sorted.take(8), candidates.count { it.sameAmount })
}

internal fun CanonicalFinanceDocument.reconciliationAppendSatisfied(event: JsonObject): Boolean {
    val id = event.string("id")?.takeIf(String::isNotBlank) ?: return false
    val current = state.array("events").filterIsInstance<JsonObject>().singleOrNull { it.string("id") == id }
    return current != null && effectiveLegacyTransactions().none { it.id == id } &&
        sameExpenseSnapshot(current, event)
}

private val reconciliationEventKeys = setOf("id", "kind", "date", "amount", "note", "accountId", "legs",
    "savingAmount", "receivableDelta", "creditDelta", "source", "createdAt", "updatedAt")

private fun reconciliationLeg(accountId: String, delta: Long) =
    JsonArray(listOf(JsonObject(mapOf("accountId" to JsonPrimitive(accountId),
        "amount" to JsonPrimitive(centsToMoney(delta))))))

/** Recognize only the canonical single signed ledger leg, not arbitrary historical adjustments. */
internal fun reconciliationCorrectionDelta(raw: JsonObject): Long? = runCatching {
    require(raw.string("kind") == "reconciliation")
    require(raw.keys.all { it in reconciliationEventKeys || it in setOf("category", "subcategory") })
    require(raw.string("id")?.let { it.isNotBlank() && it == it.trim() } == true)
    val date = requireNotNull(raw.string("date"))
    require(LocalDate.parse(date).toString() == date && date.matches(Regex("""\d{4}-\d{2}-\d{2}""")))
    val account = requireNotNull(raw.string("accountId"))
    require(account.isNotBlank() && account == account.trim() && account != CREDIT_ACCOUNT_ID)
    val leg = (raw["legs"] as JsonArray).single() as JsonObject
    val delta = moneyToCents(requireNotNull(leg.number("amount")))
    require(delta != 0L && sameExpenseSnapshot(requireNotNull(raw["amount"]), JsonPrimitive(centsToMoney(abs(delta)))))
    require(sameExpenseSnapshot(requireNotNull(raw["legs"]), reconciliationLeg(account, delta)))
    require(listOf("savingAmount", "receivableDelta", "creditDelta").all { key ->
        raw[key]?.let { sameExpenseSnapshot(it, JsonPrimitive(0.0)) } ?: true
    })
    delta
}.getOrNull()

internal fun reconciliationCorrectionFields(raw: JsonObject): CanonicalEventCorrectionFields? =
    reconciliationCorrectionDelta(raw)?.let {
        CanonicalEventCorrectionFields(centsToMoney(abs(it)), accountId = raw.string("accountId"))
    }

private fun reviewedReconciliationDelta(review: JsonObject, accountId: String, date: String): Long {
    require(review.string("accountId") == accountId && review.string("date") == date)
    fun cents(key: String) = requireNotNull((review[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull)
        .also { require(it in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS) }
    val delta = cents("differenceCents")
    require(delta != 0L && delta == cents("verifiedBalanceCents") - cents("expectedBalanceCents") &&
        review["duplicateOnDate"] == JsonPrimitive(false))
    review["statementMovementCents"]?.let { require(cents("statementMovementCents") > 0) }
    return delta
}

internal fun CanonicalFinanceDocument.validateReconciliationReplay(
    event: JsonObject, review: JsonObject?, editingEventId: String? = null,
) {
    requireNotNull(review) { "Η διόρθωση απαιτεί νέο έλεγχο υπολοίπου." }
    val id = requireNotNull(event.string("id"))
    require(effectiveLegacyTransactions().none { it.id == id })
    require(editingEventId == null || editingEventId == id)
    val accountId = requireNotNull(event.string("accountId"))
    val date = requireNotNull(event.string("date"))
    val delta = reviewedReconciliationDelta(review, accountId, date)
    val verified = requireNotNull((review["verifiedBalanceCents"] as? JsonPrimitive)?.longOrNull)
    val movement = review["statementMovementCents"]?.let { requireNotNull((it as? JsonPrimitive)?.longOrNull) }
    val fresh = manualReconciliationPreview(accountId, date, verified, movement, editingEventId)
    require(fresh.problem(true) == null && sameExpenseSnapshot(fresh.toJson(), review)) {
        "Τα στοιχεία συμφωνίας έχουν αλλάξει. Έλεγξε ξανά το υπόλοιπο."
    }
    require(reconciliationCorrectionDelta(event) == delta &&
        (editingEventId != null || event.keys.all { it in reconciliationEventKeys })) {
        "Μη έγκυρη οικονομική διόρθωση."
    }
}

/** Build the exact replacement/receipt from local reviewed evidence, not the current ledger. */
internal fun CanonicalFinanceDocument.correctedReconciliation(
    correction: CanonicalEventCorrection, metadata: JsonObject, nowIso: String, validateReview: Boolean,
): PreparedCanonicalCreditStatementEvent {
    val original = requireNotNull(reconciliationCorrectionFields(correction.expected))
    require(correction.expectedScheduled == null)
    val review = correction.reconciliationReview
    val candidate = if (review == null) {
        // Old/metadata-only edits cannot relocate the previous signed difference.
        require(correction.fields == original && metadata.string("date") == correction.expected.string("date")) {
            "Η οικονομική διόρθωση απαιτεί νέο έλεγχο υπολοίπου."
        }
        metadata
    } else {
        val date = requireNotNull(metadata.string("date"))
        val account = requireNotNull(correction.fields.accountId)
        val delta = reviewedReconciliationDelta(review, account, date)
        require(correction.fields == CanonicalEventCorrectionFields(centsToMoney(abs(delta)), accountId = account))
        metadata.updated("accountId", JsonPrimitive(account))
            .updated("amount", JsonPrimitive(centsToMoney(abs(delta))))
            .updated("legs", reconciliationLeg(account, delta))
    }.updated("updatedAt", JsonPrimitive(nowIso))
    require(reconciliationCorrectionFields(candidate) == correction.fields)
    // An exact already-committed receipt is independent of later ledger changes.
    // A write, however, always recalculates the entire reviewed preview.
    if (validateReview && review != null) {
        validateReconciliationReplay(candidate, review, requireNotNull(correction.expected.string("id")))
    }
    return PreparedCanonicalCreditStatementEvent(candidate, state.array("creditStatements"))
}

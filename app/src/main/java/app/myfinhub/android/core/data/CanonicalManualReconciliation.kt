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

internal fun CanonicalFinanceDocument.validateReconciliationReplay(event: JsonObject, review: JsonObject?) {
    requireNotNull(review) { "Η διόρθωση απαιτεί νέο έλεγχο υπολοίπου." }
    val id = requireNotNull(event.string("id"))
    require(effectiveLegacyTransactions().none { it.id == id })
    val accountId = requireNotNull(event.string("accountId"))
    val date = requireNotNull(event.string("date"))
    val verified = requireNotNull((review["verifiedBalanceCents"] as? JsonPrimitive)?.longOrNull)
    val movement = review["statementMovementCents"]?.let { requireNotNull((it as? JsonPrimitive)?.longOrNull) }
    val fresh = manualReconciliationPreview(accountId, date, verified, movement)
    require(fresh.problem(true) == null && sameExpenseSnapshot(fresh.toJson(), review)) {
        "Τα στοιχεία συμφωνίας έχουν αλλάξει. Έλεγξε ξανά το υπόλοιπο."
    }
    val delta = requireNotNull(fresh.differenceCents)
    val legs = JsonArray(listOf(JsonObject(mapOf("accountId" to JsonPrimitive(accountId),
        "amount" to JsonPrimitive(centsToMoney(delta))))))
    require(event.string("kind") == "reconciliation" &&
        event.keys.all { it in setOf("id", "kind", "date", "amount", "note", "accountId", "legs",
            "savingAmount", "receivableDelta", "creditDelta", "source", "createdAt", "updatedAt") } &&
        event.number("amount") == centsToMoney(abs(delta)) &&
        sameExpenseSnapshot(requireNotNull(event["legs"]), legs) &&
        listOf("savingAmount", "receivableDelta", "creditDelta").all { event[it] == null || event.number(it) == 0.0 }) {
        "Μη έγκυρη οικονομική διόρθωση."
    }
}

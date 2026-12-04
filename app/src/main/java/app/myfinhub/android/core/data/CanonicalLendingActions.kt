package app.myfinhub.android.core.data

import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun lendingActionDate(raw: String): LocalDate {
    require(raw.matches(Regex("""\d{4}-\d{2}-\d{2}""")) && !raw.startsWith("0000"))
    return LocalDate.parse(raw)
}

private fun JsonObject.centsField(name: String): Long =
    requireNotNull((this[name] as? JsonPrimitive)?.longOrNull)

private fun canonicalCents(value: Double): Long = moneyToCents(value)
private fun requirePositiveCents(cents: Long) {
    require(cents in 1..MAX_SAFE_CANONICAL_CENTS &&
        exactCanonicalMoneyCentsOrNull(centsToMoney(cents)) == cents) {
        "Χρειάζεται θετικό ποσό σε ακριβή λεπτά ευρώ."
    }
}

private fun checkedLendingAdd(left: Long, right: Long): Long {
    val result = Math.addExact(left, right)
    require(result in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS)
    return result
}

/** Web's dated repayment/write-off cap: future reductions cannot be concealed by a later loan. */
internal fun CanonicalFinanceDocument.lendingReductionLimitCents(person: String, date: String): Long {
    val checkpoints = mutableSetOf(date)
    state.array("events").filterIsInstance<JsonObject>().forEach { event ->
        val whenDue = event.string("date").orEmpty()
        if (event.string("person")?.trim() == person && (event.number("receivableDelta") ?: 0.0) < 0 &&
            whenDue > date && runCatching { lendingActionDate(whenDue) }.isSuccess) checkpoints += whenDue
    }
    seed.array("lending").filterIsInstance<JsonObject>().filter { it.string("person")?.trim() == person }.forEach { row ->
        row.array("entries").filterIsInstance<JsonObject>().forEach { entry ->
            val whenDue = entry.string("date").orEmpty()
            if (whenDue > date && runCatching { lendingActionDate(whenDue) }.isSuccess &&
                ((entry.number("repaid") ?: 0.0) > 0 || (entry.number("haircut") ?: 0.0) > 0)) checkpoints += whenDue
        }
    }
    return checkpoints.fold(canonicalCents(lendingOutstandingForPerson(person))) { limit, at ->
        minOf(limit, canonicalCents(lendingOutstandingForPerson(person, at)))
    }.coerceAtLeast(0)
}

data class CanonicalLendingWriteOffReview(
    val person: String,
    val date: String,
    val asOf: String,
    val amountCents: Long,
    val outstandingCents: Long,
    val limitCents: Long,
) {
    internal fun toJson() = JsonObject(mapOf(
        "person" to JsonPrimitive(person), "date" to JsonPrimitive(date),
        "asOf" to JsonPrimitive(asOf), "amountCents" to JsonPrimitive(amountCents),
        "outstandingCents" to JsonPrimitive(outstandingCents), "limitCents" to JsonPrimitive(limitCents),
    ))
    companion object {
        internal fun fromJson(row: JsonObject) = CanonicalLendingWriteOffReview(
            row.string("person").orEmpty(), row.string("date").orEmpty(), row.string("asOf").orEmpty(),
            row.centsField("amountCents"), row.centsField("outstandingCents"), row.centsField("limitCents"),
        )
    }
}

fun CanonicalFinanceDocument.reviewLendingWriteOff(
    person: String, date: String, asOf: String, amountCents: Long,
): CanonicalLendingWriteOffReview {
    require(person.isNotBlank() && person == person.trim() && person.length <= 120)
    require(!lendingActionDate(date).isAfter(lendingActionDate(asOf))) {
        "Η διαγραφή δεν μπορεί να έχει μελλοντική ημερομηνία."
    }
    requirePositiveCents(amountCents)
    val outstanding = canonicalCents(lendingOutstandingForPerson(person, date))
    val limit = lendingReductionLimitCents(person, date)
    require(amountCents <= outstanding && amountCents <= limit) {
        "Η διαγραφή δεν μπορεί να ξεπερνά την επαληθευμένη απαίτηση."
    }
    return CanonicalLendingWriteOffReview(person, date, asOf, amountCents, outstanding, limit)
}

fun CanonicalFinanceDocument.createLendingWriteOff(
    review: CanonicalLendingWriteOffReview, note: String, eventId: String, nowIso: String,
): AppendCanonicalEvent {
    require(eventId.isNotBlank() && eventId == eventId.trim())
    OffsetDateTime.parse(nowIso)
    require(reviewLendingWriteOff(review.person, review.date, review.asOf, review.amountCents) == review) {
        "Η απαίτηση άλλαξε. Έλεγξε ξανά το ποσό διαγραφής."
    }
    val amount = centsToMoney(review.amountCents)
    return AppendCanonicalEvent(JsonObject(mapOf(
        "id" to JsonPrimitive(eventId), "kind" to JsonPrimitive("lending_writeoff"),
        "date" to JsonPrimitive(review.date), "person" to JsonPrimitive(review.person),
        "amount" to JsonPrimitive(amount), "note" to JsonPrimitive(note.trim().ifBlank { "Επιβεβαιωμένη διαγραφή απαίτησης" }),
        "legs" to JsonArray(emptyList()), "receivableDelta" to JsonPrimitive(-amount),
        "savingAmount" to JsonPrimitive(0), "creditDelta" to JsonPrimitive(0),
        "source" to JsonPrimitive("user"), "createdAt" to JsonPrimitive(nowIso), "updatedAt" to JsonPrimitive(nowIso),
    )), nowIso, lendingWriteOffReview = review.toJson())
}

internal fun CanonicalFinanceDocument.lendingWriteOffSatisfied(event: JsonObject): Boolean {
    val id = event.string("id").orEmpty()
    val matches = state.array("events").filterIsInstance<JsonObject>().filter { it.string("id") == id }
    return id.isNotBlank() && matches.size == 1 && effectiveLegacyTransactions().none { it.id == id } &&
        sameExpenseSnapshot(matches.single(), event)
}

internal fun CanonicalFinanceDocument.validateLendingWriteOffReplay(event: JsonObject, reviewJson: JsonObject?) {
    val review = CanonicalLendingWriteOffReview.fromJson(requireNotNull(reviewJson))
    require(reviewLendingWriteOff(review.person, review.date, review.asOf, review.amountCents) == review) {
        "Η απαίτηση άλλαξε. Έλεγξε ξανά τη διαγραφή."
    }
    val amount = centsToMoney(review.amountCents)
    require(event.string("kind") == "lending_writeoff" && event.string("person") == review.person &&
        event.string("date") == review.date && event.number("amount") == amount &&
        event.number("receivableDelta") == -amount && event["legs"] is JsonArray && event.array("legs").isEmpty() &&
        listOf("accountId","fromAccountId","toAccountId","cardId","loanId","recurringId","statementId",
            "expectedReturnDate","funding","parts","feeForEventId","category","subcategory").none { it in event } &&
        event.number("savingAmount") == 0.0 && event.number("creditDelta") == 0.0 &&
        effectiveLegacyTransactions().none { it.id == event.string("id") })
    validateLendingWriteOffChronology(review.person, event)
}

internal fun CanonicalFinanceDocument.validateLendingRepaymentReplay(event: JsonObject) {
    val person = event.string("person")?.trim().orEmpty()
    val date = event.string("date").orEmpty()
    lendingActionDate(date)
    val amount = requireNotNull(event.number("amount")?.let(::exactCanonicalMoneyCentsOrNull))
    require(person.isNotBlank() && amount > 0L && amount <= lendingReductionLimitCents(person, date)) {
        "Η επιστροφή υπερβαίνει την επαληθευμένη απαίτηση."
    }
    if (state.array("events").filterIsInstance<JsonObject>().any {
        it.string("kind") == "lending_writeoff" && it.string("person")?.trim() == person
    }) validateLendingWriteOffChronology(person, event)
}

private fun CanonicalFinanceDocument.validateLendingWriteOffChronology(person: String, event: JsonObject? = null) {
    // The full-seed Web server also checks the immutable opening snapshot and all
    // canonical events sorted by date/ID for any person with a write-off.
    var running = 0L
    seed.array("lending").filterIsInstance<JsonObject>().filter { it.string("person")?.trim() == person }.forEach {
        running = checkedLendingAdd(running, canonicalCents(it.number("outstanding") ?: 0.0))
    }
    val rows = (state.array("events").filterIsInstance<JsonObject>() + listOfNotNull(event))
        .filter { it.string("person")?.trim() == person }
        .sortedWith(compareBy<JsonObject> { it.string("date").orEmpty() }.thenBy { it.string("id").orEmpty() })
    for (row in rows) {
        running = checkedLendingAdd(running, canonicalCents(row.number("receivableDelta") ?: 0.0))
        require(running >= 0L) { "Η διαγραφή θα δημιουργούσε αρνητική απαίτηση στο ιστορικό." }
    }
}

internal fun CanonicalFinanceDocument.requireValidLendingWriteOffHistory(affected: List<JsonObject>) {
    val people = affected.filter { it.string("kind") in setOf("lending", "repayment", "lending_writeoff") }
        .mapNotNull { it.string("person")?.trim()?.takeIf(String::isNotBlank) }.toSet()
    val events = state.array("events").filterIsInstance<JsonObject>()
    for (person in people) {
        if (events.any { it.string("kind") == "lending_writeoff" && it.string("person")?.trim() == person }) {
            validateLendingWriteOffChronology(person)
            // Dated seed reconstruction can differ from the all-time opening snapshot.
            val checkpoints = events.filter {
                it.string("person")?.trim() == person && (it.number("receivableDelta") ?: 0.0) < 0
            }.mapNotNull { it.string("date") }
            require(checkpoints.all { lendingOutstandingForPerson(person, it) >= -1e-8 }) {
                "Η αλλαγή θα δημιουργούσε αρνητική απαίτηση στο ιστορικό."
            }
        }
    }
}

data class CanonicalLendingPlanReview(
    val person: String, val asOf: String, val firstDueDate: String, val amountCents: Long,
    val installments: Int, val everyMonths: Int, val outstandingCents: Long, val previous: JsonObject?,
) {
    internal fun toJson() = JsonObject(buildMap {
        put("person", JsonPrimitive(person)); put("asOf", JsonPrimitive(asOf)); put("firstDueDate", JsonPrimitive(firstDueDate))
        put("amountCents", JsonPrimitive(amountCents)); put("installments", JsonPrimitive(installments))
        put("everyMonths", JsonPrimitive(everyMonths)); put("outstandingCents", JsonPrimitive(outstandingCents))
        previous?.let { put("previous", it) }
    })
    companion object {
        internal fun fromJson(row: JsonObject) = CanonicalLendingPlanReview(
            row.string("person").orEmpty(), row.string("asOf").orEmpty(), row.string("firstDueDate").orEmpty(),
            row.centsField("amountCents"), Math.toIntExact(row.centsField("installments")),
            Math.toIntExact(row.centsField("everyMonths")), row.centsField("outstandingCents"), row["previous"] as? JsonObject,
        )
    }
}

fun CanonicalFinanceDocument.reviewLendingPlan(
    person: String, asOf: String, firstDueDate: String, amountCents: Long, installments: Int, everyMonths: Int,
): CanonicalLendingPlanReview {
    require(person == person.trim() && person.isNotBlank() && person.length <= 120)
    lendingActionDate(asOf); lendingActionDate(firstDueDate)
    requirePositiveCents(amountCents)
    val proposal = webLendingSettlementProjection(person, asOf, firstDueDate, centsToMoney(amountCents), installments, everyMonths)
    val rows = state.array("lendingPlans").filterIsInstance<JsonObject>()
    val matches = rows.filter { it.string("person")?.trim() == person }
    require(matches.size <= 1) { "Υπάρχουν πολλαπλά προγράμματα για το πρόσωπο." }
    val previous = matches.singleOrNull()
    if (previous != null) {
        val id = previous.string("id")
        require(!id.isNullOrBlank() && id == id.trim() && rows.count { it.string("id") == id } == 1 &&
            canonicalConfirmedLendingPlanRows().singleOrNull { it.person == person }?.let { it.validationError == null } == true) {
            "Το υπάρχον πρόγραμμα χρειάζεται έλεγχο."
        }
    }
    return CanonicalLendingPlanReview(person, asOf, firstDueDate, amountCents, installments, everyMonths,
        canonicalCents(proposal.outstanding), previous)
}

/** A confirmed repayment plan is a non-posting state fact. No event, balance or seed is rewritten. */
data class ConfirmCanonicalLendingPlan(
    val review: CanonicalLendingPlanReview,
    val planId: String,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description = "Επιβεβαίωση προγράμματος επιστροφής"

    private fun record(): JsonObject = JsonObject(mapOf(
        "id" to JsonPrimitive(planId), "person" to JsonPrimitive(review.person),
        "asOf" to JsonPrimitive(review.asOf), "firstDueDate" to JsonPrimitive(review.firstDueDate),
        "total" to JsonPrimitive(centsToMoney(review.amountCents)),
        "installments" to JsonPrimitive(review.installments), "everyMonths" to JsonPrimitive(review.everyMonths),
        "confirmedAt" to JsonPrimitive(nowIso),
    ))

    internal fun satisfiedBy(document: CanonicalFinanceDocument): Boolean {
        val rows = document.state.array("lendingPlans").filterIsInstance<JsonObject>()
        return planId.isNotBlank() && rows.count { it.string("id") == planId } == 1 &&
            rows.filter { it.string("person")?.trim() == review.person }.singleOrNull()
                ?.let { sameExpenseSnapshot(it, record()) } == true
    }

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(planId.isNotBlank() && planId == planId.trim() && planId.length <= 200)
        OffsetDateTime.parse(nowIso)
        require(review.previous == null || review.previous.string("id") == planId)
        if (satisfiedBy(document)) return document
        val current = document.reviewLendingPlan(review.person, review.asOf, review.firstDueDate,
            review.amountCents, review.installments, review.everyMonths)
        require(sameExpenseSnapshot(current.toJson(), review.toJson())) { "Η απαίτηση ή το πρόγραμμα άλλαξε. Έλεγξε τα στοιχεία ξανά." }
        val rows = document.state.array("lendingPlans")
        require(rows.filterIsInstance<JsonObject>().none { it.string("id") == planId && it != review.previous })
        val next = rows.filterNot { it == review.previous } + record()
        return document.withMutableState(document.state.updated("lendingPlans", JsonArray(next)), nowIso)
    }
}

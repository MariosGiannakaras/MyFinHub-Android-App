package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Web linkedFees.ts: fee is a real expense, not part of the transfer/payment principal. */
data class CanonicalLinkedFeeDraft(val amount: Double, val category: String)

internal val linkedFeePrincipalKinds = setOf("transfer", "withdrawal", "card_payment")

private fun feeLeg(account: String, amount: Double) = JsonObject(mapOf(
    "accountId" to JsonPrimitive(account), "amount" to JsonPrimitive(amount),
))

internal fun CanonicalFinanceDocument.buildLinkedFee(
    principal: JsonObject, draft: CanonicalLinkedFeeDraft, nowIso: String,
): JsonObject {
    val id = requireNotNull(principal.string("id"))
    require(principal.string("kind") in linkedFeePrincipalKinds)
    val from = requireNotNull(principal.string("fromAccountId"))
    val date = requireNotNull(principal.string("date"))
    val cents = exactPositivePurchaseCents(draft.amount)
    val amount = centsToMoney(cents)
    require(feeCategoryExists(draft.category)) { "Διάλεξε διαθέσιμη κατηγορία προμήθειας." }
    return JsonObject(mapOf(
        "id" to JsonPrimitive("$id:fee"),
        "kind" to JsonPrimitive("expense"),
        "date" to JsonPrimitive(date),
        "amount" to JsonPrimitive(amount),
        "note" to JsonPrimitive("Προμήθεια μεταφοράς / πληρωμής"),
        "category" to JsonPrimitive(draft.category),
        "accountId" to JsonPrimitive(from),
        "legs" to JsonArray(listOf(feeLeg(from, -amount))),
        "savingAmount" to JsonPrimitive(0.0),
        "receivableDelta" to JsonPrimitive(0.0),
        "creditDelta" to JsonPrimitive(0.0),
        "feeForEventId" to JsonPrimitive(id),
        "source" to JsonPrimitive("user"),
        "createdAt" to JsonPrimitive(nowIso),
        "updatedAt" to JsonPrimitive(nowIso),
    ))
}

internal fun CanonicalFinanceDocument.feeCategoryExists(category: String): Boolean =
    category.isNotBlank() && state.obj("settings").array("expenseCategories").filterIsInstance<JsonPrimitive>()
        .any { it.isString && it.content == category }

/** Persist the original pair, not just the selected row ID, for offline conflict detection. */
data class CanonicalLinkedFeeGroup(val principal: JsonObject, val fee: JsonObject) {
    internal val principalId get() = requireNotNull(principal.string("id"))
    internal val feeId get() = requireNotNull(fee.string("id"))
    internal val ids get() = setOf(principalId, feeId)
    internal fun toJson() = JsonObject(mapOf("principal" to principal, "fee" to fee))

    companion object {
        internal fun fromJson(raw: JsonObject) = CanonicalLinkedFeeGroup(
            requireNotNull(raw["principal"] as? JsonObject), requireNotNull(raw["fee"] as? JsonObject),
        )
    }

    internal fun validate() {
        val from = requireNotNull(principal.string("fromAccountId"))
        require(principalId.isNotBlank() && feeId.isNotBlank() && principalId != feeId &&
            principal.string("kind") in linkedFeePrincipalKinds && principal.string("feeForEventId") == null &&
            fee.string("kind") == "expense" && fee.string("feeForEventId") == principalId &&
            fee.string("accountId") == from && fee.string("date") == principal.string("date")) {
            "Η προμήθεια δεν αντιστοιχεί στην κύρια κίνηση."
        }
        LocalDate.parse(requireNotNull(principal.string("date")))
        val amount = centsToMoney(exactPositivePurchaseCents(requireNotNull(fee.number("amount"))))
        require(fee["funding"] == null && fee["parts"] == null &&
            fee.string("cardId") == null && fee.string("loanId") == null &&
            fee.string("recurringId") == null && fee.string("statementId") == null &&
            fee.string("fromAccountId") == null && fee.string("toAccountId") == null &&
            (fee.number("creditDelta") ?: 0.0) == 0.0 &&
            (fee.number("savingAmount") ?: 0.0) == 0.0 &&
            (fee.number("receivableDelta") ?: 0.0) == 0.0 &&
            sameExpenseSnapshot(fee["legs"] ?: error("Missing fee legs"),
                JsonArray(listOf(feeLeg(from, -amount))))) { "Μη έγκυρες λογιστικές εγγραφές προμήθειας." }
    }

    internal fun matches(other: CanonicalLinkedFeeGroup): Boolean =
        sameExpenseSnapshot(principal, other.principal) && sameExpenseSnapshot(fee, other.fee)
}

/** Financial edits preserve both original rows; the expense follows the principal's debit account. */
data class CanonicalLinkedFeeCorrection(
    val principalFields: CanonicalEventCorrectionFields,
    val feeAmount: Double,
) {
    internal fun toJson() = JsonObject(mapOf(
        "principalFields" to principalFields.toJson(), "feeAmount" to JsonPrimitive(feeAmount),
    ))

    companion object {
        internal fun fromJson(raw: JsonObject) = CanonicalLinkedFeeCorrection(
            CanonicalEventCorrectionFields.fromJson(requireNotNull(raw["principalFields"] as? JsonObject)),
            requireNotNull(raw.number("feeAmount")),
        )
    }
}

internal fun CanonicalLinkedFeeGroup.financialCorrectionFields(): CanonicalLinkedFeeCorrection? = runCatching {
    validate()
    require(fee.keys.all { it in setOf("id", "kind", "date", "amount", "note", "category",
        "subcategory", "accountId", "legs", "savingAmount", "receivableDelta", "creditDelta",
        "feeForEventId", "source", "createdAt", "updatedAt") })
    require(listOf("savingAmount", "receivableDelta", "creditDelta").all { fee[it] == null || fee.number(it) == 0.0 })
    val fields = requireNotNull(canonicalEventCorrectionFields(principal))
    CanonicalLinkedFeeCorrection(fields, requireNotNull(fee.number("amount")))
}.getOrNull()

internal fun CanonicalFinanceDocument.correctedLinkedFeeFinancials(
    original: CanonicalLinkedFeeGroup, metadata: CanonicalLinkedFeeGroup,
    correction: CanonicalLinkedFeeCorrection, nowIso: String,
): CanonicalLinkedFeeGroup {
    requireNotNull(original.financialCorrectionFields()) { "Η συνδεδεμένη κίνηση δεν υποστηρίζει οικονομική διόρθωση." }
    val principalCents = exactPositivePurchaseCents(correction.principalFields.amount)
    val feeCents = exactPositivePurchaseCents(correction.feeAmount)
    require(principalCents <= MAX_SAFE_CANONICAL_CENTS - feeCents) { "Η συνολική χρέωση είναι εκτός ορίου." }
    val originalStatement = original.principal.string("statementId")
    if (originalStatement != null) {
        require(canonicalStatementSourceIdCounts()[originalStatement] == 1 &&
            state.array("creditStatements").filterIsInstance<JsonObject>()
                .singleOrNull { it.string("id") == originalStatement }?.string("cardId") ==
                original.principal.string("cardId")) { "Μη έγκυρη συνδεδεμένη δήλωση." }
    }
    // Same construction/validation as an ordinary correction: exclude the old
    // principal from dated card debt, preserve identity and explicit statement.
    val prepared = correctedOrdinaryEvent(
        CanonicalEventCorrection(original.principal, correction.principalFields), metadata.principal, nowIso,
    )
    require(prepared.statements == state.array("creditStatements"))
    val principal = prepared.event
    val from = requireNotNull(principal.string("fromAccountId"))
    require(from != CREDIT_ACCOUNT_ID && canonicalAccounts().singleOrNull { it.id == from }?.kind
        ?.let { it != "credit" } == true) { "Ο λογαριασμός προέλευσης δεν είναι διαθέσιμος." }
    val amount = centsToMoney(feeCents)
    val fee = metadata.fee.updated("accountId", JsonPrimitive(from))
        .updated("amount", JsonPrimitive(amount))
        .updated("legs", JsonArray(listOf(feeLeg(from, -amount))))
    return CanonicalLinkedFeeGroup(principal, fee.updated("updatedAt", JsonPrimitive(nowIso)))
        .also { it.validate() }
}

private fun CanonicalFinanceDocument.eventRows() = state.array("events").filterIsInstance<JsonObject>()

/** null is ordinary history; malformed linked groups fail closed at the mutation boundary. */
internal fun CanonicalFinanceDocument.linkedFeeGroup(id: String): CanonicalLinkedFeeGroup? {
    val events = eventRows()
    val matching = events.filter { it.string("id") == id }
    val reverse = events.filter { it.string("feeForEventId") == id }
    val references = matching.mapNotNull { it.string("feeForEventId") }
    if (reverse.isEmpty() && references.isEmpty()) return null
    require(matching.size == 1) { "Η συνδεδεμένη κίνηση δεν είναι μοναδική." }
    val principalId = references.singleOrNull() ?: id
    val principals = events.filter { it.string("id") == principalId }
    val fees = events.filter { it.string("feeForEventId") == principalId }
    require(principals.size == 1 && fees.size == 1) { "Η συνδεδεμένη προμήθεια δεν είναι μοναδική." }
    val group = CanonicalLinkedFeeGroup(principals.single(), fees.single())
    require(events.count { it.string("id") == group.feeId } == 1 &&
        events.none { it.string("feeForEventId") == group.feeId } &&
        effectiveLegacyTransactions().none { it.id in group.ids }) { "Διπλή ή αμφίσημη συνδεδεμένη κίνηση." }
    group.validate()
    require(group.principal.string("loanId") == null && group.principal.string("recurringId") == null &&
        state.array("scheduled").filterIsInstance<JsonObject>().none { it.string("completedEventId") in group.ids }) {
        "Η προμήθεια ανήκει σε κίνηση με πρόσθετες συνδέσεις."
    }
    return group
}

internal fun CanonicalFinanceDocument.requireExpectedLinkedFeeGroup(
    id: String, expected: CanonicalLinkedFeeGroup?,
): CanonicalLinkedFeeGroup? {
    val current = linkedFeeGroup(id)
    require((current == null && expected == null) ||
        (current != null && expected != null && id in expected.ids && current.matches(expected))) {
        "Η συνδεδεμένη κίνηση άλλαξε. Άνοιξε ξανά την κίνηση."
    }
    return current
}

internal fun CanonicalFinanceDocument.linkedAppendSatisfied(principal: JsonObject, fee: JsonObject): Boolean =
    runCatching {
        val id = requireNotNull(principal.string("id"))
        val actual = linkedFeeGroup(id) ?: return@runCatching false
        // Explicit statement allocation is already embedded in the immutable principal.
        val expected = CanonicalLinkedFeeGroup(principal, fee)
        expected.validate()
        actual.matches(expected)
    }.getOrDefault(false)

internal fun CanonicalFinanceDocument.appendLinkedFee(
    principal: JsonObject, fee: JsonObject, nowIso: String,
): CanonicalFinanceDocument {
    val group = CanonicalLinkedFeeGroup(principal, fee)
    group.validate()
    if (linkedAppendSatisfied(principal, fee)) return this
    require(eventRows().none { it.string("id") in group.ids || it.string("feeForEventId") in group.ids } &&
        effectiveLegacyTransactions().none { it.id in group.ids }) {
        "Η κίνηση ή η προμήθεια υπάρχει ήδη με διαφορετικά στοιχεία."
    }
    val fromId = requireNotNull(principal.string("fromAccountId"))
    val accounts = canonicalAccounts()
    val from = accounts.filter { it.id == fromId }.singleOrNull()
    require(from != null && from.kind != "credit" && fromId != CREDIT_ACCOUNT_ID) {
        "Ο λογαριασμός προέλευσης δεν είναι πλέον διαθέσιμος."
    }
    require(principal.string("loanId") == null && principal.string("recurringId") == null)
    require(feeCategoryExists(fee.string("category").orEmpty())) { "Η κατηγορία προμήθειας δεν είναι πλέον διαθέσιμη." }
    val principalCents = exactPositivePurchaseCents(requireNotNull(principal.number("amount")))
    val feeCents = exactPositivePurchaseCents(requireNotNull(fee.number("amount")))
    require(principalCents <= MAX_SAFE_CANONICAL_CENTS - feeCents) { "Η συνολική χρέωση είναι εκτός ορίου." }
    val amount = centsToMoney(principalCents)
    val date = requireNotNull(principal.string("date"))
    require((principal.number("savingAmount") ?: 0.0) == 0.0 &&
        (principal.number("receivableDelta") ?: 0.0) == 0.0)
    val toLedgerId = if (principal.string("kind") == "card_payment") {
        val cardId = requireNotNull(principal.string("cardId"))
        val card = canonicalCards().filter { it.id == cardId }.singleOrNull()
        require(card != null && card.active && card.kind == "credit" &&
            from.matchesFinancialProvider(card.bankId.orEmpty())) { "Ο λογαριασμός ή η κάρτα δεν είναι πλέον διαθέσιμα." }
        val debt = creditDebtForCardAt(cardId, date)
        require(debt.isFinite() && debt > 0.005 && amount <= debt + 0.01) { "Η οφειλή κάρτας άλλαξε." }
        principal.string("statementId")?.let { statementId ->
            require(canonicalStatementSourceIdCounts()[statementId] == 1)
            val statement = creditStatementViews(cardId, date).singleOrNull { it.id == statementId }
            require(statement != null && statement.remaining.isFinite() &&
                statement.remaining > 0.005 && amount <= statement.remaining + 0.01) {
                "Το υπόλοιπο της δήλωσης άλλαξε."
            }
        }
        require(principal.number("creditDelta") == amount)
        CREDIT_ACCOUNT_ID
    } else {
        require((principal.number("creditDelta") ?: 0.0) == 0.0)
        val toId = requireNotNull(principal.string("toAccountId"))
        val to = accounts.filter { it.id == toId }.singleOrNull()
        require(toId != fromId && toId != CREDIT_ACCOUNT_ID && to != null && to.kind != "credit" &&
            (principal.string("kind") != "withdrawal" || to.kind == "cash")) {
            "Ο προορισμός της μεταφοράς δεν είναι πλέον διαθέσιμος."
        }
        toId
    }
    require(sameExpenseSnapshot(principal["legs"] ?: error("Missing principal legs"),
        JsonArray(listOf(feeLeg(fromId, -amount), feeLeg(toLedgerId, amount))))) {
        "Μη έγκυρες λογιστικές εγγραφές κύριας κίνησης."
    }
    // Both rows are committed in the same immutable document; no intermediate write or receipt.
    val next = AppendCanonicalEvent(principal, nowIso).apply(this)
    return next.withMutableState(next.state.updated("events",
        JsonArray(next.state.array("events") + fee)), nowIso)
}

internal fun CanonicalFinanceDocument.linkedDeleteSatisfied(
    targetId: String, expected: CanonicalLinkedFeeGroup,
): Boolean = runCatching {
    expected.validate()
    require(targetId in expected.ids)
    val rows = eventRows()
    if (effectiveLegacyTransactions().any { it.id in expected.ids } ||
        rows.any { it.string("feeForEventId") in expected.ids || it.string("id") == expected.feeId })
        return@runCatching false
    val principals = rows.filter { it.string("id") == expected.principalId }
    if (targetId == expected.principalId) principals.isEmpty()
    else principals.singleOrNull()?.let { sameExpenseSnapshot(it, expected.principal) } == true
}.getOrDefault(false)


/** A changed payment date must still have real debt and the selected statement on that date. */
internal fun CanonicalFinanceDocument.validateLinkedPaymentDateChange(
    original: CanonicalLinkedFeeGroup, corrected: CanonicalLinkedFeeGroup, nowIso: String,
) {
    val payment = corrected.principal
    val date = requireNotNull(payment.string("date"))
    if (payment.string("kind") != "card_payment" || date == original.principal.string("date")) return
    val withoutPair = withMutableState(state.updated("events",
        JsonArray(state.array("events").filterNot { (it as? JsonObject)?.string("id") in original.ids })), nowIso)
    val cardId = requireNotNull(payment.string("cardId"))
    val amount = centsToMoney(exactPositivePurchaseCents(requireNotNull(payment.number("amount"))))
    val debt = withoutPair.creditDebtForCardAt(cardId, date)
    require(debt.isFinite() && debt > 0.005 && amount <= debt + 0.01) { "Η οφειλή κάρτας δεν καλύπτει την πληρωμή στη νέα ημερομηνία." }
    payment.string("statementId")?.let { statementId ->
        require(withoutPair.canonicalStatementSourceIdCounts()[statementId] == 1)
        val statement = withoutPair.creditStatementViews(cardId, date).singleOrNull { it.id == statementId }
        require(statement != null && statement.remaining.isFinite() &&
            statement.remaining > 0.005 && amount <= statement.remaining + 0.01) {
            "Το υπόλοιπο της δήλωσης δεν καλύπτει την πληρωμή στη νέα ημερομηνία."
        }
    }
}

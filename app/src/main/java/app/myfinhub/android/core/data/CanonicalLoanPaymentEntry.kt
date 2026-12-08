package app.myfinhub.android.core.data

import kotlin.math.max
import kotlin.math.min
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Loan identity in Web ContextualQuickAdd: seed/override first, custom after it. */
internal fun CanonicalFinanceDocument.canonicalLoanDefinition(id: String): JsonObject? {
    val overrides = state.obj("loanOverrides")
    val seeded = seed.array("loans").mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("id") == id }
    if (seeded != null) return (overrides[id] as? JsonObject) ?: seeded
    return state.array("customLoans").mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("id") == id }
}

data class CanonicalLoanInstallmentPaymentPlan(
    val loanId: String,
    val count: Int,
    val firstInstallment: Int,
    val lastInstallment: Int,
    val amount: Double,
)

/** Web loans.ts loanInstallmentPaymentPlan; available before event creation. */
fun CanonicalFinanceDocument.canonicalLoanInstallmentPaymentPlan(
    loanId: String, requestedCount: Int, asOf: String,
): CanonicalLoanInstallmentPaymentPlan? {
    val loan = canonicalLoanDefinition(loanId) ?: return null
    if (loan.isOwnLoan()) return null
    // Web rows with duplicate IDs remain visible, but never quote a payment
    // that would be attributed to more than one source row.
    val row = canonicalLoanBalanceRows(asOf).filter { it.id == loanId }.singleOrNull() ?: return null
    if (row.remainingInstallments <= 0 || !row.remaining.isFinite() || row.remaining <= 0.0) return null
    val count = min(row.remainingInstallments, max(1, requestedCount))
    val paidCount = (loan.number("installments") ?: 0.0).toInt() - row.remainingInstallments
    val nominal = max(0.0, row.installment) * count
    val amount = min(row.remaining, nominal)
    if (!amount.isFinite()) return null
    return CanonicalLoanInstallmentPaymentPlan(
        loanId, count, paidCount + 1, paidCount + count, amount,
    )
}

/** Web #702 rejects changed card_payment rows with loanId but no cardId.
 * The accepted #704 non-card contract is not deployed; the ordinary path remains closed. */
internal const val UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE =
    "Η καταχώριση πληρωμής αυτής της υποχρέωσης δεν υποστηρίζεται ακόμη. Το ιστορικό παραμένει διαθέσιμο."

internal fun JsonObject.isUnsupportedGenericLoanSettlement(): Boolean =
    string("kind") == "card_payment" && !string("loanId").isNullOrEmpty() &&
        string("cardId").isNullOrEmpty()

/**
 * Web ContextualQuickAdd loan payment semantics routed through the SAME strict
 * createCanonicalTransactionEntryMutation / AppendCanonicalEvent pipeline.
 * Does not route accepted explicit "loan_payment" rows through the ordinary finance store.
 */
fun createCanonicalLoanPaymentMutation(
    document: CanonicalFinanceDocument,
    loanId: String,
    date: String,
    accountId: String,
    eventId: String,
    nowIso: String,
    requestedInstallments: Int = 1,
    actualAmount: Double? = null,
    savingsAccountId: String? = null,
): CanonicalFinanceMutation {
    require(loanId.isNotBlank()) { "Επίλεξε υπαρκτό δάνειο." }
    val loan = document.canonicalLoanDefinition(loanId)
        ?: throw IllegalArgumentException("Το δάνειο δεν είναι πλέον διαθέσιμο.")
    require(document.canonicalLoanBalanceRows(date).count { it.id == loanId } == 1) {
        "Το δάνειο έχει μη μοναδικό αναγνωριστικό. Επίλεξε εγγραφή με μοναδικό ID."
    }
    val name = loan.string("name").orEmpty().ifBlank { loanId }
    val amount = centsToMoney(exactPositivePurchaseCents(requireNotNull(actualAmount) {
        "Επιβεβαίωσε το πραγματικό ποσό πληρωμής."
    }))
    val draft = if (loan.isOwnLoan()) {
        val target = savingsAccountId ?: document.canonicalAccounts()
            .firstOrNull(CanonicalAccount::isSavingsAccount)?.id
        CanonicalTransactionEntryDraft(
            kind = "transfer", date = date, amount = amount,
            note = "ΕΠΙΣΤΡΟΦΗ: $name", fromAccountId = accountId,
            toAccountId = target, loanId = loanId,
        )
    } else {
        val plan = document.canonicalLoanInstallmentPaymentPlan(
            loanId, requestedInstallments, date,
        ) ?: throw IllegalArgumentException("Δεν υπάρχουν διαθέσιμες δόσεις.")
        require(requestedInstallments == plan.count) { "Το διαθέσιμο πλήθος δόσεων άλλαξε." }
        require(loan.string("accountingMode") != "liability-repayment") {
            UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE
        }
        CanonicalTransactionEntryDraft(
            kind = "expense",
            date = date, amount = amount,
            note = "Δόση: $name",
            category = loan.installmentExpenseCategory(),
            subcategory = loan.installmentExpenseSubcategory(),
            accountId = accountId,
            loanId = loanId, installmentCount = plan.count,
        )
    }
    return createCanonicalTransactionEntryMutation(document, draft, eventId, nowIso)
}


/** Web linkedPaymentPurpose.ts: preserve configured purpose, never revive the retired category. */
internal fun JsonObject.installmentExpenseCategory(): String =
    string("expenseCategory")?.trim()?.takeIf(String::isNotBlank) ?: "Άλλο"

internal fun JsonObject.installmentExpenseSubcategory(): String? =
    string("expenseSubcategory")?.trim()?.takeIf(String::isNotBlank)

/** Exact immutable receipt: an ID alone cannot prove a loan amount/count was recorded. */
internal fun CanonicalFinanceDocument.loanPaymentAppendSatisfied(event: JsonObject): Boolean {
    val id = event.string("id")?.takeIf { it.isNotBlank() && it == it.trim() } ?: return false
    if (event.hasSharedPurchaseMarker() || id in sharedPurchaseProtectedEventIds()) return false
    val matches = state.array("events").filterIsInstance<JsonObject>().filter { it.string("id") == id }
    return effectiveLegacyTransactions().none { it.id == id } &&
        matches.singleOrNull()?.let { sameExpenseSnapshot(it, event) } == true
}

/** Revalidate a queued loan payment against the current dated balance and physical sources.
 * The original event, including its purpose and exact amount, remains immutable. */
internal fun CanonicalFinanceDocument.validateLoanPaymentReplay(event: JsonObject, nowIso: String) {
    require(!event.isUnsupportedGenericLoanSettlement()) { UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE }
    val loanId = requireNotNull(event.string("loanId"))
    val id = requireNotNull(event.string("id"))
    require(effectiveLegacyTransactions().none { it.id == id } &&
        state.array("events").filterIsInstance<JsonObject>().none { it.string("feeForEventId") == id }) {
        "Μη μοναδική ή συνδεδεμένη κίνηση δανείου."
    }
    val count = event.number("installmentCount")?.let {
        require(it.isFinite() && it > 0 && it <= Int.MAX_VALUE && it % 1.0 == 0.0)
        it.toInt()
    }
    require(event["funding"] == null && event["parts"] == null &&
        event.string("feeForEventId") == null && event.string("recurringId") == null &&
        event.string("counterpartyId") == null && event.string("cardId") == null &&
        event.string("statementId") == null)
    val kind = requireNotNull(event.string("kind"))
    val draft = CanonicalTransactionEntryDraft(
        kind = kind, date = requireNotNull(event.string("date")),
        amount = requireNotNull(event.number("amount")), note = event.string("note").orEmpty(),
        accountId = event.string("accountId"), fromAccountId = event.string("fromAccountId"),
        toAccountId = event.string("toAccountId"), loanId = loanId, installmentCount = count,
        category = event.string("category"), subcategory = event.string("subcategory"),
    )
    val checked = (createCanonicalTransactionEntryMutation(this, draft, id, nowIso) as AppendCanonicalEvent).event
    // Rebuilding is validation only: no reclassification or mutation of the queued event.
    for (field in listOf("kind","date","amount","loanId","installmentCount","accountId","fromAccountId",
        "toAccountId","legs","savingAmount","receivableDelta","creditDelta")) {
        val expected = checked[field]
        val actual = event[field]
        require(if (expected == null || actual == null) expected == actual else sameExpenseSnapshot(expected, actual)) {
            "Τα λογιστικά στοιχεία πληρωμής δανείου δεν είναι έγκυρα."
        }
    }
}


internal fun isRecognizedLoanReturnNote(note: String): Boolean =
    Regex("^(?:ΕΠΙΣΤΡΟΦΗ|RETURN)(?:\\s|:|$)", RegexOption.IGNORE_CASE).containsMatchIn(note.trim())

internal fun loanPaymentKindMatches(raw: JsonObject, loan: CanonicalLoanBalanceRow): Boolean =
    raw.string("loanId") == loan.id && raw.string("kind") == when {
        loan.isSelfLoan -> "transfer"
        loan.isLiabilityRepayment -> "card_payment"
        else -> "expense"
    }

/** Only known, independent loan histories with exact ledger facts are eligible. */
internal fun loanPaymentCorrectionFields(raw: JsonObject): CanonicalEventCorrectionFields? = runCatching {
    require(!raw.isUnsupportedGenericLoanSettlement()) { UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE }
    val kind = requireNotNull(raw.string("kind"))
    val fields = CanonicalEventCorrectionFields.fromJson(raw)
    val amount = centsToMoney(exactPositivePurchaseCents(fields.amount))
    LocalDate.parse(requireNotNull(raw.string("date")))
    for (key in listOf("id", "loanId")) require(raw.string(key)?.let { it.isNotBlank() && it == it.trim() } == true)
    fun real(id: String?): String =
        requireNotNull(id).also { require(it.isNotBlank() && it == it.trim() && it != CREDIT_ACCOUNT_ID) }
    fun leg(id: String, value: Double) = JsonObject(mapOf("accountId" to JsonPrimitive(id), "amount" to JsonPrimitive(value)))
    val keys = when (kind) {
        "expense" -> setOf("accountId", "installmentCount")
        "card_payment" -> setOf("fromAccountId", "installmentCount")
        "transfer" -> setOf("fromAccountId", "toAccountId")
        else -> error("Unsupported loan payment")
    }
    require(raw.keys.all { it in keys || it in setOf("id", "kind", "date", "amount", "note",
        "category", "subcategory", "legs", "savingAmount", "receivableDelta", "creditDelta", "source",
        "createdAt", "updatedAt", "loanId") })
    require(if (kind == "transfer") fields.installmentCount == null &&
        isRecognizedLoanReturnNote(raw.string("note").orEmpty()) else fields.installmentCount != null)
    val legs = when (kind) {
        "expense" -> listOf(leg(real(fields.accountId), -amount))
        "card_payment" -> listOf(leg(real(fields.fromAccountId), -amount), leg(CREDIT_ACCOUNT_ID, amount))
        else -> {
            val from = real(fields.fromAccountId)
            val to = real(fields.toAccountId)
            require(from != to)
            listOf(leg(from, -amount), leg(to, amount))
        }
    }
    require(sameExpenseSnapshot(requireNotNull(raw["legs"]), JsonArray(legs)))
    require(listOf("savingAmount", "receivableDelta").all { raw[it] == null || raw.number(it) == 0.0 })
    require(if (kind == "card_payment") raw.number("creditDelta") == amount
        else raw["creditDelta"] == null || raw.number("creditDelta") == 0.0)
    fields
}.getOrNull()

internal fun CanonicalFinanceDocument.correctedLoanPayment(
    correction: CanonicalEventCorrection, metadata: JsonObject, nowIso: String,
): PreparedCanonicalCreditStatementEvent {
    val original = correction.expected
    val currentFields = requireNotNull(loanPaymentCorrectionFields(original))
    val fields = correction.fields
    val loanId = requireNotNull(original.string("loanId"))
    val id = requireNotNull(original.string("id"))
    val kind = requireNotNull(original.string("kind"))
    val date = requireNotNull(metadata.string("date"))
    LocalDate.parse(date)
    val loan = requireNotNull(canonicalLoanBalanceRows().singleOrNull { it.id == loanId })
    require(loanPaymentKindMatches(original, loan)) { "Το συνδεδεμένο δάνειο άλλαξε." }
    require(!loan.isSelfLoan || isRecognizedLoanReturnNote(metadata.string("note").orEmpty())) {
        "Η επιστροφή πρέπει να ξεκινά με ΕΠΙΣΤΡΟΦΗ ή RETURN."
    }
    // Metadata-only edits do not revalidate unchanged historical financial sources.
    if (fields == currentFields && date == original.string("date")) return PreparedCanonicalCreditStatementEvent(
        metadata.updated("updatedAt", JsonPrimitive(nowIso)), state.array("creditStatements"))
    val without = withMutableState(state.updated("events",
        JsonArray(state.array("events").filterNot { (it as? JsonObject)?.string("id") == id })), nowIso)
    val amount = centsToMoney(exactPositivePurchaseCents(fields.amount))
    // Check both the selected date and the complete history without the old payment:
    // moving/increasing an earlier payment must not overpay a later recorded payment.
    val remaining = requireNotNull(without.canonicalLoanBalanceRows().singleOrNull { it.id == loanId })
    require(remaining.remaining.isFinite() && amount - remaining.remaining <= 1e-8 &&
        (loan.isSelfLoan || (fields.installmentCount ?: 0) in 1..remaining.remainingInstallments)) {
        "Το ποσό ή το πλήθος υπερβαίνει το διαθέσιμο υπόλοιπο του δανείου."
    }
    val draft = CanonicalTransactionEntryDraft(
        kind = kind, date = date, amount = amount, note = metadata.string("note").orEmpty(),
        accountId = fields.accountId, fromAccountId = fields.fromAccountId, toAccountId = fields.toAccountId,
        loanId = loanId, installmentCount = fields.installmentCount,
        category = metadata.string("category"), subcategory = metadata.string("subcategory"),
    )
    val checked = (createCanonicalTransactionEntryMutation(without, draft, id, nowIso) as AppendCanonicalEvent).event
    require(loanPaymentCorrectionFields(checked) == fields) { "Μη έγκυρα στοιχεία πληρωμής δανείου." }
    var candidate = metadata
    // Rebuild ledger facts only; preserve ID, loan, kind, historical purpose and creation provenance.
    for (key in listOf("amount", "accountId", "fromAccountId", "toAccountId", "legs",
        "savingAmount", "receivableDelta", "creditDelta", "installmentCount")) {
        candidate = candidate.updated(key, checked[key])
    }
    return PreparedCanonicalCreditStatementEvent(candidate.updated("updatedAt", JsonPrimitive(nowIso)),
        state.array("creditStatements"))
}

package app.myfinhub.android.core.data

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.json.JsonObject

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

/**
 * Web ContextualQuickAdd loan payment semantics routed through the SAME strict
 * createCanonicalTransactionEntryMutation / AppendCanonicalEvent pipeline.
 * Does not create an invented "loan_payment" EventKind or an extra finance store.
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
        val liability = loan.string("accountingMode") == "liability-repayment"
        CanonicalTransactionEntryDraft(
            kind = if (liability) "card_payment" else "expense",
            date = date, amount = amount,
            note = "Δόση: $name",
            category = if (liability) null else loan.installmentExpenseCategory(),
            subcategory = if (liability) null else loan.installmentExpenseSubcategory(),
            accountId = if (liability) null else accountId,
            fromAccountId = if (liability) accountId else null,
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
    val id = event.string("id")?.takeIf(String::isNotBlank) ?: return false
    val matches = state.array("events").filterIsInstance<JsonObject>().filter { it.string("id") == id }
    return effectiveLegacyTransactions().none { it.id == id } &&
        matches.singleOrNull()?.let { sameExpenseSnapshot(it, event) } == true
}

/** Revalidate a queued loan payment against the current dated balance and physical sources.
 * The original event, including its purpose and exact amount, remains immutable. */
internal fun CanonicalFinanceDocument.validateLoanPaymentReplay(event: JsonObject, nowIso: String) {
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

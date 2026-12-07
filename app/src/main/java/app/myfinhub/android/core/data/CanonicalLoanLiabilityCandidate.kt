package app.myfinhub.android.core.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Synthetic reviewed candidate only. No UI, queue intent, repository save, or
 * CanonicalFinanceMutation can invoke a production liability write yet. */
internal data class ExplicitLoanPaymentDraft(
    val id: String, val loanId: String, val date: String, val accountId: String,
    val gross: Double, val principal: Double, val interest: Double, val fee: Double,
    val completedInstallments: Int, val category: String = "", val subcategory: String = "",
    val note: String = "",
)

private fun JsonObject.loanText(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Validate explicit wire data against the accepted #704 event contract. */
internal fun JsonObject.requireExplicitLoanWire() {
    val allocation = requireNotNull(canonicalLoanAllocation()) { "Invalid explicit loan allocation." }
    require(!loanText("loanId").isNullOrBlank() && loanText("date")?.isLoanDate() == true)
    val account = loanText("accountId")
    require(!account.isNullOrBlank() && account != CREDIT_ACCOUNT_ID)
    val count = number("installmentCount")
    require((get("installmentCount") as? JsonPrimitive)?.isString == false && count != null &&
        count in 0.0..100000.0 && count % 1.0 == 0.0)
    require(allocation.spending == 0.0 || !loanText("category").isNullOrBlank())
    require(setOf("fromAccountId", "toAccountId", "cardId", "statementId", "recurringId", "person",
        "counterpartyId", "expectedReturnDate", "funding", "parts", "feeForEventId", "sharedPurchaseGroupId",
        "repaymentForEventId", "savingSource").none { it in this })
    require(listOf("savingAmount", "receivableDelta", "creditDelta").all { key ->
        key !in this || ((get(key) as? JsonPrimitive)?.isString == false && number(key) == 0.0)
    })
    val leg = (get("legs") as? JsonArray)?.singleOrNull() as? JsonObject
    require(leg?.loanText("accountId") == account && leg?.liabilityCents("amount") == -liabilityCents("amount")!!)
}

private fun CanonicalFinanceDocument.liabilityLoans(): List<JsonObject> {
    val overrides = state.obj("loanOverrides")
    return seed.array("loans").filterIsInstance<JsonObject>().map {
        (overrides[it.string("id").orEmpty()] as? JsonObject) ?: it
    } + state.array("customLoans").filterIsInstance<JsonObject>()
}

private fun JsonObject.isExternalLiability() = !isOwnLoan() && string("accountingMode") == "liability-repayment"

private fun CanonicalFinanceDocument.requireCandidateLoan(loanId: String): JsonObject =
    requireNotNull(liabilityLoans().singleOrNull { it.loanText("id") == loanId && it.isExternalLiability() })
        .also { require(liabilityLoans().count { row -> row.string("id") == loanId } == 1) }

private fun CanonicalFinanceDocument.requireLiabilityCandidateState() {
    val events = state.array("events").filterIsInstance<JsonObject>()
    val loans = liabilityLoans()
    for (event in events) {
        if (event.string("kind") != "loan_payment") {
            require("loanAllocation" !in event)
            continue
        }
        event.requireExplicitLoanWire()
        requireCandidateLoan(requireNotNull(event.loanText("loanId")))
        val payer = canonicalAccounts().singleOrNull { it.id == event.loanText("accountId") }
        require(payer != null && payer.kind != "credit")
    }
    for (loan in loans) {
        val id = loan.string("id").orEmpty()
        val linked = events.filter { it.string("loanId") == id }
        if (linked.any { it.string("kind") == "loan_payment" }) {
            val installments = loan.number("installments") ?: Double.NaN
            val baselineCount = minOf(installments, (loan.number("paidCount") ?: 0.0) + (state.obj("loanExtra").number(id) ?: 0.0))
            val completed = baselineCount + linked.sumOf { it.canonicalLoanInstallmentCount().toLong() }
            require(completed.isFinite() && completed % 1.0 == 0.0 && completed in 0.0..installments)
            moneyToCents((loan.number("legacyPaidAmount") ?: baselineCount * (loan.number("installment") ?: 0.0)) +
                linked.sumOf { maxOf(0.0, it.number("amount") ?: 0.0) })
            moneyToCents((loan.number("total") ?: 0.0) - (loan.number("forgivenAmount") ?: 0.0))
        }
        if ("principalBaseline" in loan || "principalEvidenceHistory" in loan) {
            requireCandidateLoan(id)
            val anchor = loan.obj("principalBaseline").string("date").orEmpty()
            val last = (linked.map { it.string("date").orEmpty() } + anchor).maxOrNull().orEmpty()
            require(loan.evidencedLoanPrincipal(linked, last) !is CanonicalLoanPrincipalProjection.Invalid &&
                "principalBaseline" in loan)
        }
    }
}

private fun CanonicalFinanceDocument.candidateWithEvents(rows: List<JsonObject>): CanonicalFinanceDocument =
    copy(raw = raw.updated("state", state.updated("events", JsonArray(rows))))
        .also { it.requireLiabilityCandidateState() }

/** Exact captured previous row is deliberately stronger than just updatedAt.
 * No anchored changes, identity retyping or duplicate/global ID collision. */
internal fun CanonicalFinanceDocument.previewExplicitLoanPayment(
    draft: ExplicitLoanPaymentDraft, nowIso: String, expected: JsonObject? = null,
): CanonicalFinanceDocument {
    Instant.parse(nowIso)
    require(draft.id.isNotBlank() && draft.date.isLoanDate())
    val loan = requireCandidateLoan(draft.loanId)
    val rawEvents = state.array("events")
    val rows = rawEvents.filterIsInstance<JsonObject>()
    require(rows.size == rawEvents.size)
    val matches = rows.filter { it.string("id") == draft.id }
    require(effectiveLegacyTransactions().none { it.id == draft.id })
    if (expected == null) require(matches.isEmpty()) else {
        require(matches.singleOrNull() == expected && expected.loanText("kind") == "loan_payment" &&
            expected.loanText("loanId") == draft.loanId && !expected.loanText("updatedAt").isNullOrBlank() &&
            !expected.loanText("createdAt").isNullOrBlank())
    }
    val anchor = loan.obj("principalBaseline").string("date")
    require(anchor == null || (draft.date > anchor && (expected == null || expected.string("date").orEmpty() > anchor)))
    val excluding = copy(raw = raw.updated("state", state.updated("events", JsonArray(rows.filter { it.string("id") != draft.id }))))
    val remaining = excluding.canonicalLoanBalanceRows().single { it.id == draft.loanId }.remainingInstallments
    require(draft.completedInstallments in 0..remaining)
    val event = JsonObject(buildMap {
        putAll(expected.orEmpty())
        put("id", JsonPrimitive(draft.id)); put("kind", JsonPrimitive("loan_payment")); put("loanId", JsonPrimitive(draft.loanId))
        put("date", JsonPrimitive(draft.date)); put("accountId", JsonPrimitive(draft.accountId)); put("amount", JsonPrimitive(draft.gross))
        put("note", JsonPrimitive(draft.note)); put("installmentCount", JsonPrimitive(draft.completedInstallments))
        if (draft.category.isNotBlank()) put("category", JsonPrimitive(draft.category)) else remove("category")
        if (draft.subcategory.isNotBlank()) put("subcategory", JsonPrimitive(draft.subcategory)) else remove("subcategory")
        put("loanAllocation", JsonObject(mapOf("principal" to JsonPrimitive(draft.principal),
            "interest" to JsonPrimitive(draft.interest), "fee" to JsonPrimitive(draft.fee))))
        put("legs", JsonArray(listOf(JsonObject(mapOf("accountId" to JsonPrimitive(draft.accountId), "amount" to JsonPrimitive(-draft.gross))))))
        put("createdAt", expected?.get("createdAt") ?: JsonPrimitive(nowIso)); put("updatedAt", JsonPrimitive(nowIso))
    })
    event.requireExplicitLoanWire()
    return candidateWithEvents(if (expected == null) rows + event else rows.map { if (it == expected) event else it })
}

internal fun CanonicalFinanceDocument.previewRemoveExplicitLoanPayment(expected: JsonObject): CanonicalFinanceDocument {
    require(expected.loanText("kind") == "loan_payment" && !expected.loanText("updatedAt").isNullOrBlank())
    val id = requireNotNull(expected.loanText("id"))
    val loan = requireCandidateLoan(requireNotNull(expected.loanText("loanId")))
    val anchor = loan.obj("principalBaseline").string("date")
    require(anchor == null || expected.string("date").orEmpty() > anchor)
    val rawEvents = state.array("events")
    val rows = rawEvents.filterIsInstance<JsonObject>()
    require(rows.size == rawEvents.size && rows.singleOrNull { it.string("id") == id } == expected)
    return candidateWithEvents(rows.filterNot { it == expected })
}

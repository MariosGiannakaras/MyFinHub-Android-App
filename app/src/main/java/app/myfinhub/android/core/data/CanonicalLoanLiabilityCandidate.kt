package app.myfinhub.android.core.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Synthetic reviewed candidate only. The dedicated recipe must still pass
 * the closed compatibility gate before any live write can occur. */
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

internal fun CanonicalFinanceDocument.requireCandidateLoan(loanId: String): JsonObject =
    requireNotNull(liabilityLoans().singleOrNull { it.loanText("id") == loanId && it.isExternalLiability() })
        .also { require(liabilityLoans().count { row -> row.string("id") == loanId } == 1) }

internal fun CanonicalFinanceDocument.requireLiabilityCandidateState() {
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
    require(!hasLoanPaymentLegacyId(draft.id))
    requireLoanPaymentUnreferenced(draft.id)
    if (expected == null) require(matches.isEmpty()) else {
        require(matches.singleOrNull() == expected && expected.loanText("kind") == "loan_payment" &&
            expected.loanText("loanId") == draft.loanId && !expected.loanText("updatedAt").isNullOrBlank() &&
            !expected.loanText("createdAt").isNullOrBlank())
    }
    // Validate changed purpose against the current canonical taxonomy. A
    // retained historical category/alias is not rewritten merely by editing.
    val category = draft.category
    val sub = draft.subcategory
    if (expected == null || expected.string("category").orEmpty() != category ||
        expected.string("subcategory").orEmpty() != sub) {
        require(category == category.trim() && sub == sub.trim())
        require(category.isNotBlank() || sub.isBlank())
        val tree = canonicalCategoryTaxonomy("expense")
        val flat = settingsObject().array("expenseCategories").mapNotNull { (it as? JsonPrimitive)?.content }
        if (category.isNotBlank()) {
            if (tree.isNotEmpty()) {
                val row = requireNotNull(tree.singleOrNull { it.name == category })
                require(sub.isBlank() || sub in row.subcategories)
            } else if (flat.isNotEmpty()) require(category in flat && sub.isBlank())
        }
    }
    val anchor = loan.obj("principalBaseline").string("date")
    require(anchor == null || (draft.date > anchor && (expected == null || expected.string("date").orEmpty() > anchor)))
    val excluding = copy(raw = raw.updated("state", state.updated("events", JsonArray(rows.filter { it.string("id") != draft.id }))))
    val remaining = excluding.canonicalLoanBalanceRows().single { it.id == draft.loanId }.remainingInstallments
    require(draft.completedInstallments in 0..remaining)
    val event = draft.toExplicitLoanEvent(nowIso, expected)
    return candidateWithEvents(if (expected == null) rows + event else rows.map { if (it == expected) event else it })
}

internal fun CanonicalFinanceDocument.previewRemoveExplicitLoanPayment(expected: JsonObject): CanonicalFinanceDocument {
    require(expected.loanText("kind") == "loan_payment" && !expected.loanText("updatedAt").isNullOrBlank())
    val id = requireNotNull(expected.loanText("id"))
    val loan = requireCandidateLoan(requireNotNull(expected.loanText("loanId")))
    require(!hasLoanPaymentLegacyId(id))
    requireLoanPaymentUnreferenced(id)
    val anchor = loan.obj("principalBaseline").string("date")
    require(anchor == null || expected.string("date").orEmpty() > anchor)
    val rawEvents = state.array("events")
    val rows = rawEvents.filterIsInstance<JsonObject>()
    require(rows.size == rawEvents.size && rows.singleOrNull { it.string("id") == id } == expected)
    return candidateWithEvents(rows.filterNot { it == expected })
}

/** Deterministic receipt construction shared by preview and durable recipe decoding. */
internal fun ExplicitLoanPaymentDraft.toExplicitLoanEvent(nowIso: String, expected: JsonObject?): JsonObject {
    return JsonObject(buildMap {
        putAll(expected.orEmpty())
        if (expected == null) {
            // Match the accepted Web createEvent factory on new rows; do not
            // synthesize these optional values on unchanged historical rows.
            put("source", JsonPrimitive("user"))
            put("savingAmount", JsonPrimitive(0))
            put("receivableDelta", JsonPrimitive(0))
            put("creditDelta", JsonPrimitive(0))
        }
        put("id", JsonPrimitive(id)); put("kind", JsonPrimitive("loan_payment")); put("loanId", JsonPrimitive(loanId))
        put("date", JsonPrimitive(date)); put("accountId", JsonPrimitive(accountId)); put("amount", JsonPrimitive(gross))
        put("note", JsonPrimitive(note)); put("installmentCount", JsonPrimitive(completedInstallments))
        if (category.isNotBlank()) put("category", JsonPrimitive(category)) else remove("category")
        if (subcategory.isNotBlank()) put("subcategory", JsonPrimitive(subcategory)) else remove("subcategory")
        put("loanAllocation", JsonObject(mapOf("principal" to JsonPrimitive(principal),
            "interest" to JsonPrimitive(interest), "fee" to JsonPrimitive(fee))))
        val previousLeg = (expected?.get("legs") as? JsonArray)?.singleOrNull() as? JsonObject
        val extra = previousLeg?.filterKeys { it != "accountId" && it != "amount" }.orEmpty()
        // Unknown leg metadata cannot be silently discarded or reassigned.
        require(extra.isEmpty() || (previousLeg?.string("accountId") == accountId &&
            previousLeg?.number("amount") == -gross))
        put("legs", JsonArray(listOf(JsonObject(extra + mapOf(
            "accountId" to JsonPrimitive(accountId), "amount" to JsonPrimitive(-gross))))))
        put("createdAt", expected?.get("createdAt") ?: JsonPrimitive(nowIso)); put("updatedAt", JsonPrimitive(nowIso))
    }).also { it.requireExplicitLoanWire() }
}

internal fun CanonicalFinanceDocument.hasLoanPaymentLegacyId(id: String): Boolean =
    effectiveLegacyTransactions().any { it.id == id } ||
        (seed.array("transactions") + state.array("customTransactions")).filterIsInstance<JsonObject>()
            .any { it.string("id") == id }

internal fun CanonicalFinanceDocument.requireLoanPaymentUnreferenced(id: String) {
    require(id !in sharedPurchaseProtectedEventIds())
    require(state.array("events").filterIsInstance<JsonObject>().none { it.string("feeForEventId") == id })
}

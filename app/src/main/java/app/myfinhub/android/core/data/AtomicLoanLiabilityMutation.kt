package app.myfinhub.android.core.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Web #702 deployed the #704 explicit liability contract in v1.7.6 at
 * f0441fd31fb60b0b8bd82a83ef9588c86489c876. Only the dedicated reviewed
 * recipe may write; the ordinary raw-row and principal-evidence guards remain. */
internal const val LOAN_LIABILITY_WRITES_ENABLED = true
internal const val LOAN_LIABILITY_DEPLOYMENT_PENDING =
    "Η καταχώριση πληρωμών δανείου δεν είναι ακόμη διαθέσιμη για αποθήκευση."

private fun JsonObject.requiredLoanText(key: String) =
    requireNotNull((get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content)
private fun JsonObject.requiredLoanNumber(key: String): Double {
    require((get(key) as? JsonPrimitive)?.isString == false)
    return requireNotNull(number(key)).also { require(it.isFinite()) }
}

private fun ExplicitLoanPaymentDraft.toRecipe() = JsonObject(mapOf(
    "id" to JsonPrimitive(id), "loanId" to JsonPrimitive(loanId), "date" to JsonPrimitive(date),
    "accountId" to JsonPrimitive(accountId), "gross" to JsonPrimitive(gross),
    "principal" to JsonPrimitive(principal), "interest" to JsonPrimitive(interest), "fee" to JsonPrimitive(fee),
    "completedInstallments" to JsonPrimitive(completedInstallments), "category" to JsonPrimitive(category),
    "subcategory" to JsonPrimitive(subcategory), "note" to JsonPrimitive(note),
))
private fun JsonObject.toLoanDraft(): ExplicitLoanPaymentDraft {
    require(keys == setOf("id", "loanId", "date", "accountId", "gross", "principal", "interest", "fee",
        "completedInstallments", "category", "subcategory", "note"))
    val count = requiredLoanNumber("completedInstallments")
    require(count in 0.0..100000.0 && count % 1.0 == 0.0)
    return ExplicitLoanPaymentDraft(requiredLoanText("id"), requiredLoanText("loanId"), requiredLoanText("date"),
        requiredLoanText("accountId"), requiredLoanNumber("gross"), requiredLoanNumber("principal"),
        requiredLoanNumber("interest"), requiredLoanNumber("fee"), count.toInt(),
        requiredLoanText("category"), requiredLoanText("subcategory"), requiredLoanText("note"))
}

/** A related closure, not an entire FinanceData replacement. A stale baseline,
 * linked posting, imported count or identity may change the reviewed result. */
private data class LoanLiabilityClosure(val loan: JsonObject, val extra: JsonElement?, val linked: List<JsonObject>) {
    val loanId get() = loan.requiredLoanText("id")
    init {
        require(loanId.isNotBlank())
        require(linked.all { it.requiredLoanText("loanId") == loanId })
        val ids = linked.map { it.requiredLoanText("id") }
        require(ids.all(String::isNotBlank) && ids.distinct().size == ids.size)
    }
    fun toWire() = JsonObject(buildMap {
        put("loan", loan); extra?.let { put("extra", it) }; put("linked", JsonArray(linked))
    })
    fun event(id: String): JsonObject? = linked.singleOrNull { it.string("id") == id }
}
private fun JsonObject.toLiabilityClosure(): LoanLiabilityClosure {
    require(keys.all { it in setOf("loan", "extra", "linked") })
    return LoanLiabilityClosure(get("loan") as JsonObject, get("extra"),
        (get("linked") as JsonArray).map { it as JsonObject })
}
private fun CanonicalFinanceDocument.liabilityClosure(loanId: String, eventId: String): LoanLiabilityClosure {
    val loan = requireCandidateLoan(loanId)
    val raw = state.array("events")
    require("events" !in state || state["events"] is JsonArray)
    val rows = raw.filterIsInstance<JsonObject>()
    require(rows.size == raw.size)
    val linked = rows.filter { it.string("loanId") == loanId }
    require(!hasLoanPaymentLegacyId(eventId))
    requireLoanPaymentUnreferenced(eventId)
    // Do not mistake a retyped/unlinked row or a collision elsewhere for removal.
    require(rows.count { it.string("id") == eventId } == linked.count { it.string("id") == eventId })
    require(linked.all { row -> rows.count { it.string("id") == row.string("id") } == 1 })
    return LoanLiabilityClosure(loan, state.obj("loanExtra")[loanId], linked)
}

internal fun CanonicalFinanceDocument.captureLoanLiabilityReview(loanId: String, eventId: String): JsonObject =
    liabilityClosure(loanId, eventId).toWire()

/** Durable, exact reviewed recipe; no generic append/edit/delete fallback.
 * Candidate-only methods are exercised with synthetic FinanceData. */
internal data class AtomicLoanLiabilityMutation private constructor(val payload: JsonObject) : CanonicalFinanceMutation {
    private val operation = payload.requiredLoanText("operation")
    val eventId = payload.requiredLoanText("eventId")
    val loanId = payload.requiredLoanText("loanId")
    private val nowIso = payload.requiredLoanText("nowIso")
    private val before = (payload["before"] as JsonObject).toLiabilityClosure()
    private val after = (payload["after"] as JsonObject).toLiabilityClosure()
    private val draft = payload["draft"]?.let { (it as JsonObject).toLoanDraft() }
    val isRemoval get() = operation == "remove"
    override val description = "Πληρωμή δανείου"

    init {
        require(payload.keys == setOf("operation", "eventId", "loanId", "nowIso", "before", "after") +
            (if (draft == null) emptySet() else setOf("draft")))
        require(eventId.isNotBlank() && eventId == eventId.trim() && loanId.isNotBlank())
        Instant.parse(nowIso)
        require(operation in setOf("replace", "remove") && (draft == null) == isRemoval)
        require(before.loanId == loanId && after.loan == before.loan && after.extra == before.extra)
        val old = before.event(eventId)
        old?.let {
            it.requireExplicitLoanWire()
            require(!it.string("createdAt").isNullOrBlank() && !it.string("updatedAt").isNullOrBlank())
        }
        val anchor = before.loan.obj("principalBaseline").string("date")
        if (anchor != null) require((old == null || old.string("date").orEmpty() > anchor) &&
            (draft == null || draft.date > anchor))
        val expected = if (isRemoval) {
            requireNotNull(old)
            before.linked.filterNot { it == old }
        } else {
            val next = requireNotNull(draft)
            require(next.id == eventId && next.loanId == loanId)
            val row = next.toExplicitLoanEvent(nowIso, old)
            if (old == null) before.linked + row else before.linked.map { if (it == old) row else it }
        }
        require(sameExpenseSnapshot(JsonArray(after.linked), JsonArray(expected))) {
            "Η αποθηκευμένη επιβεβαίωση πληρωμής δεν συμφωνεί με τη συνταγή."
        }
    }

    internal fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        document.requireLiabilityCandidateState()
        document.requireValidChangedLegacyAllocations(document)
        sameExpenseSnapshot(document.liabilityClosure(loanId, eventId).toWire(), after.toWire())
    }.getOrDefault(false)

    fun satisfiedBy(document: CanonicalFinanceDocument) = LOAN_LIABILITY_WRITES_ENABLED && candidateSatisfiedBy(document)
    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(LOAN_LIABILITY_WRITES_ENABLED) { LOAN_LIABILITY_DEPLOYMENT_PENDING }
        return applyCandidate(document)
    }

    internal fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        if (candidateSatisfiedBy(document)) return document
        val fresh = document.liabilityClosure(loanId, eventId)
        require(sameExpenseSnapshot(fresh.toWire(), before.toWire())) {
            "Η κατάσταση του δανείου άλλαξε. Έλεγξε ξανά την πληρωμή."
        }
        document.requireValidChangedLegacyAllocations(document)
        val result = if (isRemoval) document.previewRemoveExplicitLoanPayment(requireNotNull(fresh.event(eventId)))
            else document.previewExplicitLoanPayment(requireNotNull(draft), nowIso, fresh.event(eventId))
        require(candidateSatisfiedBy(result)) { "Η πληρωμή δεν συμφωνεί με την επιβεβαίωση." }
        return result.copy(raw = result.raw.updated("updatedAt", JsonPrimitive(nowIso)))
    }

    companion object {
        internal fun fromPayload(payload: JsonObject) = AtomicLoanLiabilityMutation(payload)

        internal fun replace(document: CanonicalFinanceDocument, draft: ExplicitLoanPaymentDraft,
                             nowIso: String, expected: JsonObject? = null): AtomicLoanLiabilityMutation {
            val before = document.liabilityClosure(draft.loanId, draft.id)
            require(before.event(draft.id) == expected)
            document.requireValidChangedLegacyAllocations(document)
            val preview = document.previewExplicitLoanPayment(draft, nowIso, expected)
            return prepare(before, preview, draft.id, nowIso, draft)
        }

        internal fun remove(document: CanonicalFinanceDocument, expected: JsonObject, nowIso: String): AtomicLoanLiabilityMutation {
            val eventId = expected.requiredLoanText("id")
            val before = document.liabilityClosure(expected.requiredLoanText("loanId"), eventId)
            require(before.event(eventId) == expected)
            document.requireValidChangedLegacyAllocations(document)
            val preview = document.previewRemoveExplicitLoanPayment(expected)
            return prepare(before, preview, eventId, nowIso, null)
        }

        private fun prepare(before: LoanLiabilityClosure, preview: CanonicalFinanceDocument, eventId: String,
                            nowIso: String, draft: ExplicitLoanPaymentDraft?) = AtomicLoanLiabilityMutation(JsonObject(buildMap {
            put("operation", JsonPrimitive(if (draft == null) "remove" else "replace"))
            put("eventId", JsonPrimitive(eventId)); put("loanId", JsonPrimitive(before.loanId)); put("nowIso", JsonPrimitive(nowIso))
            put("before", before.toWire()); put("after", preview.liabilityClosure(before.loanId, eventId).toWire())
            draft?.let { put("draft", it.toRecipe()) }
        })).also { require(it.candidateSatisfiedBy(preview)) }
    }
}

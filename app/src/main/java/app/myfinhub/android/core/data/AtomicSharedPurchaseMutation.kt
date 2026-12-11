package app.myfinhub.android.core.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Web #702 deployed the accepted #701/#713 grouped-payment SQL contract at
 * f0441fd31fb60b0b8bd82a83ef9588c86489c876 (74 migrations). This source
 * checkpoint enables the reviewed native writer for exact-head validation.
 * The compile-time gate cannot be changed by cached data or UI flags.
 */
internal const val SHARED_PURCHASE_WRITES_ENABLED = true
internal const val SHARED_PURCHASE_DEPLOYMENT_PENDING =
    "Οι ομαδοποιημένες πληρωμές δεν είναι ακόμη διαθέσιμες για αποθήκευση."

internal fun SharedPurchaseSnapshot.toSharedPurchaseReview() = JsonObject(buildMap {
    put("root", root)
    own?.let { put("own", it) }
    put("repayments", JsonArray(repayments))
})
internal fun JsonObject.sharedPurchaseReviewSnapshot(): SharedPurchaseSnapshot = SharedPurchaseSnapshot(
    requireNotNull(this["root"] as? JsonObject),
    this["own"]?.let { it as JsonObject },
    (this["repayments"] as JsonArray).map { it as JsonObject },
)
private fun SharedPurchaseSnapshot.ids(): Set<String> =
    (listOfNotNull(root, own) + repayments).map { requireNotNull(it.string("id")) }.toSet()

private fun SharedPurchaseDraft.toWire() = JsonObject(buildMap {
    put("mode",JsonPrimitive(mode.name)); put("date",JsonPrimitive(date))
    put("grossAmount",JsonPrimitive(grossAmount)); put("thirdPartyAmount",JsonPrimitive(thirdPartyAmount))
    put("paymentAccountId",JsonPrimitive(paymentAccountId)); put("category",JsonPrimitive(category))
    put("note",JsonPrimitive(note))
    reimbursementAccountId?.let { put("reimbursementAccountId",JsonPrimitive(it)) }
    person?.let { put("person",JsonPrimitive(it)) }
    subcategory?.let { put("subcategory",JsonPrimitive(it)) }
    counterpartyId?.let { put("counterpartyId",JsonPrimitive(it)) }
    personalParts?.let { put("personalParts", it) }
})
private fun JsonObject.requireString(key: String) =
    requireNotNull((this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content)
private fun JsonObject.requireNumber(key: String): Double {
    require((this[key] as? JsonPrimitive)?.isString == false)
    return requireNotNull(number(key))
}
private fun JsonObject.toDraft() = SharedPurchaseDraft(
    SharedPurchaseMode.valueOf(requireString("mode")), requireString("date"),
    requireNumber("grossAmount"), requireNumber("thirdPartyAmount"), requireString("paymentAccountId"),
    string("reimbursementAccountId"), string("person"), requireString("category"), string("subcategory"),
    requireString("note"), string("counterpartyId"),
    this["personalParts"]?.let { requireNotNull(it as? JsonArray) },
)

/**
 * Exactly one queue item and one revision save per logical grouped operation.
 * Store the recipe and reviewed source/result closure, not any replacement
 * FinanceData. Revalidate on the latest document and only acknowledge the
 * complete receipt (including absence of removed members).
 */
internal data class AtomicSharedPurchaseMutation private constructor(
    val payload: JsonObject,
) : CanonicalFinanceMutation {
    private val operation = payload.requireString("operation")
    val rootId = payload.requireString("rootId")
    private val nowIso = payload.requireString("nowIso")
    private val before = payload["before"]?.let { (it as JsonObject).sharedPurchaseReviewSnapshot() }
    private val after = payload["after"]?.let { (it as JsonObject).sharedPurchaseReviewSnapshot() }
    private val args = payload["args"] as JsonObject

    init {
        require(operation in setOf("replace","remove","repay","removeRepayment"))
        require(rootId.isNotBlank() && rootId == rootId.trim())
        Instant.parse(nowIso)
        require(before == null || before.rootId == rootId)
        require(after == null || after.rootId == rootId)
        require((operation == "remove") == (after == null))
        require(operation == "replace" || before != null)
        listOfNotNull(before, after).forEach {
            require(it.ids().size == 1 + (if (it.own != null) 1 else 0) + it.repayments.size)
        }
        when (operation) {
            "replace" -> (args["draft"] as JsonObject).toDraft()
            "repay" -> {
                args.requireString("repaymentId"); args.requireString("day")
                args.requireNumber("amount"); args.requireString("accountId")
                args.requireString("person"); args.requireString("note")
                args["expectedRepayment"]?.let { require(it is JsonObject) }
            }
            "removeRepayment" -> require(args["expectedRepayment"] is JsonObject)
            "remove" -> require(args.isEmpty())
        }
    }

    override val description = "Ομαδοποιημένη πληρωμή"
    val isNewPurchase: Boolean get() = operation == "replace" && before == null
    val affectedIds: Set<String> get() = before?.ids().orEmpty() + after?.ids().orEmpty()
    val deletedIds: Set<String> get() = before?.ids().orEmpty() - after?.ids().orEmpty()

    private fun CanonicalFinanceDocument.hasEventOrLegacyId(id: String): Boolean =
        state.array("events").filterIsInstance<JsonObject>().any { it.string("id") == id } ||
            effectiveLegacyTransactions().any { it.id == id } ||
            (seed.array("transactions") + state.array("customTransactions")).filterIsInstance<JsonObject>()
                .any { it.string("id") == id }

    /** Testable receipt logic; never a production acknowledgement while the compatibility gate is closed. */
    internal fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        require(document.state["events"] == null || document.state["events"] is JsonArray)
        if (deletedIds.any { document.hasEventOrLegacyId(it) || it in document.sharedPurchaseProtectedEventIds() }) {
            return@runCatching false
        }
        if (after == null) {
            before != null && !document.hasEventOrLegacyId(rootId) &&
                rootId !in document.sharedPurchaseProtectedEventIds()
        } else {
            sameExpenseSnapshot(document.requireSharedPurchaseSnapshot(rootId).toSharedPurchaseReview(), after.toSharedPurchaseReview())
        }
    }.getOrDefault(false)

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        SHARED_PURCHASE_WRITES_ENABLED && candidateSatisfiedBy(document)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(SHARED_PURCHASE_WRITES_ENABLED) { SHARED_PURCHASE_DEPLOYMENT_PENDING }
        return applyCandidate(document)
    }

    /** Same replay body used by apply once compatible. Only synthetic tests may
     * evaluate it before deployment; there is no alternate production save path. */
    internal fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        if (candidateSatisfiedBy(document)) return document
        val preview = runRecipe(document,operation,rootId,nowIso,before,args)
        preview.requireValidChangedLegacyAllocations(document)
        require(candidateSatisfiedBy(preview)) { "Η ομάδα δεν συμφωνεί με την επιβεβαιωμένη αλλαγή." }
        return preview.copy(raw = preview.raw.updated("updatedAt",JsonPrimitive(nowIso)))
    }

    companion object {
        internal fun fromPayload(payload: JsonObject) = AtomicSharedPurchaseMutation(payload)

        private fun runRecipe(document: CanonicalFinanceDocument, operation: String, rootId: String, nowIso: String,
                              before: SharedPurchaseSnapshot?, args: JsonObject): CanonicalFinanceDocument = when(operation) {
            "replace" -> document.previewSharedPurchase((args["draft"] as JsonObject).toDraft(),rootId,
                args.string("newOwnId"),nowIso,before)
            "remove" -> document.previewRemoveSharedPurchase(requireNotNull(before))
            "repay" -> document.previewSharedAdvanceRepayment(requireNotNull(before),args.requireString("repaymentId"),
                args.requireString("day"),args.requireNumber("amount"),args.requireString("accountId"),
                args.requireString("person"),args.requireString("note"),nowIso,args["expectedRepayment"]?.let { it as JsonObject })
            "removeRepayment" -> document.previewRemoveSharedAdvanceRepayment(requireNotNull(before),
                args["expectedRepayment"] as JsonObject)
            else -> error("Invalid shared purchase operation.")
        }

        private fun prepare(document: CanonicalFinanceDocument, operation: String, rootId: String, nowIso: String,
                            before: SharedPurchaseSnapshot?, args: JsonObject): AtomicSharedPurchaseMutation {
            Instant.parse(nowIso)
            val reviewed = runRecipe(document,operation,rootId,nowIso,before,args)
            reviewed.requireValidChangedLegacyAllocations(document)
            val after = if (operation == "remove") null else reviewed.requireSharedPurchaseSnapshot(rootId)
            return AtomicSharedPurchaseMutation(JsonObject(buildMap {
                put("operation",JsonPrimitive(operation)); put("rootId",JsonPrimitive(rootId)); put("nowIso",JsonPrimitive(nowIso))
                before?.let { put("before",it.toSharedPurchaseReview()) }; after?.let { put("after",it.toSharedPurchaseReview()) }
                put("args",args)
            })).also { require(it.candidateSatisfiedBy(reviewed)) }
        }

        internal fun replace(document: CanonicalFinanceDocument,draft: SharedPurchaseDraft,rootId: String,
                             newOwnId: String?,nowIso: String,before: SharedPurchaseSnapshot? = null) =
            prepare(document,"replace",rootId,nowIso,before,JsonObject(buildMap {
                put("draft",draft.toWire()); newOwnId?.let { put("newOwnId",JsonPrimitive(it)) }
            }))

        internal fun remove(document: CanonicalFinanceDocument,before: SharedPurchaseSnapshot,nowIso: String) =
            prepare(document,"remove",before.rootId,nowIso,before,JsonObject(emptyMap()))

        internal fun repay(document: CanonicalFinanceDocument,before: SharedPurchaseSnapshot,repaymentId: String,
                           day: String,amount: Double,accountId: String,person: String,note: String,nowIso: String,
                           expectedRepayment: JsonObject? = null) =
            prepare(document,"repay",before.rootId,nowIso,before,JsonObject(buildMap {
                put("repaymentId",JsonPrimitive(repaymentId)); put("day",JsonPrimitive(day)); put("amount",JsonPrimitive(amount))
                put("accountId",JsonPrimitive(accountId)); put("person",JsonPrimitive(person)); put("note",JsonPrimitive(note))
                expectedRepayment?.let { put("expectedRepayment",it) }
            }))

        internal fun removeRepayment(document: CanonicalFinanceDocument,before: SharedPurchaseSnapshot,
                                     repayment: JsonObject,nowIso: String) =
            prepare(document,"removeRepayment",before.rootId,nowIso,before,JsonObject(mapOf("expectedRepayment" to repayment)))
    }
}

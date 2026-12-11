package app.myfinhub.android.core.data

import kotlin.math.roundToInt

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.floor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * A user-approved, replayable canonical mutation.
 *
 * Mutation instances contain stable ids/timestamps so an explicit retry after a 409 can load the
 * newest server revision and replay the same intent without creating duplicate events.
 */
sealed interface CanonicalFinanceMutation {
    val description: String
    fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument
}

data class CanonicalSplitDraft(
    val id: String,
    val label: String,
    val category: String,
    val subcategory: String? = null,
    val amount: Double,
)

data class CanonicalEventDraft(
    val kind: String,
    val date: String,
    val amount: Double,
    val note: String,
    val category: String? = null,
    val accountId: String? = null,
    val fromAccountId: String? = null,
    val toAccountId: String? = null,
    val cardId: String? = null,
    val statementId: String? = null,
    val parts: List<CanonicalSplitDraft> = emptyList(),
)

/**
 * Compatibility adapter for the legacy four-kind constructor.
 *
 * All new financial events must use the single strict canonical transaction validator and
 * [AppendCanonicalEvent] replay boundary, regardless of which historical UI caller initiates them.
 * Keep the old public DTO for pending-mutation wire compatibility; do not rebuild event JSON here.
 */
fun createCanonicalEventMutation(
    document: CanonicalFinanceDocument,
    draft: CanonicalEventDraft,
    eventId: String,
    nowIso: String,
): CanonicalFinanceMutation {
    require(eventId.isNotBlank()) { "Απαιτείται αναγνωριστικό κίνησης." }
    require(draft.date.isNotBlank()) { "Απαιτείται ημερομηνία." }
    require(draft.note.isNotBlank()) { "Πρόσθεσε μια σύντομη περιγραφή." }
    require(draft.kind in setOf("expense", "transfer", "card_payment", "split")) {
        "Unsupported legacy Android event kind."
    }
    val amountCents = moneyToCents(draft.amount)
    require(amountCents > 0L) { "Το ποσό πρέπει να είναι μεγαλύτερο από μηδέν." }
    if (draft.kind == "split") {
        require(draft.parts.size >= 2) { "Ο διαχωρισμός χρειάζεται τουλάχιστον δύο μέρη." }
        require(draft.parts.sumOf { moneyToCents(it.amount) } == amountCents) {
            "Τα επιμέρους ποσά πρέπει να ισούνται ακριβώς με το σύνολο."
        }
    }

    return createCanonicalTransactionEntryMutation(
        document = document,
        draft = CanonicalTransactionEntryDraft(
            kind = draft.kind,
            date = draft.date,
            amount = centsToMoney(amountCents),
            note = draft.note,
            category = draft.category,
            accountId = draft.accountId,
            fromAccountId = draft.fromAccountId,
            toAccountId = draft.toAccountId,
            cardId = draft.cardId,
            statementId = draft.statementId,
            parts = draft.parts.map { part ->
                CanonicalTransactionSplitDraft(
                    id = part.id,
                    label = part.label,
                    category = part.category.trim().ifBlank { "Άλλο" },
                    subcategory = part.subcategory,
                    amount = part.amount,
                )
            },
        ),
        eventId = eventId,
        nowIso = nowIso,
    )
}

data class AppendCanonicalEvent(
    val event: JsonObject,
    val nowIso: String,
    val linkedFee: JsonObject? = null,
    val reconciliationReview: JsonObject? = null,
    val lendingWriteOffReview: JsonObject? = null,
) : CanonicalFinanceMutation {
    override val description: String = "Αποθήκευση κίνησης"

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(!event.hasSharedPurchaseMarker() && linkedFee?.hasSharedPurchaseMarker() != true) {
            SHARED_PURCHASE_READ_ONLY
        }
        require(event.string("feeForEventId") == null) { "Η προμήθεια χρειάζεται ενιαία καταχώριση με την κύρια κίνηση." }
        require(event.string("kind") == "reconciliation" || reconciliationReview == null)
        require(event.string("kind") != "reconciliation" || linkedFee == null)
        require(event.string("kind") == "lending_writeoff" || lendingWriteOffReview == null)
        require(event.string("kind") != "lending_writeoff" || linkedFee == null)
        // A previously accepted generic loan posting is read-only, not an
        // uncommitted write. Prove the exact immutable receipt before applying
        // the ordinary target guard; never allow new/changed or grouped rows.
        if (event.isUnsupportedGenericLoanSettlement() && linkedFee == null &&
            document.loanPaymentAppendSatisfied(event)) return document
        event.string("id")?.let(document::requireOrdinaryActivityTarget)
        linkedFee?.let { return document.appendLinkedFee(event, it, nowIso) }
        val id = event.string("id") ?: error("Event id is required")
        val events = document.state.array("events")
        if (event.string("kind") == "reconciliation") {
            if (document.reconciliationAppendSatisfied(event)) return document
            require(events.none { (it as? JsonObject)?.string("id") == id }) {
                "Η διόρθωση υπάρχει ήδη με διαφορετικά στοιχεία."
            }
            document.validateReconciliationReplay(event, reconciliationReview)
        } else if (event.string("kind") == "lending_writeoff") {
            if (document.lendingWriteOffSatisfied(event)) return document
            require(events.none { (it as? JsonObject)?.string("id") == id }) {
                "Η διαγραφή απαίτησης υπάρχει ήδη με διαφορετικά στοιχεία."
            }
            document.validateLendingWriteOffReplay(event, lendingWriteOffReview)
        } else if (event.string("loanId") != null) {
            if (document.loanPaymentAppendSatisfied(event)) return document
            require(events.none { (it as? JsonObject)?.string("id") == id }) {
                "Η πληρωμή δανείου υπάρχει ήδη με διαφορετικά στοιχεία."
            }
            document.validateLoanPaymentReplay(event, nowIso)
        } else {
            require(id.isNotBlank() && id == id.trim() &&
                document.effectiveLegacyTransactions().none { it.id == id }) {
                "Η κίνηση έχει μη έγκυρο ή αμφίσημο αναγνωριστικό."
            }
            if (events.any { (it as? JsonObject)?.string("id") == id }) {
                require(document.canonicalAppendSatisfied(event)) {
                    "Η κίνηση υπάρχει ήδη με διαφορετικά ή αμφίσημα στοιχεία."
                }
                return document
            }
        }
        if (event.string("kind") == "repayment") document.validateLendingRepaymentReplay(event)
        document.validateCanonicalPurchaseFundingReplay(event)
        // The immutable queued event may be replayed on a newer server source.
        // For an explicitly linked card payment, do NOT silently strip its chosen
        // statement if that ID disappeared, moved cards, or became ambiguous.
        // An unlinked card payment keeps its established Web behavior.
        if (event.string("kind") == "card_payment") {
            val explicitStatementId = event.string("statementId")?.takeIf(String::isNotEmpty)
            if (explicitStatementId != null) {
                require(explicitStatementId.isNotBlank() &&
                    document.canonicalStatementSourceIdCounts()[explicitStatementId] == 1
                ) { "Η σύνδεση πληρωμής έχει μη μοναδικό ή άγνωστο ιστορικό ID κατάστασης." }
                val owner = document.state.array("creditStatements")
                    .filterIsInstance<JsonObject>()
                    .singleOrNull { it.string("id") == explicitStatementId }
                    ?.string("cardId")
                require(!owner.isNullOrBlank() && owner == event.string("cardId")) {
                    "Η επιλεγμένη κατάσταση δεν ανήκει πλέον σε αυτή την πιστωτική κάρτα."
                }
            }
        }
        // Match Web creditStatements.ts at the canonical append/replay boundary.
        // Unlinked repayments stay unallocated until a statement is explicitly selected.
        val prepared = document.prepareCanonicalCreditStatementEvent(event, nowIso)
        var nextState = document.state.updated("events", JsonArray(events + prepared.event))
        if (prepared.statements != document.state.array("creditStatements")) {
            nextState = nextState.updated("creditStatements", JsonArray(prepared.statements))
        }
        val appended = document.withMutableState(nextState, nowIso)
        // Do not write an automatically linked purchase whose derived receipt
        // cannot be proven from the statement record (e.g. ambiguous imported cycles).
        if (event.string("statementId").isNullOrEmpty() &&
            !prepared.event.string("statementId").isNullOrEmpty()) {
            require(appended.canonicalAppendSatisfied(event)) {
                "Η αυτόματη σύνδεση με κατάσταση πιστωτικής είναι αμφίσημη."
            }
        }
        return appended
    }
}

/**
 * Owner-approved recurring pause/stop/reactivation through canonical finance state.
 * Seeded rows write complete recurringOverrides records; custom rows are edited in place.
 * No synthetic payments or seed mutations are created.
 */
data class SetCanonicalRecurringStatus(
    val recurringId: String,
    val status: String,
    val nowIso: String,
    /** null preserves replay compatibility with historical status intents. */
    val expected: JsonObject? = null,
) : CanonicalFinanceMutation {
    override val description: String = "Αλλαγή κατάστασης παγίου"

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(recurringId.isNotBlank()) { "Απαιτείται αναγνωριστικό παγίου." }
        require(status in setOf("active", "paused", "stopped")) { "Άγνωστη κατάσταση παγίου." }
        // A duplicate historical ID would change the first matching source
        // while leaving other rows inconsistent. Preserve them read-only.
        require(document.allCanonicalRecurringItems().count { it.id == recurringId } == 1) {
            "Το πάγιο έχει μη μοναδικό αναγνωριστικό. Η αλλαγή κατάστασης αποκλείστηκε."
        }
        val selectedSource = document.canonicalRecurringEditSource(recurringId)
            ?: throw IllegalArgumentException("Το πάγιο απουσιάζει ή έχει διπλό ID.")
        if (expected != null) {
            require(expected.string("id") == recurringId) { "Άκυρη πηγή παγίου." }
            val desired = JsonObject(expected + mapOf(
                "active" to JsonPrimitive(status == "active"),
                "status" to JsonPrimitive(status),
            ))
            if (selectedSource.row == desired) return document
            require(selectedSource.row == expected) {
                "Η κατάσταση ή τα στοιχεία του παγίου άλλαξαν στον server. Έλεγξε τη νέα έκδοση."
            }
        }
        val custom = document.state.array("recurringCustom")
        val index = custom.indexOfFirst { (it as? JsonObject)?.string("id") == recurringId }
        fun updated(item: JsonObject): JsonObject = JsonObject(item + mapOf(
            "active" to JsonPrimitive(status == "active"),
            "status" to JsonPrimitive(status),
        ))
        val newState = if (index >= 0) {
            val mutable = custom.toMutableList()
            mutable[index] = updated(mutable[index] as JsonObject)
            document.state.updated("recurringCustom", JsonArray(mutable))
        } else {
            val seed = document.seed.array("recurring").firstOrNull {
                (it as? JsonObject)?.string("id") == recurringId
            } as? JsonObject ?: throw IllegalArgumentException("Το πάγιο δεν βρέθηκε.")
            val overrides = document.state.obj("recurringOverrides")
            val before = (overrides[recurringId] as? JsonObject) ?: seed
            document.state.updated("recurringOverrides",
                JsonObject(overrides + (recurringId to updated(before))))
        }
        return document.withMutableState(newState, nowIso)
    }
}

data class EditCanonicalActivity(
    val transactionId: String,
    val note: String,
    val category: String,
    val nowIso: String,
    /** null keeps an older queued edit backward-compatible; non-null is an explicit date edit. */
    val date: String? = null,
    /** null preserves the existing value; an empty string explicitly clears subcategory. */
    val subcategory: String? = null,
    /** Full Web LegacyTransactionEditor fields. Null means an old partial queued edit. */
    val legacyType: String? = null,
    val legacyAmount: Double? = null,
    val legacyAccountId: String? = null,
    val legacyFromAccountId: String? = null,
    val legacyToAccountId: String? = null,
    val expenseCorrection: CanonicalExpenseCorrection? = null,
    val expectedLinkedFee: CanonicalLinkedFeeGroup? = null,
    val eventCorrection: CanonicalEventCorrection? = null,
    val linkedFeeCorrection: CanonicalLinkedFeeCorrection? = null,
) : CanonicalFinanceMutation {
    override val description: String = "Αποθήκευση αλλαγών κίνησης"

    private fun corrected(document: CanonicalFinanceDocument): PreparedCanonicalCreditStatementEvent {
        val correction = requireNotNull(expenseCorrection)
        require(legacyType == null && correction.expected.string("id") == transactionId)
        val normalizedDate = date?.trim()?.also { LocalDate.parse(it) }
        var metadata = correction.expected.updated("note", JsonPrimitive(note.trim()))
            .updated("category", category.trim().takeIf(String::isNotBlank)?.let(::JsonPrimitive))
        if (normalizedDate != null) metadata = metadata.updated("date", JsonPrimitive(normalizedDate))
        if (subcategory != null) metadata = metadata.updated("subcategory",
            subcategory.trim().takeIf(String::isNotBlank)?.let(::JsonPrimitive))
        return document.correctedExpense(correction, metadata, nowIso)
    }

    internal fun expenseCorrectionSatisfiedBy(document: CanonicalFinanceDocument): Boolean =
        runCatching {
            val current = document.uniqueCorrectableExpense(transactionId) ?: return@runCatching false
            val prepared = corrected(document)
            sameExpenseSnapshot(current, prepared.event) && prepared.statements == document.state.array("creditStatements")
        }.getOrDefault(false)

    private fun correctedEvent(
        document: CanonicalFinanceDocument, validateReview: Boolean = true,
    ): PreparedCanonicalCreditStatementEvent {
        val correction = requireNotNull(eventCorrection)
        require(legacyType == null && legacyAmount == null && legacyAccountId == null &&
            legacyFromAccountId == null && legacyToAccountId == null && expenseCorrection == null &&
            expectedLinkedFee == null && correction.expected.string("id") == transactionId)
        var metadata = correction.expected.updated("note", JsonPrimitive(note.trim()))
            .updated("category", category.trim().takeIf(String::isNotBlank)?.let(::JsonPrimitive))
        if (date != null) metadata = metadata.updated("date", JsonPrimitive(date.trim()))
        if (subcategory != null) metadata = metadata.updated("subcategory",
            subcategory.trim().takeIf(String::isNotBlank)?.let(::JsonPrimitive))
        require(document.scheduledCorrectionLinkMatches(correction)) {
            "Η σύνδεση του προγραμματισμού άλλαξε. Άνοιξε ξανά την κίνηση."
        }
        require(correction.reconciliationReview == null || correction.expected.string("kind") == "reconciliation")
        return when {
            correction.expected.string("kind") == "reconciliation" ->
                document.correctedReconciliation(correction, metadata, nowIso, validateReview)
            correction.expected.string("loanId") != null -> document.correctedLoanPayment(correction, metadata, nowIso)
            correction.expected.string("kind") == "expense" -> document.correctedPlanExpense(correction, metadata, nowIso)
            else -> document.correctedOrdinaryEvent(correction, metadata, nowIso)
        }
    }

    internal fun eventCorrectionSatisfiedBy(document: CanonicalFinanceDocument): Boolean =
        runCatching {
            val current = document.uniqueCorrectableEvent(transactionId) ?: return@runCatching false
            val prepared = correctedEvent(document, validateReview = false)
            sameExpenseSnapshot(current, prepared.event) &&
                prepared.statements == document.state.array("creditStatements")
        }.getOrDefault(false)

    private fun correctedLinkedGroup(document: CanonicalFinanceDocument): CanonicalLinkedFeeGroup {
        val expected = requireNotNull(expectedLinkedFee)
        expected.validate()
        require(transactionId in expected.ids && expenseCorrection == null && eventCorrection == null &&
            legacyType == null && legacyAmount == null && legacyAccountId == null &&
            legacyFromAccountId == null && legacyToAccountId == null)
        val newDate = date?.trim()?.also { LocalDate.parse(it) }
        fun update(row: JsonObject): JsonObject {
            val selected = row.string("id") == transactionId
            var next = row
            if (selected) {
                next = next.updated("note", JsonPrimitive(note.trim()))
                    .updated("category", category.trim().takeIf(String::isNotBlank)?.let(::JsonPrimitive))
                if (subcategory != null) next = next.updated("subcategory",
                    subcategory.trim().takeIf(String::isNotBlank)?.let(::JsonPrimitive))
            }
            if (newDate != null && newDate != row.string("date"))
                next = next.updated("date", JsonPrimitive(newDate))
            return if (selected || next != row) next.updated("updatedAt", JsonPrimitive(nowIso)) else row
        }
        val metadata = CanonicalLinkedFeeGroup(update(expected.principal), update(expected.fee)).also { it.validate() }
        return linkedFeeCorrection?.let { document.correctedLinkedFeeFinancials(expected, metadata, it, nowIso) }
            ?: metadata
    }

    internal fun linkedFeeEditSatisfiedBy(document: CanonicalFinanceDocument): Boolean =
        runCatching {
            val current = document.linkedFeeGroup(transactionId) ?: return@runCatching false
            current.matches(correctedLinkedGroup(document))
        }.getOrDefault(false)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        document.requireOrdinaryActivityTarget(transactionId)
        require(listOf(expenseCorrection, expectedLinkedFee, eventCorrection).count { it != null } <= 1)
        require(linkedFeeCorrection == null || expectedLinkedFee != null)
        if (expectedLinkedFee != null && linkedFeeEditSatisfiedBy(document)) return document
        val linkedGroup = document.requireExpectedLinkedFeeGroup(transactionId, expectedLinkedFee)
        if (linkedGroup != null) {
            val corrected = correctedLinkedGroup(document)
            document.validateLinkedPaymentDateChange(linkedGroup, corrected, nowIso)
            val oldCategory = linkedGroup.fee.string("category")
            val newCategory = corrected.fee.string("category")
            require(newCategory == oldCategory || document.feeCategoryExists(newCategory.orEmpty())) {
                "Διάλεξε διαθέσιμη κατηγορία προμήθειας."
            }
            val events = document.state.array("events").map { row ->
                when ((row as? JsonObject)?.string("id")) {
                    linkedGroup.principalId -> corrected.principal
                    linkedGroup.feeId -> corrected.fee
                    else -> row
                }
            }
            return document.withMutableState(document.state.updated("events", JsonArray(events)), nowIso)
        }
        if (eventCorrection != null) {
            val current = requireNotNull(document.uniqueCorrectableEvent(transactionId)) {
                "Η κίνηση δεν είναι πλέον διαθέσιμη για ασφαλή οικονομική διόρθωση."
            }
            if (eventCorrectionSatisfiedBy(document)) return document
            require(sameExpenseSnapshot(current,eventCorrection.expected)) {
                "Η κίνηση άλλαξε στο μεταξύ. Άνοιξε ξανά την κίνηση."
            }
            val prepared = correctedEvent(document)
            val events = document.state.array("events").map { if (it == current) prepared.event else it }
            var state = document.state.updated("events",JsonArray(events))
            if (prepared.statements != document.state.array("creditStatements"))
                state = state.updated("creditStatements",JsonArray(prepared.statements))
            return document.withMutableState(state,nowIso).also {
                it.requireValidLendingWriteOffHistory(listOf(current, prepared.event))
            }
        }
        if (expenseCorrection != null) {
            val current = requireNotNull(document.uniqueCorrectableExpense(transactionId)) {
                "Η αγορά δεν είναι πλέον διαθέσιμη για ασφαλή διόρθωση."
            }
            if (expenseCorrectionSatisfiedBy(document)) return document
            require(sameExpenseSnapshot(current, expenseCorrection.expected)) {
                "Η αγορά άλλαξε στο μεταξύ. Άνοιξε ξανά την κίνηση."
            }
            val prepared = corrected(document)
            val events = document.state.array("events").map {
                if (it == current) prepared.event else it
            }
            var state = document.state.updated("events", JsonArray(events))
            if (prepared.statements != document.state.array("creditStatements")) {
                state = state.updated("creditStatements", JsonArray(prepared.statements))
            }
            return document.withMutableState(state, nowIso)
        }
        val normalizedNote = note.trim()
        // An imported transaction may legitimately have no description. The legacy
        // editor must not require a fabricated note to correct the payer or amount.
        require(legacyType != null || normalizedNote.isNotBlank()) { "Η σημείωση δεν μπορεί να είναι κενή." }
        val normalizedCategory = category.trim()
        val categoryValue = normalizedCategory.takeIf(String::isNotBlank)?.let(::JsonPrimitive)
        val normalizedDate = date?.trim()?.also { raw ->
            require(runCatching { LocalDate.parse(raw) }.isSuccess) { "Η ημερομηνία δεν είναι έγκυρη." }
        }
        val subcategoryWasSpecified = subcategory != null
        val normalizedSubcategory = subcategory?.trim()
        val subcategoryValue = normalizedSubcategory?.takeIf(String::isNotBlank)?.let(::JsonPrimitive)
        require(legacyType != null || (legacyAmount == null && legacyAccountId == null &&
            legacyFromAccountId == null && legacyToAccountId == null)) {
            "Δεν επιτρέπονται μεμονωμένες αλλαγές ιστορικού ποσού/λογαριασμού."
        }

        if (legacyType != null) {
            requireNotNull(document.uniqueEditableLegacyTransaction(transactionId)) {
                "Η ιστορική κίνηση δεν είναι πλέον μοναδική ή διαθέσιμη."
            }
        }

        fun legacyUpdates(current: JsonObject): JsonObject {
            val type = legacyType ?: return current
            require(type in setOf("expense", "income", "transfer", "adjustment")) {
                "Ο τύπος ιστορικής κίνησης δεν υποστηρίζεται."
            }
            val amount = requireNotNull(legacyAmount)
            require(amount.isFinite() && (if (type == "adjustment") amount != 0.0 else amount > 0.0)) {
                if (type == "adjustment") "Η διόρθωση δεν μπορεί να έχει μηδενικό ποσό."
                else "Συμπλήρωσε ποσό μεγαλύτερο από μηδέν."
            }
            // Imported transactions can legitimately have more than two decimals.
            // Retain the original JSON number only when both amount and type are unchanged.
            // New or retyped amounts must be exactly representable in integer cents.
            val original = current["amount"] as? JsonPrimitive
            val storedAmount = if (type == current.string("type") && original?.isString == false &&
                current.number("amount") == amount) {
                original
            } else {
                val cents = requireNotNull(exactCanonicalMoneyCentsOrNull(amount)) {
                    "Το ποσό χρειάζεται έως δύο δεκαδικά χωρίς στρογγυλοποίηση."
                }
                JsonPrimitive(centsToMoney(cents))
            }
            val knownAccounts = document.canonicalAccounts().filter { it.kind != "credit" }.groupingBy { it.id }.eachCount()
            fun account(raw: String?, label: String): String {
                val id = raw?.trim().orEmpty()
                require(id.isNotBlank() && knownAccounts[id] == 1) { "$label δεν είναι πλέον διαθέσιμος." }
                return id
            }
            val normalizedAccount = if (type == "transfer") null
                else account(legacyAccountId, "Ο λογαριασμός")
            val fromAccount = if (type == "transfer")
                account(legacyFromAccountId, "Ο λογαριασμός προέλευσης") else null
            val toAccount = if (type == "transfer")
                account(legacyToAccountId, "Ο λογαριασμός προορισμού") else null
            require(type != "transfer" || fromAccount != toAccount) {
                "Η μεταφορά χρειάζεται δύο διαφορετικούς λογαριασμούς."
            }
            return current
                .updated("type", JsonPrimitive(type))
                .updated("amount", storedAmount)
                .updated("accountId", normalizedAccount?.let(::JsonPrimitive))
                .updated("fromAccountId", fromAccount?.let(::JsonPrimitive))
                .updated("toAccountId", toAccount?.let(::JsonPrimitive))
                .updated("subcategory", if (normalizedCategory.isBlank()) null else subcategoryValue)
        }

        fun commonUpdates(current: JsonObject): JsonObject {
            var updated = current
                .updated("note", JsonPrimitive(normalizedNote))
                .updated("category", categoryValue)
            if (normalizedDate != null) updated = updated.updated("date", JsonPrimitive(normalizedDate))
            if (subcategoryWasSpecified) updated = updated.updated("subcategory", subcategoryValue)
            return updated
        }

        val events = document.state.array("events")
        val eventIndex = events.indexOfFirst { (it as? JsonObject)?.string("id") == transactionId }
        if (eventIndex >= 0) {
            require(legacyType == null) { "Τα στοιχεία ποσού/λογαριασμού των events δεν τροποποιούνται." }
            val current = events[eventIndex] as JsonObject
            if (current.string("loanId") != null) {
                require(events.count { (it as? JsonObject)?.string("id") == transactionId } == 1 &&
                    document.effectiveLegacyTransactions().none { it.id == transactionId })
                // Older metadata-only intents must not bypass linked financial/date validation.
                require(normalizedDate == null || normalizedDate == current.string("date")) {
                    "Η ημερομηνία πληρωμής δανείου απαιτεί ασφαλή οικονομική διόρθωση."
                }
                if (current.string("kind") == "transfer") require(
                    isRecognizedLoanReturnNote(normalizedNote) == isRecognizedLoanReturnNote(current.string("note").orEmpty())
                ) { "Η αλλαγή περιγραφής δεν μπορεί να αλλάξει την αναγνώριση επιστροφής δανείου." }
            }
            if (current.string("kind") == "reconciliation") {
                require(events.count { (it as? JsonObject)?.string("id") == transactionId } == 1 &&
                    document.effectiveLegacyTransactions().none { it.id == transactionId })
                require(normalizedDate == null || normalizedDate == current.string("date")) {
                    "Η αλλαγή της ημερομηνίας συμφωνίας απαιτεί νέο έλεγχο υπολοίπου."
                }
            }
            if ("recurringId" in current || document.state.array("scheduled").filterIsInstance<JsonObject>()
                    .any { it.string("completedEventId") == transactionId }) {
                require(events.count { (it as? JsonObject)?.string("id") == transactionId } == 1 &&
                    document.effectiveLegacyTransactions().none { it.id == transactionId })
                require(normalizedDate == null || normalizedDate == current.string("date")) {
                    "Η ημερομηνία συνδεδεμένης πληρωμής απαιτεί ασφαλή οικονομική διόρθωση."
                }
            }
            val updatedEvent = commonUpdates(current).updated("updatedAt", JsonPrimitive(nowIso))
            val updatedEvents = events.toMutableList().apply { this[eventIndex] = updatedEvent }
            return document.withMutableState(document.state.updated("events", JsonArray(updatedEvents)), nowIso)
        }

        val custom = document.state.array("customTransactions")
        val customIndex = custom.indexOfFirst { (it as? JsonObject)?.string("id") == transactionId }
        if (customIndex >= 0) {
            val updatedTx = legacyUpdates(commonUpdates(custom[customIndex] as JsonObject))
            val updatedCustom = custom.toMutableList().apply { this[customIndex] = updatedTx }
            return document.withMutableState(document.state.updated("customTransactions", JsonArray(updatedCustom)), nowIso)
        }

        val seedTransaction = document.seed.array("transactions")
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.string("id") == transactionId }
            ?: error("Η κίνηση δεν είναι πλέον διαθέσιμη.")
        val overrides = document.state.obj("overrides")
        val currentOverride = overrides[transactionId] as? JsonObject ?: seedTransaction
        val updatedOverride = legacyUpdates(commonUpdates(currentOverride))
        return document.withMutableState(
            document.state.updated("overrides", overrides.updated(transactionId, updatedOverride)),
            nowIso,
        )
    }
}
/** Removes a transaction from the canonical effective ledger while preserving shared schema semantics. */
data class DeleteCanonicalActivity(
    val transactionId: String,
    val nowIso: String,
    val expectedLinkedFee: CanonicalLinkedFeeGroup? = null,
) : CanonicalFinanceMutation {
    override val description: String = "Διαγραφή κίνησης"

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        val id = transactionId.trim()
        require(id.isNotBlank()) { "Η κίνηση δεν είναι πλέον διαθέσιμη." }
        document.requireOrdinaryActivityTarget(id)

        if (expectedLinkedFee != null && document.linkedDeleteSatisfied(id, expectedLinkedFee)) return document
        val group = document.requireExpectedLinkedFeeGroup(id, expectedLinkedFee)
        if (group != null) {
            val removeIds = if (id == group.principalId) group.ids else setOf(group.feeId)
            val events = document.state.array("events").filterNot { (it as? JsonObject)?.string("id") in removeIds }
            return document.withMutableState(document.state.updated("events", JsonArray(events)), nowIso)
        }
        val events = document.state.array("events")
        val eventIndex = events.indexOfFirst { (it as? JsonObject)?.string("id") == id }
        if (eventIndex >= 0) {
            val updatedEvents = events.toMutableList().apply { removeAt(eventIndex) }
            return document.withMutableState(document.state.updated("events", JsonArray(updatedEvents)), nowIso).also {
                it.requireValidLendingWriteOffHistory(listOfNotNull(events[eventIndex] as? JsonObject))
            }
        }

        val custom = document.state.array("customTransactions")
        val customIndex = custom.indexOfFirst { (it as? JsonObject)?.string("id") == id }
        if (customIndex >= 0) {
            val updatedCustom = custom.toMutableList().apply { removeAt(customIndex) }
            return document.withMutableState(document.state.updated("customTransactions", JsonArray(updatedCustom)), nowIso)
        }

        val seedExists = document.seed.array("transactions")
            .mapNotNull { it as? JsonObject }
            .any { it.string("id") == id }
        require(seedExists) { "Η κίνηση δεν είναι πλέον διαθέσιμη." }

        val deleted = when (val current = document.state["deleted"]) {
            is JsonArray -> current.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toMutableSet()
            is JsonObject -> current.filterValues { (it as? JsonPrimitive)?.booleanOrNull == true }.keys.toMutableSet()
            else -> mutableSetOf()
        }.apply { add(id) }
        val overrides = document.state.obj("overrides").updated(id, null)
        val updatedState = document.state
            .updated("deleted", JsonArray(deleted.sorted().map(::JsonPrimitive)))
            .updated("overrides", overrides)
        return document.withMutableState(updatedState, nowIso)
    }
}


/**
 * Web savingsGoals.ts: durable goal metadata, not a transfer or an allocation of cash.
 * Captured asOf prevents offline replay from invalidating an originally future deadline.
 */
data class UpsertCanonicalSavingsGoal(
    val goalId: String,
    val name: String,
    val targetAmount: Double,
    val targetDate: String?,
    val asOf: String,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description: String = "Αποθήκευση στόχου αποταμίευσης"

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(goalId.isNotBlank() && goalId.length <= 200) { "Μη έγκυρο αναγνωριστικό στόχου." }
        val trimmed = name.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= 500) { "Απαιτείται όνομα στόχου." }
        val cents = moneyToCents(targetAmount)
        require(cents > 0) { "Το ποσό στόχου πρέπει να είναι θετικό." }
        val today = runCatching { java.time.LocalDate.parse(asOf) }.getOrNull()
            ?: throw IllegalArgumentException("Άκυρη ημερομηνία ενημέρωσης.")
        val rows = document.state.array("savingsGoals")
        val index = rows.indexOfFirst { (it as? JsonObject)?.string("id") == goalId }
        val original = rows.getOrNull(index) as? JsonObject
        if (targetDate != null) {
            val date = runCatching { java.time.LocalDate.parse(targetDate) }.getOrNull()
                ?: throw IllegalArgumentException("Μη έγκυρη προθεσμία στόχου.")
            require(!date.isBefore(today) || original?.string("targetDate") == targetDate) {
                "Δεν επιτρέπεται νέα παρελθούσα προθεσμία."
            }
        }
        val updated = JsonObject((original?.toMutableMap() ?: mutableMapOf()).apply {
            put("id", JsonPrimitive(goalId))
            put("name", JsonPrimitive(trimmed))
            put("targetAmount", JsonPrimitive(centsToMoney(cents)))
            if (targetDate == null) remove("targetDate") else put("targetDate", JsonPrimitive(targetDate))
            put("createdAt", JsonPrimitive(original?.string("createdAt") ?: nowIso))
            put("updatedAt", JsonPrimitive(nowIso))
        })
        val all = rows.toMutableList()
        if (index >= 0) all[index] = updated else all += updated
        return document.withMutableState(document.state.updated("savingsGoals", JsonArray(all)), nowIso)
    }
}

/** Removes goal metadata only; never deletes a savings account or its finance history. */
data class DeleteCanonicalSavingsGoal(
    val goalId: String,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description: String = "Διαγραφή στόχου αποταμίευσης"

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(goalId.isNotBlank()) { "Απαιτείται αναγνωριστικό στόχου." }
        val rows = document.state.array("savingsGoals")
        val remaining = rows.filterNot { (it as? JsonObject)?.string("id") == goalId }
        if (remaining.size == rows.size) return document
        return document.withMutableState(
            document.state.updated("savingsGoals", JsonArray(remaining)), nowIso,
        )
    }
}

data class UpsertOverallBudget(
    val month: String,
    val amount: Double,
    val alertThreshold: Int,
    val budgetId: String,
    val nowIso: String,
    /** Opt-in safe expected-row guard for new writes; old pending intents remain compatible. */
    val expected: JsonObject? = null,
    val enforceExpected: Boolean = false,
) : CanonicalFinanceMutation {
    override val description: String = "Αποθήκευση budget"

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        val cents = moneyToCents(amount)
        require(cents > 0) { "Το μηνιαίο όριο πρέπει να είναι μεγαλύτερο από μηδέν." }
        require(alertThreshold in 1..100) { "Το όριο ειδοποίησης πρέπει να είναι από 1 έως 100% για συμβατότητα παλαιών εκκρεμών αλλαγών." }
        require(runCatching { java.time.YearMonth.parse(month).toString() == month }.getOrDefault(false)) {
            "Μη έγκυρος μήνας προϋπολογισμού."
        }
        val budgets = document.state.array("budgets")
        val candidates = budgets.mapNotNull { it as? JsonObject }
            .filter { it.string("month") == month && it.string("scope") == "overall" }
        if (enforceExpected) {
            require(candidates.size <= 1 && candidates.singleOrNull() == expected) {
                "Ο προϋπολογισμός άλλαξε σε άλλη συσκευή. Έλεγξε τη νέα έκδοση."
            }
        }
        val index = budgets.indexOfFirst { raw ->
            val item = raw as? JsonObject
            item?.string("month") == month && item.string("scope") == "overall"
        }
        val existing = budgets.getOrNull(index) as? JsonObject
        val item = JsonObject((existing ?: JsonObject(emptyMap())) + mapOf(
            "id" to JsonPrimitive(existing?.string("id") ?: budgetId),
            "month" to JsonPrimitive(month),
            "scope" to JsonPrimitive("overall"),
            "amount" to JsonPrimitive(centsToMoney(cents)),
            "alertThreshold" to JsonPrimitive(alertThreshold.coerceIn(50, 99) / 100.0),
            "createdAt" to JsonPrimitive(existing?.string("createdAt") ?: nowIso),
            "updatedAt" to JsonPrimitive(nowIso),
        ))
        val updated = budgets.toMutableList()
        if (index >= 0) updated[index] = item else updated += item
        return document.withMutableState(document.state.updated("budgets", JsonArray(updated)), nowIso)
    }
}



/** User-confirmed metadata removal; no ledger movement or historical event is deleted. */
data class DeleteCategoryBudget(
    val budgetId: String,
    val month: String,
    val category: String,
    val expected: JsonObject,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description = "Διαγραφή ορίου κατηγορίας"

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        budgetId.isNotBlank() &&
            document.state.array("budgets").none {
                (it as? JsonObject)?.string("id") == budgetId
            }

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(budgetId.isNotBlank() && category.isNotBlank()) { "Άγνωστο όριο κατηγορίας." }
        val rows = document.state.array("budgets")
        val matches = rows.mapNotNull { it as? JsonObject }
            .filter { it.string("id") == budgetId }
        require(matches.size <= 1) { "Διπλό ID ορίου: απαιτείται έλεγχος." }
        val row = matches.singleOrNull() ?: return document
        require(row == expected && row.string("scope") == "category" &&
            row.string("month") == month && row.string("category") == category) {
            "Το όριο άλλαξε σε άλλη συσκευή. Έλεγξε την ενημερωμένη εγγραφή."
        }
        return document.withMutableState(
            document.state.updated("budgets", JsonArray(rows.filterNot { it == row })),
            nowIso,
        )
    }
}

/** Web SavingsPage target setting. Zero is a valid disabled percentage, not a missing value. */
data class SetCanonicalSavingsTargetRate(
    val rate: Double,
    val expectedRate: Double?,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description = "Αλλαγή μηνιαίου στόχου αποταμίευσης"

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        rate.isFinite() && rate in 0.0..1.0 &&
            document.settingsObject().number("savingsTargetRate") == rate

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(rate.isFinite() && rate in 0.0..1.0) {
            "Ο στόχος αποταμίευσης πρέπει να είναι 0–100%."
        }
        if (satisfiedBy(document)) return document
        val actual = document.settingsObject().number("savingsTargetRate")
        require(actual == expectedRate) {
            "Ο στόχος αποταμίευσης άλλαξε σε άλλη συσκευή. Έλεγξε τη νέα έκδοση."
        }
        val settings = document.settingsObject()
        return document.withMutableState(
            document.state.updated("settings",
                JsonObject(settings + ("savingsTargetRate" to JsonPrimitive(rate)))),
            nowIso,
        )
    }
}


/** Web Settings Rules: pausing a rule changes only future matching, not historical finance. */
data class SetCanonicalTransactionRuleEnabled(
    val ruleId: String,
    val enabled: Boolean,
    val expected: JsonObject,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description = "Αλλαγή κατάστασης κανόνα"

    private fun matches(document: CanonicalFinanceDocument) =
        document.state.array("transactionRules").filterIsInstance<JsonObject>()
            .filter { it.string("id") == ruleId }

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        ruleId.isNotBlank() &&
            matches(document).singleOrNull()?.bool("enabled") == enabled

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(ruleId.isNotBlank()) { "Ο κανόνας δεν είναι διαθέσιμος." }
        val matching = matches(document)
        require(matching.size == 1) {
            "Ο κανόνας λείπει ή έχει διπλό αναγνωριστικό. Απαιτείται έλεγχος."
        }
        val original = matching.single()
        if (original.bool("enabled") == enabled) return document
        require(original == expected) {
            "Ο κανόνας άλλαξε σε άλλη συσκευή. Έλεγξε τη νέα έκδοση."
        }
        val updated = JsonObject(original + mapOf(
            "enabled" to JsonPrimitive(enabled),
            "updatedAt" to JsonPrimitive(nowIso),
        ))
        val rows = document.state.array("transactionRules").toMutableList()
        val index = rows.indexOfFirst { it == original }
        require(index >= 0)
        rows[index] = updated
        return document.withMutableState(
            document.state.updated("transactionRules", JsonArray(rows)), nowIso,
        )
    }
}

/** Web-shaped category budget upsert with expected-row replay and no ledger mutation. */
data class UpsertCategoryBudget(
    val month: String,
    val category: String,
    val amount: Double,
    val alertThreshold: Int,
    val budgetId: String,
    val expected: JsonObject?,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description: String = "Αποθήκευση ορίου κατηγορίας"

    private fun matches(document: CanonicalFinanceDocument) =
        document.state.array("budgets").mapNotNull { it as? JsonObject }.filter {
            it.string("month") == month && it.string("scope") == "category" &&
                webBudgetCategoryKey(it.string("category").orEmpty()) ==
                    webBudgetCategoryKey(category)
        }

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean {
        val row = matches(document).singleOrNull() ?: return false
        val cents = row.number("amount") ?: return false
        val threshold = row.number("alertThreshold") ?: return false
        return budgetId.isNotBlank() && row.string("id") == budgetId &&
            runCatching { moneyToCents(cents) == moneyToCents(amount) }.getOrDefault(false) &&
            (if (threshold <= 1.0) (threshold * 100.0).roundToInt()
             else threshold.roundToInt()) == alertThreshold
    }

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(runCatching { java.time.YearMonth.parse(month).toString() == month }.getOrDefault(false)) {
            "Μη έγκυρος μήνας προϋπολογισμού."
        }
        require(category.isNotBlank() && category == category.trim()) { "Επίλεξε κατηγορία." }
        require(budgetId.isNotBlank()) { "Μη έγκυρο ID ορίου." }
        val cents = moneyToCents(amount)
        require(cents > 0) { "Το όριο πρέπει να είναι μεγαλύτερο από μηδέν." }
        require(alertThreshold in 50..99) { "Η προειδοποίηση πρέπει να είναι 50–99%." }
        val candidates = matches(document)
        require(candidates.size <= 1) { "Ιστορικά διπλό όριο κατηγορίας: μόνο προβολή." }
        if (satisfiedBy(document)) return document
        val current = candidates.singleOrNull()
        require(current == expected && (current == null || current.string("id") == budgetId)) {
            "Το όριο άλλαξε στον server. Έλεγξε τη νεότερη έκδοση."
        }
        val row = JsonObject((current ?: JsonObject(emptyMap())) + mapOf(
            "id" to JsonPrimitive(budgetId),
            "month" to JsonPrimitive(month),
            "scope" to JsonPrimitive("category"),
            "category" to JsonPrimitive(category),
            "amount" to JsonPrimitive(centsToMoney(cents)),
            "alertThreshold" to JsonPrimitive(alertThreshold / 100.0),
            "createdAt" to JsonPrimitive(current?.string("createdAt") ?: nowIso),
            "updatedAt" to JsonPrimitive(nowIso),
        ))
        val rows = document.state.array("budgets").toMutableList()
        if (current == null) rows += row else {
            val index = rows.indexOfFirst { it == current }
            require(index >= 0) { "Το όριο δεν βρέθηκε." }
            rows[index] = row
        }
        return document.withMutableState(document.state.updated("budgets", JsonArray(rows)), nowIso)
    }
}

/** JavaScript Number.MAX_SAFE_INTEGER: Web money.ts refuses larger cent integers. */
internal const val MAX_SAFE_CANONICAL_CENTS = 9_007_199_254_740_991L

/**
 * Web src/lib/money.ts: Math.round((value + sign(value) * Number.EPSILON) * 100).
 *
 * Math.round ties toward +infinity (including negative half-cent values); direct
 * Kotlin roundToLong omits the Web epsilon and can misclassify 1.005 as 1.00.
 * Compare the fractional part instead of adding 0.5 to the entire floating
 * value: adding 0.5 at ~2^53 can accidentally change an already-safe integer.
 * This validation is shared by entry, split, loan and savings mutations.
 */
fun moneyToCents(value: Double): Long {
    require(value.isFinite()) { "Το ποσό δεν είναι έγκυρο." }
    val biased = value + if (value < 0.0) -Math.ulp(1.0) else Math.ulp(1.0)
    val scaled = biased * 100.0
    require(scaled.isFinite()) { "Το ποσό είναι εκτός επιτρεπτού εύρους." }
    val lower = floor(scaled)
    val rounded = if (scaled - lower >= 0.5) lower + 1.0 else lower
    require(rounded >= -MAX_SAFE_CANONICAL_CENTS.toDouble() &&
        rounded <= MAX_SAFE_CANONICAL_CENTS.toDouble()) {
        "Το ποσό είναι εκτός επιτρεπτού εύρους."
    }
    return rounded.toLong()
}

fun centsToMoney(cents: Long): Double = cents / 100.0

/** Strict boundary for new user-entered money; historical ledger rounding remains separate. */
internal fun exactCanonicalMoneyCentsOrNull(value: Double): Long? = runCatching {
    val cents = BigDecimal.valueOf(value).movePointRight(2).longValueExact()
    cents.takeIf { it in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS && moneyToCents(value) == it }
}.getOrNull()

fun equalExpenseSplit(
    total: Double,
    parts: Int,
    category: String,
    idPrefix: String,
): List<CanonicalSplitDraft> {
    require(parts >= 2) { "Ο διαχωρισμός χρειάζεται τουλάχιστον δύο μέρη." }
    val totalCents = moneyToCents(total)
    require(totalCents > 0) { "Το σύνολο πρέπει να είναι θετικό." }
    val base = totalCents / parts
    val remainder = (totalCents % parts).toInt()
    return (0 until parts).map { index ->
        CanonicalSplitDraft(
            id = "$idPrefix-${index + 1}",
            label = "Μέρος ${index + 1}",
            category = category.trim().ifBlank { "Άλλο" },
            amount = centsToMoney(base + if (index < remainder) 1L else 0L),
        )
    }
}

internal fun CanonicalFinanceDocument.withMutableState(
    newState: JsonObject,
    nowIso: String,
): CanonicalFinanceDocument {
    requireUnchangedSharedPurchaseRows(state.array("events"), newState.array("events"))
    return CanonicalFinanceDocument(raw.updated("state", newState).updated("updatedAt", JsonPrimitive(nowIso)))
        .also { it.requireValidChangedLegacyAllocations(this) }
}

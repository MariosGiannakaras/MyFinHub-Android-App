package app.myfinhub.android.core.data

import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Durable, device-local representation of a user-approved canonical finance mutation.
 *
 * The intent contains only the stable parameters needed to reconstruct the mutation. It is kept
 * separate from the last server-accepted document so reconnect can always start from a fresh server
 * revision before replaying local work.
 */
enum class PendingMutationSyncState {
    NEVER_SENT,
    NEEDS_REVIEW,
}

enum class PendingMutationKind {
    APPEND_EVENT,
    CONFIRM_LENDING_PLAN,
    EDIT_ACTIVITY,
    DELETE_ACTIVITY,
    UPSERT_OVERALL_BUDGET,
    DELETE_OVERALL_BUDGET,
    UPSERT_CATEGORY_BUDGET,
    UPSERT_SUBCATEGORY_BUDGET,
    DELETE_SUBCATEGORY_BUDGET,
    DELETE_CATEGORY_BUDGET,
    SET_SAVINGS_TARGET_RATE,
    SET_TRANSACTION_RULE_ENABLED,
    UPSERT_TRANSACTION_RULE,
    UPSERT_COUNTERPARTY,
    LINK_EVENT_COUNTERPARTY,
    UPSERT_MANAGED_ACCOUNT,
    DELETE_UNUSED_CASH_ACCOUNT,
    SET_DEFAULT_ACCOUNT,
    REORDER_CATEGORY_TAXONOMY,
    ADD_CATEGORY_TAXONOMY,
    RENAME_CATEGORY_TAXONOMY,
    MOVE_SUBCATEGORY_TAXONOMY,
    RETIRE_CATEGORY_TAXONOMY,
    SET_CATEGORY_ICON_COLOR,
    SET_CATEGORY_ICON_PREFERENCE,
    DELETE_TRANSACTION_RULE,
    REORDER_TRANSACTION_RULE,
    CREATE_CARD,
    EDIT_CARD_PROFILE,
    SET_CREDIT_BILLING_SETTINGS,
    ADD_CREDIT_RATE_VERSION,
    DEACTIVATE_CARD,
    RESTORE_CARD,
    PERMANENTLY_DELETE_CARD,
    COMPLETE_CARD_SECRET_CLEANUP,
    SET_RECURRING_STATUS,
    CREATE_RECURRING,
    EDIT_RECURRING,
    CREATE_SCHEDULED,
    COMPLETE_SCHEDULED,
    CLOSE_SCHEDULED,
    UPSERT_SAVINGS_GOAL,
    UPSERT_LOAN_METADATA,
    DELETE_SAVINGS_GOAL,
    SHARED_PURCHASE,
    LOAN_LIABILITY_PAYMENT,
    RECURRING_CYCLE_PAYMENT,
    RECURRING_PRICE_EDIT,
    RECURRING_DEFINITION_EDIT,
    EXPENSE_ANALYSIS_EDIT,
    SET_LENDING_ARCHIVE,
}

data class PendingCanonicalMutationIntent(
    val intentId: String,
    val kind: PendingMutationKind,
    val payload: JsonObject,
    val syncState: PendingMutationSyncState = PendingMutationSyncState.NEVER_SENT,
) {
    init {
        require(intentId.isNotBlank()) { "Pending mutation requires a stable intent id." }
    }

    val appendedEventId: String?
        get() = if (kind == PendingMutationKind.APPEND_EVENT) payload.obj("event").string("id") else null

    val affectedTransactionId: String?
        get() = when (kind) {
            PendingMutationKind.APPEND_EVENT -> appendedEventId
            PendingMutationKind.SHARED_PURCHASE -> payload.string("rootId")
            PendingMutationKind.LOAN_LIABILITY_PAYMENT, PendingMutationKind.RECURRING_CYCLE_PAYMENT -> payload.string("eventId")
            PendingMutationKind.EDIT_ACTIVITY,
            PendingMutationKind.DELETE_ACTIVITY -> payload.string("transactionId")
            else -> null
        }

    val affectedTransactionIds: Set<String>
        get() {
            if (kind == PendingMutationKind.SHARED_PURCHASE) return runCatching {
                AtomicSharedPurchaseMutation.fromPayload(payload).affectedIds
            }.getOrDefault(emptySet())
            val primary = affectedTransactionId ?: return emptySet()
            val fee = payload["linkedFee"] as? JsonObject
            val group = (payload["expectedLinkedFee"] as? JsonObject)?.let {
                runCatching { CanonicalLinkedFeeGroup.fromJson(it).also { group -> group.validate() } }.getOrNull()
            }
            return when {
                kind == PendingMutationKind.APPEND_EVENT && fee != null ->
                    setOfNotNull(primary, fee.string("id"))
                group != null && kind == PendingMutationKind.EDIT_ACTIVITY -> group.ids
                group != null && kind == PendingMutationKind.DELETE_ACTIVITY -> group.ids
                else -> setOf(primary)
            }
        }

    val deletedTransactionIds: Set<String>
        get() {
            if (kind == PendingMutationKind.SHARED_PURCHASE) return runCatching {
                AtomicSharedPurchaseMutation.fromPayload(payload).deletedIds
            }.getOrDefault(emptySet())
            if (kind == PendingMutationKind.LOAN_LIABILITY_PAYMENT) return runCatching {
                val mutation = AtomicLoanLiabilityMutation.fromPayload(payload)
                if (mutation.isRemoval) setOf(mutation.eventId) else emptySet()
            }.getOrDefault(emptySet())
            if (kind == PendingMutationKind.RECURRING_CYCLE_PAYMENT) return runCatching {
                val mutation = ReviewedRecurringCyclePayment.fromPayload(payload)
                if (mutation.isRemoval) setOf(mutation.eventId) else emptySet()
            }.getOrDefault(emptySet())
            if (kind != PendingMutationKind.DELETE_ACTIVITY) return emptySet()
            val id = affectedTransactionId ?: return emptySet()
            val group = (payload["expectedLinkedFee"] as? JsonObject)?.let {
                runCatching { CanonicalLinkedFeeGroup.fromJson(it).also { group -> group.validate() } }.getOrNull()
            }
            return if (group != null && id == group.principalId) group.ids else setOf(id)
        }

    val affectedCardId: String?
        get() = payload.string("cardId").takeIf {
            kind in setOf(PendingMutationKind.DEACTIVATE_CARD, PendingMutationKind.RESTORE_CARD, PendingMutationKind.PERMANENTLY_DELETE_CARD, PendingMutationKind.COMPLETE_CARD_SECRET_CLEANUP)
        }

    fun asMutation(): CanonicalFinanceMutation = when (kind) {
        PendingMutationKind.SHARED_PURCHASE -> AtomicSharedPurchaseMutation.fromPayload(payload)
        PendingMutationKind.LOAN_LIABILITY_PAYMENT -> AtomicLoanLiabilityMutation.fromPayload(payload)
        PendingMutationKind.RECURRING_CYCLE_PAYMENT -> ReviewedRecurringCyclePayment.fromPayload(payload)
        PendingMutationKind.RECURRING_PRICE_EDIT -> ReviewedRecurringPriceEdit.fromPayload(payload)
        PendingMutationKind.RECURRING_DEFINITION_EDIT -> ReviewedRecurringDefinitionEdit.fromPayload(payload)
        PendingMutationKind.EXPENSE_ANALYSIS_EDIT -> ReviewedExpenseAnalysisEdit.fromPayload(payload)
        PendingMutationKind.UPSERT_LOAN_METADATA -> UpsertCanonicalLoanMetadata(
            source = payload.string("source").orEmpty(),
            loan = payload["loan"] as? JsonObject
                ?: throw IllegalArgumentException("Missing loan metadata row"),
            expected = payload["expected"] as? JsonObject,
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.UPSERT_SAVINGS_GOAL -> UpsertCanonicalSavingsGoal(
            goalId = payload.string("goalId").orEmpty(),
            name = payload.string("name").orEmpty(),
            targetAmount = payload.number("targetAmount") ?: Double.NaN,
            targetDate = payload.string("targetDate"),
            asOf = payload.string("asOf").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.DELETE_SAVINGS_GOAL -> DeleteCanonicalSavingsGoal(
            goalId = payload.string("goalId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.SET_RECURRING_STATUS -> SetCanonicalRecurringStatus(
            recurringId = payload.string("recurringId").orEmpty(),
            status = payload.string("status").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            expected = payload["expected"] as? JsonObject,
        )
        PendingMutationKind.CREATE_RECURRING -> {
            val row = payload.obj("recurring")
            CreateCanonicalRecurring(
                recurringId = payload.string("recurringId").orEmpty(),
                nowIso = payload.string("nowIso").orEmpty(),
                draft = CanonicalRecurringCreateDraft(
                    name = row.string("name").orEmpty(),
                    amount = row.number("amount") ?: Double.NaN,
                    accountId = row.string("accountId").orEmpty(),
                    category = row.string("category").orEmpty(),
                    subcategory = row.string("subcategory"),
                    amountMode = row.string("amountMode") ?: "fixed",
                    estimateMin = row.number("estimateMin"),
                    estimateMax = row.number("estimateMax"),
                    recurrenceUnit = row.string("recurrenceUnit") ?: "month",
                    recurrenceInterval = row.number("recurrenceInterval")?.toInt() ?: 1,
                    day = row.number("day")?.toInt(),
                    firstExpectedDate = row.string("firstExpectedDate"),
                    endDate = row.string("endDate"),
                ),
            )
        }
        PendingMutationKind.EDIT_RECURRING -> {
            val row = payload.obj("recurring")
            EditCanonicalRecurring(
                recurringId = payload.string("recurringId").orEmpty(),
                expected = payload.obj("expected"),
                nowIso = payload.string("nowIso").orEmpty(),
                draft = CanonicalRecurringCreateDraft(
                    name = row.string("name").orEmpty(),
                    amount = row.number("amount") ?: Double.NaN,
                    accountId = row.string("accountId").orEmpty(),
                    category = row.string("category").orEmpty(),
                    subcategory = row.string("subcategory"),
                    amountMode = row.string("amountMode") ?: "fixed",
                    estimateMin = row.number("estimateMin"),
                    estimateMax = row.number("estimateMax"),
                    recurrenceUnit = row.string("recurrenceUnit") ?: "month",
                    recurrenceInterval = row.number("recurrenceInterval")?.toInt() ?: 1,
                    day = row.number("day")?.toInt(),
                    firstExpectedDate = row.string("firstExpectedDate"),
                    endDate = row.string("endDate"),
                ),
            )
        }
        PendingMutationKind.CREATE_SCHEDULED -> CreateCanonicalScheduledTransaction(
            scheduledId = payload.string("scheduledId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            draft = CanonicalScheduledDraft(
                kind = payload.string("kind").orEmpty(),
                dueDate = payload.string("dueDate").orEmpty(),
                amount = payload.number("amount") ?: Double.NaN,
                note = payload.string("note").orEmpty(),
                category = payload.string("category"),
                subcategory = payload.string("subcategory"),
                accountId = payload.string("accountId"),
                fromAccountId = payload.string("fromAccountId"),
                toAccountId = payload.string("toAccountId"),
            ),
        )
        PendingMutationKind.COMPLETE_SCHEDULED -> CompleteCanonicalScheduledTransaction(
            scheduledId = payload.string("scheduledId").orEmpty(),
            eventId = payload.string("eventId").orEmpty(),
            date = payload.string("date").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            amount = payload.number("amount"),
            accountId = payload.string("accountId"),
            fromAccountId = payload.string("fromAccountId"),
            toAccountId = payload.string("toAccountId"),
        )
        PendingMutationKind.CLOSE_SCHEDULED -> CloseCanonicalScheduledTransaction(
            scheduledId = payload.string("scheduledId").orEmpty(),
            status = payload.string("status").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.APPEND_EVENT -> AppendCanonicalEvent(
            event = payload.obj("event"),
            nowIso = payload.string("nowIso").orEmpty(),
            linkedFee = payload["linkedFee"]?.let { it as JsonObject },
            reconciliationReview = payload["reconciliationReview"]?.let { it as JsonObject },
            lendingWriteOffReview = payload["lendingWriteOffReview"]?.let { it as JsonObject },
        )
        PendingMutationKind.SET_LENDING_ARCHIVE -> SetCanonicalLendingArchive(
            review = CanonicalLendingArchiveReview.fromJson(payload.obj("review")),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.CONFIRM_LENDING_PLAN -> ConfirmCanonicalLendingPlan(
            review = CanonicalLendingPlanReview.fromJson(payload.obj("review")),
            planId = payload.string("planId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.EDIT_ACTIVITY -> EditCanonicalActivity(
            transactionId = payload.string("transactionId").orEmpty(),
            note = payload.string("note").orEmpty(),
            category = payload.string("category").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            date = payload.string("date"),
            subcategory = if ("subcategory" in payload) payload.string("subcategory").orEmpty() else null,
            legacyType = payload.string("legacyType"),
            legacyAmount = payload.number("legacyAmount"),
            legacyAccountId = payload.string("legacyAccountId"),
            legacyFromAccountId = payload.string("legacyFromAccountId"),
            legacyToAccountId = payload.string("legacyToAccountId"),
            expenseCorrection = payload["expenseCorrection"]?.let {
                CanonicalExpenseCorrection.fromJson(it as JsonObject)
            },
            expectedLinkedFee = payload["expectedLinkedFee"]?.let { CanonicalLinkedFeeGroup.fromJson(it as JsonObject) },
            eventCorrection = payload["eventCorrection"]?.let { CanonicalEventCorrection.fromJson(it as JsonObject) },
            linkedFeeCorrection = payload["linkedFeeCorrection"]?.let { CanonicalLinkedFeeCorrection.fromJson(it as JsonObject) },
        )
        PendingMutationKind.DELETE_ACTIVITY -> DeleteCanonicalActivity(
            transactionId = payload.string("transactionId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            expectedLinkedFee = payload["expectedLinkedFee"]?.let { CanonicalLinkedFeeGroup.fromJson(it as JsonObject) },
        )
        PendingMutationKind.SET_CREDIT_BILLING_SETTINGS -> SetCanonicalCreditBillingSettings(
            cardId = payload.string("cardId").orEmpty(),
            closingDay = payload.number("closingDay")?.toInt() ?: 0,
            dueDay = payload.number("dueDay")?.toInt() ?: 0,
            boundaryRule = payload.string("boundaryRule").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing source billing card"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.ADD_CREDIT_RATE_VERSION -> AddCanonicalCreditRateVersion(
            cardId = payload.string("cardId").orEmpty(),
            annualPercent = payload.number("annualPercent") ?: Double.NaN,
            effectiveFrom = payload.string("effectiveFrom").orEmpty(),
            earliestAllowedDate = payload.string("earliestAllowedDate").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing source rate card"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.EDIT_CARD_PROFILE -> EditCanonicalCardProfile(
            cardId = payload.string("cardId").orEmpty(),
            bankId = payload.string("bankId").orEmpty(),
            nickname = payload.string("nickname").orEmpty(),
            network = payload.string("network").orEmpty(),
            formFactor = payload.string("formFactor").orEmpty(),
            creditLimit = payload.number("creditLimit"),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing expected card source"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.CREATE_CARD -> CreateCanonicalCard(
    cardId = payload.string("cardId").orEmpty(),
    bankId = payload.string("bankId").orEmpty(),
    nickname = payload.string("nickname").orEmpty(),
    kind = payload.string("cardKind").orEmpty(),
    network = payload.string("network").orEmpty(),
    formFactor = payload.string("formFactor").orEmpty(),
    last4 = payload.string("last4"),
    creditLimit = payload.number("creditLimit"),
    nowIso = payload.string("nowIso").orEmpty(),
)
        PendingMutationKind.UPSERT_SUBCATEGORY_BUDGET -> UpsertCanonicalSubcategoryBudget(
            budgetId = payload.string("budgetId").orEmpty(),
            month = payload.string("month").orEmpty(),
            category = payload.string("category").orEmpty(),
            subcategory = payload.string("subcategory").orEmpty(),
            amount = payload.number("amount") ?: Double.NaN,
            alertThreshold = payload.number("alertThreshold")?.toInt() ?: 0,
            carryover = payload.bool("carryover") == true,
            expected = payload["expected"] as? JsonObject,
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.DELETE_SUBCATEGORY_BUDGET -> DeleteCanonicalSubcategoryBudget(
            budgetId = payload.string("budgetId").orEmpty(),
            month = payload.string("month").orEmpty(),
            category = payload.string("category").orEmpty(),
            subcategory = payload.string("subcategory").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing source subcategory budget"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.DELETE_CATEGORY_BUDGET -> DeleteCategoryBudget(
            budgetId = payload.string("budgetId").orEmpty(),
            month = payload.string("month").orEmpty(),
            category = payload.string("category").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing expected budget row"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.SET_SAVINGS_TARGET_RATE -> SetCanonicalSavingsTargetRate(
            rate = payload.number("rate") ?: Double.NaN,
            expectedRate = payload.number("expectedRate"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.LINK_EVENT_COUNTERPARTY -> LinkCanonicalEventCounterparty(
            eventId = payload.string("eventId").orEmpty(),
            counterpartyId = payload.string("counterpartyId"),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing expected source event"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.DELETE_UNUSED_CASH_ACCOUNT -> DeleteCanonicalCustomCashAccount(
            accountId = payload.string("accountId").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing source custom cash account"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.UPSERT_MANAGED_ACCOUNT -> UpsertCanonicalManagedAccount(
            accountId = payload.string("accountId").orEmpty(),
            source = payload.string("source").orEmpty(),
            name = payload.string("name").orEmpty(),
            mode = payload.string("mode").orEmpty(),
            providerId = payload.string("providerId"),
            providerName = payload.string("providerName"),
            bankCategory = payload.string("bankCategory"),
            cashType = payload.string("cashType"),
            expected = payload["expected"] as? JsonObject,
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.SET_CATEGORY_ICON_PREFERENCE -> SetCanonicalCategoryIconPreference(
            pack = payload.string("pack").orEmpty(),
            kind = payload.string("kind"),
            category = payload.string("category"),
            subcategory = payload.string("subcategory"),
            semanticKey = payload.string("semanticKey"),
            expectedSettings = payload["expectedSettings"] as? JsonObject
                ?: throw IllegalArgumentException("Missing icon preference settings source"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.SET_CATEGORY_ICON_COLOR -> SetCanonicalCategoryIconColor(
            kind = payload.string("kind").orEmpty(),
            category = payload.string("category").orEmpty(),
            subcategory = payload.string("subcategory"),
            color = payload.string("color"),
            expectedSettings = payload["expectedSettings"] as? JsonObject
                ?: throw IllegalArgumentException("Missing icon settings snapshot"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.RETIRE_CATEGORY_TAXONOMY -> RetireCanonicalCategoryTaxonomy(
            kind = payload.string("kind").orEmpty(),
            category = payload.string("category").orEmpty(),
            subcategory = payload.string("subcategory"),
            asOf = payload.string("asOf").orEmpty(),
            expectedSettings = payload["expectedSettings"] as? JsonObject
                ?: throw IllegalArgumentException("Missing taxonomy retirement source"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.MOVE_SUBCATEGORY_TAXONOMY -> MoveCanonicalSubcategoryTaxonomy(
            kind = payload.string("kind").orEmpty(),
            sourceCategory = payload.string("sourceCategory").orEmpty(),
            subcategory = payload.string("subcategory").orEmpty(),
            targetCategory = payload.string("targetCategory").orEmpty(),
            expectedSettings = payload["expectedSettings"] as? JsonObject
                ?: throw IllegalArgumentException("Missing source taxonomy settings"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.RENAME_CATEGORY_TAXONOMY -> RenameCanonicalCategoryTaxonomy(
            kind = payload.string("kind").orEmpty(),
            category = payload.string("category").orEmpty(),
            subcategory = payload.string("subcategory"),
            newLabel = payload.string("newLabel").orEmpty(),
            expectedSettings = payload["expectedSettings"] as? JsonObject
                ?: throw IllegalArgumentException("Missing category settings snapshot"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.ADD_CATEGORY_TAXONOMY -> AddCanonicalCategoryTaxonomy(
            kind = payload.string("kind").orEmpty(),
            label = payload.string("label").orEmpty(),
            parentCategory = payload.string("parentCategory"),
            expectedSettings = payload["expectedSettings"] as? JsonObject
                ?: throw IllegalArgumentException("Missing expected category settings"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.REORDER_CATEGORY_TAXONOMY -> ReorderCanonicalCategoryTaxonomy(
            kind = payload.string("kind").orEmpty(),
            category = payload.string("category").orEmpty(),
            subcategory = payload.string("subcategory"),
            direction = payload.number("direction")?.toInt() ?: 0,
            expectedTree = payload["expectedTree"] as? JsonArray
                ?: throw IllegalArgumentException("Missing category tree"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.SET_DEFAULT_ACCOUNT -> SetCanonicalDefaultAccount(
            role = payload.string("role").orEmpty(),
            accountId = payload.string("accountId").orEmpty(),
            expectedAccountId = payload.string("expectedAccountId"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.UPSERT_COUNTERPARTY -> UpsertCanonicalCounterparty(
            counterpartyId = payload.string("counterpartyId").orEmpty(),
            kind = payload.string("kind").orEmpty(),
            displayName = payload.string("displayName").orEmpty(),
            aliases = payload.array("aliases").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            createdAt = payload.string("createdAt").orEmpty(),
            expected = payload["expected"] as? JsonObject,
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.UPSERT_TRANSACTION_RULE -> UpsertCanonicalTransactionRule(
            rule = payload["rule"] as? JsonObject
                ?: throw IllegalArgumentException("Missing source rule"),
            expected = payload["expected"] as? JsonObject,
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.DELETE_TRANSACTION_RULE -> DeleteCanonicalTransactionRule(
            ruleId = payload.string("ruleId").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing deleted rule source"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.REORDER_TRANSACTION_RULE -> ReorderCanonicalTransactionRule(
            ruleId = payload.string("ruleId").orEmpty(),
            direction = payload.number("direction")?.toInt() ?: 0,
            expected = payload["expected"] as? JsonArray
                ?: throw IllegalArgumentException("Missing rule order source"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.SET_TRANSACTION_RULE_ENABLED -> SetCanonicalTransactionRuleEnabled(
            ruleId = payload.string("ruleId").orEmpty(),
            enabled = payload.string("enabled") == "true",
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Rule source is missing"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.UPSERT_CATEGORY_BUDGET -> UpsertCategoryBudget(
            month = payload.string("month").orEmpty(),
            category = payload.string("category").orEmpty(),
            amount = payload.number("amount") ?: Double.NaN,
            alertThreshold = payload.number("alertThreshold")?.toInt() ?: 0,
            budgetId = payload.string("budgetId").orEmpty(),
            expected = payload["expected"] as? JsonObject,
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.DELETE_OVERALL_BUDGET -> DeleteCanonicalOverallBudget(
            budgetId = payload.string("budgetId").orEmpty(),
            month = payload.string("month").orEmpty(),
            expected = payload["expected"] as? JsonObject
                ?: throw IllegalArgumentException("Missing overall budget source row"),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.UPSERT_OVERALL_BUDGET -> UpsertOverallBudget(
            month = payload.string("month").orEmpty(),
            amount = payload.number("amount") ?: Double.NaN,
            alertThreshold = payload.number("alertThreshold")?.toInt() ?: 0,
            budgetId = payload.string("budgetId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            expected = payload["expected"] as? JsonObject,
            enforceExpected = payload.string("enforceExpected") == "true",
        )
        PendingMutationKind.DEACTIVATE_CARD -> DeactivateCanonicalCard(
            cardId = payload.string("cardId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.RESTORE_CARD -> RestoreCanonicalCard(
            cardId = payload.string("cardId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
        PendingMutationKind.PERMANENTLY_DELETE_CARD -> PermanentlyDeleteCanonicalCard(
            cardId = payload.string("cardId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
            asOf = payload.string("asOf").orEmpty(),
        )
        PendingMutationKind.COMPLETE_CARD_SECRET_CLEANUP -> CompleteCanonicalCardSecretCleanup(
            cardId = payload.string("cardId").orEmpty(),
            nowIso = payload.string("nowIso").orEmpty(),
        )
    }

    /**
     * Returns true when a fresh canonical server document already reflects this intent. A stale
     * edit/deactivation whose target was removed elsewhere is also resolved here: there is no safe
     * target left to mutate, so it must not poison persistence or be replayed against a missing id.
     */
    fun isSatisfiedBy(document: CanonicalFinanceDocument): Boolean =
        if (kind == PendingMutationKind.LOAN_LIABILITY_PAYMENT) runCatching {
            AtomicLoanLiabilityMutation.fromPayload(payload).satisfiedBy(document)
        }.getOrDefault(false)
        else if (kind == PendingMutationKind.RECURRING_CYCLE_PAYMENT) runCatching {
            ReviewedRecurringCyclePayment.fromPayload(payload).satisfiedBy(document)
        }.getOrDefault(false)
        else if (kind == PendingMutationKind.RECURRING_PRICE_EDIT) runCatching {
            ReviewedRecurringPriceEdit.fromPayload(payload).satisfiedBy(document)
        }.getOrDefault(false)
        else if (kind == PendingMutationKind.RECURRING_DEFINITION_EDIT) runCatching {
            ReviewedRecurringDefinitionEdit.fromPayload(payload).satisfiedBy(document)
        }.getOrDefault(false)
        else if (kind == PendingMutationKind.EXPENSE_ANALYSIS_EDIT) runCatching {
            ReviewedExpenseAnalysisEdit.fromPayload(payload).satisfiedBy(document)
        }.getOrDefault(false)
        else if (kind in setOf(PendingMutationKind.SET_RECURRING_STATUS,
                PendingMutationKind.CREATE_RECURRING, PendingMutationKind.EDIT_RECURRING) &&
            payload.string("recurringId") in document.expandedRecurringProtectedIds()) false
        else if (kind == PendingMutationKind.APPEND_EVENT && ("recurringCycle" in payload.obj("event") ||
                payload.obj("event").string("recurringId") in document.expandedRecurringProtectedIds())) false
        else if (affectedTransactionIds.any { it in document.unsupportedCanonicalEventIds() } ||
            (kind == PendingMutationKind.LINK_EVENT_COUNTERPARTY &&
                payload.string("eventId") in document.unsupportedCanonicalEventIds())) false
        else if (kind in setOf(PendingMutationKind.APPEND_EVENT, PendingMutationKind.EDIT_ACTIVITY,
                PendingMutationKind.DELETE_ACTIVITY) &&
            (affectedTransactionIds.any { it in document.sharedPurchaseProtectedEventIds() } ||
                payload.obj("event").hasSharedPurchaseMarker() ||
                payload.obj("linkedFee").hasSharedPurchaseMarker())) false
        else when (kind) {
        PendingMutationKind.SHARED_PURCHASE -> runCatching {
            AtomicSharedPurchaseMutation.fromPayload(payload).satisfiedBy(document)
        }.getOrDefault(false)
        // handled before the generic unsupported-event check
        PendingMutationKind.LOAN_LIABILITY_PAYMENT, PendingMutationKind.RECURRING_CYCLE_PAYMENT,
        PendingMutationKind.RECURRING_PRICE_EDIT, PendingMutationKind.RECURRING_DEFINITION_EDIT,
        PendingMutationKind.EXPENSE_ANALYSIS_EDIT -> false
        PendingMutationKind.UPSERT_LOAN_METADATA ->
            runCatching { (asMutation() as UpsertCanonicalLoanMetadata).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.UPSERT_SAVINGS_GOAL -> {
            val id = payload.string("goalId").orEmpty()
            val amount = payload.number("targetAmount")
            val name = payload.string("name").orEmpty().trim()
            val actual = document.state.array("savingsGoals")
                .mapNotNull { it as? JsonObject }.firstOrNull { it.string("id") == id }
            id.isNotBlank() && amount != null && amount.isFinite() && actual != null &&
                actual.string("name").orEmpty().trim() == name &&
                actual.number("targetAmount")?.let { moneyToCents(it) == moneyToCents(amount) } == true &&
                actual.string("targetDate") == payload.string("targetDate")
        }
        PendingMutationKind.DELETE_SAVINGS_GOAL -> {
            val id = payload.string("goalId").orEmpty()
            id.isNotBlank() && document.state.array("savingsGoals")
                .none { (it as? JsonObject)?.string("id") == id }
        }
        PendingMutationKind.SET_RECURRING_STATUS -> {
            val id = payload.string("recurringId").orEmpty()
            val status = payload.string("status")
            val source = payload["expected"] as? JsonObject
            val matches = document.allCanonicalRecurringItems().filter { it.id == id }
            val actual = matches.singleOrNull()?.effectiveStatus
            if (source != null) {
                val current = document.canonicalRecurringEditSource(id)?.row
                val target = JsonObject(source + mapOf(
                    "active" to JsonPrimitive(status == "active"),
                    "status" to JsonPrimitive(status.orEmpty()),
                ))
                id.isNotBlank() && status in setOf("active", "paused", "stopped") &&
                    matches.size == 1 && actual == status && current == target
            } else {
                // Old pre-CAS intents remain replay-compatible.
                id.isNotBlank() && status in setOf("active", "paused", "stopped") &&
                    (actual == null || actual == status)
            }
        }
        PendingMutationKind.CREATE_RECURRING -> {
            val id = payload.string("recurringId").orEmpty()
            val matches = document.allCanonicalRecurringItems().filter { it.id == id }
            val custom = document.state.array("recurringCustom")
                .filterIsInstance<JsonObject>().filter { it.string("id") == id }
            id.isNotBlank() && matches.size == 1 && custom.size == 1 &&
                runCatching { (asMutation() as CreateCanonicalRecurring)
                    .matchesExisting(custom.single()) }.getOrDefault(false)
        }
        PendingMutationKind.EDIT_RECURRING -> {
            val id = payload.string("recurringId").orEmpty()
            val current = document.canonicalRecurringEditSource(id)
            id.isNotBlank() && (current == null ||
                runCatching { (asMutation() as EditCanonicalRecurring)
                    .matchesEdited(current.row) }.getOrDefault(false))
        }
        PendingMutationKind.CREATE_SCHEDULED -> {
            val id = payload.string("scheduledId").orEmpty()
            val rows = document.state.array("scheduled")
                .filterIsInstance<JsonObject>().filter { it.string("id") == id }
            id.isNotBlank() && rows.size == 1 &&
                (asMutation() as CreateCanonicalScheduledTransaction).matchesExisting(rows.single())
        }
        PendingMutationKind.COMPLETE_SCHEDULED -> {
            val id = payload.string("scheduledId").orEmpty()
            val eventId = payload.string("eventId").orEmpty()
            val rows = document.state.array("scheduled")
                .filterIsInstance<JsonObject>().filter { it.string("id")==id }
            id.isNotBlank() && eventId.isNotBlank() && rows.size == 1 &&
                rows.single().string("status")=="completed" &&
                rows.single().string("completedEventId")==eventId &&
                document.state.array("events").any { (it as? JsonObject)?.string("id")==eventId }
        }
        PendingMutationKind.CLOSE_SCHEDULED -> {
            val id = payload.string("scheduledId").orEmpty()
            val expected = payload.string("status")
            val rows = document.state.array("scheduled").filterIsInstance<JsonObject>()
                .filter { it.string("id")==id }
            id.isNotBlank() && expected in setOf("skipped","cancelled") &&
                rows.size == 1 && rows.single().string("status")==expected
        }
        PendingMutationKind.APPEND_EVENT -> if ("linkedFee" in payload) {
            runCatching { document.linkedAppendSatisfied(payload.obj("event"), payload["linkedFee"] as JsonObject) }
                .getOrDefault(false)
        } else if (payload.obj("event").string("kind") == "reconciliation") {
            runCatching { document.reconciliationAppendSatisfied(payload.obj("event")) }.getOrDefault(false)
        } else if (payload.obj("event").string("kind") == "lending_writeoff") {
            runCatching { document.lendingWriteOffSatisfied(payload.obj("event")) }.getOrDefault(false)
        } else if (payload.obj("event").string("loanId") != null) {
            runCatching { document.loanPaymentAppendSatisfied(payload.obj("event")) }.getOrDefault(false)
        } else {
            runCatching { document.canonicalAppendSatisfied(payload.obj("event")) }.getOrDefault(false)
        }
        PendingMutationKind.SET_LENDING_ARCHIVE ->
            runCatching { (asMutation() as SetCanonicalLendingArchive).satisfiedBy(document) }.getOrDefault(false)
        PendingMutationKind.CONFIRM_LENDING_PLAN ->
            runCatching { (asMutation() as ConfirmCanonicalLendingPlan).satisfiedBy(document) }.getOrDefault(false)
        PendingMutationKind.EDIT_ACTIVITY -> if ("expectedLinkedFee" in payload || "linkedFeeCorrection" in payload) {
            runCatching { (asMutation() as EditCanonicalActivity).linkedFeeEditSatisfiedBy(document) }.getOrDefault(false)
        } else if ("eventCorrection" in payload) {
            runCatching { (asMutation() as EditCanonicalActivity).eventCorrectionSatisfiedBy(document) }
                .getOrDefault(false)
        } else if ("expenseCorrection" in payload) {
            runCatching { (asMutation() as EditCanonicalActivity).expenseCorrectionSatisfiedBy(document) }
                .getOrDefault(false)
        } else if (listOf("legacyType", "legacyAmount", "legacyAccountId", "legacyFromAccountId",
                "legacyToAccountId").any { it in payload }) {
            // Metadata alone cannot acknowledge an amount/type/account edit.
            // A missing/deleted or ambiguous historical row is not a successful receipt.
            val id = payload.string("transactionId").orEmpty()
            val row = document.uniqueEditableLegacyTransaction(id)
            val type = payload.string("legacyType")
            val amount = payload.number("legacyAmount")
            row != null && type in setOf("expense", "income", "transfer", "adjustment") &&
                amount != null && amount.isFinite() &&
                (if (type == "adjustment") amount != 0.0 else amount > 0.0) &&
                runCatching { document.linkedFeeGroup(id) == null }.getOrDefault(false) &&
                row.string("type") == type && row.number("amount") == amount &&
                row.string("note").orEmpty().trim() == payload.string("note").orEmpty().trim() &&
                row.string("category").orEmpty().trim() == payload.string("category").orEmpty().trim() &&
                (payload.string("date") == null || row.string("date") == payload.string("date")) &&
                ("subcategory" !in payload ||
                    row.string("subcategory").orEmpty().trim() == payload.string("subcategory").orEmpty().trim()) &&
                if (type == "transfer") {
                    val from = payload.string("legacyFromAccountId")?.trim().orEmpty()
                    val to = payload.string("legacyToAccountId")?.trim().orEmpty()
                    from.isNotBlank() && to.isNotBlank() && from != to &&
                        row.string("fromAccountId") == from && row.string("toAccountId") == to &&
                        row.string("accountId") == null
                } else {
                    val account = payload.string("legacyAccountId")?.trim().orEmpty()
                    account.isNotBlank() && row.string("accountId") == account &&
                        row.string("fromAccountId") == null && row.string("toAccountId") == null
                }
        } else {
            val id = payload.string("transactionId").orEmpty()
            val expectedNote = payload.string("note").orEmpty().trim()
            val expectedCategory = payload.string("category").orEmpty().trim()
            val expectedDate = payload.string("date")
            val subcategoryWasSpecified = "subcategory" in payload
            val expectedSubcategory = payload.string("subcategory").orEmpty().trim()
            val transaction = effectiveTransaction(document, id)
            id.isNotBlank() && runCatching { document.linkedFeeGroup(id) == null }.getOrDefault(false) && (
                transaction == null ||
                    (transaction.string("note").orEmpty().trim() == expectedNote &&
                        transaction.string("category").orEmpty().trim() == expectedCategory &&
                        (expectedDate == null || transaction.string("date").orEmpty() == expectedDate) &&
                        (!subcategoryWasSpecified || transaction.string("subcategory").orEmpty().trim() == expectedSubcategory))
            )
        }
        PendingMutationKind.DELETE_ACTIVITY -> if ("expectedLinkedFee" in payload) {
            runCatching { document.linkedDeleteSatisfied(payload.string("transactionId").orEmpty(),
                CanonicalLinkedFeeGroup.fromJson(payload["expectedLinkedFee"] as JsonObject)) }.getOrDefault(false)
        } else {
            val id = payload.string("transactionId").orEmpty()
            id.isNotBlank() && runCatching { document.linkedFeeGroup(id) == null }.getOrDefault(false) &&
                effectiveTransaction(document, id) == null
        }
        PendingMutationKind.UPSERT_SUBCATEGORY_BUDGET ->
            runCatching { (asMutation() as UpsertCanonicalSubcategoryBudget).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.DELETE_SUBCATEGORY_BUDGET ->
            runCatching { (asMutation() as DeleteCanonicalSubcategoryBudget).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.DELETE_CATEGORY_BUDGET ->
            runCatching { (asMutation() as DeleteCategoryBudget).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.SET_SAVINGS_TARGET_RATE ->
            runCatching { (asMutation() as SetCanonicalSavingsTargetRate).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.SET_TRANSACTION_RULE_ENABLED ->
            runCatching { (asMutation() as SetCanonicalTransactionRuleEnabled).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.UPSERT_TRANSACTION_RULE ->
            runCatching { (asMutation() as UpsertCanonicalTransactionRule).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.DELETE_UNUSED_CASH_ACCOUNT ->
            runCatching { (asMutation() as DeleteCanonicalCustomCashAccount).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.UPSERT_MANAGED_ACCOUNT ->
            runCatching { (asMutation() as UpsertCanonicalManagedAccount).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.RENAME_CATEGORY_TAXONOMY ->
            runCatching { (asMutation() as RenameCanonicalCategoryTaxonomy).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.MOVE_SUBCATEGORY_TAXONOMY ->
            runCatching { (asMutation() as MoveCanonicalSubcategoryTaxonomy).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.RETIRE_CATEGORY_TAXONOMY ->
            runCatching { (asMutation() as RetireCanonicalCategoryTaxonomy).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.SET_CATEGORY_ICON_COLOR ->
            runCatching { (asMutation() as SetCanonicalCategoryIconColor).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.SET_CATEGORY_ICON_PREFERENCE ->
            runCatching { (asMutation() as SetCanonicalCategoryIconPreference).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.ADD_CATEGORY_TAXONOMY ->
            runCatching { (asMutation() as AddCanonicalCategoryTaxonomy).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.REORDER_CATEGORY_TAXONOMY ->
            runCatching { (asMutation() as ReorderCanonicalCategoryTaxonomy).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.SET_DEFAULT_ACCOUNT ->
            runCatching { (asMutation() as SetCanonicalDefaultAccount).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.UPSERT_COUNTERPARTY ->
            runCatching { (asMutation() as UpsertCanonicalCounterparty).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.LINK_EVENT_COUNTERPARTY ->
            runCatching { (asMutation() as LinkCanonicalEventCounterparty).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.DELETE_TRANSACTION_RULE ->
            runCatching { (asMutation() as DeleteCanonicalTransactionRule).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.REORDER_TRANSACTION_RULE ->
            runCatching { (asMutation() as ReorderCanonicalTransactionRule).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.UPSERT_CATEGORY_BUDGET ->
            runCatching { (asMutation() as UpsertCategoryBudget).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.DELETE_OVERALL_BUDGET ->
            runCatching { (asMutation() as DeleteCanonicalOverallBudget).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.UPSERT_OVERALL_BUDGET -> {
            val month = payload.string("month").orEmpty()
            val expectedAmount = payload.number("amount")
            val expectedThreshold = payload.number("alertThreshold")?.toInt()
            val normalizedExpectedThreshold = expectedThreshold?.coerceIn(50, 99)
            document.state.array("budgets")
                .mapNotNull { it as? JsonObject }
                .firstOrNull { it.string("month") == month && it.string("scope") == "overall" }
                ?.let { budget ->
                    val actualAmount = budget.number("amount")
                    val actualThreshold = budget.number("alertThreshold")?.let { raw ->
                        if (raw <= 1.0) (raw * 100.0).roundToInt() else raw.roundToInt()
                    }
                    expectedAmount != null && actualAmount != null &&
                        moneyToCents(actualAmount) == moneyToCents(expectedAmount) &&
                        // A previously committed Android percentage (1–100), or the newer
                        // Web canonical fraction (50–99%), satisfies the SAME queued intent.
                        // Do not replay an ambiguous already-accepted historical budget write.
                        (actualThreshold == expectedThreshold ||
                            actualThreshold == normalizedExpectedThreshold)
                } == true
        }
        PendingMutationKind.EDIT_CARD_PROFILE ->
            runCatching { (asMutation() as EditCanonicalCardProfile).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.SET_CREDIT_BILLING_SETTINGS ->
            runCatching { (asMutation() as SetCanonicalCreditBillingSettings).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.ADD_CREDIT_RATE_VERSION ->
            runCatching { (asMutation() as AddCanonicalCreditRateVersion).satisfiedBy(document) }
                .getOrDefault(false)
        PendingMutationKind.CREATE_CARD -> {
            val cardId = payload.string("cardId").orEmpty()
            val card = document.state.array("cards")
                .mapNotNull { it as? JsonObject }
                .firstOrNull { it.string("id") == cardId }
            cardId.isNotBlank() && card != null &&
                card.string("bankId") == payload.string("bankId") &&
                card.string("nickname") == payload.string("nickname") &&
                card.string("kind") == payload.string("cardKind") &&
                // An archived profile still proves that its earlier create was accepted.
                // Do not resurrect archived server state just to replay a settled create.
                card.string("network") == payload.string("network")
        }
        PendingMutationKind.DEACTIVATE_CARD -> {
            val cardId = payload.string("cardId").orEmpty()
            val card = document.state.array("cards")
                .mapNotNull { it as? JsonObject }
                .firstOrNull { it.string("id") == cardId }
            cardId.isNotBlank() && (card == null || card.bool("active") == false)
        }
        PendingMutationKind.RESTORE_CARD -> {
            val cardId = payload.string("cardId").orEmpty()
            val card = document.state.array("cards")
                .mapNotNull { it as? JsonObject }
                .firstOrNull { it.string("id") == cardId }
            // A permanently deleted profile cannot safely be resurrected. Treat the
            // stale restore as resolved rather than replaying against a missing ID.
            cardId.isNotBlank() && (card == null || card.bool("active") != false)
        }
        PendingMutationKind.PERMANENTLY_DELETE_CARD -> {
            val cardId = payload.string("cardId").orEmpty()
            val hasCard = document.state.array("cards")
                .any { (it as? JsonObject)?.string("id") == cardId }
            // A removed profile is resolved even if server-side secret cleanup already
            // cleared the pending marker. Never recreate a deleted record on replay.
            cardId.isNotBlank() && !hasCard
        }
        PendingMutationKind.COMPLETE_CARD_SECRET_CLEANUP -> {
            val id = payload.string("cardId").orEmpty()
            id.isNotBlank() &&
                document.state.array("cards").none { (it as? JsonObject)?.string("id") == id } &&
                document.state.array("pendingCardSecretDeletes").none { (it as? JsonPrimitive)?.content == id }
        }
    }

    companion object {
        fun fromMutation(
            mutation: CanonicalFinanceMutation,
            intentId: String,
            syncState: PendingMutationSyncState = PendingMutationSyncState.NEVER_SENT,
        ): PendingCanonicalMutationIntent = when (mutation) {
            is AtomicSharedPurchaseMutation -> PendingCanonicalMutationIntent(
                intentId,PendingMutationKind.SHARED_PURCHASE,mutation.payload,syncState,
            )
            is AtomicLoanLiabilityMutation -> PendingCanonicalMutationIntent(
                intentId, PendingMutationKind.LOAN_LIABILITY_PAYMENT, mutation.payload, syncState,
            )
            is ReviewedRecurringCyclePayment -> PendingCanonicalMutationIntent(
                intentId, PendingMutationKind.RECURRING_CYCLE_PAYMENT, mutation.payload, syncState,
            )
            is ReviewedRecurringPriceEdit -> PendingCanonicalMutationIntent(
                intentId, PendingMutationKind.RECURRING_PRICE_EDIT, mutation.payload, syncState,
            )
            is ReviewedRecurringDefinitionEdit -> PendingCanonicalMutationIntent(
                intentId, PendingMutationKind.RECURRING_DEFINITION_EDIT, mutation.payload, syncState,
            )
            is ReviewedExpenseAnalysisEdit -> PendingCanonicalMutationIntent(
                intentId, PendingMutationKind.EXPENSE_ANALYSIS_EDIT, mutation.payload, syncState,
            )
            is UpsertCanonicalLoanMetadata -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.UPSERT_LOAN_METADATA,
                payload = JsonObject(buildMap {
                    put("source", JsonPrimitive(mutation.source))
                    put("loan", mutation.loan)
                    mutation.expected?.let { put("expected", it) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is UpsertCanonicalSavingsGoal -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.UPSERT_SAVINGS_GOAL,
                payload = JsonObject(buildMap {
                    put("goalId", JsonPrimitive(mutation.goalId))
                    put("name", JsonPrimitive(mutation.name))
                    put("targetAmount", JsonPrimitive(mutation.targetAmount))
                    mutation.targetDate?.let { put("targetDate", JsonPrimitive(it)) }
                    put("asOf", JsonPrimitive(mutation.asOf))
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is DeleteCanonicalSavingsGoal -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.DELETE_SAVINGS_GOAL,
                payload = JsonObject(mapOf(
                    "goalId" to JsonPrimitive(mutation.goalId),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
            is SetCanonicalRecurringStatus -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.SET_RECURRING_STATUS,
                payload = JsonObject(buildMap {
                    put("recurringId", JsonPrimitive(mutation.recurringId))
                    put("status", JsonPrimitive(mutation.status))
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                    mutation.expected?.let { put("expected", it) }
                }),
                syncState = syncState,
            )
            is CreateCanonicalRecurring -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.CREATE_RECURRING,
                payload = JsonObject(mapOf(
                    "recurringId" to JsonPrimitive(mutation.recurringId),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                    "recurring" to mutation.newRow(),
                )), syncState = syncState,
            )
            is EditCanonicalRecurring -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.EDIT_RECURRING,
                payload = JsonObject(mapOf(
                    "recurringId" to JsonPrimitive(mutation.recurringId),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                    "expected" to mutation.expected,
                    "recurring" to mutation.editedRow(),
                )), syncState = syncState,
            )
            is CreateCanonicalScheduledTransaction -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.CREATE_SCHEDULED,
                payload = JsonObject(buildMap {
                    put("scheduledId", JsonPrimitive(mutation.scheduledId))
                    put("kind", JsonPrimitive(mutation.draft.kind))
                    put("dueDate", JsonPrimitive(mutation.draft.dueDate))
                    put("amount", JsonPrimitive(mutation.draft.amount))
                    put("note", JsonPrimitive(mutation.draft.note))
                    mutation.draft.category?.let { put("category", JsonPrimitive(it)) }
                    mutation.draft.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    mutation.draft.accountId?.let { put("accountId", JsonPrimitive(it)) }
                    mutation.draft.fromAccountId?.let { put("fromAccountId", JsonPrimitive(it)) }
                    mutation.draft.toAccountId?.let { put("toAccountId", JsonPrimitive(it)) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is CompleteCanonicalScheduledTransaction -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.COMPLETE_SCHEDULED,
                payload = JsonObject(buildMap {
                    put("scheduledId", JsonPrimitive(mutation.scheduledId))
                    put("eventId", JsonPrimitive(mutation.eventId))
                    put("date", JsonPrimitive(mutation.date))
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                    mutation.amount?.let { put("amount", JsonPrimitive(it)) }
                    mutation.accountId?.let { put("accountId", JsonPrimitive(it)) }
                    mutation.fromAccountId?.let { put("fromAccountId", JsonPrimitive(it)) }
                    mutation.toAccountId?.let { put("toAccountId", JsonPrimitive(it)) }
                }), syncState = syncState,
            )
            is CloseCanonicalScheduledTransaction -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.CLOSE_SCHEDULED,
                payload = JsonObject(mapOf(
                    "scheduledId" to JsonPrimitive(mutation.scheduledId),
                    "status" to JsonPrimitive(mutation.status),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is AppendCanonicalEvent -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.APPEND_EVENT,
                payload = JsonObject(
                    buildMap {
                        put("event", mutation.event)
                        put("nowIso", JsonPrimitive(mutation.nowIso))
                        mutation.linkedFee?.let { put("linkedFee", it) }
                        mutation.reconciliationReview?.let { put("reconciliationReview", it) }
                        mutation.lendingWriteOffReview?.let { put("lendingWriteOffReview", it) }
                    },
                ),
                syncState = syncState,
            )
            is SetCanonicalLendingArchive -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.SET_LENDING_ARCHIVE,
                payload = JsonObject(mapOf(
                    "review" to mutation.review.toJson(), "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is ConfirmCanonicalLendingPlan -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.CONFIRM_LENDING_PLAN,
                payload = JsonObject(mapOf(
                    "review" to mutation.review.toJson(), "planId" to JsonPrimitive(mutation.planId),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is EditCanonicalActivity -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.EDIT_ACTIVITY,
                payload = JsonObject(buildMap {
                    put("transactionId", JsonPrimitive(mutation.transactionId))
                    put("note", JsonPrimitive(mutation.note))
                    put("category", JsonPrimitive(mutation.category))
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                    mutation.date?.let { put("date", JsonPrimitive(it)) }
                    mutation.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    mutation.legacyType?.let { put("legacyType", JsonPrimitive(it)) }
                    mutation.legacyAmount?.let { put("legacyAmount", JsonPrimitive(it)) }
                    mutation.legacyAccountId?.let { put("legacyAccountId", JsonPrimitive(it)) }
                    mutation.legacyFromAccountId?.let { put("legacyFromAccountId", JsonPrimitive(it)) }
                    mutation.legacyToAccountId?.let { put("legacyToAccountId", JsonPrimitive(it)) }
                    mutation.expenseCorrection?.let { put("expenseCorrection", it.toJson()) }
                    mutation.eventCorrection?.let { put("eventCorrection",it.toJson()) }
                    mutation.linkedFeeCorrection?.let { put("linkedFeeCorrection", it.toJson()) }
                    mutation.expectedLinkedFee?.let { put("expectedLinkedFee", it.toJson()) }
                }),
                syncState = syncState,
            )
            is DeleteCanonicalActivity -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.DELETE_ACTIVITY,
                payload = JsonObject(
                    buildMap {
                        put("transactionId", JsonPrimitive(mutation.transactionId))
                        put("nowIso", JsonPrimitive(mutation.nowIso))
                        mutation.expectedLinkedFee?.let { put("expectedLinkedFee", it.toJson()) }
                    },
                ),
                syncState = syncState,
            )
            is UpsertCanonicalSubcategoryBudget -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.UPSERT_SUBCATEGORY_BUDGET,
                payload = JsonObject(buildMap {
                    put("budgetId", JsonPrimitive(mutation.budgetId))
                    put("month", JsonPrimitive(mutation.month))
                    put("category", JsonPrimitive(mutation.category))
                    put("subcategory", JsonPrimitive(mutation.subcategory))
                    put("amount", JsonPrimitive(mutation.amount))
                    put("alertThreshold", JsonPrimitive(mutation.alertThreshold))
                    put("carryover", JsonPrimitive(mutation.carryover))
                    mutation.expected?.let { put("expected", it) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is DeleteCanonicalSubcategoryBudget -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.DELETE_SUBCATEGORY_BUDGET,
                payload = JsonObject(mapOf(
                    "budgetId" to JsonPrimitive(mutation.budgetId),
                    "month" to JsonPrimitive(mutation.month),
                    "category" to JsonPrimitive(mutation.category),
                    "subcategory" to JsonPrimitive(mutation.subcategory),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
            is DeleteCategoryBudget -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.DELETE_CATEGORY_BUDGET,
                payload = JsonObject(mapOf(
                    "budgetId" to JsonPrimitive(mutation.budgetId),
                    "month" to JsonPrimitive(mutation.month),
                    "category" to JsonPrimitive(mutation.category),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
            is SetCanonicalSavingsTargetRate -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.SET_SAVINGS_TARGET_RATE,
                payload = JsonObject(buildMap {
                    put("rate", JsonPrimitive(mutation.rate))
                    mutation.expectedRate?.let { put("expectedRate", JsonPrimitive(it)) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is LinkCanonicalEventCounterparty -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.LINK_EVENT_COUNTERPARTY,
                payload = JsonObject(buildMap {
                    put("eventId", JsonPrimitive(mutation.eventId))
                    mutation.counterpartyId?.let { put("counterpartyId", JsonPrimitive(it)) }
                    put("expected", mutation.expected)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is DeleteCanonicalCustomCashAccount -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.DELETE_UNUSED_CASH_ACCOUNT,
                payload = JsonObject(mapOf(
                    "accountId" to JsonPrimitive(mutation.accountId),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
            is UpsertCanonicalManagedAccount -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.UPSERT_MANAGED_ACCOUNT,
                payload = JsonObject(buildMap {
                    put("accountId", JsonPrimitive(mutation.accountId))
                    put("source", JsonPrimitive(mutation.source))
                    put("name", JsonPrimitive(mutation.name))
                    put("mode", JsonPrimitive(mutation.mode))
                    mutation.providerId?.let { put("providerId", JsonPrimitive(it)) }
                    mutation.providerName?.let { put("providerName", JsonPrimitive(it)) }
                    mutation.bankCategory?.let { put("bankCategory", JsonPrimitive(it)) }
                    mutation.cashType?.let { put("cashType", JsonPrimitive(it)) }
                    mutation.expected?.let { put("expected", it) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is SetCanonicalCategoryIconPreference -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.SET_CATEGORY_ICON_PREFERENCE,
                payload = JsonObject(buildMap {
                    put("pack", JsonPrimitive(mutation.pack))
                    mutation.kind?.let { put("kind", JsonPrimitive(it)) }
                    mutation.category?.let { put("category", JsonPrimitive(it)) }
                    mutation.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    mutation.semanticKey?.let { put("semanticKey", JsonPrimitive(it)) }
                    put("expectedSettings", mutation.expectedSettings)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is SetCanonicalCategoryIconColor -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.SET_CATEGORY_ICON_COLOR,
                payload = JsonObject(buildMap {
                    put("kind", JsonPrimitive(mutation.kind))
                    put("category", JsonPrimitive(mutation.category))
                    mutation.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    mutation.color?.let { put("color", JsonPrimitive(it)) }
                    put("expectedSettings", mutation.expectedSettings)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is RetireCanonicalCategoryTaxonomy -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.RETIRE_CATEGORY_TAXONOMY,
                payload = JsonObject(buildMap {
                    put("kind", JsonPrimitive(mutation.kind))
                    put("category", JsonPrimitive(mutation.category))
                    mutation.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    put("asOf", JsonPrimitive(mutation.asOf))
                    put("expectedSettings", mutation.expectedSettings)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is MoveCanonicalSubcategoryTaxonomy -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.MOVE_SUBCATEGORY_TAXONOMY,
                payload = JsonObject(mapOf(
                    "kind" to JsonPrimitive(mutation.kind),
                    "sourceCategory" to JsonPrimitive(mutation.sourceCategory),
                    "subcategory" to JsonPrimitive(mutation.subcategory),
                    "targetCategory" to JsonPrimitive(mutation.targetCategory),
                    "expectedSettings" to mutation.expectedSettings,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is RenameCanonicalCategoryTaxonomy -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.RENAME_CATEGORY_TAXONOMY,
                payload = JsonObject(buildMap {
                    put("kind", JsonPrimitive(mutation.kind))
                    put("category", JsonPrimitive(mutation.category))
                    mutation.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    put("newLabel", JsonPrimitive(mutation.newLabel))
                    put("expectedSettings", mutation.expectedSettings)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is AddCanonicalCategoryTaxonomy -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.ADD_CATEGORY_TAXONOMY,
                payload = JsonObject(buildMap {
                    put("kind", JsonPrimitive(mutation.kind))
                    put("label", JsonPrimitive(mutation.label))
                    mutation.parentCategory?.let { put("parentCategory", JsonPrimitive(it)) }
                    put("expectedSettings", mutation.expectedSettings)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is ReorderCanonicalCategoryTaxonomy -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.REORDER_CATEGORY_TAXONOMY,
                payload = JsonObject(buildMap {
                    put("kind", JsonPrimitive(mutation.kind))
                    put("category", JsonPrimitive(mutation.category))
                    mutation.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
                    put("direction", JsonPrimitive(mutation.direction))
                    put("expectedTree", mutation.expectedTree)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is SetCanonicalDefaultAccount -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.SET_DEFAULT_ACCOUNT,
                payload = JsonObject(buildMap {
                    put("role", JsonPrimitive(mutation.role))
                    put("accountId", JsonPrimitive(mutation.accountId))
                    mutation.expectedAccountId?.let { put("expectedAccountId", JsonPrimitive(it)) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is UpsertCanonicalCounterparty -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.UPSERT_COUNTERPARTY,
                payload = JsonObject(buildMap {
                    put("counterpartyId", JsonPrimitive(mutation.counterpartyId))
                    put("kind", JsonPrimitive(mutation.kind))
                    put("displayName", JsonPrimitive(mutation.displayName))
                    put("aliases", JsonArray(mutation.aliases.map(::JsonPrimitive)))
                    put("createdAt", JsonPrimitive(mutation.createdAt))
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                    mutation.expected?.let { put("expected", it) }
                }),
                syncState = syncState,
            )
            is UpsertCanonicalTransactionRule -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.UPSERT_TRANSACTION_RULE,
                payload = JsonObject(buildMap {
                    put("rule", mutation.rule)
                    mutation.expected?.let { put("expected", it) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }), syncState = syncState,
            )
            is DeleteCanonicalTransactionRule -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.DELETE_TRANSACTION_RULE,
                payload = JsonObject(mapOf(
                    "ruleId" to JsonPrimitive(mutation.ruleId),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is ReorderCanonicalTransactionRule -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.REORDER_TRANSACTION_RULE,
                payload = JsonObject(mapOf(
                    "ruleId" to JsonPrimitive(mutation.ruleId),
                    "direction" to JsonPrimitive(mutation.direction),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is SetCanonicalTransactionRuleEnabled -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.SET_TRANSACTION_RULE_ENABLED,
                payload = JsonObject(mapOf(
                    "ruleId" to JsonPrimitive(mutation.ruleId),
                    "enabled" to JsonPrimitive(mutation.enabled.toString()),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
            is UpsertCategoryBudget -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.UPSERT_CATEGORY_BUDGET,
                payload = JsonObject(buildMap {
                    put("month", JsonPrimitive(mutation.month))
                    put("category", JsonPrimitive(mutation.category))
                    put("amount", JsonPrimitive(mutation.amount))
                    put("alertThreshold", JsonPrimitive(mutation.alertThreshold))
                    put("budgetId", JsonPrimitive(mutation.budgetId))
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                    mutation.expected?.let { put("expected", it) }
                }),
                syncState = syncState,
            )
            is DeleteCanonicalOverallBudget -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.DELETE_OVERALL_BUDGET,
                payload = JsonObject(mapOf(
                    "budgetId" to JsonPrimitive(mutation.budgetId),
                    "month" to JsonPrimitive(mutation.month),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
            is UpsertOverallBudget -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.UPSERT_OVERALL_BUDGET,
                payload = JsonObject(
                    mapOf<String, kotlinx.serialization.json.JsonElement>(
                        "month" to JsonPrimitive(mutation.month),
                        "amount" to JsonPrimitive(mutation.amount),
                        "alertThreshold" to JsonPrimitive(mutation.alertThreshold),
                        "budgetId" to JsonPrimitive(mutation.budgetId),
                        "nowIso" to JsonPrimitive(mutation.nowIso),
                    ) + buildMap {
                        if (mutation.enforceExpected) {
                            put("enforceExpected", JsonPrimitive("true"))
                            mutation.expected?.let { put("expected", it) }
                        }
                    },
                ),
                syncState = syncState,
            )
            is SetCanonicalCreditBillingSettings -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.SET_CREDIT_BILLING_SETTINGS,
                payload = JsonObject(mapOf(
                    "cardId" to JsonPrimitive(mutation.cardId),
                    "closingDay" to JsonPrimitive(mutation.closingDay),
                    "dueDay" to JsonPrimitive(mutation.dueDay),
                    "boundaryRule" to JsonPrimitive(mutation.boundaryRule),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is AddCanonicalCreditRateVersion -> PendingCanonicalMutationIntent(
                intentId = intentId, kind = PendingMutationKind.ADD_CREDIT_RATE_VERSION,
                payload = JsonObject(mapOf(
                    "cardId" to JsonPrimitive(mutation.cardId),
                    "annualPercent" to JsonPrimitive(mutation.annualPercent),
                    "effectiveFrom" to JsonPrimitive(mutation.effectiveFrom),
                    "earliestAllowedDate" to JsonPrimitive(mutation.earliestAllowedDate),
                    "expected" to mutation.expected,
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )), syncState = syncState,
            )
            is EditCanonicalCardProfile -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.EDIT_CARD_PROFILE,
                payload = JsonObject(buildMap {
                    put("cardId", JsonPrimitive(mutation.cardId))
                    put("bankId", JsonPrimitive(mutation.bankId))
                    put("nickname", JsonPrimitive(mutation.nickname))
                    put("network", JsonPrimitive(mutation.network))
                    put("formFactor", JsonPrimitive(mutation.formFactor))
                    mutation.creditLimit?.let { put("creditLimit", JsonPrimitive(it)) }
                    put("expected", mutation.expected)
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is CreateCanonicalCard -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.CREATE_CARD,
                payload = JsonObject(buildMap {
                    put("cardId", JsonPrimitive(mutation.cardId))
                    put("bankId", JsonPrimitive(mutation.bankId))
                    put("nickname", JsonPrimitive(mutation.nickname))
                    put("cardKind", JsonPrimitive(mutation.kind))
                    put("network", JsonPrimitive(mutation.network))
                    put("formFactor", JsonPrimitive(mutation.formFactor))
                    mutation.last4?.let { put("last4", JsonPrimitive(it)) }
                    mutation.creditLimit?.let { put("creditLimit", JsonPrimitive(it)) }
                    put("nowIso", JsonPrimitive(mutation.nowIso))
                }),
                syncState = syncState,
            )
            is DeactivateCanonicalCard -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.DEACTIVATE_CARD,
                payload = JsonObject(
                    mapOf(
                        "cardId" to JsonPrimitive(mutation.cardId),
                        "nowIso" to JsonPrimitive(mutation.nowIso),
                    ),
                ),
                syncState = syncState,
            )
            is RestoreCanonicalCard -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.RESTORE_CARD,
                payload = JsonObject(
                    mapOf(
                        "cardId" to JsonPrimitive(mutation.cardId),
                        "nowIso" to JsonPrimitive(mutation.nowIso),
                    ),
                ),
                syncState = syncState,
            )
            is PermanentlyDeleteCanonicalCard -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.PERMANENTLY_DELETE_CARD,
                payload = JsonObject(mapOf(
                    "cardId" to JsonPrimitive(mutation.cardId),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                    "asOf" to JsonPrimitive(mutation.asOf),
                )),
                syncState = syncState,
            )
            is CompleteCanonicalCardSecretCleanup -> PendingCanonicalMutationIntent(
                intentId = intentId,
                kind = PendingMutationKind.COMPLETE_CARD_SECRET_CLEANUP,
                payload = JsonObject(mapOf(
                    "cardId" to JsonPrimitive(mutation.cardId),
                    "nowIso" to JsonPrimitive(mutation.nowIso),
                )),
                syncState = syncState,
            )
        }
    }
}

/**
 * Reduces redundant NEVER_SENT work while never rewriting an ambiguous NEEDS_REVIEW intent.
 */
fun compactPendingMutationIntents(
    current: List<PendingCanonicalMutationIntent>,
    next: PendingCanonicalMutationIntent,
): List<PendingCanonicalMutationIntent> {
    if (next.syncState != PendingMutationSyncState.NEVER_SENT) return current + next

    val transactionId = next.affectedTransactionId
    // A linked group is one durable intent. Never collapse an edit/delete against
    // one of its rows or discard an earlier pair snapshot.
    val nextIsGroup = next.kind.isAtomicFinanceRecipe() || "expectedLinkedFee" in next.payload || "linkedFee" in next.payload
    if (nextIsGroup || current.any { queued ->
            (queued.kind.isAtomicFinanceRecipe() || "expectedLinkedFee" in queued.payload || "linkedFee" in queued.payload) &&
                queued.affectedTransactionIds.any { it in next.affectedTransactionIds }
        }) return current + next
    if (next.kind == PendingMutationKind.DELETE_ACTIVITY && !transactionId.isNullOrBlank()) {
        val unsentAppend = current.lastOrNull {
            it.kind == PendingMutationKind.APPEND_EVENT &&
                it.appendedEventId == transactionId &&
                it.syncState == PendingMutationSyncState.NEVER_SENT
        }
        if (unsentAppend != null) {
            // A locally-created event that was never sent can be cancelled completely. Keep any
            // ambiguous intents untouched; they may already exist on the server.
            return current.filterNot {
                it.syncState == PendingMutationSyncState.NEVER_SENT &&
                    it.affectedTransactionId == transactionId
            }
        }
        return current.filterNot {
            it.kind == PendingMutationKind.EDIT_ACTIVITY &&
                it.affectedTransactionId == transactionId &&
                it.syncState == PendingMutationSyncState.NEVER_SENT
        } + next
    }

    if (next.kind == PendingMutationKind.EDIT_ACTIVITY && !transactionId.isNullOrBlank()) {
        // Financial edits depend on the exact preceding snapshot; never collapse that chain.
        if ("expenseCorrection" in next.payload || "eventCorrection" in next.payload || current.any {
                it.kind == PendingMutationKind.EDIT_ACTIVITY && it.affectedTransactionId == transactionId &&
                    ("expenseCorrection" in it.payload || "eventCorrection" in it.payload)
            }) return current + next
        return current.filterNot {
            it.kind == PendingMutationKind.EDIT_ACTIVITY &&
                it.affectedTransactionId == transactionId &&
                it.syncState == PendingMutationSyncState.NEVER_SENT
        } + next
    }

    if (next.kind == PendingMutationKind.UPSERT_OVERALL_BUDGET) {
        val month = next.payload.string("month")
        return current.filterNot {
            it.kind == PendingMutationKind.UPSERT_OVERALL_BUDGET &&
                it.payload.string("month") == month &&
                it.syncState == PendingMutationSyncState.NEVER_SENT
        } + next
    }

    if (next.kind == PendingMutationKind.DEACTIVATE_CARD) {
        val cardId = next.affectedCardId
        // Deactivation is Web-style archival: keep a preceding unsent creation
        // so an offline create -> archive -> restore can replay against the server.
        // Deduplicate only a *consecutive* archive for this ID: if a restore came
        // between two archives, the later archive must not disappear.
        val lastForCard = current.lastOrNull {
            it.affectedCardId == cardId ||
                (it.kind == PendingMutationKind.CREATE_CARD &&
                    it.payload.string("cardId") == cardId)
        }
        if (lastForCard?.kind == PendingMutationKind.DEACTIVATE_CARD &&
            lastForCard.syncState == PendingMutationSyncState.NEVER_SENT
        ) return current
    }

    return current + next
}

/**
 * Reconciliation is intentionally ordered. Only a contiguous satisfied prefix can be removed.
 * A later intent may look satisfied only because an earlier unresolved intent has not happened on
 * the server yet (for example ambiguous create -> offline delete). Removing such a later intent
 * independently would break the user's causal sequence and could resurrect local data.
 */
fun undoLatestNeverSentPendingMutation(
    pending: List<PendingCanonicalMutationIntent>,
): List<PendingCanonicalMutationIntent> =
    if (pending.lastOrNull()?.syncState == PendingMutationSyncState.NEVER_SENT) pending.dropLast(1) else pending

fun reconcileSatisfiedPendingMutations(
    serverDocument: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
): List<PendingCanonicalMutationIntent> = pending.dropWhile {
    runCatching { it.isSatisfiedBy(serverDocument) }.getOrDefault(false)
}

/**
 * One grouped or explicit liability operation is exactly one server revision/history point. Never send
 * a subsequent edit/repayment/removal with the preceding group: after an ambiguous
 * response its exact reviewed receipt would no longer describe the saved state.
 * Ordinary intents keep their existing batching, and ambiguous work is never
 * crossed automatically. No compatibility flag is changed by selecting a batch.
 */
internal fun nextPendingReplayBatch(
    pending: List<PendingCanonicalMutationIntent>,
    includeNeedsReview: Boolean,
): List<PendingCanonicalMutationIntent> {
    val eligible = if (includeNeedsReview) pending else pending.takeWhile {
        it.syncState == PendingMutationSyncState.NEVER_SENT
    }
    if (eligible.firstOrNull()?.kind?.requiresOwnReplayBatch() == true) return eligible.take(1)
    return eligible.takeWhile { !it.kind.requiresOwnReplayBatch() }
}

// Archive -> restore must not collapse into one receipt with no visible intermediate state.
private fun PendingMutationKind.requiresOwnReplayBatch() =
    isAtomicFinanceRecipe() || this == PendingMutationKind.SET_LENDING_ARCHIVE

private fun PendingMutationKind.isAtomicFinanceRecipe() =
    this == PendingMutationKind.SHARED_PURCHASE || this == PendingMutationKind.LOAN_LIABILITY_PAYMENT ||
        this == PendingMutationKind.RECURRING_CYCLE_PAYMENT || this == PendingMutationKind.RECURRING_PRICE_EDIT ||
        this == PendingMutationKind.RECURRING_DEFINITION_EDIT || this == PendingMutationKind.EXPENSE_ANALYSIS_EDIT

/** One successful mutable save advances exactly one finance revision. A stale
 * repository Ready value or a mismatched write candidate cannot acknowledge a queue. */
internal fun pendingBatchReceiptMatches(
    baseline: CanonicalFinanceEnvelope,
    candidate: CanonicalFinanceDocument,
    saved: CanonicalFinanceEnvelope,
): Boolean {
    val previousRevision = baseline.revision.toBigIntegerOrNull() ?: return false
    val savedRevision = saved.revision.toBigIntegerOrNull() ?: return false
    return savedRevision == previousRevision + java.math.BigInteger.ONE && saved.document == candidate
}

private fun applyValidatedPendingMutation(
    document: CanonicalFinanceDocument,
    mutation: CanonicalFinanceMutation,
): CanonicalFinanceDocument = mutation.apply(document).also {
    require(CanonicalDataIntegrity.validateDocument(it) == null) {
        "Μη έγκυρη εκκρεμής οικονομική αλλαγή."
    }
}

/** Strict authoring/save preparation: never write the valid prefix of a failed batch. */
internal fun applyValidatedPendingMutations(
    serverDocument: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
): CanonicalFinanceDocument = pending.fold(serverDocument) { document, intent ->
    applyValidatedPendingMutation(document, intent.asMutation())
}

/**
 * Stored receipts and recipes, not their transient projection, are durable.
 * Decode the complete queue even after a blocked prefix; unknown/malformed
 * serialized recipes and structurally invalid successful results still fail
 * closed. A known recipe whose preconditions no longer hold (including the
 * disabled shared-purchase/liability contract) must remain encrypted for review/undo,
 * rather than put the entire owner's valid server snapshot into recovery hold.
 */
internal fun requireReconstructablePendingQueue(
    serverDocument: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
) {
    val mutations = pending.map { it.asMutation() }
    var document = serverDocument
    for (mutation in mutations) {
        val next = try {
            mutation.apply(document)
        } catch (_: IllegalArgumentException) {
            return
        } catch (_: IllegalStateException) {
            return
        }
        require(CanonicalDataIntegrity.validateDocument(next) == null) {
            "Encrypted finance cache contains an invalid pending mutation result."
        }
        document = next
    }
}

/**
 * Presentation only: keep the valid causal prefix visible when an unresolved
 * mutation cannot be applied to a fresh server document. Never skip a failed
 * intent and apply its successors, and never use this projection as a save payload.
 */
internal data class PendingMutationProjection(
    val document: CanonicalFinanceDocument,
    val appliedCount: Int,
    val blockedIntentId: String? = null,
)

internal fun projectPendingMutationPrefix(
    serverDocument: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
): PendingMutationProjection {
    var document = serverDocument
    for ((index, intent) in pending.withIndex()) {
        document = runCatching { applyValidatedPendingMutation(document, intent.asMutation()) }.getOrElse {
            return PendingMutationProjection(document, index, intent.intentId)
        }
    }
    return PendingMutationProjection(document, pending.size)
}

private fun effectiveTransaction(document: CanonicalFinanceDocument, transactionId: String): JsonObject? {
    if (transactionId.isBlank()) return null

    document.state.array("events")
        .mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("id") == transactionId }
        ?.let { return it }

    document.state.array("customTransactions")
        .mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("id") == transactionId }
        ?.let { return it }

    val deleted = when (val raw = document.state["deleted"]) {
        is kotlinx.serialization.json.JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        is JsonObject -> raw.filterValues { (it as? JsonPrimitive)?.content == "true" }.keys
        else -> emptySet()
    }
    if (transactionId in deleted) return null

    val seed = document.seed.array("transactions")
        .mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("id") == transactionId }
        ?: return null
    return document.state.obj("overrides")[transactionId] as? JsonObject ?: seed
}

package app.myfinhub.android.core.data

import java.time.YearMonth
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Read-only, lossless projections over the shared MyFinHub FinanceData JSON contract. */
data class CanonicalAccount(
    val id: String,
    val name: String,
    val shortName: String?,
    val kind: String,
    val excludeFromAvailable: Boolean,
    val providerId: String? = null,
    val provider: String? = null,
    val bankAccountCategory: String? = null,
    val cashRole: String? = null,
    val cashType: String? = null,
    val showInQuickChoices: Boolean = true,
)

data class CanonicalLegacyTransaction(
    val id: String,
    val date: String,
    val type: String,
    val accountId: String?,
    val fromAccountId: String?,
    val toAccountId: String?,
    val amount: Double,
    val note: String,
    val category: String?,
    val subcategory: String? = null,
    val counterpartyId: String? = null,
    val recurringId: String? = null,
)

data class CanonicalLedgerLeg(val accountId: String, val amount: Double)

data class CanonicalSplitPart(
    val id: String,
    val label: String,
    val category: String,
    val subcategory: String?,
    val amount: Double,
    val kind: String? = null,
    val recurringId: String? = null,
)

data class CanonicalEvent(
    val id: String,
    val date: String,
    val kind: String,
    val amount: Double,
    val note: String,
    val category: String?,
    val subcategory: String? = null,
    val accountId: String?,
    val fromAccountId: String?,
    val toAccountId: String?,
    val cardId: String?,
    val loanId: String?,
    val legs: List<CanonicalLedgerLeg>,
    val parts: List<CanonicalSplitPart>,
    val savingAmount: Double,
    val receivableDelta: Double,
    val creditDelta: Double,
    /** Web treats missing/null savingAmount differently from an explicit numeric zero. */
    val savingAmountWasProvided: Boolean = false,
    val funding: List<CanonicalPurchaseFundingDraft> = emptyList(),
    val counterpartyId: String? = null,
    val loanAllocation: CanonicalLoanAllocation? = null,
)

data class CanonicalScheduledItem(
    val id: String,
    val dueDate: String,
    val kind: String,
    val amount: Double,
    val note: String,
    val category: String?,
    val accountId: String?,
    val fromAccountId: String?,
    val toAccountId: String?,
    val status: String,
    val createdAt: String = "",
    val updatedAt: String = "",
)

data class CanonicalCard(
    val id: String,
    val nickname: String,
    val kind: String,
    val network: String,
    val last4: String?,
    val creditLimit: Double?,
    val active: Boolean,
    val vaultRef: String?,
    val bankId: String = "",
    val designId: String? = null,
    val formFactor: String? = null,
    val holderName: String? = null,
    val statementClosingDay: Int? = null,
    val statementDueDay: Int? = null,
    val statementBoundaryRule: String? = null,
    val archivedAt: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

data class CanonicalDeletedCardReference(
    val id: String,
    val createdAt: String,
    val deletedAt: String,
    val kind: String = "credit",
)

data class CanonicalMonthlyFlow(
    val income: Double,
    val expense: Double,
    val saving: Double,
    val refunds: Double,
    // Web monthlyFlow computes net from the raw expense before visual zero-clamping.
    val net: Double = income - expense,
)

data class CanonicalBudget(
    val id: String?,
    val month: String,
    val amount: Double,
    val alertThreshold: Int?,
)

internal data class FlowImpact(
    val income: Double = 0.0,
    val expense: Double = 0.0,
    val saving: Double = 0.0,
    val refund: Double = 0.0,
)

/** Same account identity/override/custom merge as web allAccounts. */
fun CanonicalFinanceDocument.canonicalAccounts(): List<CanonicalAccount> {
    val settings = state.obj("settings")
    val overrides = settings.obj("accountOverrides")
    val names = settings.obj("accountNames")
    val excluded = settings.array("excludedFromAvailable")
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    val seeded = seed.array("accounts").mapNotNull { it as? JsonObject }
    val seededIds = seeded.mapNotNull { it.string("id") }.toSet()
    val custom = settings.array("customAccounts").mapNotNull { it as? JsonObject }
        .filter { it.string("id") !in seededIds }
    return (seeded + custom).mapNotNull { raw ->
        val id = raw.string("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        // Web allAccounts applies accountOverrides only to seeded accounts.
        // Custom accounts own their metadata directly; stale seed overrides must
        // not change their kind, display name or available-money eligibility.
        val merged = if (id in seededIds) JsonObject(raw + overrides.obj(id).filterKeys { it != "id" }) else raw
        CanonicalAccount(
            id = id,
            name = merged.string("name") ?: names.string(id) ?: id,
            shortName = merged.string("short"),
            kind = merged.string("kind").orEmpty(),
            excludeFromAvailable = merged.bool("excludeFromAvailable") == true || id in excluded,
            providerId = merged.string("providerId"),
            provider = merged.string("provider"),
            bankAccountCategory = merged.string("bankAccountCategory"),
            cashRole = merged.string("cashRole"),
            cashType = merged.string("cashType"),
            showInQuickChoices = merged.bool("showInQuickChoices") != false,
        )
    }
}

fun CanonicalAccount.isSavingsAccount(): Boolean =
    kind == "savings" || (kind == "bank" && bankAccountCategory == "savings")

fun CanonicalAccount.isSavingContributionSource(): Boolean =
    kind == "bank" && (bankAccountCategory == null ||
        bankAccountCategory == "current" || bankAccountCategory == "payroll")

/** Mirrors web effectiveLegacyTransactions: seed minus deleted, then overrides, then custom. */
fun CanonicalFinanceDocument.effectiveLegacyTransactions(): List<CanonicalLegacyTransaction> {
    val deleted = deletedTransactionIds()
    val overrides = state.obj("overrides")
    // Web effectiveLegacyTransactions filters/maps every seed row before sorting.
    // Collapsing these to a Map by ID discards historical duplicate source rows
    // and understates net monthly flow and categorized spending.
    val base = seed.array("transactions").mapNotNull { it as? JsonObject }
        .mapNotNull effective@{ raw ->
            val id = raw.string("id") ?: return@effective null
            if (id in deleted) return@effective null
            (overrides[id] as? JsonObject ?: raw).toLegacyTransaction()
        }
    val custom = state.array("customTransactions").mapNotNull { (it as? JsonObject)?.toLegacyTransaction() }
    return (base + custom).sortedBy(CanonicalLegacyTransaction::date)
}

/** A financial legacy edit must name exactly one effective historical row, never an event. */
internal fun CanonicalFinanceDocument.uniqueEditableLegacyTransaction(id: String): JsonObject? {
    if (id.isBlank() || state.array("events").filterIsInstance<JsonObject>().any { it.string("id") == id }) {
        return null
    }
    val overrides = state.obj("overrides")
    val base = if (id in deletedTransactionIds()) emptyList() else seed.array("transactions")
        .filterIsInstance<JsonObject>().filter { it.string("id") == id }
        .map { overrides[id] as? JsonObject ?: it }
    val custom = state.array("customTransactions").filterIsInstance<JsonObject>().filter { it.string("id") == id }
    return (base + custom).singleOrNull()?.takeIf { it.string("id") == id }
}

fun CanonicalFinanceDocument.canonicalEvents(): List<CanonicalEvent> =
    state.array("events").mapNotNull events@{ element ->
        val event = element as? JsonObject ?: return@events null
        CanonicalEvent(
            id = event.string("id") ?: return@events null,
            date = event.string("date").orEmpty(),
            kind = event.string("kind").orEmpty(),
            amount = event.number("amount") ?: 0.0,
            note = event.string("note").orEmpty(),
            counterpartyId = event.string("counterpartyId"),
            category = event.string("category"),
            subcategory = event.string("subcategory"),
            accountId = event.string("accountId"),
            fromAccountId = event.string("fromAccountId"),
            toAccountId = event.string("toAccountId"),
            cardId = event.string("cardId"),
            loanId = event.string("loanId"),
            loanAllocation = event.canonicalLoanAllocation(),
            legs = event.array("legs").mapNotNull legs@{ rawLeg ->
                val leg = rawLeg as? JsonObject ?: return@legs null
                CanonicalLedgerLeg(
                    accountId = leg.string("accountId") ?: return@legs null,
                    amount = leg.number("amount") ?: return@legs null,
                )
            },
            parts = event.array("parts").mapNotNull parts@{ rawPart -> rawPart.toSplitPart() },
            savingAmount = event.number("savingAmount") ?: 0.0,
            savingAmountWasProvided = event.number("savingAmount") != null,
            receivableDelta = event.number("receivableDelta") ?: 0.0,
            creditDelta = event.number("creditDelta") ?: 0.0,
            funding = if (event.string("kind") == "expense") event.array("funding").mapNotNull { raw ->
                val row = raw as? JsonObject ?: return@mapNotNull null
                val kind = row.string("kind")?.takeIf { it == "account" || it == "credit" } ?: return@mapNotNull null
                val id = row.string("sourceId")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val amount = row.number("amount")?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                CanonicalPurchaseFundingDraft(kind, id, amount)
            }.takeIf { it.size >= 2 && it.size == event.array("funding").size }.orEmpty() else emptyList(),
        )
    }

fun CanonicalFinanceDocument.canonicalScheduled(): List<CanonicalScheduledItem> =
    state.array("scheduled").mapNotNull scheduled@{ element ->
        val item = element as? JsonObject ?: return@scheduled null
        CanonicalScheduledItem(
            id = item.string("id") ?: return@scheduled null,
            dueDate = item.string("dueDate").orEmpty(),
            kind = item.string("kind").orEmpty(),
            amount = item.number("amount") ?: 0.0,
            note = item.string("note").orEmpty(),
            category = item.string("category"),
            accountId = item.string("accountId"),
            fromAccountId = item.string("fromAccountId"),
            toAccountId = item.string("toAccountId"),
            status = item.string("status").orEmpty(),
            createdAt = item.string("createdAt").orEmpty(),
            updatedAt = item.string("updatedAt").orEmpty(),
        )
    }

/** Web scheduled.ts: pending by dueDate/createdAt, closed history by latest update. */
fun CanonicalFinanceDocument.canonicalScheduledManagementOrder(): List<CanonicalScheduledItem> {
    val all = canonicalScheduled()
    val pending = all.filter { it.status == "pending" }
        .sortedWith(compareBy<CanonicalScheduledItem> { it.dueDate }.thenBy { it.createdAt })
    val history = all.filter { it.status != "pending" }
        .sortedWith(compareByDescending<CanonicalScheduledItem> { it.updatedAt }
            .thenBy { it.dueDate }.thenBy { it.createdAt })
    return pending + history
}

fun CanonicalFinanceDocument.canonicalCards(): List<CanonicalCard> =
    state.array("cards").mapNotNull cards@{ element ->
        val card = element as? JsonObject ?: return@cards null
        CanonicalCard(
            id = card.string("id") ?: return@cards null,
            nickname = card.string("nickname").orEmpty(),
            kind = card.string("kind").orEmpty(),
            network = card.string("network").orEmpty(),
            last4 = card.string("last4"),
            creditLimit = card.number("creditLimit"),
            // Web cards: only explicit false archives; missing or null is active.
            active = card.bool("active") != false,
            vaultRef = card.string("vaultRef"),
            bankId = card.string("bankId").orEmpty(),
            designId = card.string("designId"),
            formFactor = card.string("formFactor"),
            holderName = card.string("holderName"),
            statementClosingDay = card.number("statementClosingDay")?.takeIf { it.isFinite() && it % 1.0 == 0.0 }?.toInt(),
            statementDueDay = card.number("statementDueDay")?.takeIf { it.isFinite() && it % 1.0 == 0.0 }?.toInt(),
            statementBoundaryRule = card.string("statementBoundaryRule"),
            archivedAt = card.string("archivedAt"),
            createdAt = card.string("createdAt"),
            updatedAt = card.string("updatedAt"),
        )
    }

/** Preserve card identity tombstones: Web uses these to attribute pre-cardId legacy debt. */
fun CanonicalFinanceDocument.deletedCreditCardReferences(): List<CanonicalDeletedCardReference> =
    state.array("deletedCards").mapNotNull { it as? JsonObject }
        .filter { it.string("kind") == "credit" }
        .mapNotNull { raw ->
            val id = raw.string("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            CanonicalDeletedCardReference(
                id = id,
                createdAt = raw.string("createdAt").orEmpty(),
                deletedAt = raw.string("deletedAt").orEmpty(),
            )
        }
        .sortedWith(compareBy<CanonicalDeletedCardReference> { it.createdAt }.thenBy { it.id })

/** Physical legacy ledger legs, independent of review/classification overlays.
 * Web domain.ts uses JS truthiness: null/empty endpoints produce no legs, but
 * nonempty historic whitespace keys remain exact ledger identities.
 */
internal fun CanonicalLegacyTransaction.legacyCashLegs(): List<CanonicalLedgerLeg> = when (type) {
    "transfer" -> if (!fromAccountId.isNullOrEmpty() && !toAccountId.isNullOrEmpty()) {
        listOf(CanonicalLedgerLeg(fromAccountId, -amount), CanonicalLedgerLeg(toAccountId, amount))
    } else emptyList()
    "income", "expense", "adjustment" -> accountId?.takeIf(String::isNotEmpty)?.let {
        listOf(CanonicalLedgerLeg(it, if (type == "expense") -amount else amount))
    }.orEmpty()
    else -> emptyList()
}

/** Prepare ordered canonical inputs once for repeated as-of balance reads.
 * Scope the reader to the immutable document used by the caller; never share
 * it across revisions or persist it. Preserve the legacy delta ordering and
 * the first snapshot on equal dates, including historical malformed keys.
 */
internal fun CanonicalFinanceDocument.prepareAccountBalanceReader(): (String) -> Map<String, Double> {
    val snapshots = seed.array("snapshots").mapNotNull { it as? JsonObject }
        .map { it.string("date").orEmpty() to it }
    val seedTransactions = seed.array("transactions").mapNotNull { it as? JsonObject }
        .associateBy { it.string("id").orEmpty() }
        .filterKeys(String::isNotBlank)
    val datedLegs = mutableListOf<Pair<String, CanonicalLedgerLeg>>()

    fun appendLegacy(raw: JsonObject, sign: Double) {
        val tx = raw.toLegacyTransaction() ?: return
        for (leg in tx.legacyCashLegs()) {
            datedLegs.add(tx.date to CanonicalLedgerLeg(leg.accountId, sign * leg.amount))
        }
    }

    val deleted = deletedTransactionIds()
    deleted.forEach { id -> seedTransactions[id]?.let { appendLegacy(it, -1.0) } }
    state.obj("overrides").forEach { (id, value) ->
        // Deletion wins over a stale override; keep source accumulation order.
        if (id in deleted) return@forEach
        seedTransactions[id]?.let { appendLegacy(it, -1.0) }
        (value as? JsonObject)?.let { appendLegacy(it, 1.0) }
    }
    state.array("customTransactions").forEach { (it as? JsonObject)?.let { raw -> appendLegacy(raw, 1.0) } }
    canonicalEvents().forEach { event ->
        event.legs.forEach { leg -> datedLegs.add(event.date to leg) }
    }
    val fallbackBalances by lazy { canonicalAccounts().associate { it.id to 0.0 } }

    return { asOf ->
        val snapshot = snapshots.asSequence().filter { (date, _) -> date <= asOf }
            .maxByOrNull { (date, _) -> date }?.second
        val balances = snapshot?.obj("balances")?.mapValues { (_, value) ->
            (value as? JsonPrimitive)?.doubleOrNull ?: 0.0
        }?.toMutableMap() ?: fallbackBalances.toMutableMap()
        // Web baseSnapshot always resets the synthetic credit liability account.
        balances[CREDIT_ACCOUNT_ID] = 0.0
        for ((date, leg) in datedLegs) {
            if (date > asOf) continue
            balances[leg.accountId] = (balances[leg.accountId] ?: 0.0) + leg.amount
        }
        balances
    }
}

/** Mirrors web accountBalances: latest snapshot + mutable legacy deltas + event legs. */
fun CanonicalFinanceDocument.accountBalances(asOf: String): Map<String, Double> =
    prepareAccountBalanceReader()(asOf)

fun CanonicalFinanceDocument.availableMoney(asOf: String): Double {
    val balances = accountBalances(asOf)
    return canonicalAccounts().filter { it.kind != "credit" && !it.excludeFromAvailable }
        .sumOf { balances[it.id] ?: 0.0 }
}

fun CanonicalFinanceDocument.monthlyFlow(month: String, asOf: String? = null): CanonicalMonthlyFlow {
    val start = "$month-01"
    // Web limits only the current requested month; other months stay complete.
    val end = if (asOf != null && month == asOf.take(7)) asOf else YearMonth.parse(month).atEndOfMonth().toString()
    var aggregate = FlowImpact()
    effectiveLegacyTransactions().filter { it.date in start..end }.forEach { tx ->
        aggregate += legacyFlowImpact(tx)
    }
    canonicalEvents().filter { it.date in start..end }.forEach { event ->
        aggregate += eventFlowImpact(event)
    }
    return CanonicalMonthlyFlow(
        income = aggregate.income,
        expense = max(0.0, aggregate.expense),
        saving = aggregate.saving,
        refunds = aggregate.refund,
        net = aggregate.income - aggregate.expense,
    )
}

fun CanonicalFinanceDocument.categoryTotals(month: String, asOf: String? = null): Map<String, Double> =
    positiveExpenseTotals(expenseAllocationsForMonth(month, asOf)) { it.category }

fun CanonicalFinanceDocument.overallBudget(month: String): CanonicalBudget? {
    val specific = state.array("budgets").mapNotNull { it as? JsonObject }.firstOrNull {
        it.string("month") == month && it.string("scope") == "overall"
    }
    if (specific != null) {
        return CanonicalBudget(
            id = specific.string("id"),
            month = month,
            amount = specific.number("amount") ?: return null,
            alertThreshold = specific.number("alertThreshold")?.let { raw ->
                val percent = if (raw <= 1.0) raw * 100.0 else raw
                percent.roundToInt().coerceIn(50, 99)
            },
        )
    }
    val settingsAmount = state.obj("settings").number("monthlyBudget") ?: return null
    return CanonicalBudget(null, month, settingsAmount, null)
}

/** Sum of web-equivalent outstanding values across effective seed/custom loans. */
fun CanonicalFinanceDocument.loanOutstanding(asOf: String? = null): Double =
    canonicalLoanBalanceRows(asOf).sumOf { it.remaining }

/** Canonical net-worth receivables include unattributed deltas; as-of dates exclude future finance events. */
fun CanonicalFinanceDocument.receivableOutstanding(asOf: String? = null): Double {
    val legacy = seed.array("lending").mapNotNull { it as? JsonObject }
        .sumOf { canonicalLegacyLendingSnapshot(it, asOf).outstanding }
    val eventDelta = state.array("events").mapNotNull { it as? JsonObject }.filter {
        // Web domain.ts eventReceivables: undefined/null dates do not satisfy
        // event.date <= asOf. All-time projection still includes historic rows.
        asOf == null || it.string("date")?.let { date -> date <= asOf } == true
    }.sumOf { it.number("receivableDelta") ?: 0.0 }
    // Web domain.ts netWorth adds legacyOutstandingReceivables and dated
    // eventReceivables as signed sums. Over-repaid/imported legacy histories may
    // be negative; clamping here silently inflates the reported net position.
    return legacy + eventDelta
}

fun CanonicalFinanceDocument.cardOutstanding(cardId: String, asOf: String): Double = max(
    0.0,
    -canonicalEvents().filter { it.cardId == cardId && it.date <= asOf }.sumOf { it.creditDelta },
)

fun CanonicalFinanceDocument.settingsObject(): JsonObject = state.obj("settings")

/** Web #701: only a supported confirmed decision changes a legacy posting's kind.
 * An explicit Pay & Save category is historical classification, never note inference.
 * A confirmed category change does not carry an unrelated former subcategory. */
internal data class EffectiveLegacySemantics(
    val kind: String,
    val category: String,
    val subcategory: String?,
    val parts: List<CanonicalSplitPart>,
)

private val explicitPayAndSaveCategory = Regex("^pay\\s*(?:&\\s*)?save$", RegexOption.IGNORE_CASE)
private val supportedLegacyKinds = setOf(
    "saving_cash_offset", "withdrawal", "transfer", "card_payment", "reconciliation", "refund", "split",
)

internal fun CanonicalFinanceDocument.effectiveLegacySemantics(tx: CanonicalLegacyTransaction): EffectiveLegacySemantics {
    val decision = reviewDecision(tx.id)
    val confirmed = decision?.takeIf { it.string("status") == "confirmed" }
    val semantic = confirmed?.string("semanticKind")
    val kind = when {
        semantic in supportedLegacyKinds -> requireNotNull(semantic)
        decision == null && explicitPayAndSaveCategory.matches(tx.category.orEmpty().trim()) -> "saving_cash_offset"
        else -> tx.type
    }
    val reviewedCategory = confirmed?.string("category")?.takeIf(String::isNotEmpty)
    return EffectiveLegacySemantics(
        kind = kind,
        category = reviewedCategory ?: tx.category?.takeIf(String::isNotEmpty) ?: "Άλλο",
        subcategory = tx.subcategory.takeUnless { reviewedCategory != null && reviewedCategory != tx.category },
        parts = if (kind == "split") confirmed?.array("parts")?.mapNotNull { it.toSplitPart() }.orEmpty() else emptyList(),
    )
}

internal fun CanonicalFinanceDocument.legacyFlowImpact(tx: CanonicalLegacyTransaction): FlowImpact {
    val semantic = effectiveLegacySemantics(tx)
    return when (semantic.kind) {
        "saving_cash_offset" -> FlowImpact(saving = tx.amount)
        "refund" -> FlowImpact(expense = -tx.amount, refund = tx.amount)
        "split" -> semantic.parts.fold(FlowImpact()) { acc, part ->
            when (part.kind ?: "expense") {
                "income" -> acc + FlowImpact(income = part.amount)
                "refund" -> acc + FlowImpact(expense = -part.amount, refund = part.amount)
                "saving" -> acc + FlowImpact(saving = part.amount)
                "expense" -> acc + FlowImpact(expense = part.amount)
                else -> acc
            }
        }
        "income" -> FlowImpact(income = tx.amount)
        "expense" -> FlowImpact(expense = tx.amount)
        else -> FlowImpact()
    }
}

internal fun eventFlowImpact(event: CanonicalEvent): FlowImpact = when (event.kind) {
    "income" -> FlowImpact(income = event.amount)
    "expense", "card_purchase" -> FlowImpact(expense = event.amount)
    // Imported pre-contract rows without a valid allocation stay readable;
    // never turn their gross payment into invented actual spending.
    "loan_payment" -> FlowImpact(expense = event.loanAllocation?.spending ?: 0.0)
    "split" -> FlowImpact(expense = event.parts.sumOf { it.amount })
    "saving_cash_offset" -> FlowImpact(saving = if (event.savingAmountWasProvided) event.savingAmount else event.amount)
    "refund" -> FlowImpact(expense = -event.amount, refund = event.amount)
    else -> FlowImpact()
}

internal fun CanonicalFinanceDocument.reviewDecision(transactionId: String): JsonObject? =
    state.obj("reviewDecisions")[transactionId] as? JsonObject

internal fun CanonicalFinanceDocument.deletedTransactionIds(): Set<String> = when (val deleted = state["deleted"]) {
    is JsonArray -> deleted.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    is JsonObject -> deleted.filterValues { (it as? JsonPrimitive)?.booleanOrNull == true }.keys
    else -> emptySet()
}

private fun JsonElement.toSplitPart(): CanonicalSplitPart? {
    val part = this as? JsonObject ?: return null
    return CanonicalSplitPart(
        // Historical reviewed split parts may lack an id; Web still counts them.
        // Write-time canonical split validation remains strict.
        id = part.string("id").orEmpty(),
        label = part.string("label").orEmpty(),
        category = part.string("category") ?: "Άλλο",
        subcategory = part.string("subcategory"),
        amount = part.number("amount") ?: return null,
        kind = part.string("kind"),
        recurringId = part.string("recurringId"),
    )
}

private fun JsonObject.toLegacyTransaction(): CanonicalLegacyTransaction? = CanonicalLegacyTransaction(
    id = string("id") ?: return null,
    date = string("date").orEmpty(),
    type = string("type").orEmpty(),
    accountId = string("accountId"),
    fromAccountId = string("fromAccountId"),
    toAccountId = string("toAccountId"),
    amount = number("amount") ?: 0.0,
    note = string("note").orEmpty(),
    counterpartyId = string("counterpartyId"),
    category = string("category"),
    subcategory = string("subcategory"),
    recurringId = string("recurringId"),
)

private fun CanonicalEvent.isSelfLoanReturn(): Boolean =
    kind == "transfer" && Regex("^(?:ΕΠΙΣΤΡΟΦΗ|RETURN)(?:\\s|:|$)", RegexOption.IGNORE_CASE).containsMatchIn(note.trim())

internal operator fun FlowImpact.plus(other: FlowImpact): FlowImpact = FlowImpact(
    income = income + other.income,
    expense = expense + other.expense,
    saving = saving + other.saving,
    refund = refund + other.refund,
)

internal fun JsonObject.array(name: String): JsonArray = (this[name] as? JsonArray) ?: JsonArray(emptyList())
internal fun JsonObject.obj(name: String): JsonObject = (this[name] as? JsonObject) ?: JsonObject(emptyMap())
internal fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.bool(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.updated(name: String, value: JsonElement?): JsonObject = JsonObject(
    toMutableMap().apply { if (value == null) remove(name) else put(name, value) },
)

internal const val CREDIT_ACCOUNT_ID = "credit-card"

package app.myfinhub.android.feature.activity

import java.text.Collator
import app.myfinhub.android.core.data.CanonicalExpenseCorrection
import app.myfinhub.android.core.data.CanonicalEventCorrection
import app.myfinhub.android.core.data.CanonicalLinkedFeeGroup
import app.myfinhub.android.core.data.CanonicalLinkedFeeCorrection
import app.myfinhub.android.core.data.CanonicalPurchaseFundingDraft
import app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS
import app.myfinhub.android.core.data.webBudgetCategoryKey
import app.myfinhub.android.core.data.isUnsupportedCanonicalEventKind
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import kotlinx.serialization.json.JsonObject
import java.time.YearMonth
import java.util.Locale
import kotlin.math.roundToInt
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A canonical split event's original, read-only constituent; never infer parts from totals. */
data class ActivitySplitPart(
    val label: String,
    val category: String,
    val subcategory: String?,
    val amount: Double,
    /** Explicit component classification of a reviewed import; null for modern expense splits. */
    val reviewedKind: String? = null,
) {
    val reviewedKindLabel: String? get() = reviewedKind?.let {
        if (it == "saving") activityTypeLabel("saving_cash_offset") else activityTypeLabel(it)
    }
    // Web categoryPath uses JS truthiness: an empty category is "Άλλο",
    // but whitespace-only imported categories remain exact historic keys.
    val categoryPath: String get() = when {
        category.isEmpty() -> "Άλλο"
        subcategory.isNullOrEmpty() -> category
        else -> "$category › $subcategory"
    }
    val displayLabel: String get() = label.trim().ifBlank { categoryPath }
}

data class ActivityFundingSource(val label: String, val amount: Double)

data class ActivityItem(
    val id: String,
    val dateLabel: String,
    val kind: ActivityKind,
    val title: String,
    val subtitle: String,
    val amount: Double,
    val accountLabel: String,
    val category: String?,
    val pendingSync: Boolean = false,
    /** Canonical YYYY-MM-DD date used for deterministic grouping; never infer it back from dateLabel. */
    val rawDate: String = "",
    val subcategory: String? = null,
    val accountId: String? = null,
    val fromAccountId: String? = null,
    val toAccountId: String? = null,
    /** Signed expense amounts by exact canonical category; null only for legacy preview fixtures. */
    val categoryContributions: Map<String, Double>? = null,
    /** Raw canonical note, separate from any presentation fallback text. */
    val note: String = subtitle,
    val cardId: String? = null,
    val cardLabel: String? = null,
    /** Exact shared-schema kind. Keep this separate from the broad amount-tone grouping. */
    val canonicalKind: String = kind.defaultCanonicalKind(),
    /** Human-readable exact type used by filters and read-first detail. */
    val typeLabel: String = nativeActivityTypeLabel(canonicalKind),
    /** Operation-aware durable state, for example pending edit versus pending deletion. */
    val pendingLabel: String? = null,
    /** Web flowImpact signed values; null only in isolated UI preview fixtures. */
    val financeIncomeContribution: Double? = null,
    val financeExpenseContribution: Double? = null,
    /** Every real asset account named in event ledger legs; excludes synthetic credit-card debt. */
    val legAccountIds: Set<String> = emptySet(),
    /** Web TransactionsPage distinguishes historic imported rows from canonical events. */
    val isLegacyTransaction: Boolean = false,
    val counterpartyId: String? = null,
    /** Ephemeral ordinal in this canonical source list (never a persisted finance ID). */
    val canonicalSourceOrdinal: Int = -1,
    /** Whether this imported transaction is represented by a canonical override. */
    val isLegacyOverridden: Boolean = false,
    /** Canonical event split parts in server order, not analytics-only aggregates. */
    val splitParts: List<ActivitySplitPart> = emptyList(),
    val fundingSources: List<ActivityFundingSource> = emptyList(),
    /** Original independent expense; used for optimistic conflict checks, never persisted by the UI. */
    val expenseCorrectionSnapshot: JsonObject? = null,
    val linkedFeeGroup: CanonicalLinkedFeeGroup? = null,
    val linkedFeeInvalid: Boolean = false,
    val eventCorrectionSnapshot: JsonObject? = null,
    val linkedLoanPayment: Boolean = false,
    val scheduledCorrectionSnapshot: JsonObject? = null,
    val linkedPlanPayment: Boolean = false,
    val sharedPurchaseReadOnly: Boolean = false,
    val sharedPurchase: ActivitySharedPurchase? = null,
    val sharedAdvanceRootId: String? = null,
    val sharedPartyName: String? = null,
    val sharedPurchaseReview: JsonObject? = null,
    /** Explicit directory identity only; never inferred from note or amount. */
    val counterpartyName: String? = null,
    /** Read presentation only; raw legacy fields remain available to its editor. */
    val legacyDescriptionKind: String? = null,
    val legacyDescriptionCategory: String? = null,
    val legacyDescriptionSubcategory: String? = null,
    /** Only a uniquely verified active credit identity may open the card context. */
    val creditContextCardId: String? = null,
    val creditContextLabel: String? = null,
    /** Exact canonical recurring owner for a unique physical expense. */
    val recurringPaymentServiceId: String? = null,
    val recurringCycleProtected: Boolean = false,
    val recurringCycleReview: JsonObject? = null,
    val recurringCycleDueDate: String? = null,
    val recurringCycleSettled: Boolean? = null,
    /** Includes the synthetic credit ledger only when an actual physical leg exists.
     * Separate from legAccountIds, whose account-filter contract excludes it. */
    val hasCreditLedgerLeg: Boolean = false,
) {
    val isCanonicalCreditHistory: Boolean get() = !isLegacyTransaction &&
        canonicalSourceOrdinal >= 0 && canonicalKind in setOf("card_purchase", "card_payment")
    val isUnsupportedCanonicalEvent: Boolean get() = !isLegacyTransaction &&
        canonicalSourceOrdinal >= 0 && isUnsupportedCanonicalEventKind(canonicalKind)
    /** Effective read classification does not alter the raw type/category/amount used by edits. */
    val ledgerKind: String get() = legacyDescriptionKind ?: canonicalKind
    val ledgerCategory: String? get() = if (legacyDescriptionKind != null) legacyDescriptionCategory else category
    val ledgerSubcategory: String? get() = if (legacyDescriptionKind != null) legacyDescriptionSubcategory else subcategory
    val ledgerTypeLabel: String get() = when {
        ledgerKind == "adjustment" -> nativeActivityTypeLabel(ledgerKind)
        ledgerKind == canonicalKind -> typeLabel
        else -> nativeActivityTypeLabel(ledgerKind)
    }
    val ledgerBroadKind: ActivityKind get() = if (legacyDescriptionKind == null || ledgerKind == canonicalKind) kind else when (ledgerKind) {
        "income", "refund", "repayment" -> ActivityKind.INCOME
        "transfer", "withdrawal", "saving_cash_offset", "reconciliation", "lending_writeoff" -> ActivityKind.TRANSFER
        "card_payment" -> ActivityKind.CARD_PAYMENT
        else -> ActivityKind.EXPENSE
    }
    val hasReviewedClassification: Boolean get() = isLegacyTransaction && legacyDescriptionKind != null &&
        (ledgerKind != canonicalKind || ledgerCategory != (category?.takeIf(String::isNotEmpty) ?: "Άλλο") ||
            ledgerSubcategory != subcategory)

    // Bound to this immutable row, not its ID: copies after classification,
    // correction or refresh cannot reuse stale search text.
    private val ledgerSearchIndex by lazy { buildLedgerSearchIndex() }

    internal fun matchesLedgerSearch(needle: String, loweredQuery: String): Boolean {
        if (needle.isEmpty()) return true
        val index = ledgerSearchIndex
        val sourceMatch = index.identities.any { it.contains(loweredQuery) } ||
            index.web.contains(loweredQuery) ||
            (index.group.isNotEmpty() && index.group.contains(loweredQuery))
        // Preserve the deliberately broader, case-insensitive synthetic fixture search.
        return sourceMatch || (canonicalSourceOrdinal < 0 && (
            title.contains(needle, ignoreCase = true) ||
                subtitle.contains(needle, ignoreCase = true) ||
                typeLabel.contains(needle, ignoreCase = true) ||
                kind.label.contains(needle, ignoreCase = true) ||
                accountLabel.contains(needle, ignoreCase = true) ||
                dateLabel.contains(needle, ignoreCase = true) ||
                rawDate.contains(needle, ignoreCase = true)
        ))
    }
}

/** Only physical posting identities; never infer a ledger account from a card label.
 * For a multi-account row without a filter, the detail displays all legs rather
 * than presenting an arbitrary surviving balance as the transaction's balance. */
internal fun ActivityItem.runningBalanceAccountIds(): Set<String> = buildSet {
    if (isLegacyTransaction) {
        if (canonicalKind == "transfer") addAll(listOfNotNull(fromAccountId,toAccountId))
        else addAll(listOfNotNull(accountId))
    } else {
        addAll(legAccountIds)
        if (hasCreditLedgerLeg) add("credit-card")
    }
}.filter(String::isNotBlank).toSet()

internal fun ActivityItem.ledgerRowRunningBalance(
    balances: Map<String, Double>,
    selectedAccountId: String?,
): Pair<String, Double>? {
    if (pendingSync) return null
    val ids = runningBalanceAccountIds()
    val account = selectedAccountId?.takeIf { it in ids }
        ?: if (selectedAccountId == null) ids.singleOrNull() else null
    return account?.let { id -> balances[id]?.takeIf(Double::isFinite)?.let { id to it } }
}

/** Web noteParts: first nonblank line is the description; following lines are comments. */
data class ActivityNoteParts(val title: String, val comment: String)

internal fun ActivityItem.webNoteParts(): ActivityNoteParts {
    val lines = note.replace("\r\n", "\n").lines()
        .map { it.trim() }.filter(String::isNotBlank)
    return ActivityNoteParts(
        title = lines.firstOrNull() ?: "Χωρίς περιγραφή",
        comment = lines.drop(1).joinToString("\n"),
    )
}

/** Web TransactionsPage uses the first line of the persisted note as the row
 * identity. The canonical category and account must never displace that
 * description merely because a note has no second-line comment.
 * Standalone synthetic UI preview fixtures retain their existing title.
 */
internal fun ActivityItem.webLedgerDisplayTitle(): String {
    val noteTitle = webNoteParts().title
    return if (isLegacyTransaction || canonicalSourceOrdinal >= 0 ||
        webNoteParts().comment.isNotEmpty()) noteTitle else title
}

/** Common transactionNoteParts: explicit first line wins, even if it equals a kind label.
 * No generated fallback is ever written back into the raw note. */
internal fun ActivityItem.nativeLedgerDisplayTitle(): String {
    if (!isLegacyTransaction && canonicalSourceOrdinal < 0 && sharedPurchase == null) return webLedgerDisplayTitle()
    if (note.isNotBlank()) return webNoteParts().title
    sharedPurchase?.let { group ->
        return group.counterpartyLabel?.trim()?.takeIf(String::isNotBlank)
            ?: subcategory?.trim()?.takeIf(String::isNotBlank)
            ?: category?.trim()?.takeIf { it.isNotBlank() && it != "Άλλο" }
            ?: group.modeLabel
    }
    counterpartyName?.trim()?.takeIf(String::isNotBlank)?.let { return it }
    val semantic = ledgerKind
    val cat = ledgerCategory?.trim()
    val sub = ledgerSubcategory?.trim()
    if (semantic in setOf("expense", "income", "refund", "card_purchase")) {
        sub?.takeIf(String::isNotBlank)?.let { return it }
        cat?.takeIf { it.isNotBlank() && it != "Άλλο" && it != semantic }?.let { return it }
    }
    return nativeActivityTypeLabel(semantic)
}

/** Distinguish actual imported rows and their saved review overrides from events. */
internal fun ActivityItem.legacyHistoryLabel(): String? = when {
    !isLegacyTransaction -> null
    isLegacyOverridden -> "Ιστορικό · override"
    else -> "Ιστορικό"
}

data class ActivityCategoryOption(
    val name: String,
    val subcategories: List<String> = emptyList(),
)

data class ActivityAccountOption(
    val id: String,
    val label: String,
)

/** A legacy finance override may target only an unambiguous eligible account. */
internal fun selectableLegacyActivityAccounts(
    options: List<ActivityAccountOption>,
): List<ActivityAccountOption> {
    val idCounts = options.groupingBy(ActivityAccountOption::id).eachCount()
    return options.filter { it.id.isNotBlank() && it.id == it.id.trim() && idCounts[it.id] == 1 }
}

/**
 * Different canonical accounts may share the same name. A historical payer
 * editor must make each eligible account visually distinguishable before an
 * explicit owner selection, not present identical labels for different IDs.
 */
internal fun selectableLegacyActivityAccountChoices(
    options: List<ActivityAccountOption>,
): List<Pair<String, String>> {
    val eligible = selectableLegacyActivityAccounts(options)
    val normalizedLabels = eligible.groupingBy {
        it.label.trim().lowercase(Locale.forLanguageTag("el-GR"))
    }.eachCount()
    val suffixCounts = eligible.groupingBy { it.id.takeLast(8) }.eachCount()
    return eligible.map { option ->
        val label = option.label.trim().ifBlank { "Λογαριασμός" }
        val duplicateLabel = option.label.isBlank() ||
            normalizedLabels[option.label.trim().lowercase(Locale.forLanguageTag("el-GR"))] != 1
        val suffix = option.id.takeLast(8)
        val distinguishable = if (suffixCounts[suffix] == 1) suffix else option.id
        option.id to if (duplicateLabel) "$label · $distinguishable" else label
    }
}

data class ActivityTypeOption(
    val id: String,
    val label: String,
)

/** Web localeCompare('el') ordering for taxonomy and type selectors. */
internal fun greekActivityLabelOrder(): Comparator<String> {
    val collator = Collator.getInstance(Locale.forLanguageTag("el-GR"))
    return Comparator { left, right -> collator.compare(left, right) }
}

/**
 * Web TransactionsPage search index is exactly:
 * note + category + subcategory + raw kind + split part label/category/subcategory.
 * Do not index account names, visible dates, derived titles or display labels:
 * those are separate presentation fields and cause unexpected false matches.
 * Screenshots with hand-authored preview records have no canonical ordinal;
 * preserve their wider illustrative search behavior without leaking amounts.
 */
internal fun cleanLegacyActivityNote(note: String): String {
    // Web format.ts cleanNote; presentation only, never mutate canonical data.
    val marker = "Comment:\n"
    if (marker in note) {
        return note.substringAfter(marker).replace("\nReply:\n", "\n").trim()
    }
    return note.replace(
        Regex("""\[Threaded comment\][\s\S]*?Comment:\n""", RegexOption.IGNORE_CASE),
        "",
    ).trim()
}

private val greekLedgerSearchLocale = Locale.forLanguageTag("el-GR")

private data class LedgerSearchIndex(
    val web: String,
    val group: String,
    val identities: List<String>,
)

internal fun ActivityItem.matchesWebLedgerSearch(needle: String): Boolean =
    matchesLedgerSearch(needle, needle.lowercase(greekLedgerSearchLocale))

private fun ActivityItem.buildLedgerSearchIndex(): LedgerSearchIndex {
    // Web searches a single space-separated string without trimming.
    // Preserve phrase boundaries, accents and the exact separate provenance indexes.
    val webCategory = when {
        !isLegacyTransaction && ledgerKind == "split" -> "Διαχωρισμός"
        !ledgerCategory.isNullOrEmpty() -> ledgerCategory.orEmpty()
        isLegacyTransaction -> "Άλλο"
        else -> ledgerKind
    }
    val parts = splitParts.joinToString(" ") { part ->
        part.label + " " + part.category + " " + part.subcategory.orEmpty()
    }
    val webIndex = listOf(note, webCategory, ledgerSubcategory.orEmpty(), ledgerKind, parts).joinToString(" ")
    val groupIndex = listOfNotNull(sharedPurchase?.searchText(), sharedAdvanceRootId, sharedPartyName,
        counterpartyId.takeIf { sharedPurchase != null }).filter(String::isNotBlank).joinToString(" ")
    val identities = listOfNotNull(counterpartyName, creditContextLabel, creditContextCardId,
        ledgerTypeLabel.takeIf { hasReviewedClassification })
        .filter(String::isNotBlank).map { it.lowercase(greekLedgerSearchLocale) }
    return LedgerSearchIndex(
        webIndex.lowercase(greekLedgerSearchLocale),
        groupIndex.lowercase(greekLedgerSearchLocale),
        identities,
    )
}
/** Analytics aliases use the same normalized keys as the shared expense totals.
 * Historical ledger filters keep their existing exact display paths. */
private fun Map<String, Double>.selectedExpenseContribution(categories: Set<String>): Double {
    val keys = categories.map(::webBudgetCategoryKey).toSet()
    return entries.sumOf { (category, amount) ->
        if (webBudgetCategoryKey(category) in keys) amount else 0.0
    }
}

enum class ActivityKind(val label: String) {
    EXPENSE("Έξοδα"),
    INCOME("Έσοδα"),
    TRANSFER("Μεταφορές"),
    CARD_PAYMENT("Πληρωμές κάρτας"),
}

enum class ActivityFilter(val label: String) {
    ALL("Όλοι οι τύποι"),
    EXPENSE("Έξοδα"),
    INCOME("Έσοδα"),
    TRANSFER("Μεταφορές"),
}

enum class ActivityFilterField {
    TYPE,
    ACCOUNT,
    CATEGORY,
    DATE,
}

/**
 * A historic imported row has no safe detail destination without exactly one
 * nonblank canonical source ID in the full ledger. Preserve that row in totals.
 */
internal fun activityLedgerIdentityWarning(id: String, ambiguousIds: Set<String>): String? =
    when {
        id.isBlank() -> "Χωρίς αναγνωριστικό · η κίνηση δεν ανοίγει"
        id != id.trim() -> "Μη έγκυρο αναγνωριστικό · η κίνηση δεν ανοίγει"
        id in ambiguousIds -> "Διπλό αναγνωριστικό · απαιτεί έλεγχο"
        else -> null
    }

data class ActivitySection(val date: String, val items: List<ActivityItem>)

/** Web TransactionsPage full-month summary, independent of native history filters. */
data class ActivityMonthlyOverview(
    val month: String,
    val income: Double,
    val expense: Double,
    val net: Double,
    val transactionCount: Int,
    val previousIncome: Double,
    val previousExpense: Double,
    val previousNet: Double,
    val previousTransactionCount: Int,
)

/** Exact Web percentChange: previous month's absolute value is the denominator. */
internal fun activityMonthPercentChange(current: Double, previous: Double): Int? {
    if (!current.isFinite() || !previous.isFinite() || kotlin.math.abs(previous) <= 0.005) return null
    val change = ((current - previous) / kotlin.math.abs(previous)) * 100.0
    // NaN/Infinity must never become "0%" or an arbitrary Int overflow in a real report.
    return if (change.isFinite() && change >= Int.MIN_VALUE && change <= Int.MAX_VALUE) {
        change.roundToInt()
    } else null
}

data class ActivityUiState(
    val query: String = "",
    val filter: ActivityFilter = ActivityFilter.ALL,
    /** Read-only ledger sort; Web offers newest/oldest ordering independently of filters. */
    val sortOldestFirst: Boolean = false,
    val accountFilterId: String? = null,
    val selectedId: String? = null,
    val items: List<ActivityItem> = syntheticActivityItems(),
    val monthOverview: ActivityMonthlyOverview? = null,
    /** Persistent read-only Web calendar-month source, independent of the
     * user-edited dateStart/dateEnd filters within that source month.
     */
    val monthSourceSelected: Boolean = false,
    /** Web's user-selected reporting month persists independently of current
     * calendar date and finance refresh, even outside native month-only mode.
     */
    val overviewMonthManuallySelected: Boolean = false,
    val expenseCategories: List<ActivityCategoryOption> = emptyList(),
    val incomeCategories: List<ActivityCategoryOption> = emptyList(),
    val accountOptions: List<ActivityAccountOption> = emptyList(),
    /** Exact category scope chosen from the main ledger filter sheet. */
    val ledgerCategoryFilter: String? = null,
    /** Inclusive canonical YYYY-MM-DD ledger range. */
    val ledgerDateFrom: String? = null,
    val ledgerDateTo: String? = null,
    /** Exact canonical type selected from the S3 filter sheet. */
    val typeFilterId: String? = null,
    /** Isolated analytics drill-down scope. Never reuse this for the main ledger filters. */
    val categoryFilter: String? = null,
    /** Exact canonical category identities represented by an analytics row such as "Λοιπά". */
    val categoryFilterIds: Set<String>? = null,
    val dateFrom: String? = null,
    val dateTo: String? = null,
    val eventPaymentSourceIds: Map<String, Set<String>> = emptyMap(),
) {
    val isAnalyticsScope: Boolean = categoryFilter != null || !categoryFilterIds.isNullOrEmpty()

    /** Fail closed when a historic import collides with any other transaction ID. */
    private val itemsByUniqueId: Map<String, ActivityItem?> by lazy {
        buildMap {
            for (item in items) {
                put(item.id, if (containsKey(item.id)) null else item)
            }
        }
    }

    val ambiguousIds: Set<String> by lazy {
        itemsByUniqueId.filterValues { it == null }.keys
    }

    /** The same exact target check is required at the navigation and durable mutation boundaries. */
    fun isUniqueMutationTarget(id: String): Boolean = uniqueItem(id) != null

    fun uniqueItem(id: String?): ActivityItem? =
        id?.takeIf { it.isNotBlank() && it == it.trim() }?.let(itemsByUniqueId::get)

    /** A pre-existing read route to a now-collapsed own member resolves to its
     * verified root. Never use this alias resolution for any mutation. */
    fun readItem(id: String?): ActivityItem? = id?.takeIf { it.isNotBlank() && it == it.trim() }?.let { selected ->
        items.singleOrNull { it.id == selected || selected in it.sharedPurchase?.memberIds.orEmpty() }
    }

    /** Every native edit/delete/counterparty callback must recheck the current source.
     * Compose buttons can outlive a changing pending-sync/duplicate/deleted row.
     */
    fun canMutateCurrentActivity(id: String, mutationBlocked: Boolean): Boolean =
        !mutationBlocked && uniqueItem(id)?.let { !it.pendingSync && !it.linkedFeeInvalid && !it.sharedPurchaseReadOnly && !it.recurringCycleProtected && !it.isCanonicalCreditHistory && !it.isUnsupportedCanonicalEvent } == true

    /**
     * Historical pre-#701 Web ledger comparator for existing regression vectors.
     * The current all-source native ledger below, like accepted #701, includes credit events.
     */
    val webLedgerItems: List<ActivityItem> by lazy {
        items.filter { item ->
            item.isLegacyTransaction || item.canonicalSourceOrdinal < 0 ||
                item.canonicalKind !in setOf("card_purchase", "card_payment")
        }
    }

    /** Native-only all-source ledger. Card purchases and repayments appear once,
     * without changing their canonical cash/credit legs or operating flow.
     */
    val mobileLedgerItems: List<ActivityItem> = items
    /** An explicit month source must survive partial/cleared date-range filters
     * and network reprojections. Inferring mode from exact date boundaries
     * silently leaked other months as soon as a date filter was edited.
     */
    val showingOverviewMonth: Boolean = !isAnalyticsScope && monthSourceSelected &&
        monthOverview?.month?.let {
            runCatching { YearMonth.parse(it) }.getOrNull()
        } != null

    val scopeSourceItems: List<ActivityItem> = when {
        isAnalyticsScope -> items
        showingOverviewMonth -> {
            val month = monthOverview!!.month
            mobileLedgerItems.filter { it.rawDate.startsWith("$month-") }
        }
        else -> mobileLedgerItems
    }

    /** Web month selector catalogs are based on its original month source,
     * never the current account/category/query/date filtered visible rows.
     */
    private val sourceRowsForFilterChoices: List<ActivityItem> =
        if (showingOverviewMonth) scopeSourceItems else mobileLedgerItems

    // Web TransactionsPage: available taxonomy paths plus historic *display*
    // labels. The main ledger is different from category analytics contribution
    // drill-downs: a split belongs under "Επιμέρους κατηγορίες" in the ledger.
    val availableCategories: List<String> by lazy {
        buildList {
        (expenseCategories + incomeCategories).forEach { option ->
            add(option.name)
            option.subcategories.forEach { subcategory ->
                add("${option.name} › $subcategory")
            }
        }
        sourceRowsForFilterChoices.forEach { item -> addAll(item.ledgerCategoryPaths()) }
        }.distinct().sortedWith(greekActivityLabelOrder())
    }

    val typeOptions: List<ActivityTypeOption> by lazy {
        val greekLabelOrder = greekActivityLabelOrder()
        buildList {
        sourceRowsForFilterChoices.forEach { item ->
            add(ActivityTypeOption(item.ledgerKind, activityFilterTypeLabel(item.ledgerKind, item.ledgerTypeLabel)))
            if ((item.sharedPurchase?.personalCents ?: 0L) > 0L) add(ActivityTypeOption("expense", activityTypeLabel("expense")))
        }
        typeFilterId?.takeIf(String::isNotBlank)?.let { selected ->
            if (selected !in setOf("card_purchase", "card_payment") &&
                none { it.id == selected }
            ) add(ActivityTypeOption(selected, activityFilterTypeLabel(selected)))
        }
    }.filter { it.id.isNotBlank() }
        .distinctBy(ActivityTypeOption::id)
        .sortedWith { left, right -> greekLabelOrder.compare(left.label, right.label) }
    }

    /** Web TransactionsPage uses the first/last day of the selected month as
     * its DEFAULT date controls, not as an active extra filter. Date clearing
     * and source-month switching must never show a phantom filter chip.
     */
    val hasActiveDateFilter: Boolean = if (showingOverviewMonth) {
        val month = YearMonth.parse(requireNotNull(monthOverview).month)
        ledgerDateFrom != month.atDay(1).toString() ||
            ledgerDateTo != month.atEndOfMonth().toString()
    } else ledgerDateFrom != null || ledgerDateTo != null

    val activeFilterCount: Int = if (isAnalyticsScope) 0 else listOf(
        typeFilterId != null || filter != ActivityFilter.ALL,
        accountFilterId != null,
        ledgerCategoryFilter != null,
        hasActiveDateFilter,
    ).count { it }

    // Web search preserves whitespace-only queries; empty and blank are not equivalent.
    // Even a zero-result exact search must offer filter recovery.
    val hasActiveListScope: Boolean = !isAnalyticsScope && (query.isNotEmpty() || activeFilterCount > 0)

    // Activity can contain hundreds of canonical events. Compute immutable projections once per
    // state instance instead of re-filtering every time Compose reads them.
    val visibleItems: List<ActivityItem> = run {
        // Preserve verbatim Web query.toLocaleLowerCase('el-GR') semantics.
        val needle = query
        val loweredQuery = needle.lowercase(greekLedgerSearchLocale)
        val selectedAnalyticsCategories = categoryFilterIds.orEmpty()
        val effectiveDateFrom = if (isAnalyticsScope) dateFrom else ledgerDateFrom
        val effectiveDateTo = if (isAnalyticsScope) dateTo else ledgerDateTo
        // The unfiltered view already has the correct source and canonical order.
        // In particular, clearing a search need not allocate another full ledger.
        val unfiltered = !isAnalyticsScope && needle.isEmpty() &&
            typeFilterId == null && filter == ActivityFilter.ALL &&
            accountFilterId == null && ledgerCategoryFilter == null &&
            effectiveDateFrom == null && effectiveDateTo == null
        val matching = if (unfiltered) scopeSourceItems else scopeSourceItems.filter { item ->
            val personalExpense = (item.sharedPurchase?.personalCents ?: 0L) > 0L
            val matchesFilter = typeFilterId?.let { item.ledgerKind == it || (it == "expense" && personalExpense) } ?: when (filter) {
                ActivityFilter.ALL -> true
                ActivityFilter.EXPENSE -> if (item.sharedPurchase != null) personalExpense else item.ledgerBroadKind == ActivityKind.EXPENSE
                ActivityFilter.INCOME -> item.ledgerBroadKind == ActivityKind.INCOME
                ActivityFilter.TRANSFER -> item.ledgerBroadKind == ActivityKind.TRANSFER
            }
            if (!matchesFilter) return@filter false
            // Web TransactionsPage: an imported row filters on its persisted
            // account endpoints; a canonical event filters EXCLUSIVELY on
            // non-credit ledger legs. Endpoint hints can be stale after review,
            // so they must not invent account attribution for real events.
            // Unbacked screenshot fixtures retain their illustrative routes.
            val matchesAccount = when {
                accountFilterId == null -> true
                item.isLegacyTransaction ->
                    // Web: [accountId, fromAccountId, toAccountId].filter(Boolean).
                    // Falsy empty legacy endpoints and unrelated event-leg hints
                    // are not account identities; whitespace remains truthy.
                    sequenceOf(item.accountId, item.fromAccountId, item.toAccountId)
                        .filterNotNull()
                        .any { it.isNotEmpty() && it == accountFilterId }
                item.canonicalSourceOrdinal < 0 ->
                    // Unbacked illustrative screenshot fixtures retain their routes.
                    item.accountId == accountFilterId ||
                        item.fromAccountId == accountFilterId ||
                        item.toAccountId == accountFilterId ||
                        item.legAccountIds.contains(accountFilterId)
                else -> item.legAccountIds.contains(accountFilterId)
            }
            if (!matchesAccount) return@filter false
            val matchesDate = (effectiveDateFrom == null && effectiveDateTo == null) ||
                (item.rawDate.length >= 10 &&
                    (effectiveDateFrom == null || item.rawDate.take(10) >= effectiveDateFrom) &&
                    (effectiveDateTo == null || item.rawDate.take(10) <= effectiveDateTo))
            if (!matchesDate) return@filter false
            if (!item.matchesLedgerSearch(needle, loweredQuery)) return@filter false
            val matchesCategory = when {
                !isAnalyticsScope -> ledgerCategoryFilter == null ||
                    ledgerCategoryFilter in item.ledgerCategoryPaths()
                // Normalized analytics category IDs always use *signed* financial
                // contributions, never the presentation path from the ledger.
                selectedAnalyticsCategories.isEmpty() -> false
                item.categoryContributions != null ->
                    kotlin.math.abs(item.categoryContributions.selectedExpenseContribution(selectedAnalyticsCategories)) > 0.005
                // Only legacy synthetic preview rows without canonical contribution
                // metadata may use their original category for this read-only view.
                else -> (item.category?.takeIf(String::isNotBlank) ?: "Άλλο") in
                    selectedAnalyticsCategories
            }
            matchesCategory
        }
        // Current Web sorting uses (date, id), ascending or descending. Keep the
        // canonical newest-first ledger unchanged by default and never reorder
        // category analytics drill-downs merely because the ledger was toggled.
        if (sortOldestFirst && !isAnalyticsScope) {
            // Web ascending ledger sort also uses id.localeCompare, rather
            // than raw Unicode ordering, and keeps equal-ID rows stable.
            val greekLabelOrder = greekActivityLabelOrder()
            matching.sortedWith(
                compareBy<ActivityItem> { it.rawDate.take(10).ifBlank { "9999-12-31" } }
                    .thenComparator { left, right -> greekLabelOrder.compare(left.id, right.id) },
            )
        } else {
            matching
        }
    }

    /**
     * Read-only summary for the current search/filter projection. Transfers are intentionally
     * excluded from income/expense/net so the UI never double-counts internal money movement.
     */
    // Follow Web flowImpactEvent/flowImpactLegacy. Refunds reduce expenses (and can
    // make a narrowly filtered expense total negative); card repayments/transfers
    // are not spending. Real canonical rows carry explicit signed contributions,
    // while the kind-aware fallback also keeps isolated UI fixtures faithful.
    private data class VisibleFlowSummary(
        val income: Double,
        val expense: Double,
        val hasInvalidAmounts: Boolean,
    )

    // The full-history view does not render filtered totals. If a consumer
    // needs them, calculate both ordered sums and the validity flag once.
    private val visibleFlowSummary: VisibleFlowSummary by lazy {
        var income = 0.0
        var expense = 0.0
        var invalid = false
        for (item in visibleItems) {
            income += item.financeIncomeContribution ?: if (item.canonicalKind == "income")
                item.amount.coerceAtLeast(0.0) else 0.0
            expense += item.financeExpenseContribution ?: when (item.canonicalKind) {
                "expense", "card_purchase", "split" -> kotlin.math.abs(item.amount)
                "refund" -> -kotlin.math.abs(item.amount)
                else -> 0.0
            }
            if (!item.amount.isFinite() ||
                (item.financeIncomeContribution != null && !item.financeIncomeContribution.isFinite()) ||
                (item.financeExpenseContribution != null && !item.financeExpenseContribution.isFinite())
            ) invalid = true
        }
        VisibleFlowSummary(income, expense,
            invalid || !income.isFinite() || !expense.isFinite() || !(income - expense).isFinite())
    }

    val visibleIncome: Double get() = visibleFlowSummary.income
    val visibleExpense: Double get() = visibleFlowSummary.expense
    val visibleNet: Double get() = visibleIncome - visibleExpense

    /** A malformed or overflowing total must never be shown as trustworthy. */
    val hasInvalidVisibleAmounts: Boolean get() = visibleFlowSummary.hasInvalidAmounts

    val visiblePendingCount: Int by lazy { visibleItems.count(ActivityItem::pendingSync) }

    /**
     * Keep the original canonical newest-first row order and *contiguous* day
     * boundaries (even for malformed out-of-order history). Build each day's
     * mutable list once, rather than copying an ever-growing immutable list per
     * transaction, which was quadratic for long real-bank activity days.
     */
    val visibleSections: List<ActivitySection> = buildList {
        var currentDate: String? = null
        var currentItems = mutableListOf<ActivityItem>()
        for (item in visibleItems) {
            val key = item.rawDate.take(10).ifBlank { item.dateLabel }
            if (currentDate != null && currentDate != key) {
                add(ActivitySection(currentDate, currentItems.toList()))
                currentItems = mutableListOf()
            }
            currentDate = key
            currentItems.add(item)
        }
        if (currentDate != null) add(ActivitySection(currentDate, currentItems.toList()))
    }

    val selectedItem: ActivityItem? by lazy { uniqueItem(selectedId) }

    fun categoryOptionsFor(item: ActivityItem): List<ActivityCategoryOption> = when {
        item.isLegacyTransaction && item.canonicalKind == "income" -> incomeCategories
        item.isLegacyTransaction -> expenseCategories
        else -> when (item.canonicalKind) {
        "income" -> incomeCategories
        "expense", "refund", "lending", "repayment", "card_purchase" -> expenseCategories
        else -> emptyList()
        }
    }

    /** Isolated read view: opening analysis never replaces the user's global ledger filters. */
    fun forCategory(category: String, start: String, end: String): ActivityUiState =
        forCategories(listOf(category), category, start, end)

    fun forCategories(categories: List<String>, label: String, start: String, end: String): ActivityUiState {
        // Reject empty selections. The shared allocation key normalizes aliases
        // while the requested display labels remain available for the filter.
        val exact = categories.filter(String::isNotEmpty).toSet()
        return copy(
            query = "",
            filter = ActivityFilter.ALL,
            sortOldestFirst = false,
            accountFilterId = null,
            selectedId = null,
            ledgerCategoryFilter = null,
            ledgerDateFrom = null,
            ledgerDateTo = null,
            typeFilterId = null,
            monthSourceSelected = false,
            categoryFilter = label,
            categoryFilterIds = exact,
            dateFrom = start,
            dateTo = end,
            items = items.map { item ->
                val contributions = item.categoryContributions
                if (contributions.isNullOrEmpty()) {
                    item
                } else {
                    val contribution = contributions.selectedExpenseContribution(exact)
                    if (kotlin.math.abs(contribution) <= 0.005) item else item.copy(
                        amount = if (item.sharedPurchase != null) item.amount else -contribution,
                        financeIncomeContribution = 0.0,
                        financeExpenseContribution = contribution,
                    )
                }
            },
        )
    }
}

/** Set the user-requested Web reporting month without touching finance state.
 * The ViewModel derives the full-month snapshot only from canonical FinanceData.
 */
fun ActivityUiState.selectOverviewMonth(overview: ActivityMonthlyOverview): ActivityUiState {
    if (isAnalyticsScope) return this
    val month = runCatching { YearMonth.parse(overview.month) }.getOrNull() ?: return this
    return copy(
        monthOverview = overview,
        overviewMonthManuallySelected = true,
        monthSourceSelected = true,
        ledgerDateFrom = month.atDay(1).toString(),
        ledgerDateTo = month.atEndOfMonth().toString(),
        selectedId = null,
    )
}

/** Only imported legacy history can change type, amount and account endpoints. */
data class ActivityLegacyEdit(
    val type: String,
    val amount: Double,
    val accountId: String? = null,
    val fromAccountId: String? = null,
    val toAccountId: String? = null,
)

/** The corrected total is the exact sum of the explicitly selected payment rows. */
internal fun activityExpenseFundingDraft(
    keys: List<String>, amounts: List<String>, available: Set<String>,
): List<CanonicalPurchaseFundingDraft>? {
    if (keys.size !in 1..12 || keys.size != amounts.size ||
        keys.distinct().size != keys.size || !available.containsAll(keys) ||
        keys.any { (it.substringBefore(':') !in setOf("account", "credit")) ||
            it.substringAfter(':', "").isBlank() } ||
        keys.none { it.startsWith("account:") } || keys.count { it.startsWith("credit:") } > 1
    ) return null
    var total = 0L
    return keys.zip(amounts).map { (key, text) ->
        val cents = text.toCurrencyCentsOrNull()?.takeIf { it in 1..MAX_SAFE_CANONICAL_CENTS }
            ?: return null
        if (total > MAX_SAFE_CANONICAL_CENTS - cents) return null
        total += cents
        CanonicalPurchaseFundingDraft(key.substringBefore(':'), key.substringAfter(':'), cents / 100.0)
    }
}

sealed interface ActivityAction {
    data class QueryChanged(val value: String) : ActivityAction
    data object ToggleSortDirection : ActivityAction
    /** One-tap Web calendar-month source drill-down from the native summary. */
    data object ShowOverviewMonth : ActivityAction
    /** Change Web reporting month by one calendar month; no write or sync. */
    data class NavigateOverviewMonth(val delta: Int) : ActivityAction
    data class FilterChanged(val value: ActivityFilter) : ActivityAction
    data class AccountFilterChanged(val accountId: String?) : ActivityAction
    data class ApplyFilters(
        val type: ActivityFilter,
        val accountId: String?,
        val category: String?,
        val dateFrom: String?,
        val dateTo: String?,
        val typeId: String? = null,
        /** A new contextual history route, unlike applying filters within the current ledger. */
        val resetSearchAndMonth: Boolean = false,
    ) : ActivityAction
    data object ClearFilters : ActivityAction
    /** Web resetFilters: clears query and every ledger filter in one state transition. */
    data object ClearSearchAndFilters : ActivityAction
    data class RemoveFilter(val field: ActivityFilterField) : ActivityAction
    data class Select(val id: String?) : ActivityAction
    data class SaveEdit(
        val id: String,
        val note: String,
        val category: String,
        val date: String? = null,
        val subcategory: String? = null,
        val legacy: ActivityLegacyEdit? = null,
        val expenseCorrection: CanonicalExpenseCorrection? = null,
        val expectedLinkedFee: CanonicalLinkedFeeGroup? = null,
        val eventCorrection: CanonicalEventCorrection? = null,
        val linkedFeeCorrection: CanonicalLinkedFeeCorrection? = null,
    ) : ActivityAction
    data class Delete(val id: String, val expectedLinkedFee: CanonicalLinkedFeeGroup? = null) : ActivityAction
    data class ManageSharedPurchase(val targetId: String, val expectedReview: JsonObject,
        val operation: SharedPurchaseActivityOperation) : ActivityAction
    data class ManageRecurringCycle(val targetId: String, val expectedReview: JsonObject,
        val correction: RecurringCycleActivityFields?) : ActivityAction
}

fun reduceActivity(state: ActivityUiState, action: ActivityAction): ActivityUiState = when (action) {
    is ActivityAction.QueryChanged -> state.copy(query = action.value)
    ActivityAction.ToggleSortDirection -> if (state.isAnalyticsScope) state
        else state.copy(sortOldestFirst = !state.sortOldestFirst)
    is ActivityAction.NavigateOverviewMonth -> state // FinanceData-backed ViewModel only.
    ActivityAction.ShowOverviewMonth -> {
        if (state.isAnalyticsScope) state else {
            val month = state.monthOverview?.month?.let {
                runCatching { YearMonth.parse(it) }.getOrNull()
            }
            if (month == null) state else state.copy(
                query = "",
                filter = ActivityFilter.ALL,
                typeFilterId = null,
                accountFilterId = null,
                ledgerCategoryFilter = null,
                ledgerDateFrom = month.atDay(1).toString(),
                ledgerDateTo = month.atEndOfMonth().toString(),
                monthSourceSelected = true,
                selectedId = null,
            )
        }
    }
    is ActivityAction.FilterChanged -> state.copy(filter = action.value, typeFilterId = null)
    is ActivityAction.AccountFilterChanged -> state.copy(accountFilterId = action.accountId)
    is ActivityAction.ApplyFilters -> state.copy(
        query = if (action.resetSearchAndMonth) "" else state.query,
        monthSourceSelected = if (action.resetSearchAndMonth) false else state.monthSourceSelected,
        selectedId = if (action.resetSearchAndMonth) null else state.selectedId,
        filter = if (action.typeId.isNullOrBlank()) action.type else ActivityFilter.ALL,
        typeFilterId = action.typeId?.trim()?.takeIf(String::isNotBlank),
        accountFilterId = action.accountId,
        // Exact source category identity from the Web selector. Nonempty
        // whitespace labels must remain filterable and must not be trimmed.
        ledgerCategoryFilter = action.category?.takeIf(String::isNotEmpty),
        ledgerDateFrom = action.dateFrom?.trim()?.takeIf(String::isNotBlank),
        ledgerDateTo = action.dateTo?.trim()?.takeIf(String::isNotBlank),
    )
    ActivityAction.ClearFilters -> {
        // Web TransactionsPage resetFilters clears query, account/category/type
        // and restores selected month's date bounds, but never exits its source.
        // Only the separate "Όλο το ιστορικό" action exits month mode.
        val month = if (state.showingOverviewMonth) {
            state.monthOverview?.month?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        } else null
        state.copy(
            query = "",
            filter = ActivityFilter.ALL,
            typeFilterId = null,
            accountFilterId = null,
            ledgerCategoryFilter = null,
            ledgerDateFrom = month?.atDay(1)?.toString(),
            ledgerDateTo = month?.atEndOfMonth()?.toString(),
        )
    }
    ActivityAction.ClearSearchAndFilters -> state.copy(
        query = "",
        monthSourceSelected = false,
        filter = ActivityFilter.ALL,
        typeFilterId = null,
        accountFilterId = null,
        ledgerCategoryFilter = null,
        ledgerDateFrom = null,
        ledgerDateTo = null,
    )
    is ActivityAction.RemoveFilter -> when (action.field) {
        ActivityFilterField.TYPE -> state.copy(filter = ActivityFilter.ALL, typeFilterId = null)
        ActivityFilterField.ACCOUNT -> state.copy(accountFilterId = null)
        ActivityFilterField.CATEGORY -> state.copy(ledgerCategoryFilter = null)
        ActivityFilterField.DATE -> {
            val month = if (state.showingOverviewMonth) {
                state.monthOverview?.month?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
            } else null
            state.copy(
                ledgerDateFrom = month?.atDay(1)?.toString(),
                ledgerDateTo = month?.atEndOfMonth()?.toString(),
            )
        }
    }
    is ActivityAction.Select -> state.copy(
        selectedId = action.id?.takeIf(state::isUniqueMutationTarget),
    )
    is ActivityAction.ManageSharedPurchase, is ActivityAction.ManageRecurringCycle -> state // durable ViewModel only
    is ActivityAction.SaveEdit -> if (!state.isUniqueMutationTarget(action.id) ||
        state.uniqueItem(action.id)?.let { it.sharedPurchaseReadOnly || it.recurringCycleProtected || it.isCanonicalCreditHistory || it.isUnsupportedCanonicalEvent } == true) state else state.copy(
        items = state.items.map { item ->
            if (item.id == action.id) {
                item.copy(
                    rawDate = action.date ?: item.rawDate,
                    dateLabel = action.date ?: item.dateLabel,
                    subtitle = action.note,
                    note = action.note,
                    category = action.category.takeIf(String::isNotBlank),
                    subcategory = if (action.subcategory != null) {
                        action.subcategory.takeIf(String::isNotBlank)
                    } else {
                        item.subcategory
                    },
                )
            } else {
                item
            }
        },
    )
    is ActivityAction.Delete -> if (!state.isUniqueMutationTarget(action.id) ||
        state.uniqueItem(action.id)?.let { it.sharedPurchaseReadOnly || it.recurringCycleProtected || it.isCanonicalCreditHistory || it.isUnsupportedCanonicalEvent } == true) state else state.copy(
        selectedId = state.selectedId.takeUnless { it == action.id },
        items = state.items.filterNot { it.id == action.id },
    )
}

fun ActivityItem.supportsCategoryEdit(): Boolean = canonicalKind in setOf(
    "income",
    "expense",
    "refund",
    "lending",
    "repayment",
    "card_purchase",
)

/** Exact Web TransactionsPage categoryLabel/categoryPath for main-ledger filters. */
/** A transfer route exists only for actual transfers, not withdrawals or corrections. */
internal fun ActivityItem.isInternalTransfer(): Boolean = canonicalKind == "transfer"

internal fun ActivityItem.ledgerCategoryPaths(): Set<String> = buildSet {
    add(webLedgerCategoryLabel())
    if (sharedPurchase != null && splitParts.isNotEmpty()) add("Επιμέρους κατηγορίες")
    if (ledgerKind == "split" || sharedPurchase != null) splitParts.forEach { part ->
        if (part.category.isNotBlank()) {
            add(part.category)
            part.subcategory?.takeIf(String::isNotBlank)?.let { add("${part.category} › $it") }
        }
    }
    if (sharedPurchase != null) category?.takeIf(String::isNotBlank)?.let(::add)
}

internal fun ActivityItem.webLedgerCategoryLabel(): String {
    if (ledgerKind == "split") return "Επιμέρους κατηγορίες"
    // Web row.category || fallback considers whitespace-only strings present.
    val selectedCategory = ledgerCategory?.takeIf(String::isNotEmpty)
        ?: if (isLegacyTransaction) "Άλλο" else ledgerKind
    if (selectedCategory == ledgerKind) return when (ledgerKind) {
        "refund" -> "Επιστροφή χρημάτων"
        "lending" -> "Δανεικά προς άλλον"
        "repayment" -> "Επιστροφή δανεικών"
        "lending_writeoff" -> "Διαγραφή απαίτησης"
        "card_purchase" -> "Αγορά με πιστωτική"
        "card_payment" -> "Εξόφληση πιστωτικής"
        "reconciliation" -> "Διόρθωση υπολοίπου"
        "split" -> "Σύνθετη κίνηση"
        else -> activityTypeLabel(ledgerKind)
    }
    return if (ledgerSubcategory.isNullOrEmpty()) selectedCategory
    else "$selectedCategory › $ledgerSubcategory"
}

/** Web ui.ts eventKindLabel including its raw-kind fallback. */
internal fun activityTypeLabel(canonicalKind: String): String = when (canonicalKind) {
    "expense" -> "Έξοδο"
    "income" -> "Έσοδο"
    "transfer" -> "Μεταφορά"
    "saving_cash_offset" -> "Αποταμίευση"
    "withdrawal" -> "Ανάληψη"
    "refund" -> "Επιστροφή χρημάτων"
    "lending" -> "Δανεικά προς άλλον"
    "repayment" -> "Επιστροφή δανεικών"
    "lending_writeoff" -> "Διαγραφή απαίτησης"
    "card_purchase" -> "Αγορά με πιστωτική"
    "card_payment" -> "Εξόφληση πιστωτικής"
    "loan_payment" -> "Πληρωμή δανείου"
    "reconciliation" -> "Διόρθωση υπολοίπου"
    "split" -> "Σύνθετη κίνηση"
    else -> canonicalKind
}

/** The legacy adjustment is the same user-facing balance correction as the
 * canonical reconciliation, but its source type remains distinct for filtering
 * and editing. Keep the exact Web event-kind comparator above unchanged.
 */
internal fun nativeActivityTypeLabel(canonicalKind: String): String =
    activityTypeLabel(if (canonicalKind == "adjustment") "reconciliation" else canonicalKind)

/** Historical adjustments and canonical reconciliations share a read label but
 * have independent filter identities. Distinguish the selector choices without
 * changing the stored kind or the row/detail wording.
 */
private fun activityFilterTypeLabel(
    kind: String,
    label: String = nativeActivityTypeLabel(kind),
): String = if (kind == "adjustment") "$label (ιστορικό)" else label

private fun ActivityKind.defaultCanonicalKind(): String = when (this) {
    ActivityKind.EXPENSE -> "expense"
    ActivityKind.INCOME -> "income"
    ActivityKind.TRANSFER -> "transfer"
    ActivityKind.CARD_PAYMENT -> "card_payment"
}

class ActivityViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(ActivityUiState())
    val state: StateFlow<ActivityUiState> = mutableState.asStateFlow()

    fun onAction(action: ActivityAction) {
        mutableState.update { reduceActivity(it, action) }
    }
}

fun syntheticActivityItems(): List<ActivityItem> = listOf(
    ActivityItem("evt-1", "Σήμερα, 09:42", ActivityKind.EXPENSE, "Σούπερ μάρκετ", "Εβδομαδιαία ψώνια", -63.48, "Κύριος λογαριασμός", "Τρόφιμα", rawDate = "2026-08-22"),
    ActivityItem("evt-2", "Χθες, 18:10", ActivityKind.TRANSFER, "Μεταφορά στην αποταμίευση", "Κύριος → Αποταμίευση", 250.00, "Εσωτερική μεταφορά", "Αποταμίευση", rawDate = "2026-08-21"),
    ActivityItem("evt-3", "21 Αυγ, 10:00", ActivityKind.INCOME, "Μισθός", "Μηνιαία πίστωση", 1840.00, "Κύριος λογαριασμός", "Μισθός", rawDate = "2026-08-21"),
    ActivityItem("evt-4", "20 Αυγ, 14:25", ActivityKind.CARD_PAYMENT, "Πληρωμή πιστωτικής", "Πιστωτική • 4242", -312.20, "Κύριος λογαριασμός", "Κάρτες", rawDate = "2026-08-20"),
    ActivityItem("evt-5", "19 Αυγ, 20:15", ActivityKind.EXPENSE, "Δείπνο", "Μοίρασμα λογαριασμού", -38.50, "Μετρητά", "Έξοδος", rawDate = "2026-08-19"),
)

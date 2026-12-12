package app.myfinhub.android.feature.activity

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.myfinhub.android.designsystem.FinanceTone
import app.myfinhub.android.designsystem.MyFinHubAmountText
import app.myfinhub.android.designsystem.MyFinHubBackButton
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubFinanceRow
import app.myfinhub.android.designsystem.MyFinHubIconBadge
import app.myfinhub.android.designsystem.MyFinHubIcons
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.designsystem.MyFinHubPrimaryAction
import app.myfinhub.android.designsystem.MyFinHubScreenHeader
import app.myfinhub.android.designsystem.MyFinHubSearchField
import app.myfinhub.android.designsystem.MyFinHubSelectorButton
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.designsystem.myFinHubCategoryIcon
import app.myfinhub.android.designsystem.WebCategoryIconPolicy
import app.myfinhub.android.designsystem.rememberWebCategoryIcon
import app.myfinhub.android.core.data.UNSUPPORTED_CANONICAL_EVENT_MESSAGE
import app.myfinhub.android.core.data.LOAN_PAYMENT_READ_ONLY_MESSAGE
import app.myfinhub.android.core.data.moneyToCents
import app.myfinhub.android.core.data.CanonicalExpenseCorrection
import app.myfinhub.android.core.data.CanonicalEventCorrection
import app.myfinhub.android.core.data.CanonicalEventCorrectionFields
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalReconciliationPreview
import app.myfinhub.android.core.data.manualReconciliationPreview
import app.myfinhub.android.core.data.reconciliationCorrectionDelta
import app.myfinhub.android.feature.quickentry.ProductionReconciliationReview
import app.myfinhub.android.core.data.CanonicalTransactionSplitDraft
import app.myfinhub.android.core.data.canonicalSplitCorrectionTotal
import app.myfinhub.android.core.data.canonicalEventCorrectionFields
import app.myfinhub.android.core.data.isRecognizedLoanReturnNote
import app.myfinhub.android.core.data.ordinaryEventAccountKinds
import app.myfinhub.android.core.data.ordinaryEventTransferKinds
import app.myfinhub.android.core.data.ordinaryEventCardKinds
import app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS
import app.myfinhub.android.core.data.centsToMoney
import app.myfinhub.android.feature.quickentry.QuickEntryAccountOption
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.core.data.CanonicalLinkedFeeGroup
import app.myfinhub.android.core.data.CanonicalLinkedFeeCorrection
import app.myfinhub.android.core.data.financialCorrectionFields
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.canonicalExpenseCorrectionSources
import app.myfinhub.android.core.data.sameExpenseSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import app.myfinhub.android.core.ui.FinanceCacheNotice
import app.myfinhub.android.feature.quickentry.DateEntryField
import app.myfinhub.android.feature.utilities.amountVisibilityText
import app.myfinhub.android.feature.utilities.rememberAmountVisibilityPreference
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun activityTransferRouteLabel(
    item: ActivityItem,
    accountOptions: List<ActivityAccountOption>,
): String {
    // Real Web TransactionsPage details show accountText(row.accountIds),
    // not a reconstructed from/to transfer route. Using optional endpoint
    // hints here can erase an imported third account or disagree with actual
    // canonical event legs. Keep the explicit demo wording for synthetic UI
    // previews which do not have a persisted source ordinal.
    if (item.isLegacyTransaction || item.canonicalSourceOrdinal >= 0) return item.accountLabel

    val from = item.fromAccountId?.let { id -> accountOptions.firstOrNull { it.id == id }?.label }
    val to = item.toAccountId?.let { id -> accountOptions.firstOrNull { it.id == id }?.label }
    if (!from.isNullOrBlank() && !to.isNullOrBlank()) return "Από $from → Προς $to"

    val route = item.accountLabel.replace("->", "→").split("→", limit = 2).map(String::trim)
    if (route.size == 2 && route.all(String::isNotBlank)) return "Από ${route[0]} → Προς ${route[1]}"
    return item.subtitle
}

/** Match the Web transaction detail's categoryLabel for persisted rows.
 * Preview-only fixtures retain their stand-alone "Χωρίς κατηγορία" fallback.
 */
internal fun activityDetailCategoryLabel(item: ActivityItem): String =
    if (item.isLegacyTransaction || item.canonicalSourceOrdinal >= 0) {
        item.webLedgerCategoryLabel()
    } else {
        item.category?.takeIf(String::isNotBlank) ?: "Χωρίς κατηγορία"
    }

internal fun formatSignedEuro(amount: Double): String {
    // Imported invalid numbers are errors, not currency values or trustworthy zero.
    if (!amount.isFinite()) return "Μη έγκυρο ποσό"
    val formatted = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR"))
        .format(kotlin.math.abs(amount))
    return when {
        amount > 0.0 -> "+$formatted"
        amount < 0.0 -> "−$formatted"
        else -> formatted
    }
}

/** A labeled income/expense total is an absolute quantity, not an account credit.
 * Preserve the minus sign if reversals make the aggregate negative.
 */
internal fun formatActivityTotalEuro(amount: Double): String =
    formatSignedEuro(amount).removePrefix("+")

/**
 * Web TransactionsPage amountPrefix/amountClass derive from flowImpact, not
 * the original legacy bank type. Reviewed historic expenses can become refunds
 * or non-operational transfers. Format without changing raw canonical amounts.
 */
/** Keep an imported split part visible as invalid source, never as NaN/∞ euros. */
internal fun formatActivityPartEuro(amount: Double): String =
    if (amount.isFinite()) {
        NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR")).format(amount)
    } else "Μη έγκυρο ποσό"

internal fun formatActivityFlowEuro(item: ActivityItem): String {
    val income = item.financeIncomeContribution
    val expense = item.financeExpenseContribution
    if (!item.amount.isFinite() ||
        (income != null && !income.isFinite()) ||
        (expense != null && !expense.isFinite())) return "Μη έγκυρο ποσό"
    if (income == null || expense == null) return formatSignedEuro(item.amount)
    val money = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR"))
        .format(kotlin.math.abs(item.amount))
    return when {
        item.sharedPurchase != null -> "−$money"
        item.ledgerKind == "transfer" || item.ledgerKind == "card_payment" -> "↔ $money"
        // Lending changes cash and receivables, not operating income/expense.
        // Show the cash direction without reclassifying financial flow.
        item.canonicalKind in setOf("lending", "lending_writeoff") -> "−$money"
        item.canonicalKind == "repayment" -> "+$money"
        income > 0.0 || expense < 0.0 -> "+$money"
        expense > 0.0 -> "−$money"
        else -> money
    }
}

/**
 * A viewport belongs to the applied ledger scope, not the finance snapshot.
 * ArrayList<String?> is Bundle-saveable: the key survives navigation/state
 * restoration, while changed data rows alone do not jump the user to the top.
 */
private fun ActivityUiState.ledgerViewportScope(): ArrayList<String?> = arrayListOf(
    query,
    filter.name,
    typeFilterId,
    accountFilterId,
    ledgerCategoryFilter,
    ledgerDateFrom,
    ledgerDateTo,
    if (showingOverviewMonth) monthOverview?.month else null,
    sortOldestFirst.toString(),
)

/**
 * The primary ledger's owner must live above its navigation entry: NavDisplay
 * can dispose the Activity composable when a detail or another tab opens.
 * Standalone and category screens own independent viewport state by default.
 */
@Composable
internal fun rememberActivityLedgerViewportState(state: ActivityUiState): LazyListState {
    val analyticsScope = state.isAnalyticsScope
    val listState = rememberLazyListState()
    val viewportScope = state.ledgerViewportScope()
    var appliedViewportScope by rememberSaveable { mutableStateOf(viewportScope) }
    LaunchedEffect(viewportScope, analyticsScope) {
        if (!analyticsScope && appliedViewportScope != viewportScope) {
            // Override lazy-list key anchoring for a genuinely different
            // result scope. Do not reset on reapply, dismiss, data refresh,
            // or initial/restored composition of the same ledger.
            listState.requestScrollToItem(0)
            appliedViewportScope = viewportScope
        }
    }
    return listState
}

/**
 * Results are scoped to this item and this lookup/revision. A replaced
 * provider immediately discards the old value, before its new effect runs.
 * Lazy rows leave composition and cancel their pending lookups on scroll.
 * The synchronous callback remains only for existing isolated previews/tests.
 */
@Composable
internal fun rememberActivityRowBalances(
    item: ActivityItem,
    immediate: ((ActivityItem) -> Map<String, Double>)?,
    lookup: (suspend (ActivityItem) -> Map<String, Double>)?,
): Map<String, Double>? {
    if (item.pendingSync) return emptyMap()
    if (lookup == null) return immediate?.invoke(item)
    var balances by remember(item, lookup) { mutableStateOf<Map<String, Double>?>(null) }
    LaunchedEffect(item, lookup) {
        balances = lookup(item)
    }
    return balances
}

/** S3 production Activity surface: one dense ledger, one exact filter sheet and no gesture-only actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityLedgerScreen(
    state: ActivityUiState,
    onAction: (ActivityAction) -> Unit,
    onOpenDetail: (String) -> Unit,
    onOpenQuickEntry: () -> Unit,
    onBack: (() -> Unit)? = null,
    categoryIconColors: Map<String, String> = emptyMap(),
    subcategoryIconColors: Map<String, String> = emptyMap(),
    categoryGlyphOverrides: Map<String, String> = emptyMap(),
    financeCacheMode: Boolean = false,
    pendingFinanceChanges: Int = 0,
    categoryCatalogPack: String? = null,
    categoryCatalogGlyphOverrides: Map<String, String> = emptyMap(),
    listState: LazyListState = rememberActivityLedgerViewportState(state),
    runningBalances: ((ActivityItem) -> Map<String, Double>)? = null,
    runningBalanceLookup: (suspend (ActivityItem) -> Map<String, Double>)? = null,
) {
    val amountsVisible = rememberAmountVisibilityPreference()
    var filterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var monthOverviewExpanded by rememberSaveable { mutableStateOf(false) }
    val analyticsScope = state.isAnalyticsScope
    val compactHeader = LocalDensity.current.fontScale >= 1.3f ||
        LocalConfiguration.current.screenWidthDp < 360

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MyFinHubScreenHeader(
                title = state.categoryFilter ?: "Κινήσεις",
                subtitle = if (analyticsScope) {
                    "${formatActivityDate(state.dateFrom)} – ${formatActivityDate(state.dateTo)}"
                } else null,
                navigation = onBack?.let { back -> { MyFinHubBackButton(back) } },
                trailing = if (!analyticsScope) {
                    {
                        if (compactHeader) {
                            IconButton(
                                onClick = onOpenQuickEntry,
                                modifier = Modifier.size(MyFinHubDesignMetrics.minimumTouchTarget)
                                    .testTag("activity_header_new_entry"),
                            ) { Icon(MyFinHubIcons.Add, contentDescription = "Νέα κίνηση") }
                        } else {
                            MyFinHubPrimaryAction(
                                label = "Νέα κίνηση",
                                icon = MyFinHubIcons.Add,
                                onClick = onOpenQuickEntry,
                                modifier = Modifier.testTag("activity_header_new_entry"),
                            )
                        }
                        IconButton(
                            onClick = { filterSheetOpen = true },
                            modifier = Modifier.size(MyFinHubDesignMetrics.minimumTouchTarget)
                                .testTag("activity_header_filters"),
                        ) {
                            BadgedBox(badge = {
                                if (state.activeFilterCount > 0) {
                                    Badge(modifier = Modifier.clearAndSetSemantics {}) {
                                        Text(state.activeFilterCount.toString())
                                    }
                                }
                            }) {
                                Icon(
                                    MyFinHubIcons.Filter,
                                    contentDescription = if (state.activeFilterCount == 0) "Φίλτρα"
                                        else "Φίλτρα (${state.activeFilterCount})",
                                )
                            }
                        }
                    }
                } else null,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("activity_list"),
            contentPadding = PaddingValues(
                start = MyFinHubDesignMetrics.screenHorizontalPadding,
                top = MyFinHubSpacing.xs,
                end = MyFinHubDesignMetrics.screenHorizontalPadding,
                bottom = MyFinHubDesignMetrics.productSnackbarBottomClearance,
            ),
        ) {
            if (financeCacheMode) {
                item(key = "activity-finance-cache") {
                    FinanceCacheNotice(
                        pendingFinanceChanges = pendingFinanceChanges,
                        modifier = Modifier.testTag("activity_finance_cache_notice"),
                        dataWarning = "Οι κινήσεις μπορεί να μην είναι ενημερωμένες.",
                    )
                }
            }
            if (analyticsScope) {
                item(key = "analytics-scope-copy") {
                    Text(
                        text = "Ποσά που αντιστοιχούν ακριβώς στην κατηγορία. Άνοιξε μια κίνηση για το πλήρες ποσό και τις λεπτομέρειες.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = MyFinHubSpacing.md),
                    )
                }
            } else {
                item(key = "search") {
                    MyFinHubSearchField(
                        value = state.query,
                        onValueChange = { onAction(ActivityAction.QueryChanged(it)) },
                        placeholder = "Αναζήτηση κινήσεων",
                        modifier = Modifier.testTag("activity_search"),
                    )
                }
                if (state.hasActiveListScope && (state.visibleItems.isNotEmpty() || state.showingOverviewMonth)) {
                    item(key = "clear-filters") {
                        TextButton(
                            onClick = { onAction(ActivityAction.ClearFilters) },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                .testTag("activity_clear_all"),
                        ) { Text("Καθαρισμός") }
                    }
                }
                // A source month is independent of ordinary filters. Make the
                // selected month and route to full history visible even with the summary collapsed.
                if (state.showingOverviewMonth && state.scopeSourceItems.isNotEmpty()) {
                    val monthText = state.monthOverview?.month?.let { raw ->
                        runCatching {
                            YearMonth.parse(raw).atDay(1).format(
                                DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("el-GR")),
                            )
                        }.getOrDefault(raw)
                    }.orEmpty()
                    item(key = "month-source-indicator") {
                        val monthLabel: @Composable (Modifier) -> Unit = { modifier ->
                            Text(
                                "Προβολή μήνα · $monthText",
                                modifier = modifier,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val showHistory: @Composable (Modifier) -> Unit = { modifier ->
                            TextButton(
                                onClick = { onAction(ActivityAction.ClearSearchAndFilters) },
                                modifier = modifier
                                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                    .testTag("activity_show_all_history"),
                            ) { Text("Όλο το ιστορικό") }
                        }
                        if (LocalDensity.current.fontScale >= 1.3f) {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .testTag("activity_month_source_indicator"),
                                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                            ) {
                                monthLabel(Modifier.fillMaxWidth())
                                showHistory(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .testTag("activity_month_source_indicator"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                monthLabel(Modifier.weight(1f))
                                showHistory(Modifier)
                            }
                        }
                    }
                }
                // Month analysis is secondary to search and the transaction list.
                // Keep it available without occupying the top half of a compact phone.
                state.monthOverview?.let { overview ->
                    item(key = "month-summary-toggle") {
                        TextButton(
                            onClick = { monthOverviewExpanded = !monthOverviewExpanded },
                            modifier = Modifier
                                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                .testTag("activity_month_summary_toggle"),
                        ) {
                            Text(if (monthOverviewExpanded) "Απόκρυψη σύνοψης μήνα" else "Σύνοψη μήνα")
                        }
                    }
                    if (monthOverviewExpanded) {
                        if (state.hasActiveListScope) {
                            item(key = "monthly-overview-scope-note") {
                                Text(
                                    "Η σύνοψη αφορά όλες τις κινήσεις του μήνα και δεν επηρεάζεται από τα φίλτρα της λίστας.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("activity_month_summary_unfiltered_note"),
                                )
                            }
                        }
                        item(key = "monthly-overview") {
                            ActivityMonthlyOverviewSurface(
                                overview = overview,
                                amountsVisible = amountsVisible,
                                showingMonth = state.showingOverviewMonth,
                                onToggleMonth = {
                                    onAction(
                                        if (state.showingOverviewMonth) ActivityAction.ClearSearchAndFilters
                                        else ActivityAction.ShowOverviewMonth,
                                    )
                                },
                                onNavigateMonth = { delta ->
                                    onAction(ActivityAction.NavigateOverviewMonth(delta))
                                },
                            )
                        }
                    }
                }
                // Keep short histories visually compact; expose Web-style date
                // sorting and total/filtered counts for large real-bank ledgers.
                if (state.scopeSourceItems.size > 20) {
                    item(key = "history-order-and-count") {
                        val countLabel: @Composable () -> Unit = {
                            if (!state.hasActiveListScope) {
                                Text(
                                    "Εμφανίζονται ${state.visibleItems.size} από ${state.scopeSourceItems.size} κινήσεις",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        val sortAction: @Composable (Modifier) -> Unit = { modifier ->
                            TextButton(
                                onClick = { onAction(ActivityAction.ToggleSortDirection) },
                                modifier = modifier
                                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                    .testTag("activity_sort_toggle"),
                            ) {
                                Text(if (state.sortOldestFirst) "Παλαιότερες πρώτα" else "Νεότερες πρώτα")
                            }
                        }
                        if (LocalDensity.current.fontScale >= 1.3f) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                            ) {
                                countLabel()
                                sortAction(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                countLabel()
                                sortAction(Modifier)
                            }
                        }
                    }
                }
                if (state.hasActiveListScope && state.visibleItems.isNotEmpty()) {
                    item(key = "filtered-flow-summary") {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .testTag("activity_filtered_summary")
                                .padding(vertical = MyFinHubSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                        ) {
                            Text(
                                "Βρέθηκαν ${state.visibleItems.size} από ${state.scopeSourceItems.size} κινήσεις",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (state.hasInvalidVisibleAmounts) {
                                Text(
                                    "Μη έγκυρα ποσά σε κινήσεις · η οικονομική σύνοψη δεν είναι διαθέσιμη.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("activity_invalid_amount_summary"),
                                )
                            } else {
                                Text(
                                    "Έσοδα: ${amountVisibilityText(formatActivityTotalEuro(state.visibleIncome), amountsVisible)}" +
                                        " · Έξοδα: ${amountVisibilityText(formatActivityTotalEuro(state.visibleExpense), amountsVisible)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    "Καθαρό: ${amountVisibilityText(formatSignedEuro(state.visibleNet), amountsVisible)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (state.activeFilterCount > 0) {
                    item(key = "scope-summary") {
                        ActivityScopeSummary(state = state, onAction = onAction)
                    }
                }
            }

            when {
                state.scopeSourceItems.isEmpty() -> {
                    item(key = "empty-ledger") {
                        ActivityEmptyState(
                            title = if (state.showingOverviewMonth) {
                                "Δεν υπάρχουν συναλλαγές σε αυτή την περίοδο."
                            } else "Δεν υπάρχουν καταχωρισμένες κινήσεις.",
                            supporting = if (!analyticsScope && !state.hasActiveListScope && !state.showingOverviewMonth) {
                                "Χρησιμοποίησε τη Νέα κίνηση για την πρώτη καταχώριση."
                            } else null,
                            actionLabel = when {
                                analyticsScope -> null
                                // Resetting filters retains the selected source; exit an empty month.
                                state.showingOverviewMonth -> "Όλο το ιστορικό"
                                state.hasActiveListScope -> "Καθαρισμός αναζήτησης και φίλτρων"
                                else -> null
                            },
                            onAction = when {
                                analyticsScope -> null
                                state.showingOverviewMonth -> {
                                    { onAction(ActivityAction.ClearSearchAndFilters) }
                                }
                                state.hasActiveListScope -> { { onAction(ActivityAction.ClearFilters) } }
                                else -> null
                            },
                        )
                    }
                }
                state.visibleItems.isEmpty() -> {
                    item(key = "empty-filtered") {
                        ActivityEmptyState(
                            title = "Δεν βρέθηκαν κινήσεις με αυτή την αναζήτηση ή τα φίλτρα.",
                            actionLabel = if (analyticsScope) null else "Καθαρισμός αναζήτησης και φίλτρων",
                            onAction = if (analyticsScope) null else {
                                { onAction(ActivityAction.ClearFilters) }
                            },
                        )
                    }
                }
                else -> {
                    state.visibleSections.forEachIndexed { sectionIndex, section ->
                        val monthKey = section.date.take(7)
                        val previousMonth = state.visibleSections.getOrNull(sectionIndex - 1)?.date?.take(7)
                        if (sectionIndex == 0 || monthKey != previousMonth) {
                            item(key = "month-$sectionIndex-$monthKey", contentType = "ledger-month") {
                                S3ActivityMonthHeader(section.date)
                            }
                        }
                        item(key = "day-$sectionIndex-${section.date}", contentType = "ledger-day") {
                            S3ActivityDayHeader(section.date)
                        }
                        // Original legacy seed rows can share an ID. The canonical
                        // projection retains both (financial totals must not lose
                        // historic duplicates), so LazyColumn keys must be unique.
                        itemsIndexed(
                            section.items,
                            key = { itemIndex, item -> "row-$sectionIndex-$itemIndex-${item.id}" },
                            // Recycle compatible row compositions, never day/month headers.
                            contentType = { _, item ->
                                if (item.ledgerKind == "split" && item.splitParts.size >= 2)
                                    "ledger-split-row" else "ledger-row"
                            },
                        ) { itemIndex, item ->
                            // A visible row is not a navigable event unless its source
                            // ID uniquely identifies one canonical ledger transaction.
                            val canOpen = state.isUniqueMutationTarget(item.id)
                            val balances = rememberActivityRowBalances(item, runningBalances, runningBalanceLookup)
                            ActivityFlatLedgerRow(
                                item = item,
                                accountOptions = state.accountOptions,
                                amountsVisible = amountsVisible,
                                canOpen = canOpen,
                                identityWarning = activityLedgerIdentityWarning(item.id, state.ambiguousIds),
                                rowTag = "activity_ledger_source_${sectionIndex}_$itemIndex",
                                runningBalance = balances?.let {
                                    item.ledgerRowRunningBalance(it, state.accountFilterId)
                                },
                                categoryIconColors = categoryIconColors,
                                subcategoryIconColors = subcategoryIconColors,
                                categoryGlyphOverrides = categoryGlyphOverrides,
                                categoryCatalogPack = categoryCatalogPack,
                                categoryCatalogGlyphOverrides = categoryCatalogGlyphOverrides,
                                onClick = {
                                    if (state.isUniqueMutationTarget(item.id)) onOpenDetail(item.id)
                                },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }

    if (filterSheetOpen && !analyticsScope) {
        ModalBottomSheet(onDismissRequest = { filterSheetOpen = false }) {
            ActivityFilterSheetContent(
                state = state,
                onApply = { typeId, accountId, category, dateFrom, dateTo ->
                    onAction(
                        ActivityAction.ApplyFilters(
                            type = ActivityFilter.ALL,
                            accountId = accountId,
                            category = category,
                            dateFrom = dateFrom,
                            dateTo = dateTo,
                            typeId = typeId,
                        ),
                    )
                    filterSheetOpen = false
                },
                onReset = {
                    onAction(ActivityAction.ClearFilters)
                    filterSheetOpen = false
                },
            )
        }
    }
}


/** Persisted pending ledger rows must retain their source identity alongside the operation.
 * Preview-only fixtures intentionally keep their existing compact pending status.
 */
internal fun activityLedgerRowMeta(
    item: ActivityItem,
    identityWarning: String?,
): String {
    val realWebRow = item.isLegacyTransaction || item.canonicalSourceOrdinal >= 0
    val source = when {
        item.sharedPurchase != null -> "Σύνολο πληρωμής · ${item.accountLabel}"
        item.isInternalTransfer() -> if (realWebRow)
            "${item.typeLabel} · ${item.accountLabel}" else "Εσωτερική μεταφορά"
        item.canonicalKind == "lending" || item.canonicalKind == "repayment" ->
            "${item.typeLabel} · ${item.accountLabel}"
        item.canonicalKind == "card_purchase" || item.canonicalKind == "card_payment" ->
            listOfNotNull(
                item.typeLabel,
                item.cardLabel?.takeIf(String::isNotBlank),
                item.accountLabel.takeIf { it != "—" && it.isNotBlank() },
            ).joinToString(" · ")
        item.isLegacyTransaction ->
            listOfNotNull(item.ledgerTypeLabel.takeIf { item.hasReviewedClassification },
                item.accountLabel, item.legacyHistoryLabel()).joinToString(" · ")
        else -> item.accountLabel
    }
    if (identityWarning != null) return identityWarning
    if (!item.pendingSync) return source
    val pending = item.pendingLabel ?: "Εκκρεμεί συγχρονισμός"
    return if (realWebRow && source.isNotBlank() && source != "—") {
        "$pending\n$source"
    } else pending
}

/** Unfiltered Web month and previous-month comparisons, separate from
 * the native long-history filtered amount summary. Hidden totals stay hidden.
 */
@Composable
private fun ActivityMonthlyOverviewSurface(
    overview: ActivityMonthlyOverview,
    amountsVisible: Boolean,
    showingMonth: Boolean,
    onToggleMonth: () -> Unit,
    onNavigateMonth: (Int) -> Unit,
) {
    val monthLabel = runCatching {
        YearMonth.parse(overview.month).atDay(1)
            .format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("el-GR")))
    }.getOrDefault(overview.month)
    var comparisonsExpanded by rememberSaveable(overview.month) { mutableStateOf(false) }
    fun trend(current: Double, previous: Double): String {
        val change = activityMonthPercentChange(current, previous)
            ?: return "— έναντι προηγ. μήνα"
        val arrow = when {
            change > 0 -> "↑"
            change < 0 -> "↓"
            else -> "→"
        }
        // Extreme ratios against a tiny previous base are more useful as actual amounts.
        if (kotlin.math.abs(change) >= 1_000) {
            return "$arrow ${formatActivityTotalEuro(previous)} → ${formatActivityTotalEuro(current)}"
        }
        return "$arrow ${kotlin.math.abs(change)}% από προηγ. μήνα"
    }
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    val countChange = overview.transactionCount - overview.previousTransactionCount
    val countComparison = when {
        countChange == 0 -> "Κινήσεις: ίδιο πλήθος με τον προηγούμενο μήνα"
        countChange > 0 -> "Κινήσεις: $countChange περισσότερες από τον προηγούμενο μήνα"
        else -> "Κινήσεις: ${-countChange} λιγότερες από τον προηγούμενο μήνα"
    }
    Surface(
        modifier = Modifier.fillMaxWidth()
            .padding(bottom = MyFinHubSpacing.md)
            .testTag("activity_monthly_overview"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(MyFinHubSpacing.md),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
        ) {
            val monthNavigation: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                    TextButton(
                        onClick = { onNavigateMonth(-1) },
                        modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("activity_previous_month")
                            .semantics { contentDescription = "Προηγούμενος μήνας" },
                    ) { Text(if (largeFont) "Προηγούμενος" else "‹") }
                    TextButton(
                        onClick = { onNavigateMonth(1) },
                        modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("activity_next_month")
                            .semantics { contentDescription = "Επόμενος μήνας" },
                    ) { Text(if (largeFont) "Επόμενος" else "›") }
                }
            }
            if (largeFont) {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                    Text("Σύνοψη μήνα · $monthLabel", style = MaterialTheme.typography.titleMedium)
                    monthNavigation()
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Σύνοψη μήνα · $monthLabel", style = MaterialTheme.typography.titleMedium)
                    monthNavigation()
                }
            }
            // Three columns at normal font; full-width value rows at enlarged font.
            val summaryMetrics = listOf(
                "Έσοδα" to formatActivityTotalEuro(overview.income),
                "Έξοδα" to formatActivityTotalEuro(overview.expense),
                "Καθαρό" to formatSignedEuro(overview.net),
            )
            if (largeFont) {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                    summaryMetrics.forEach { (label, amount) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                amountVisibilityText(amount, amountsVisible),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
                ) {
                    summaryMetrics.forEach { (label, amount) ->
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                amountVisibilityText(amount, amountsVisible),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            Text(
                "Συναλλαγές μήνα: ${overview.transactionCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (comparisonsExpanded) {
                if (amountsVisible) {
                    Text(
                        "Έσοδα: ${trend(overview.income, overview.previousIncome)}" +
                            " · Έξοδα: ${trend(overview.expense, overview.previousExpense)}" +
                            " · Καθαρό: ${trend(overview.net, overview.previousNet)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    countComparison,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = { comparisonsExpanded = !comparisonsExpanded },
                modifier = Modifier.testTag("activity_month_comparison_toggle"),
            ) {
                Text(if (comparisonsExpanded) "Απόκρυψη σύγκρισης" else "Σύγκριση με προηγ. μήνα")
            }
            TextButton(
                onClick = onToggleMonth,
                modifier = Modifier.testTag("activity_month_scope_toggle"),
            ) {
                Text(if (showingMonth) "Όλο το ιστορικό" else "Κινήσεις αυτού του μήνα")
            }
        }
    }
}

@Composable
private fun ActivityScopeSummary(
    state: ActivityUiState,
    onAction: (ActivityAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = MyFinHubSpacing.sm),
    ) {
        Text(
            text = "Ενεργό εύρος",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = MyFinHubSpacing.xxs),
        )
        val exactTypeId = state.typeFilterId
        if (exactTypeId != null) {
            val label = state.typeOptions.firstOrNull { it.id == exactTypeId }?.label
                ?: activityTypeLabel(exactTypeId)
            ActivityScopeLine("Τύπος: $label") {
                onAction(ActivityAction.RemoveFilter(ActivityFilterField.TYPE))
            }
        } else if (state.filter != ActivityFilter.ALL) {
            ActivityScopeLine("Τύπος: ${state.filter.label}") {
                onAction(ActivityAction.RemoveFilter(ActivityFilterField.TYPE))
            }
        }
        state.accountFilterId?.let { accountId ->
            val label = state.accountOptions.firstOrNull { it.id == accountId }?.label ?: accountId
            ActivityScopeLine("Λογαριασμός: $label") {
                onAction(ActivityAction.RemoveFilter(ActivityFilterField.ACCOUNT))
            }
        }
        state.ledgerCategoryFilter?.let { category ->
            ActivityScopeLine("Κατηγορία: $category") {
                onAction(ActivityAction.RemoveFilter(ActivityFilterField.CATEGORY))
            }
        }
        if (state.hasActiveDateFilter) {
            val from = state.ledgerDateFrom?.let(::formatActivityDate) ?: "αρχή"
            val to = state.ledgerDateTo?.let(::formatActivityDate) ?: "σήμερα"
            ActivityScopeLine("Περίοδος: $from – $to") {
                onAction(ActivityAction.RemoveFilter(ActivityFilterField.DATE))
            }
        }
    }
}

@Composable
private fun ActivityScopeLine(label: String, onRemove: () -> Unit) {
    val removeAction: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(
            onClick = onRemove,
            modifier = modifier
                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                .semantics { contentDescription = "Αφαίρεση φίλτρου: $label" },
        ) { Text("Αφαίρεση") }
    }
    if (LocalDensity.current.fontScale >= 1.3f) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            removeAction(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            removeAction(Modifier)
        }
    }
}

@Composable
private fun ActivityEmptyState(
    title: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    supporting: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MyFinHubSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        supporting?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actionLabel != null && onAction != null) {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
            ) { Text(actionLabel) }
        }
    }
}

@Composable
private fun ActivityFlatLedgerRow(
    item: ActivityItem,
    accountOptions: List<ActivityAccountOption>,
    amountsVisible: Boolean,
    canOpen: Boolean,
    identityWarning: String?,
    rowTag: String,
    runningBalance: Pair<String, Double>? = null,
    categoryIconColors: Map<String, String>,
    subcategoryIconColors: Map<String, String>,
    categoryGlyphOverrides: Map<String, String>,
    categoryCatalogPack: String?,
    categoryCatalogGlyphOverrides: Map<String, String>,
    onClick: () -> Unit,
) {
    val tone = remember(item) { item.s3Tone() }
    val noteParts = remember(item.note) { item.webNoteParts() }
    val title = remember(item) { item.nativeLedgerDisplayTitle() }
    // Keep memoized presentation local to a composed row. Refreshes, pending
    // transitions and privacy changes invalidate the exact dependent values.
    val amountText = remember(item, amountsVisible) {
        if (amountsVisible) formatActivityFlowEuro(item)
        else amountVisibilityText("", false)
    }
    val realWebRow = item.isLegacyTransaction || item.canonicalSourceOrdinal >= 0
    val secondary = remember(item, accountOptions, amountsVisible) {
        when {
        item.sharedPurchase != null -> {
            val group = item.sharedPurchase
            val personal = if (amountsVisible) formatActivityPartEuro(group.personalCents / 100.0)
                else amountVisibilityText("", false)
            "${group.modeLabel} · Προσωπικό: $personal"
        }
        item.sharedAdvanceRootId != null -> listOfNotNull("Συνδεδεμένη επιστροφή", item.sharedPartyName).joinToString(" · ")
        realWebRow && noteParts.comment.isNotEmpty() -> noteParts.comment
        realWebRow && item.ledgerKind == "split" && item.splitParts.size >= 2 ->
            "${item.webLedgerCategoryLabel()} · ${item.splitParts.size} μέρη"
        realWebRow -> item.webLedgerCategoryLabel()
        // Keep synthetic preview screenshots' existing standalone wording.
        item.isInternalTransfer() -> activityTransferRouteLabel(item, accountOptions)
        item.ledgerKind == "split" && item.splitParts.size >= 2 ->
            "${item.splitParts.size} μέρη" +
                (if (item.note.isBlank()) "" else " · ${noteParts.title}")
        noteParts.comment.isNotEmpty() -> noteParts.comment
        else -> item.note
        }
    }
    val meta = remember(item, identityWarning) { activityLedgerRowMeta(item, identityWarning) }

    // Web preference key: kind:category[:subcategory]. Invalid colors preserve tone.
    val categoryKind = if (item.ledgerKind == "income") "income" else "expense"
    val parentKey = item.ledgerCategory?.takeIf(String::isNotBlank)?.let {
        "$categoryKind:$it"
    }
    val childKey = item.ledgerSubcategory?.takeIf(String::isNotBlank)?.let { child ->
        parentKey?.let { "$it:$child" }
    }
    val preferredHex = childKey?.let(subcategoryIconColors::get)
        ?: parentKey?.let(categoryIconColors::get)
    val selectedColor = remember(preferredHex) {
        preferredHex?.takeIf { Regex("^#[0-9A-Fa-f]{6}$").matches(it) }
            ?.let { Color(("FF" + it.drop(1)).toLong(16).toInt()) }
    }

    val fallbackIcon = remember(item, categoryGlyphOverrides) {
        myFinHubCategoryIcon(
        item.ledgerCategory, item.ledgerBroadKind.s3Icon(),
        categoryGlyphOverrides[
            (if (item.ledgerKind == "income") "income" else "expense") +
                ":" + item.ledgerCategory.orEmpty() +
                (item.ledgerSubcategory?.takeIf(String::isNotBlank)?.let { ":" + it } ?: "")
        ] ?: categoryGlyphOverrides[
            (if (item.ledgerKind == "income") "income" else "expense") +
                ":" + item.ledgerCategory.orEmpty()
        ],
        )
    }
    val candidates = remember(item, categoryCatalogPack, categoryCatalogGlyphOverrides) {
        categoryCatalogPack?.let { pack ->
            WebCategoryIconPolicy.candidates(item.ledgerKind, item.ledgerCategory, item.ledgerSubcategory, pack, categoryCatalogGlyphOverrides)
        }.orEmpty()
    }
    val ledgerIcon = rememberWebCategoryIcon(candidates, fallbackIcon)

    Column(modifier = Modifier.fillMaxWidth()) {
    MyFinHubFinanceRow(
        icon = ledgerIcon,
        categoryAccent = selectedColor,
        iconDescription = null,
        title = title,
        subtitle = secondary,
        meta = meta,
        amountText = amountText,
        tone = tone,
        onClick = onClick,
        enabled = canOpen,
        metaMaxLines = if (realWebRow && item.pendingSync && identityWarning == null) 2 else 1,
        modifier = Modifier.testTag(rowTag),
    )
    if (!item.pendingSync) runningBalance?.let { (id, amount) ->
        val account = remember(id, accountOptions) { activityRunningBalanceAccountLabel(id, accountOptions) }
        val balanceText = remember(amount, amountsVisible) {
            if (amountsVisible) formatActivityPartEuro(amount) else amountVisibilityText("", false)
        }
        Text(
            "Υπόλ. μετά · $account: " + balanceText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(bottom = MyFinHubSpacing.xs)
                .testTag(rowTag + "_running_balance"),
        )
    }
    // Web TransactionSplitDetails is an independent, read-only control inside
    // the transaction row. Opening the disclosure must not navigate to details.
    if (item.ledgerKind == "split" && item.splitParts.size >= 2) {
        ActivityLedgerSplitDisclosure(
            item = item,
            amountsVisible = amountsVisible,
        )
    }
    }
}

@Composable
internal fun ActivityFilterSheetContent(
    state: ActivityUiState,
    onApply: (String?, String?, String?, String?, String?) -> Unit,
    onReset: () -> Unit,
) {
    var typeId by rememberSaveable(state.typeFilterId) { mutableStateOf(state.typeFilterId.orEmpty()) }
    var accountId by rememberSaveable(state.accountFilterId) { mutableStateOf(state.accountFilterId.orEmpty()) }
    var category by rememberSaveable(state.ledgerCategoryFilter) { mutableStateOf(state.ledgerCategoryFilter.orEmpty()) }
    var dateFrom by rememberSaveable(state.ledgerDateFrom) { mutableStateOf(state.ledgerDateFrom.orEmpty()) }
    var dateTo by rememberSaveable(state.ledgerDateTo) { mutableStateOf(state.ledgerDateTo.orEmpty()) }

    val fromParsed = dateFrom.takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val toParsed = dateTo.takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val invalidFrom = dateFrom.isNotBlank() && fromParsed == null
    val invalidTo = dateTo.isNotBlank() && toParsed == null
    val invertedRange = fromParsed != null && toParsed != null && fromParsed > toParsed
    // Web AppDateInput constrains each date to the selected reporting month.
    // The native all-history extension deliberately has no such limit.
    val monthBounds = state.monthOverview?.month
        ?.takeIf { state.showingOverviewMonth }
        ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
    val outsideFromMonth = monthBounds != null && fromParsed != null &&
        (fromParsed < monthBounds.atDay(1) || fromParsed > monthBounds.atEndOfMonth())
    val outsideToMonth = monthBounds != null && toParsed != null &&
        (toParsed < monthBounds.atDay(1) || toParsed > monthBounds.atEndOfMonth())
    val dateError = invalidFrom || invalidTo || invertedRange ||
        outsideFromMonth || outsideToMonth

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(
                horizontal = MyFinHubDesignMetrics.screenHorizontalPadding,
                vertical = MyFinHubSpacing.sm,
            ),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
    ) {
        Text("Φίλτρα κινήσεων", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Τα φίλτρα εφαρμόζονται μαζί και διατηρούνται όταν επιστρέφεις στο Ιστορικό.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        monthBounds?.let { selectedMonth ->
            Text(
                "Περίοδος: ${selectedMonth.atDay(1)} – ${selectedMonth.atEndOfMonth()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        S3ChoiceField(
            label = "Τύπος κίνησης",
            selectedId = typeId,
            choices = listOf("" to "Όλοι οι τύποι") + state.typeOptions.map { it.id to it.label },
            onSelected = { typeId = it },
        )
        S3ChoiceField(
            label = "Λογαριασμός",
            selectedId = accountId,
            choices = listOf("" to "Όλοι οι λογαριασμοί") + state.accountOptions.map { it.id to it.label },
            onSelected = { accountId = it },
        )
        S3ChoiceField(
            label = "Κατηγορία",
            selectedId = category,
            choices = listOf("" to "Όλες οι κατηγορίες") + state.availableCategories.map { it to it },
            onSelected = { category = it },
        )
        DateEntryField(
            value = dateFrom,
            onValueChange = { dateFrom = it },
            label = "Από ημερομηνία",
            errorMessage = when {
                invalidFrom -> "Η ημερομηνία δεν είναι έγκυρη."
                outsideFromMonth -> "Η ημερομηνία πρέπει να είναι μέσα στον επιλεγμένο μήνα."
                invertedRange -> "Η αρχή πρέπει να είναι πριν από το τέλος."
                else -> null
            },
            optional = true,
        )
        if (dateFrom.isNotBlank()) {
            TextButton(
                onClick = { dateFrom = "" },
                modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
            ) { Text("Καθαρισμός αρχικής ημερομηνίας") }
        }
        DateEntryField(
            value = dateTo,
            onValueChange = { dateTo = it },
            label = "Έως ημερομηνία",
            errorMessage = when {
                invalidTo -> "Η ημερομηνία δεν είναι έγκυρη."
                outsideToMonth -> "Η ημερομηνία πρέπει να είναι μέσα στον επιλεγμένο μήνα."
                invertedRange -> "Το τέλος πρέπει να είναι μετά από την αρχή."
                else -> null
            },
            optional = true,
        )
        if (dateTo.isNotBlank()) {
            TextButton(
                onClick = { dateTo = "" },
                modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
            ) { Text("Καθαρισμός τελικής ημερομηνίας") }
        }
        val resetAction: @Composable (Modifier) -> Unit = { modifier ->
            OutlinedButton(
                onClick = onReset,
                modifier = modifier.heightIn(min = MyFinHubDesignMetrics.primaryActionMinHeight),
            ) { Text("Επαναφορά") }
        }
        val applyAction: @Composable (Modifier) -> Unit = { modifier ->
            Button(
                onClick = {
                    onApply(
                        typeId.takeIf(String::isNotBlank),
                        accountId.takeIf(String::isNotBlank),
                        // Imported category labels, including whitespace, retain exact identity.
                        category.takeIf(String::isNotEmpty),
                        dateFrom.takeIf(String::isNotBlank),
                        dateTo.takeIf(String::isNotBlank),
                    )
                },
                enabled = !dateError,
                modifier = modifier.heightIn(min = MyFinHubDesignMetrics.primaryActionMinHeight),
            ) { Text("Εφαρμογή") }
        }
        if (LocalDensity.current.fontScale >= 1.3f) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                applyAction(Modifier.fillMaxWidth())
                resetAction(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            ) {
                resetAction(Modifier.weight(1f))
                applyAction(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun ActivityReadDetailScreen(
    item: ActivityItem?,
    accountOptions: List<ActivityAccountOption>,
    mutationBlocked: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDeleted: () -> Unit,
    historicalBalance: Double? = null,
    counterpartyRows: List<app.myfinhub.android.core.data.CanonicalCounterpartyRow> = emptyList(),
    onChooseCounterparty: ((String?) -> Unit)? = null,
    onDeleteLinkedFee: ((CanonicalLinkedFeeGroup) -> Unit)? = null,
    onManageSharedPurchase: ((ActivityAction.ManageSharedPurchase) -> Unit)? = null,
    sharedPurchaseActionsBlocked: Boolean = true,
    sharedPurchaseCategories: List<ActivityCategoryOption> = emptyList(),
    onOpenCreditContext: (() -> Unit)? = null,
    showSyntheticAmountsInPreview: Boolean = false,
    onManageRecurringCycle: ((ActivityAction.ManageRecurringCycle) -> Unit)? = null,
    recurringCycleActionsBlocked: Boolean = true,
    runningBalances: Map<String, Double>? = null,
) {
    val storedAmountsVisible = rememberAmountVisibilityPreference()
    val amountsVisible = storedAmountsVisible || (LocalInspectionMode.current && showSyntheticAmountsInPreview)
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    var counterpartyMenuOpen by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var deleteGroupJson by rememberSaveable { mutableStateOf("") }
    val deleteGroup = remember(deleteGroupJson) {
        runCatching { CanonicalLinkedFeeGroup.fromJson(Json.parseToJsonElement(deleteGroupJson) as JsonObject) }.getOrNull()
    }
    val deleteGroupCurrent = if (deleteGroup == null) item?.linkedFeeGroup == null
        else item?.linkedFeeGroup?.matches(deleteGroup) == true
    var deleteRequested by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(item, deleteRequested) {
        if (deleteRequested && (item == null || item.pendingSync)) onDeleted()
    }
    LaunchedEffect(mutationBlocked, item?.id, item?.pendingSync, item?.sharedPurchaseReadOnly, item?.recurringCycleProtected, item?.isCanonicalCreditHistory, item?.isUnsupportedCanonicalEvent, item?.linkedFeeGroup, deleteGroupCurrent) {
        // An already-open confirmation must not revive after a sync conflict clears.
        if (mutationBlocked || item == null || item.pendingSync || item.sharedPurchaseReadOnly || item.recurringCycleProtected || item.isCanonicalCreditHistory || item.isUnsupportedCanonicalEvent || (confirmDelete && !deleteGroupCurrent)) {
            confirmDelete = false
            counterpartyMenuOpen = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MyFinHubScreenHeader(
                title = "Λεπτομέρειες κίνησης",
                navigation = { MyFinHubBackButton(onBack) },
            )
        },
    ) { padding ->
        if (item == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(MyFinHubDesignMetrics.screenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
            ) {
                Text("Η κίνηση δεν είναι πλέον διαθέσιμη.", style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(onClick = onBack) { Text("Επιστροφή") }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).testTag("activity_detail_list"),
                contentPadding = PaddingValues(
                    horizontal = MyFinHubDesignMetrics.screenHorizontalPadding,
                    vertical = MyFinHubSpacing.md,
                ),
            ) {
                item(key = "amount") {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                        val personal = item.sharedPurchase?.personalCents
                        val headline = if (personal != null) formatSignedEuro(-personal / 100.0)
                            else formatActivityFlowEuro(item)
                        MyFinHubAmountText(
                            text = amountVisibilityText(headline, amountsVisible),
                            tone = item.s3Tone(),
                            style = MaterialTheme.typography.headlineLarge,
                        )
                        Text(
                            text = item.sharedPurchase?.let { "Προσωπικό έξοδο · ${it.modeLabel}" } ?: item.ledgerTypeLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (item.pendingSync) item.pendingLabel ?: "Εκκρεμεί συγχρονισμός" else "Καταχωρισμένη",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = MyFinHubSpacing.md))
                }
                // The headline is the personal expense; show gross and third-party amounts separately.
                item.sharedPurchase?.let { group ->
                    item(key = "shared-purchase-breakdown") {
                        Text("Ανάλυση ομαδοποιημένης πληρωμής", style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("activity_shared_purchase_breakdown"))
                    }
                    item(key = "shared-gross") { ActivityReadField("Συνολικό ποσό", amountVisibilityText(
                        formatActivityPartEuro(group.grossCents / 100.0), amountsVisible)) }
                    item(key = "shared-third") { ActivityReadField("Ποσό τρίτου", amountVisibilityText(
                        formatActivityPartEuro(group.thirdPartyCents / 100.0), amountsVisible)) }
                }
                item { ActivityReadField("Ημερομηνία", formatActivityDate(item.rawDate.ifBlank { item.dateLabel })) }
                item {
                    ActivityReadField(
                        if (item.isInternalTransfer()) "Προέλευση / προορισμός" else "Λογαριασμός",
                        if (item.isInternalTransfer()) activityTransferRouteLabel(item, accountOptions) else item.accountLabel,
                    )
                }
                // Calculated after-row balances use canonical full-day reconciliation,
                // never a fabricated intraday bank statement. Legacy isolated previews
                // retain the separately labelled daily-close fallback.
                if (runningBalances != null && !item.pendingSync) {
                    val expectedAccounts = item.runningBalanceAccountIds()
                    if (expectedAccounts.isNotEmpty()) {
                        item(key = "running-balance-explanation") {
                            Text("Υπολογισμένο υπόλοιπο μετά τη συναλλαγή · όχι επιβεβαιωμένη ενδοημερήσια σειρά.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        expectedAccounts.forEachIndexed { index, id ->
                            val amount = runningBalances[id]?.takeIf(Double::isFinite)
                            item(key = "running-account-$index") {
                                ActivityReadField(activityRunningBalanceAccountLabel(id, accountOptions),
                                    amount?.let { amountVisibilityText(formatActivityPartEuro(it), amountsVisible) }
                                        ?: "Μη διαθέσιμο")
                            }
                        }
                    } else if (item.isLegacyTransaction) {
                        item(key = "running-balance-unknown") {
                            ActivityReadField("Υπολογισμένο υπόλοιπο μετά τη συναλλαγή", "Μη διαθέσιμο")
                        }
                    }
                }
                historicalBalance?.takeIf { runningBalances == null && !item.pendingSync }?.let { balance ->
                    item(key = "historical-account-balance") {
                        ActivityReadField(
                            "Υπόλοιπο λογαριασμού την ημέρα",
                            amountVisibilityText(
                                if (balance.isFinite()) {
                                    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR")).format(balance)
                                } else "Μη έγκυρο ποσό",
                                amountsVisible,
                            ),
                        )
                    }
                }
                val categoryLabel = if (item.sharedPurchase != null && item.splitParts.isNotEmpty())
                    "Επιμέρους κατηγορίες" else activityDetailCategoryLabel(item)
                item { ActivityReadField("Κατηγορία", categoryLabel) }
                // Canonical category labels already contain the subcategory path.
                item.ledgerSubcategory?.takeIf { it.isNotBlank() && categoryLabel !=
                    "${item.ledgerCategory} › $it" }?.let { subcategory ->
                    item { ActivityReadField("Υποκατηγορία", subcategory) }
                }
                val counterpartyKind = if (item.sharedPurchase != null) {
                    "merchant".takeIf { item.sharedPurchase.personalCents > 0L }
                } else when (item.canonicalKind) {
                    "expense", "card_purchase", "split", "refund" -> "merchant"
                    "income", "lending", "repayment", "lending_writeoff" -> "beneficiary"
                    else -> null
                }
                if (!item.isLegacyTransaction && item.canonicalSourceOrdinal >= 0 &&
                    counterpartyKind != null
                ) {
                    item(key = "counterparty-identity") {
                        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                            val matches = counterpartyRows.filter { it.id == item.counterpartyId }
                            val selected = matches.singleOrNull()
                            ActivityReadField(
                                if (counterpartyKind == "merchant") "Έμπορος" else "Δικαιούχος",
                                selected?.displayName ?: if (item.counterpartyId.isNullOrBlank())
                                    "Δεν έχει επιλεγεί" else "Ιστορική ταυτότητα",
                            )
                            if (onChooseCounterparty != null && !item.sharedPurchaseReadOnly && !item.recurringCycleProtected && !item.isCanonicalCreditHistory && !item.isUnsupportedCanonicalEvent) {
                                TextButton(
                                    onClick = { counterpartyMenuOpen = true },
                                    enabled = !mutationBlocked && !item.pendingSync,
                                    modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                        .testTag("activity_choose_counterparty"),
                                ) { Text("Αλλαγή ταυτότητας") }
                                DropdownMenu(
                                    expanded = counterpartyMenuOpen && !mutationBlocked && !item.pendingSync,
                                    onDismissRequest = { counterpartyMenuOpen = false },
                                ) {
                                    val noSelection = item.counterpartyId.isNullOrBlank()
                                    DropdownMenuItem(
                                        text = { Text("Καμία ταυτότητα") },
                                        trailingIcon = if (noSelection) {
                                            { Text("Επιλεγμένο", style = MaterialTheme.typography.labelSmall) }
                                        } else null,
                                        modifier = Modifier.semantics { this.selected = noSelection },
                                        onClick = {
                                            counterpartyMenuOpen = false
                                            if (!mutationBlocked && !item.pendingSync) {
                                                onChooseCounterparty(null)
                                            }
                                        },
                                    )
                                    counterpartyRows.filter { it.kind == counterpartyKind }
                                        .filter { row ->
                                            counterpartyRows.count { it.id == row.id } == 1
                                        }.forEach { candidate ->
                                            val isCurrentIdentity = selected?.id == candidate.id
                                            DropdownMenuItem(
                                                text = { Text(candidate.displayName) },
                                                trailingIcon = if (isCurrentIdentity) {
                                                    { Text("Επιλεγμένο", style = MaterialTheme.typography.labelSmall) }
                                                } else null,
                                                modifier = Modifier.semantics { this.selected = isCurrentIdentity },
                                                onClick = {
                                                    counterpartyMenuOpen = false
                                                    if (!mutationBlocked && !item.pendingSync) {
                                                        onChooseCounterparty(candidate.id)
                                                    }
                                                },
                                            )
                                        }
                                }
                            }
                        }
                    }
                }
                if (item.isLegacyTransaction || item.canonicalSourceOrdinal >= 0) {
                    // Match Web's first-line note title and separate multiline comment.
                    item { ActivityReadField("Περιγραφή", item.nativeLedgerDisplayTitle()) }
                    if (item.webNoteParts().comment.isNotEmpty()) {
                        item { ActivityReadField("Σχόλιο", item.webNoteParts().comment) }
                    }
                } else if (item.webNoteParts().comment.isNotEmpty()) {
                    item { ActivityReadField("Περιγραφή", item.webNoteParts().title) }
                    item { ActivityReadField("Σχόλιο", item.webNoteParts().comment) }
                } else {
                    item { ActivityReadField("Σημείωση", item.note.ifBlank { "Χωρίς σημείωση" }) }
                }
                item.legacyHistoryLabel()?.let { label ->
                    item { ActivityReadField("Προέλευση", label) }
                }
                if (item.hasReviewedClassification) {
                    item { ActivityReadField("Αρχικός τύπος καταχώρισης", item.typeLabel) }
                    item { ActivityReadField("Αρχικό ποσό καταχώρισης",
                        amountVisibilityText(formatSignedEuro(item.amount), amountsVisible)) }
                }
                item.cardLabel?.takeIf(String::isNotBlank)?.let { cardLabel ->
                    item { ActivityReadField(if (item.isCanonicalCreditHistory) "Πιστωτικό ιστορικό" else "Συνδεδεμένη κάρτα", cardLabel) }
                }
                item.sharedPurchase?.let { group ->
                    group.person?.let { person -> item(key = "shared-person") { ActivityReadField("Πρόσωπο", person) } }
                    if (!group.immediate) {
                        item(key = "shared-returns") { ActivityReadField("Συνδεδεμένες επιστροφές", group.repaymentIds.size.toString()) }
                        item(key = "shared-outstanding") { ActivityReadField("Υπόλοιπο μετά τις καταχωρισμένες επιστροφές", amountVisibilityText(
                            formatActivityPartEuro(group.linkedOutstandingCents / 100.0), amountsVisible)) }
                    }
                    if (group.ownNote != null && group.ownNote != group.rootNote && group.ownNote.isNotBlank()) {
                        item(key = "shared-own-note") { ActivityReadField("Σημείωση προσωπικού εξόδου", group.ownNote) }
                    }
                    item(key = "shared-leg-heading") {
                        Text("Πραγματικές κινήσεις λογαριασμών", style = MaterialTheme.typography.titleSmall)
                    }
                    items(count = group.legs.size, key = { "shared-leg-$it" }) { index ->
                        val leg = group.legs[index]
                        ActivityReadField("${leg.roleLabel} · ${leg.accountLabel}",
                            amountVisibilityText(formatSignedEuro(leg.cents / 100.0), amountsVisible))
                    }
                    item(key = "shared-provenance") { ActivityReadField("Προέλευση", "Συνδεδεμένες εγγραφές του κοινού καθολικού") }
                }
                item.sharedAdvanceRootId?.let {
                    item(key = "shared-repayment-link") {
                        ActivityReadField("Προέλευση", "Ρητά συνδεδεμένη επιστροφή προκαταβολής")
                        item.sharedPartyName?.let { person -> ActivityReadField("Πρόσωπο", person) }
                    }
                }
                item.linkedFeeGroup?.let { group ->
                    item(key = "linked-fee-details") {
                        if (item.id == group.principalId) {
                            ActivityReadField("Συνδεδεμένη προμήθεια",
                                amountVisibilityText(formatActivityPartEuro(group.fee.number("amount") ?: 0.0), amountsVisible))
                        } else {
                            ActivityReadField("Συνδεδεμένη κίνηση",
                                group.principal.string("note")?.lineSequence()?.firstOrNull()?.takeIf(String::isNotBlank)
                                    ?: "Κύρια μεταφορά / πληρωμή")
                        }
                    }
                }
                if (item.linkedFeeInvalid) {
                    item(key = "linked-fee-warning") {
                        Text("Η σύνδεση προμήθειας χρειάζεται έλεγχο. Η κίνηση είναι μόνο για προβολή.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (item.fundingSources.isNotEmpty()) {
                    item(key = "funding-heading") {
                        Text(
                            "Πηγές πληρωμής · ${item.fundingSources.size}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = MyFinHubSpacing.md),
                        )
                    }
                    items(count = item.fundingSources.size, key = { "funding-source-$it" }) { index ->
                        val source = item.fundingSources[index]
                        ActivityReadField(source.label,
                            amountVisibilityText(formatActivityPartEuro(source.amount), amountsVisible))
                    }
                }
                if ((item.ledgerKind == "split" || item.sharedPurchase != null) && item.splitParts.isNotEmpty()) {
                    item(key = "split-heading") {
                        Text(
                            (if (item.sharedPurchase != null) "Προσωπικά έξοδα" else "Ανάλυση σύνθετης κίνησης") +
                                " · ${item.splitParts.size} μέρη",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = MyFinHubSpacing.md),
                        )
                    }
                    items(count = item.splitParts.size, key = { "split-part-$it" }) { index ->
                        val part = item.splitParts[index]
                        val partDescription: @Composable (Modifier) -> Unit = { modifier ->
                            Column(
                                modifier = modifier,
                                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                            ) {
                                Text(part.displayLabel, style = MaterialTheme.typography.bodyLarge)
                                part.reviewedKindLabel?.let { label ->
                                    Text(label, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                // An unlabeled part already uses the category path as its
                                // primary title; don't duplicate it in the same row.
                                if (part.displayLabel != part.categoryPath) {
                                    Text(
                                        part.categoryPath,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        val partAmount: @Composable () -> Unit = {
                            Text(
                                amountVisibilityText(formatActivityPartEuro(part.amount), amountsVisible),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        if (largeFont) {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = MyFinHubSpacing.sm),
                                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                            ) {
                                partDescription(Modifier.fillMaxWidth())
                                partAmount()
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = MyFinHubSpacing.sm),
                                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                partDescription(Modifier.weight(1f))
                                partAmount()
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                item(key = "actions") {
                    Column(
                        modifier = Modifier.padding(top = MyFinHubSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                    ) {
                        if (item.recurringCycleProtected && !item.sharedPurchaseReadOnly && !item.isUnsupportedCanonicalEvent) {
                            RecurringCycleActivityControls(item,accountOptions,amountsVisible,recurringCycleActionsBlocked,onManageRecurringCycle)
                        } else if (item.isUnsupportedCanonicalEvent) {
                            Text(if (item.canonicalKind == "loan_payment") LOAN_PAYMENT_READ_ONLY_MESSAGE else UNSUPPORTED_CANONICAL_EVENT_MESSAGE,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (item.sharedPurchaseReadOnly && item.sharedPurchaseReview != null && onManageSharedPurchase != null) {
                            SharedPurchaseActivityControls(item,accountOptions,sharedPurchaseCategories,counterpartyRows,
                                amountsVisible,sharedPurchaseActionsBlocked,onManageSharedPurchase)
                        } else if (item.sharedPurchaseReadOnly) {
                            Text(
                                if (item.sharedPurchase != null || item.sharedAdvanceRootId != null)
                                    "Η συνδεδεμένη κίνηση είναι μόνο για προβολή έως την ενεργοποίηση της συμβατής αποθήκευσης."
                                else "Η σύνδεση ομαδοποιημένης πληρωμής χρειάζεται έλεγχο. Η κίνηση είναι μόνο για προβολή.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (item.isCanonicalCreditHistory) {
                            if (onOpenCreditContext != null && item.creditContextCardId != null) {
                                OutlinedButton(onClick = onOpenCreditContext,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                        .testTag("activity_open_credit_context")) {
                                    Text("Προβολή πιστωτικής κάρτας")
                                }
                            } else {
                                Text("Ιστορική κίνηση μόνο για προβολή. Δεν υπάρχει διαθέσιμη ενεργή πιστωτική κάρτα.",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        } else if (item.pendingSync) {
                            Text(
                                "Η κίνηση έχει εκκρεμή αλλαγή. Η επεξεργασία και η διαγραφή ενεργοποιούνται μετά την επιβεβαίωση ή την ασφαλή αναίρεση της τοπικής αλλαγής.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Button(
                                onClick = onEdit,
                                enabled = !mutationBlocked,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            ) {
                                Text("Επεξεργασία")
                            }
                            TextButton(
                                onClick = {
                                    deleteGroupJson = item.linkedFeeGroup?.toJson()?.toString().orEmpty()
                                    confirmDelete = true
                                },
                                enabled = !mutationBlocked,
                                modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
                            ) {
                                Text(
                                    "Διαγραφή κίνησης",
                                    color = if (!mutationBlocked) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                )
                            }
                        }
                        if (item.sharedPurchase != null) {
                            Text("Μόνο το προσωπικό μέρος προσμετράται στα έξοδα.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (item.ledgerKind == "transfer") {
                            Text(
                                "Η εσωτερική μεταφορά δεν μετρά ως έσοδο ή έξοδο.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    val deleteItem = item
    if (confirmDelete && deleteItem != null && !deleteItem.pendingSync && !deleteItem.sharedPurchaseReadOnly && !deleteItem.recurringCycleProtected && !deleteItem.isCanonicalCreditHistory && !deleteItem.isUnsupportedCanonicalEvent && !mutationBlocked) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Διαγραφή κίνησης;") },
            text = {
                Text(
                    if (deleteGroup != null && deleteItem.id == deleteGroup.principalId) {
                        "Θα διαγραφούν η κύρια κίνηση και η συνδεδεμένη προμήθεια μαζί. Δεν ακυρώνει συναλλαγή στην τράπεζα."
                    } else if (deleteGroup != null) {
                        "Θα διαγραφεί μόνο η προμήθεια. Η κύρια κίνηση παραμένει. Δεν ακυρώνει συναλλαγή στην τράπεζα."
                    } else if (deleteItem.isLegacyTransaction) {
                        "Η «${deleteItem.webLedgerDisplayTitle()}» θα εξαιρεθεί από υπολογισμούς και λίστες μέσω tombstone. " +
                            "Η αρχική εισαγόμενη εγγραφή παραμένει ανέπαφη. Δεν ακυρώνει συναλλαγή στην τράπεζα."
                    } else {
                        "Η «${deleteItem.webLedgerDisplayTitle()}» θα αφαιρεθεί από τα οικονομικά δεδομένα του MyFinHub και θα επανυπολογιστούν τα σχετικά υπόλοιπα. Δεν ακυρώνει συναλλαγή στην τράπεζα."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        if (!mutationBlocked && !deleteItem.pendingSync && deleteGroupCurrent && (deleteGroup == null || onDeleteLinkedFee != null)) {
                            deleteRequested = true
                            if (deleteGroup != null) requireNotNull(onDeleteLinkedFee)(deleteGroup) else onDelete()
                        }
                    },
                    enabled = !mutationBlocked && (deleteGroup == null || onDeleteLinkedFee != null),
                ) { Text("Διαγραφή") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Ακύρωση") }
            },
        )
    }
}

@Composable
private fun ActivityReadField(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = MyFinHubSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun ActivityEditScreen(
    item: ActivityItem?,
    categoryOptions: List<ActivityCategoryOption>,
    accountOptions: List<ActivityAccountOption> = emptyList(),
    incomeCategoryOptions: List<ActivityCategoryOption> = emptyList(),
    expenseCategoryOptions: List<ActivityCategoryOption> = emptyList(),
    categoryGlyphOverrides: Map<String, String> = emptyMap(),
    mutationInFlight: Boolean,
    mutationBlocked: Boolean,
    onBack: () -> Unit,
    onSave: (String, String, String, String, ActivityLegacyEdit?) -> Unit,
    onSaved: () -> Unit,
    expenseFundingChoices: List<Pair<String, String>> = emptyList(),
    expenseCorrectionCompletion: Long = 0,
    onSaveExpense: ((String, String, String, String, CanonicalExpenseCorrection) -> Unit)? = null,
    onSaveLinkedFee: ((String, String, String, String, CanonicalLinkedFeeGroup) -> Unit)? = null,
    eventAccountOptions: List<QuickEntryAccountOption> = emptyList(),
    eventPaymentSourceIds: Map<String, Set<String>> = emptyMap(),
    onSaveEvent: ((String, String, String, String, CanonicalEventCorrection) -> Unit)? = null,
    onSaveLinkedFeeFinancial: ((String, String, String, String, CanonicalLinkedFeeGroup, CanonicalLinkedFeeCorrection) -> Unit)? = null,
    reconciliationDocument: CanonicalFinanceDocument? = null,
) {
    if (item == null) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { MyFinHubScreenHeader(title = "Επεξεργασία κίνησης", navigation = { MyFinHubBackButton(onBack) }) },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(MyFinHubDesignMetrics.screenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
            ) {
                Text("Η κίνηση δεν είναι πλέον διαθέσιμη.")
                OutlinedButton(onClick = onBack) { Text("Επιστροφή") }
            }
        }
        return
    }

    var saveRequested by rememberSaveable(item.id) { mutableStateOf(false) }
    val amountsVisible = rememberAmountVisibilityPreference()
    // UI state may contain synthetic or malformed duplicate option IDs; never
    // make a legacy finance override payable through an ambiguous identity.
    val eligibleAccounts = remember(accountOptions) {
        selectableLegacyActivityAccounts(accountOptions)
    }
    val eligibleAccountChoices = remember(accountOptions) {
        selectableLegacyActivityAccountChoices(accountOptions)
    }

    if (item.pendingSync && !saveRequested) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { MyFinHubScreenHeader(title = "Επεξεργασία κίνησης", navigation = { MyFinHubBackButton(onBack) }) },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(MyFinHubDesignMetrics.screenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
            ) {
                Text("Η κίνηση έχει εκκρεμή αλλαγή και δεν μπορεί να επεξεργαστεί ακόμη.")
                OutlinedButton(onClick = onBack) { Text("Επιστροφή") }
            }
        }
        return
    }

    var date by rememberSaveable(item.id) { mutableStateOf(item.rawDate.take(10)) }
    var note by rememberSaveable(item.id) { mutableStateOf(item.note) }
    var category by rememberSaveable(item.id) { mutableStateOf(item.category.orEmpty()) }
    var subcategory by rememberSaveable(item.id) { mutableStateOf(item.subcategory.orEmpty()) }
    val isLegacy = item.isLegacyTransaction
    val expectedGroupJson = rememberSaveable(item.id) { item.linkedFeeGroup?.toJson()?.toString().orEmpty() }
    val expectedGroup = remember(expectedGroupJson) {
        runCatching { CanonicalLinkedFeeGroup.fromJson(Json.parseToJsonElement(expectedGroupJson) as JsonObject) }.getOrNull()
    }
    val groupChanged = if (expectedGroup == null) item.linkedFeeGroup != null
        else item.linkedFeeGroup?.matches(expectedGroup) != true
    var requestedLinkedFee by rememberSaveable(item.id) { mutableStateOf(false) }
    var requestedLinkedFinancial by rememberSaveable(item.id) { mutableStateOf(false) }
    val originalLinkedFields = remember(expectedGroup) { expectedGroup?.financialCorrectionFields() }
    val editLinkedFinancial = !isLegacy && onSaveLinkedFeeFinancial != null && originalLinkedFields != null
    var feeAmountText by rememberSaveable(item.id) {
        mutableStateOf(originalLinkedFields?.feeAmount?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
    }
    val feeCents = feeAmountText.toCurrencyCentsOrNull()?.takeIf { it in 1L..MAX_SAFE_CANONICAL_CENTS }
    val feeDirty = editLinkedFinancial && feeCents?.let(::centsToMoney) != originalLinkedFields?.feeAmount

    // Capture once, including across saved-instance restoration: a refreshed Web
    // revision must not silently become the expected version of an open editor.
    val expectedExpenseJson = rememberSaveable(item.id) {
        item.expenseCorrectionSnapshot?.toString().orEmpty()
    }
    val expectedExpense = remember(expectedExpenseJson) {
        runCatching { Json.parseToJsonElement(expectedExpenseJson) as JsonObject }.getOrNull()
    }
    val originalExpenseSources = remember(expectedExpense) {
        expectedExpense?.let(::canonicalExpenseCorrectionSources).orEmpty()
    }
    val editExpense = !isLegacy && expectedGroup == null && onSaveExpense != null && originalExpenseSources.isNotEmpty()
    var expenseKeys by rememberSaveable(item.id) {
        mutableStateOf(ArrayList(originalExpenseSources.map { "${it.kind}:${it.sourceId}" }))
    }
    var expenseAmounts by rememberSaveable(item.id) {
        mutableStateOf(ArrayList(originalExpenseSources.map {
            String.format(Locale.US, "%.2f", it.amount)
        }))
    }
    var requestedExpenseCorrection by rememberSaveable(item.id) { mutableStateOf(false) }
    var requestedExpenseCompletion by rememberSaveable(item.id) { mutableStateOf(0L) }
    val correctedSources = activityExpenseFundingDraft(expenseKeys, expenseAmounts,
        expenseFundingChoices.map { it.first }.toSet())
    // Historical inactive sources do not prevent an otherwise metadata-only edit.
    val draftSources = activityExpenseFundingDraft(expenseKeys, expenseAmounts, expenseKeys.toSet())
    val expenseDirty = editExpense && draftSources != originalExpenseSources
    val expenseVersionChanged = editExpense && (item.expenseCorrectionSnapshot?.let { current ->
        expectedExpense?.let { sameExpenseSnapshot(current, it) }
    } != true)
    val needsExpenseCorrection = expenseDirty || (editExpense &&
        originalExpenseSources.any { it.kind == "credit" } &&
        date != expectedExpense?.get("date")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content })
    val expectedEventJson = rememberSaveable(item.id) { item.eventCorrectionSnapshot?.toString().orEmpty() }
    val expectedEvent = remember(expectedEventJson, expectedGroup, editLinkedFinancial) {
        if (editLinkedFinancial) expectedGroup?.principal
        else runCatching { Json.parseToJsonElement(expectedEventJson) as JsonObject }.getOrNull()
    }
    val originalEventFields = remember(expectedEvent) { expectedEvent?.let(::canonicalEventCorrectionFields) }
    val eventKind = expectedEvent?.string("kind").orEmpty()
    val editEvent = editLinkedFinancial ||
        (!isLegacy && expectedGroup == null && onSaveEvent != null && originalEventFields != null &&
            (eventKind != "reconciliation" || reconciliationDocument != null))
    val editReconciliation = editEvent && eventKind == "reconciliation"
    val editLoan = editEvent && expectedEvent?.string("loanId") != null
    val editLoanInstallments = editLoan && eventKind != "transfer"
    val expectedScheduledJson = rememberSaveable(item.id) { item.scheduledCorrectionSnapshot?.toString().orEmpty() }
    val expectedScheduled = remember(expectedScheduledJson) {
        runCatching { Json.parseToJsonElement(expectedScheduledJson) as JsonObject }.getOrNull()
    }
    val editScheduled = editEvent && expectedScheduled != null
    val editRecurring = editEvent && expectedEvent?.string("recurringId") != null
    val planDateReadOnly = item.linkedPlanPayment && !editScheduled && !editRecurring
    val loanDateReadOnly = item.linkedLoanPayment && !editLoan
    val reconciliationDateReadOnly = !isLegacy && item.canonicalKind == "reconciliation" && !editReconciliation
    val editSingleExpense = editEvent && eventKind == "expense"
    var installmentCountText by rememberSaveable(item.id) {
        mutableStateOf(originalEventFields?.installmentCount?.toString().orEmpty())
    }
    val loanCount = installmentCountText.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it > 0 }
    val loanCountValid = !editLoanInstallments || loanCount != null
    val loanNoteValid = when {
        editLoan && eventKind == "transfer" -> isRecognizedLoanReturnNote(note)
        loanDateReadOnly && item.canonicalKind == "transfer" ->
            isRecognizedLoanReturnNote(note) == isRecognizedLoanReturnNote(item.note)
        else -> true
    }
    val fixedStatement = eventKind == "card_payment" && expectedEvent?.string("statementId") != null
    val fixedPerson = expectedEvent?.string("counterpartyId") != null
    var eventAmountText by rememberSaveable(item.id) {
        mutableStateOf(originalEventFields?.amount?.let { String.format(Locale.US, "%.2f",it) }.orEmpty())
    }
    var eventAccount by rememberSaveable(item.id) { mutableStateOf(originalEventFields?.accountId.orEmpty()) }
    var eventFrom by rememberSaveable(item.id) { mutableStateOf(originalEventFields?.fromAccountId.orEmpty()) }
    var eventTo by rememberSaveable(item.id) { mutableStateOf(originalEventFields?.toAccountId.orEmpty()) }
    var eventCard by rememberSaveable(item.id) { mutableStateOf(originalEventFields?.cardId.orEmpty()) }
    var eventPerson by rememberSaveable(item.id) { mutableStateOf(originalEventFields?.person.orEmpty()) }
    var eventDueDate by rememberSaveable(item.id) { mutableStateOf(originalEventFields?.expectedReturnDate.orEmpty()) }
    // The historical event records a delta, not the bank's actual statement balance.
    // Require a freshly entered actual balance for financial corrections.
    var verifiedBalanceText by rememberSaveable(item.id) { mutableStateOf("") }
    var statementMovementText by rememberSaveable(item.id) { mutableStateOf("") }
    val verifiedBalanceCents = verifiedBalanceText.toCurrencyCentsOrNull()
    val statementMovementCents = statementMovementText.toCurrencyCentsOrNull()
    val reconciliationPreview = remember(reconciliationDocument, editReconciliation, eventAccount, date,
        verifiedBalanceCents, statementMovementCents, item.id) {
        if (editReconciliation) runCatching {
            requireNotNull(reconciliationDocument).manualReconciliationPreview(eventAccount, date,
                verifiedBalanceCents, statementMovementCents, editingEventId = item.id)
        }.getOrNull() else null
    }
    val reconciliationOriginalMatches = item.eventCorrectionSnapshot?.let { current ->
        expectedEvent?.let { sameExpenseSnapshot(current, it) }
    } == true
    val reconciliationInputsMatch = reconciliationPreview != null && verifiedBalanceCents != null &&
        reconciliationOriginalMatches &&
        (statementMovementText.isBlank() || statementMovementCents?.let { it in 1..MAX_SAFE_CANONICAL_CENTS } == true)
    // Reset synchronously when the reviewed evidence changes. A delayed
    // effect for an older preview must never clear a newer explicit tap.
    var reviewedReconciliation by remember(item.id, reconciliationPreview, reconciliationInputsMatch) {
        mutableStateOf<CanonicalReconciliationPreview?>(null)
    }
    val reconciliationConfirmed = reconciliationInputsMatch && reviewedReconciliation == reconciliationPreview &&
        reconciliationPreview?.problem(true) == null
    val reconciliationFinancialChange = editReconciliation &&
        (verifiedBalanceText.isNotBlank() || statementMovementText.isNotBlank() ||
            eventAccount != originalEventFields?.accountId || date != expectedEvent?.string("date"))
    var requestedReconciliationDelta by rememberSaveable(item.id) { mutableStateOf<Long?>(null) }
    var requestedReconciliationAccount by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedEventCorrection by rememberSaveable(item.id) { mutableStateOf(false) }
    val originalParts = originalEventFields?.parts.orEmpty()
    val editSplit = editEvent && eventKind == "split"
    var splitIds by rememberSaveable(item.id) { mutableStateOf(ArrayList(originalParts.map { it.id })) }
    var splitLabels by rememberSaveable(item.id) { mutableStateOf(ArrayList(originalParts.map { it.label })) }
    var splitCategories by rememberSaveable(item.id) { mutableStateOf(ArrayList(originalParts.map { it.category })) }
    var splitSubcategories by rememberSaveable(item.id) {
        mutableStateOf(ArrayList(originalParts.map { it.subcategory.orEmpty() }))
    }
    var splitAmounts by rememberSaveable(item.id) {
        mutableStateOf(ArrayList(originalParts.map { String.format(Locale.US, "%.2f", it.amount) }))
    }
    // A split total is derived from the exact per-part cents, never entered separately.
    val splitDraft = if (editSplit) runCatching {
        splitIds.mapIndexed { index, id ->
            val cents = requireNotNull(splitAmounts[index].toCurrencyCentsOrNull()
                ?.takeIf { it in 1L..MAX_SAFE_CANONICAL_CENTS })
            CanonicalTransactionSplitDraft(id, splitLabels[index].trim(), splitCategories[index],
                splitSubcategories[index].trim().takeIf(String::isNotBlank), centsToMoney(cents))
        }.also { canonicalSplitCorrectionTotal(it) }
    }.getOrNull() else null
    val eventCents = when {
        editReconciliation && reconciliationFinancialChange -> reconciliationPreview?.differenceCents
            ?.let { kotlin.math.abs(it) }?.takeIf { it > 0L }
        editSplit -> splitDraft?.let(::canonicalSplitCorrectionTotal)
        else -> eventAmountText.toCurrencyCentsOrNull()?.takeIf { it in 1L..MAX_SAFE_CANONICAL_CENTS }
    }
    val eventDraft = if (editReconciliation && !reconciliationFinancialChange) originalEventFields
        else eventCents?.let { cents ->
        CanonicalEventCorrectionFields(
            amount = centsToMoney(cents),
            accountId = eventAccount.takeIf { eventKind in ordinaryEventAccountKinds || editSingleExpense || editReconciliation },
            fromAccountId = eventFrom.takeIf { eventKind in ordinaryEventTransferKinds || eventKind == "card_payment" },
            toAccountId = eventTo.takeIf { eventKind in ordinaryEventTransferKinds },
            cardId = eventCard.takeIf { !editLoan && eventKind in ordinaryEventCardKinds },
            person = eventPerson.trim().takeIf { eventKind in setOf("lending","repayment") },
            expectedReturnDate = eventDueDate.trim().takeIf { eventKind == "lending" && it.isNotBlank() },
            parts = splitDraft.orEmpty(),
            installmentCount = loanCount.takeIf { editLoanInstallments },
        )
    }
    val eventDirty = editEvent && (eventDraft != originalEventFields || reconciliationFinancialChange)
    val scheduledVersionMatches = if (expectedScheduled == null) item.scheduledCorrectionSnapshot == null
        else item.scheduledCorrectionSnapshot?.let { sameExpenseSnapshot(it, expectedScheduled) } == true
    val eventVersionChanged = editEvent && !editLinkedFinancial && (item.eventCorrectionSnapshot?.let { current ->
        expectedEvent?.let { sameExpenseSnapshot(current,it) }
    } != true || !scheduledVersionMatches)
    val eventFinancialChange = editEvent && (eventDirty || date != expectedEvent?.string("date"))
    val linkedFinancialChange = editLinkedFinancial && (eventFinancialChange || feeDirty)
    val linkedDraft = if (editLinkedFinancial && eventDraft != null && eventCents != null && feeCents != null &&
        eventCents <= MAX_SAFE_CANONICAL_CENTS - feeCents)
        CanonicalLinkedFeeCorrection(eventDraft, centsToMoney(feeCents)) else null
    val eventAccounts = eventAccountOptions.filter { option ->
        option.id.isNotBlank() && option.id == option.id.trim() && option.kind != "credit" &&
            eventAccountOptions.count { it.id == option.id } == 1
    }
    val eventSourceChoices = eligibleAccountChoices.filter { (id,_) ->
        eventAccounts.any { it.id == id && (eventKind != "saving_cash_offset" || it.isSavingContributionSource) } &&
            (editLoan || eventKind != "card_payment" || id in eventPaymentSourceIds[eventCard].orEmpty())
    }
    val eventTargetChoices = eligibleAccountChoices.filter { (id,_) ->
        eventAccounts.any { it.id == id && (eventKind != "withdrawal" || it.kind == "cash") &&
            ((eventKind != "saving_cash_offset" && !editLoan) || it.isSavingsDestination) } && id != eventFrom
    }
    val eventCards = expenseFundingChoices.filter { it.first.startsWith("credit:") }
        .map { it.first.removePrefix("credit:") to it.second }
    val eventRouteValid = when {
        editReconciliation || editSingleExpense -> eventSourceChoices.any { it.first == eventAccount }
        editLoan && eventKind == "card_payment" -> eventSourceChoices.any { it.first == eventFrom }
        eventKind in ordinaryEventAccountKinds -> eventSourceChoices.any { it.first == eventAccount }
        eventKind in ordinaryEventTransferKinds -> eventSourceChoices.any { it.first == eventFrom } &&
            eventTargetChoices.any { it.first == eventTo }
        eventKind == "card_purchase" -> eventCards.any { it.first == eventCard }
        eventKind == "card_payment" -> eventCards.any { it.first == eventCard } &&
            eventSourceChoices.any { it.first == eventFrom }
        else -> false
    }
    val validPerson = eventKind !in setOf("lending","repayment") || (eventPerson.isNotBlank() &&
        (!fixedPerson || eventPerson.trim() == originalEventFields?.person))
    val validDue = eventKind != "lending" || eventDueDate.isBlank() ||
        runCatching { LocalDate.parse(eventDueDate.trim()) >= LocalDate.parse(date) }.getOrDefault(false)
    val eventValid = !(eventFinancialChange || linkedFinancialChange) || (eventDraft != null && eventRouteValid &&
        validPerson && validDue && (!fixedStatement || eventCard == originalEventFields?.cardId) &&
        (!editReconciliation || reconciliationConfirmed))
    val initialLegacyType = rememberSaveable(item.id) { item.canonicalKind }
    val initialLegacyAmountText = rememberSaveable(item.id) {
        (if (item.canonicalKind == "expense") -item.amount else item.amount).toString()
    }
    var legacyType by rememberSaveable(item.id) { mutableStateOf(initialLegacyType) }
    var legacyAmountText by rememberSaveable(item.id) { mutableStateOf(initialLegacyAmountText) }
    var legacyAccountId by rememberSaveable(item.id) {
        mutableStateOf(item.accountId.orEmpty())
    }
    var legacyFromAccountId by rememberSaveable(item.id) {
        mutableStateOf(item.fromAccountId ?: item.accountId.orEmpty())
    }
    var legacyToAccountId by rememberSaveable(item.id) {
        mutableStateOf(item.toAccountId.orEmpty())
    }
    var requestedLegacyType by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedLegacyAmount by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedLegacyAccountId by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedLegacyFromAccountId by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedLegacyToAccountId by rememberSaveable(item.id) { mutableStateOf("") }
    var discardDialogOpen by rememberSaveable(item.id) { mutableStateOf(false) }
    var observedMutationInFlight by rememberSaveable(item.id) { mutableStateOf(false) }
    var requestedDate by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedNote by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedCategory by rememberSaveable(item.id) { mutableStateOf("") }
    var requestedSubcategory by rememberSaveable(item.id) { mutableStateOf("") }

    val selectableCategories = if (isLegacy && legacyType != item.canonicalKind) {
        if (legacyType == "income") incomeCategoryOptions else expenseCategoryOptions
    } else categoryOptions
    val effectiveCategoryOptions = buildList {
        addAll(selectableCategories)
        // Preserve an imported category only while its event type is unchanged.
        // After expense → income (or vice versa), an old foreign category must
        // not be reintroduced to the opposite taxonomy's picker.
        if (!isLegacy || legacyType == item.canonicalKind) {
            item.category?.takeIf(String::isNotBlank)?.let { current ->
                if (none { it.name == current }) {
                    add(ActivityCategoryOption(current, listOfNotNull(item.subcategory)))
                }
            }
        }
    }
    val subcategoryOptions = effectiveCategoryOptions.firstOrNull { it.name == category }?.subcategories.orEmpty()
    val parsedDate = runCatching { LocalDate.parse(date) }.getOrNull()
    val dateError = date.isNotBlank() && parsedDate == null
    val originalLegacyAmount = if (item.canonicalKind == "expense") -item.amount else item.amount
    val preserveLegacyAmount = legacyType == initialLegacyType && legacyAmountText == initialLegacyAmountText &&
        item.canonicalKind == initialLegacyType && originalLegacyAmount.toString() == initialLegacyAmountText
    val parsedLegacyAmount = if (preserveLegacyAmount) originalLegacyAmount
        else legacyAmountText.toCurrencyCentsOrNull()?.div(100.0)
    val legacyAmountProblem = when {
        parsedLegacyAmount == null || !parsedLegacyAmount.isFinite() ->
            "Συμπλήρωσε έγκυρο ποσό με έως δύο δεκαδικά ψηφία."
        legacyType == "adjustment" && parsedLegacyAmount == 0.0 ->
            "Η διόρθωση δεν μπορεί να έχει μηδενικό ποσό."
        legacyType != "adjustment" && parsedLegacyAmount <= 0.0 ->
            "Συμπλήρωσε έγκυρο ποσό μεγαλύτερο από μηδέν."
        else -> null
    }
    val legacyAmountValid = legacyAmountProblem == null
    val legacyAccountValid = if (legacyType == "transfer") {
        legacyFromAccountId != legacyToAccountId &&
            eligibleAccounts.any { it.id == legacyFromAccountId } &&
            eligibleAccounts.any { it.id == legacyToAccountId }
    } else eligibleAccounts.any { it.id == legacyAccountId }
    val legacyDirty = isLegacy && (
        legacyType != item.canonicalKind ||
            parsedLegacyAmount != originalLegacyAmount ||
            (if (legacyType == "transfer") {
                legacyFromAccountId != item.fromAccountId || legacyToAccountId != item.toAccountId
            } else legacyAccountId != item.accountId)
        )
    val dirty = date != item.rawDate.take(10) ||
        note != item.note ||
        category != item.category.orEmpty() ||
        subcategory != item.subcategory.orEmpty() || legacyDirty || expenseDirty || eventDirty || feeDirty
    // Imported and canonical transactions may have no description; account/date/
    // category corrections must not force the owner to fabricate a note.
    val valid = parsedDate != null &&
        (!isLegacy || (legacyAmountValid && legacyAccountValid)) &&
        (!editExpense || !expenseVersionChanged) && (!needsExpenseCorrection || correctedSources != null) &&
        !groupChanged && !item.linkedFeeInvalid && !item.sharedPurchaseReadOnly && !item.recurringCycleProtected && !item.isUnsupportedCanonicalEvent && (expectedGroup == null || onSaveLinkedFee != null) &&
        !eventVersionChanged && eventValid && loanCountValid && loanNoteValid &&
        (!(loanDateReadOnly || planDateReadOnly || reconciliationDateReadOnly) || date == item.rawDate.take(10)) && (!linkedFinancialChange || linkedDraft != null)

    val saveBusy = mutationInFlight || (saveRequested && !mutationBlocked)
    val saveHint = when {
        saveBusy -> null
        item.pendingSync -> "Περίμενε να ολοκληρωθεί ο συγχρονισμός της κίνησης."
        mutationBlocked -> "Χρειάζεται επίλυση του σφάλματος συγχρονισμού."
        parsedDate == null -> "Συμπλήρωσε έγκυρη ημερομηνία."
        isLegacy && !legacyAmountValid -> legacyAmountProblem
        isLegacy && !legacyAccountValid -> "Επίλεξε τους κατάλληλους λογαριασμούς."
        groupChanged -> "Η συνδεδεμένη κίνηση άλλαξε. Άνοιξε ξανά την κίνηση."
        expenseVersionChanged -> "Η αγορά άλλαξε. Άνοιξε ξανά την κίνηση."
        eventVersionChanged -> "Η κίνηση άλλαξε. Άνοιξε ξανά την κίνηση."
        linkedFinancialChange && linkedDraft == null -> "Έλεγξε τα δύο θετικά ακριβή ποσά και το σύνολο της χρέωσης."
        !loanCountValid -> "Συμπλήρωσε θετικό ακέραιο πλήθος δόσεων."
        !loanNoteValid -> "Η περιγραφή πρέπει να διατηρεί την αναγνώριση επιστροφής δανείου."
        editReconciliation && reconciliationFinancialChange && !eventValid ->
            if (!reconciliationInputsMatch) "Συμπλήρωσε έγκυρο πραγματικό υπόλοιπο και προαιρετικό ποσό αναζήτησης."
            else reconciliationPreview?.problem(reconciliationConfirmed) ?: "Έλεγξε ξανά τη συμφωνία."
        editSplit && !eventValid -> "Έλεγξε τον λογαριασμό και τουλάχιστον δύο μέρη με θετικά ακριβή ποσά."
        !eventValid -> "Έλεγξε το θετικό ακριβές ποσό, τους διαθέσιμους λογαριασμούς και τα στοιχεία κίνησης."
        needsExpenseCorrection && correctedSources == null -> "Επίλεξε διαφορετικές διαθέσιμες πηγές με θετικά ακριβή ποσά (έως μία πιστωτική)."
        !dirty -> "Δεν υπάρχουν αλλαγές για αποθήκευση."
        else -> null
    }

    val requestBack = {
        when {
            mutationInFlight || (saveRequested && !mutationBlocked) -> Unit
            dirty -> discardDialogOpen = true
            else -> onBack()
        }
    }
    BackHandler(onBack = requestBack)

    LaunchedEffect(
        item.rawDate,
        item.note,
        item.category,
        item.subcategory,
        mutationInFlight,
        saveRequested,
        requestedDate,
        requestedNote,
        requestedCategory,
        requestedSubcategory,
        requestedLegacyType,
        requestedLegacyAmount,
        requestedLegacyAccountId,
        requestedLegacyFromAccountId,
        requestedLegacyToAccountId,
        item.expenseCorrectionSnapshot,
        requestedExpenseCorrection,
        item.linkedFeeGroup,
        requestedLinkedFee,
        requestedLinkedFinancial,
        item.eventCorrectionSnapshot,
        item.scheduledCorrectionSnapshot,
        requestedEventCorrection,
        expenseCorrectionCompletion,
    ) {
        val expensePersisted = !requestedExpenseCorrection ||
            (item.expenseCorrectionSnapshot?.let(::canonicalExpenseCorrectionSources) == draftSources &&
                draftSources != null && item.expenseCorrectionSnapshot != expectedExpense)
        val legacyPersisted = !isLegacy || (
            item.canonicalKind == requestedLegacyType &&
                requestedLegacyAmount.toDoubleOrNull()?.let {
                    it == (if (item.canonicalKind == "expense") -item.amount else item.amount)
                } == true &&
                (if (requestedLegacyType == "transfer") {
                    item.fromAccountId == requestedLegacyFromAccountId &&
                        item.toAccountId == requestedLegacyToAccountId
                } else item.accountId == requestedLegacyAccountId)
        )
        val linkedPersisted = !requestedLinkedFee || item.linkedFeeGroup?.let { actual ->
            actual.ids == expectedGroup?.ids &&
                actual.principal.string("date") == requestedDate && actual.fee.string("date") == requestedDate &&
                expectedGroup?.let { !actual.matches(it) } == true &&
                (!requestedLinkedFinancial || actual.financialCorrectionFields() == linkedDraft)
        } == true
        val eventPersisted = !requestedEventCorrection ||
            (item.eventCorrectionSnapshot != null && item.eventCorrectionSnapshot != expectedEvent &&
                scheduledVersionMatches && if (editReconciliation) {
                    reconciliationCorrectionDelta(item.eventCorrectionSnapshot) == requestedReconciliationDelta &&
                        item.eventCorrectionSnapshot.string("accountId") == requestedReconciliationAccount
                } else item.eventCorrectionSnapshot.let(::canonicalEventCorrectionFields) == eventDraft && eventDraft != null)
        val financialRequest = requestedExpenseCorrection || requestedLinkedFee || requestedEventCorrection
        val expenseAttemptFinished = !financialRequest ||
            (!mutationInFlight && expenseCorrectionCompletion != requestedExpenseCompletion)
        val persisted = saveRequested && expenseAttemptFinished &&
            (!financialRequest || !mutationBlocked) &&
            item.rawDate.take(10) == requestedDate &&
            item.note == requestedNote &&
            item.category.orEmpty() == requestedCategory &&
            item.subcategory.orEmpty() == requestedSubcategory && legacyPersisted && expensePersisted && linkedPersisted && eventPersisted
        when {
            persisted -> {
                saveRequested = false
                observedMutationInFlight = false
                onSaved()
            }
            // A synchronous mutation rejection can block before any in-flight
            // callback. Release the submit lock so Back/Discard still works.
            saveRequested && !mutationInFlight &&
                (mutationBlocked || (financialRequest && expenseAttemptFinished)) -> {
                saveRequested = false
                observedMutationInFlight = false
            }
            saveRequested && mutationInFlight -> observedMutationInFlight = true
            saveRequested && !financialRequest && observedMutationInFlight && !mutationInFlight -> {
                saveRequested = false
                observedMutationInFlight = false
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MyFinHubScreenHeader(
                title = "Επεξεργασία κίνησης",
                subtitle = item.webLedgerDisplayTitle(),
                navigation = { MyFinHubBackButton(requestBack) },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = MyFinHubDesignMetrics.screenHorizontalPadding, vertical = MyFinHubSpacing.xs)
                        .navigationBarsPadding()
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                ) {
                    saveHint?.let { hint ->
                        Text(hint, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("activity_edit_save_hint"))
                    }
                    MyFinHubPrimaryAction(
                        busy = saveBusy,
                        label = if (mutationInFlight || saveRequested) "Αποθήκευση…" else "Αποθήκευση αλλαγών",
                        onClick = {
                            requestedDate = date
                            requestedNote = note.trim()
                            requestedCategory = category
                            requestedSubcategory = subcategory
                            requestedLegacyType = legacyType
                            requestedLegacyAmount = parsedLegacyAmount?.toString().orEmpty()
                            requestedLegacyAccountId = legacyAccountId
                            requestedLegacyFromAccountId = legacyFromAccountId
                            requestedLegacyToAccountId = legacyToAccountId
                            requestedExpenseCorrection = needsExpenseCorrection
                            requestedLinkedFee = expectedGroup != null
                            requestedEventCorrection = editEvent && !editLinkedFinancial
                            if (editReconciliation) {
                                requestedReconciliationDelta = if (reconciliationFinancialChange)
                                    reconciliationPreview?.differenceCents else expectedEvent?.let(::reconciliationCorrectionDelta)
                                requestedReconciliationAccount = eventAccount
                            }
                            requestedLinkedFinancial = linkedFinancialChange
                            requestedExpenseCompletion = expenseCorrectionCompletion
                            saveRequested = true
                            if (expectedGroup != null && linkedFinancialChange) requireNotNull(onSaveLinkedFeeFinancial)(
                                date, note.trim(), category, subcategory, expectedGroup, requireNotNull(linkedDraft),
                            ) else if (expectedGroup != null) requireNotNull(onSaveLinkedFee)(
                                date, note.trim(), category, subcategory, expectedGroup,
                            ) else if (editEvent) requireNotNull(onSaveEvent)(
                                date,note.trim(),category,subcategory,
                                CanonicalEventCorrection(requireNotNull(expectedEvent),requireNotNull(eventDraft),expectedScheduled,
                                    if (reconciliationFinancialChange) requireNotNull(reviewedReconciliation).toJson() else null),
                            ) else if (needsExpenseCorrection) requireNotNull(onSaveExpense)(
                                date, note.trim(), category, subcategory,
                                CanonicalExpenseCorrection(requireNotNull(expectedExpense), requireNotNull(correctedSources)),
                            ) else onSave(
                                date, note.trim(), category, subcategory,
                                if (isLegacy) ActivityLegacyEdit(
                                    type = legacyType,
                                    amount = parsedLegacyAmount!!,
                                    accountId = legacyAccountId.takeIf { legacyType != "transfer" },
                                    fromAccountId = legacyFromAccountId.takeIf { legacyType == "transfer" },
                                    toAccountId = legacyToAccountId.takeIf { legacyType == "transfer" },
                                ) else null,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = dirty && valid && !mutationInFlight && !mutationBlocked &&
                            !saveRequested && !item.pendingSync,
                        icon = MyFinHubIcons.Check,
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = MyFinHubDesignMetrics.screenHorizontalPadding,
                    vertical = MyFinHubSpacing.md,
                ),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
        ) {
            if (expectedGroup != null) Text(
                if (editLinkedFinancial) "Συνδεδεμένη προμήθεια · Κοινή ημερομηνία και λογαριασμός χρέωσης. " +
                    "Περιγραφή και κατηγορία μόνο για την επιλεγμένη κίνηση."
                else "Συνδεδεμένη προμήθεια · Η αλλαγή ημερομηνίας ισχύει και για τις δύο κινήσεις.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isLegacy) {
                Text(
                    "Ιστορική κίνηση · οι αλλαγές αποθηκεύονται ως override. " +
                        "Το αρχικό εισαγόμενο αρχείο παραμένει ανέπαφο.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                S3ChoiceField(
                    label = "Τύπος ιστορικής κίνησης",
                    selectedId = legacyType,
                    choices = listOf(
                        "expense" to "Έξοδο",
                        "income" to "Έσοδο",
                        "transfer" to "Μεταφορά",
                        "adjustment" to "Διόρθωση υπολοίπου",
                    ),
                    enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                    onSelected = { next ->
                        legacyType = next
                        if (next == "transfer") {
                            if (legacyFromAccountId.isBlank()) legacyFromAccountId = legacyAccountId
                            if (legacyToAccountId == legacyFromAccountId) {
                                legacyToAccountId = ""
                            }
                        } else if (legacyAccountId.isBlank()) {
                            legacyAccountId = legacyFromAccountId
                        }
                        val allowed = if (next == "income") incomeCategoryOptions else expenseCategoryOptions
                        if (category.isNotBlank() && allowed.none { it.name == category }) {
                            category = ""
                            subcategory = ""
                        }
                    },
                )
                MyFinHubOutlinedField(
                    value = legacyAmountText,
                    onValueChange = { legacyAmountText = it },
                    label = "Ποσό ιστορικής κίνησης",
                    modifier = Modifier.testTag("activity_edit_legacy_amount"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    visualTransformation = if (amountsVisible || LocalInspectionMode.current)
                        VisualTransformation.None else PasswordVisualTransformation(),
                    errorMessage = legacyAmountProblem,
                    enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                )
                if (legacyType == "transfer") {
                    S3ChoiceField(
                        label = "Από λογαριασμό",
                        selectedId = legacyFromAccountId,
                        choices = eligibleAccountChoices,
                        enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                        onSelected = { selected ->
                            legacyFromAccountId = selected
                            if (legacyToAccountId == selected) legacyToAccountId = ""
                        },
                        placeholder = "Επίλεξε πηγή μεταφοράς",
                    )
                    S3ChoiceField(
                        label = "Προς λογαριασμό",
                        selectedId = legacyToAccountId,
                        choices = eligibleAccountChoices,
                        enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                        onSelected = { legacyToAccountId = it },
                        placeholder = "Επίλεξε προορισμό",
                    )
                    if (!legacyAccountValid) Text(
                        "Επίλεξε ρητά δύο διαφορετικούς, διαθέσιμους λογαριασμούς.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    S3ChoiceField(
                        label = "Λογαριασμός ιστορικής κίνησης",
                        selectedId = legacyAccountId,
                        choices = eligibleAccountChoices,
                        enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                        onSelected = { legacyAccountId = it },
                        placeholder = "Επίλεξε λογαριασμό",
                    )
                    if (!legacyAccountValid) Text(
                        "Επίλεξε ρητά διαθέσιμο λογαριασμό.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else if (editExpense) {
                val fieldsEnabled = !mutationInFlight && !saveRequested && !item.pendingSync
                ActivityReadField("Τύπος", item.typeLabel)
                Text("Πηγές πληρωμής", style = MaterialTheme.typography.titleMedium)
                Text("Το συνολικό ποσό υπολογίζεται από τις πηγές. Η αγορά παραμένει μία κίνηση.",
                    style = MaterialTheme.typography.bodySmall)
                expenseKeys.forEachIndexed { index, sourceKey ->
                    androidx.compose.runtime.key(index) {
                        val originalLabel = originalExpenseSources.firstOrNull {
                            "${it.kind}:${it.sourceId}" == sourceKey
                        }?.let { source ->
                            item.fundingSources.getOrNull(originalExpenseSources.indexOf(source))?.label
                                ?: item.accountLabel
                        }
                        val choices = if (expenseFundingChoices.none { it.first == sourceKey } &&
                            originalLabel != null) expenseFundingChoices + (sourceKey to "$originalLabel · Μη διαθέσιμη")
                        else expenseFundingChoices
                        S3ChoiceField(
                            label = "Πηγή ${index + 1}", selectedId = sourceKey, choices = choices,
                            enabled = fieldsEnabled,
                            onSelected = { selected ->
                                expenseKeys = ArrayList(expenseKeys).apply { this[index] = selected }
                            },
                            placeholder = "Επίλεξε πηγή πληρωμής",
                        )
                        MyFinHubOutlinedField(
                            value = expenseAmounts[index],
                            onValueChange = { value ->
                                expenseAmounts = ArrayList(expenseAmounts).apply { this[index] = value }
                            },
                            label = "Ποσό πηγής ${index + 1}",
                            modifier = Modifier.testTag("activity_expense_funding_amount_$index"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            visualTransformation = if (amountsVisible || LocalInspectionMode.current)
                                VisualTransformation.None else PasswordVisualTransformation(),
                            enabled = fieldsEnabled,
                        )
                        if (expenseKeys.size > 1) TextButton(
                            enabled = fieldsEnabled,
                            onClick = {
                                expenseKeys = ArrayList(expenseKeys).apply { removeAt(index) }
                                expenseAmounts = ArrayList(expenseAmounts).apply { removeAt(index) }
                            },
                        ) { Text("Αφαίρεση πηγής ${index + 1}") }
                    }
                }
                if (expenseKeys.size < 12) OutlinedButton(
                    enabled = fieldsEnabled,
                    onClick = {
                        expenseKeys = ArrayList(expenseKeys).apply { add("") }
                        expenseAmounts = ArrayList(expenseAmounts).apply { add("") }
                    },
                ) { Text("Προσθήκη πηγής") }
                ActivityReadField("Συνολικό ποσό", draftSources?.sumOf { it.amount }?.let { total ->
                    amountVisibilityText(String.format(Locale.forLanguageTag("el-GR"), "%.2f €", total),
                        amountsVisible || LocalInspectionMode.current)
                } ?: "—")
            } else if (editReconciliation) {
                val fieldsEnabled = !mutationInFlight && !saveRequested && !item.pendingSync
                ActivityReadField("Τύπος", item.typeLabel)
                ActivityReadField("Προηγούμενη διαφορά", amountVisibilityText(
                    expectedEvent?.let(::reconciliationCorrectionDelta)?.let { formatSignedEuro(centsToMoney(it)) } ?: "—",
                    amountsVisible || LocalInspectionMode.current))
                Text("Η προηγούμενη διόρθωση εξαιρείται από τον νέο υπολογισμό. " +
                    "Για οικονομική αλλαγή, καταχώρισε το πραγματικό υπόλοιπο της ημέρας.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MyFinHubOutlinedField(
                    value = verifiedBalanceText,
                    onValueChange = { verifiedBalanceText = it; reviewedReconciliation = null },
                    label = "Πραγματικό υπόλοιπο",
                    suffix = { Text("€") },
                    modifier = Modifier.testTag("activity_reconciliation_balance"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    visualTransformation = if (amountsVisible || LocalInspectionMode.current)
                        VisualTransformation.None else PasswordVisualTransformation(),
                    errorMessage = if (verifiedBalanceText.isNotBlank() && verifiedBalanceCents?.let {
                            it in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS
                        } != true) "Συμπλήρωσε υπόλοιπο με έως δύο δεκαδικά." else null,
                    enabled = fieldsEnabled,
                )
                S3ChoiceField("Λογαριασμός διόρθωσης", eventAccount, eventSourceChoices, enabled = fieldsEnabled,
                    onSelected = { eventAccount = it; reviewedReconciliation = null })
            } else if (editEvent) {
                val fieldsEnabled = !mutationInFlight && !saveRequested && !item.pendingSync
                ActivityReadField(if (editLinkedFinancial) "Τύπος κύριας κίνησης" else "Τύπος",
                    if (editLinkedFinancial) activityTypeLabel(eventKind) else item.typeLabel)
                if (!editSplit) MyFinHubOutlinedField(
                    value = eventAmountText, onValueChange = { eventAmountText = it },
                    label = if (editLinkedFinancial) "Ποσό κύριας κίνησης" else "Ποσό κίνησης",
                    modifier = Modifier.testTag("activity_event_correction_amount"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    visualTransformation = if (amountsVisible || LocalInspectionMode.current)
                        VisualTransformation.None else PasswordVisualTransformation(),
                    errorMessage = if (eventCents == null) "Ποσό μεγαλύτερο από μηδέν με έως δύο δεκαδικά." else null,
                    enabled = fieldsEnabled,
                )
                if (editLinkedFinancial) {
                    MyFinHubOutlinedField(
                        value = feeAmountText, onValueChange = { feeAmountText = it },
                        label = "Ποσό προμήθειας",
                        modifier = Modifier.testTag("activity_linked_fee_correction_amount"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        visualTransformation = if (amountsVisible || LocalInspectionMode.current)
                            VisualTransformation.None else PasswordVisualTransformation(),
                        errorMessage = if (feeCents == null) "Θετικό ποσό με έως δύο δεκαδικά." else null,
                        enabled = fieldsEnabled,
                    )
                    ActivityReadField("Συνολική χρέωση", linkedDraft?.let {
                        amountVisibilityText(String.format(Locale.forLanguageTag("el-GR"), "%.2f €",
                            centsToMoney(requireNotNull(eventCents) + requireNotNull(feeCents))),
                            amountsVisible || LocalInspectionMode.current)
                    } ?: "—")
                }
                if (editLoanInstallments) MyFinHubOutlinedField(
                    value = installmentCountText, onValueChange = { installmentCountText = it },
                    label = "Πλήθος δόσεων",
                    modifier = Modifier.testTag("activity_loan_correction_count"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    errorMessage = if (!loanCountValid) "Θετικός ακέραιος αριθμός." else null,
                    enabled = fieldsEnabled,
                )
                if (editLoan) Text(
                    if (editLoanInstallments) "Πληρωμή συνδεδεμένου δανείου. Το ποσό και το πλήθος δόσεων ελέγχονται στο υπόλοιπο του ίδιου δανείου."
                    else "Επιστροφή στο ίδιο δάνειο. Η περιγραφή πρέπει να ξεκινά με ΕΠΙΣΤΡΟΦΗ ή RETURN.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (editRecurring || editScheduled) Text(
                    if (editRecurring) "Διορθώνεται μόνο η πραγματοποιημένη πληρωμή, όχι το πάγιο."
                    else "Διορθώνεται μόνο η πραγματοποιημένη κίνηση. Ο αρχικός προγραμματισμός παραμένει.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!editLoan && eventKind in ordinaryEventCardKinds) {
                    if (fixedStatement) ActivityReadField("Συνδεδεμένη πιστωτική",
                        eventCards.firstOrNull { it.first == eventCard }?.second.takeIf { editLinkedFinancial }
                            ?: item.cardLabel.orEmpty())
                    else S3ChoiceField("Πιστωτική κάρτα", eventCard, eventCards, enabled = fieldsEnabled,
                        onSelected = { eventCard = it })
                }
                if (eventKind in ordinaryEventAccountKinds || editSingleExpense) {
                    S3ChoiceField("Λογαριασμός", eventAccount, eventSourceChoices, enabled = fieldsEnabled,
                        onSelected = { eventAccount = it })
                }
                if (editSplit) {
                    Text("Μέρη αγοράς", style = MaterialTheme.typography.titleMedium)
                    Text("Το σύνολο υπολογίζεται από τα μέρη. Η αγορά παραμένει μία κίνηση.",
                        style = MaterialTheme.typography.bodySmall)
                    ActivityReadField("Συνολικό ποσό", eventCents?.let { cents ->
                        amountVisibilityText(String.format(Locale.forLanguageTag("el-GR"), "%.2f €", centsToMoney(cents)),
                            amountsVisible || LocalInspectionMode.current)
                    } ?: "—")
                    val available = (expenseCategoryOptions + ActivityCategoryOption("Άλλο")).distinctBy { it.name }
                    splitIds.forEachIndexed { index, partId ->
                        androidx.compose.runtime.key(partId) {
                            val original = originalParts.firstOrNull { it.id == partId }
                            val categories = if (original != null && available.none { it.name == original.category })
                                available + ActivityCategoryOption(original.category, listOfNotNull(original.subcategory))
                            else available
                            val children = categories.firstOrNull { it.name == splitCategories[index] }
                                ?.subcategories.orEmpty()
                            val subcategories = (children + listOfNotNull(original
                                ?.takeIf { it.category == splitCategories[index] }?.subcategory)).distinct()
                            Text("Μέρος ${index + 1}", style = MaterialTheme.typography.titleSmall)
                            MyFinHubOutlinedField(
                                value = splitLabels[index],
                                onValueChange = { text -> splitLabels = ArrayList(splitLabels).apply { this[index] = text } },
                                label = "Περιγραφή μέρους ${index + 1}", enabled = fieldsEnabled,
                            )
                            S3ChoiceField("Κατηγορία μέρους ${index + 1}", splitCategories[index],
                                categories.map { it.name to it.name }, enabled = fieldsEnabled,
                                onSelected = { selected ->
                                    splitCategories = ArrayList(splitCategories).apply { this[index] = selected }
                                    splitSubcategories = ArrayList(splitSubcategories).apply { this[index] = "" }
                                })
                            if (subcategories.isNotEmpty()) S3ChoiceField("Υποκατηγορία μέρους ${index + 1}",
                                splitSubcategories[index], listOf("" to "Χωρίς υποκατηγορία") +
                                    subcategories.map { it to it }, enabled = fieldsEnabled,
                                onSelected = { selected ->
                                    splitSubcategories = ArrayList(splitSubcategories).apply { this[index] = selected }
                                })
                            MyFinHubOutlinedField(
                                value = splitAmounts[index],
                                onValueChange = { text -> splitAmounts = ArrayList(splitAmounts).apply { this[index] = text } },
                                label = "Ποσό μέρους ${index + 1}",
                                modifier = Modifier.testTag("activity_split_correction_amount_$index"),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                visualTransformation = if (amountsVisible || LocalInspectionMode.current)
                                    VisualTransformation.None else PasswordVisualTransformation(),
                                errorMessage = if (splitAmounts[index].toCurrencyCentsOrNull()
                                        ?.takeIf { it in 1L..MAX_SAFE_CANONICAL_CENTS } == null)
                                    "Θετικό ποσό με έως δύο δεκαδικά." else null,
                                enabled = fieldsEnabled,
                            )
                            if (splitIds.size > 2) TextButton(enabled = fieldsEnabled, onClick = {
                                splitIds = ArrayList(splitIds).apply { removeAt(index) }
                                splitLabels = ArrayList(splitLabels).apply { removeAt(index) }
                                splitCategories = ArrayList(splitCategories).apply { removeAt(index) }
                                splitSubcategories = ArrayList(splitSubcategories).apply { removeAt(index) }
                                splitAmounts = ArrayList(splitAmounts).apply { removeAt(index) }
                            }) { Text("Αφαίρεση μέρους ${index + 1}") }
                        }
                    }
                    OutlinedButton(enabled = fieldsEnabled, onClick = {
                        splitIds = ArrayList(splitIds).apply { add(java.util.UUID.randomUUID().toString()) }
                        splitLabels = ArrayList(splitLabels).apply { add("") }
                        splitCategories = ArrayList(splitCategories).apply { add("Άλλο") }
                        splitSubcategories = ArrayList(splitSubcategories).apply { add("") }
                        splitAmounts = ArrayList(splitAmounts).apply { add("") }
                    }) { Text("Προσθήκη μέρους") }
                }
                if (eventKind in ordinaryEventTransferKinds || eventKind == "card_payment") {
                    S3ChoiceField("Από λογαριασμό", eventFrom, eventSourceChoices, enabled = fieldsEnabled,
                        onSelected = { chosen -> eventFrom = chosen; if (eventTo == chosen) eventTo = "" })
                }
                if (eventKind in ordinaryEventTransferKinds) {
                    S3ChoiceField("Προς λογαριασμό", eventTo, eventTargetChoices, enabled = fieldsEnabled,
                        onSelected = { eventTo = it })
                }
                if (fixedStatement) Text("Η πληρωμή παραμένει στη συνδεδεμένη δήλωση της ίδιας κάρτας.",
                    style = MaterialTheme.typography.bodySmall)
                if (eventKind in setOf("lending","repayment")) {
                    MyFinHubOutlinedField(value = eventPerson, onValueChange = { eventPerson = it },
                        label = "Πρόσωπο", enabled = fieldsEnabled && !fixedPerson)
                    if (eventKind == "lending") MyFinHubOutlinedField(value = eventDueDate,
                        onValueChange = { eventDueDate = it }, label = "Αναμενόμενη επιστροφή (προαιρετικά)",
                        enabled = fieldsEnabled)
                }
                Text("Η διόρθωση διατηρεί τον τύπο και το αρχικό αναγνωριστικό της κίνησης.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                ActivityReadField(
                    "Ποσό",
                    // Existing screenshot references render a visible demo amount;
                    // installed device privacy remains controlled by the preference.
                    amountVisibilityText(
                        formatActivityFlowEuro(item),
                        amountsVisible || LocalInspectionMode.current,
                    ),
                )
                ActivityReadField("Τύπος", item.typeLabel)
                ActivityReadField(
                    if (item.isInternalTransfer()) "Προέλευση / προορισμός" else "Λογαριασμός",
                    item.accountLabel,
                )
                Text(
                    "Το ποσό, ο τύπος και ο λογαριασμός δεν αλλάζουν από αυτή την επεξεργασία.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loanDateReadOnly || planDateReadOnly || reconciliationDateReadOnly) {
                ActivityReadField("Ημερομηνία", date)
                Text(if (reconciliationDateReadOnly) "Η αλλαγή ημερομηνίας απαιτεί νέο έλεγχο υπολοίπου."
                    else if (loanDateReadOnly) "Η ιστορική πληρωμή δανείου δεν είναι διαθέσιμη για ασφαλή οικονομική διόρθωση."
                    else "Η συνδεδεμένη πληρωμή δεν είναι διαθέσιμη για ασφαλή οικονομική διόρθωση.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else DateEntryField(
                value = date,
                onValueChange = { if (!mutationInFlight && !saveRequested && !item.pendingSync) {
                    date = it
                    reviewedReconciliation = null
                } },
                label = "Ημερομηνία",
                errorMessage = if (dateError) "Η ημερομηνία δεν είναι έγκυρη." else null,
            )
            if (editReconciliation) ProductionReconciliationReview(
                preview = reconciliationPreview,
                statementMovementText = statementMovementText,
                checked = reconciliationConfirmed,
                inputsMatch = reconciliationInputsMatch && !eventVersionChanged,
                enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                amountsVisible = amountsVisible || LocalInspectionMode.current,
                onStatementMovementChanged = { statementMovementText = it; reviewedReconciliation = null },
                onConfirm = { reviewedReconciliation = reconciliationPreview?.takeIf { preview ->
                    it && reconciliationInputsMatch && !eventVersionChanged && preview.problem(true) == null
                } },
                maskStatementAmount = true,
            )
            if (item.supportsCategoryEdit() && effectiveCategoryOptions.isNotEmpty()) {
                val categoryIconKind = if ((if (isLegacy) legacyType else item.canonicalKind) == "income") {
                    "income"
                } else {
                    "expense"
                }
                S3ChoiceField(
                    label = "Κατηγορία",
                    selectedId = category,
                    choices = effectiveCategoryOptions.map { it.name to it.name },
                    choiceIcon = { name ->
                        myFinHubCategoryIcon(
                            name, MyFinHubIcons.All,
                            categoryGlyphOverrides["$categoryIconKind:$name"],
                        )
                    },
                    enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                    onSelected = { selected ->
                        category = selected
                        val allowed = effectiveCategoryOptions.firstOrNull { it.name == selected }?.subcategories.orEmpty()
                        if (subcategory !in allowed) subcategory = ""
                    },
                )
                if (subcategoryOptions.isNotEmpty()) {
                    S3ChoiceField(
                        label = "Υποκατηγορία",
                        selectedId = subcategory,
                        choices = listOf("" to "Χωρίς υποκατηγορία") + subcategoryOptions.map { it to it },
                        choiceIcon = { child ->
                            if (child.isBlank()) null else {
                                val key = "$categoryIconKind:$category"
                                myFinHubCategoryIcon(
                                    category, MyFinHubIcons.All,
                                    categoryGlyphOverrides["$key:$child"] ?: categoryGlyphOverrides[key],
                                )
                            }
                        },
                        enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                        onSelected = { subcategory = it },
                    )
                }
            }
            MyFinHubOutlinedField(
                value = note,
                onValueChange = { note = it },
                label = "Σημείωση",
                singleLine = false,
                enabled = !mutationInFlight && !saveRequested && !item.pendingSync,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        }
    }

    if (discardDialogOpen) {
        AlertDialog(
            onDismissRequest = { discardDialogOpen = false },
            title = { Text("Απόρριψη αλλαγών;") },
            text = { Text("Οι αλλαγές αυτής της κίνησης δεν έχουν αποθηκευτεί.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        discardDialogOpen = false
                        onBack()
                    },
                ) { Text("Απόρριψη") }
            },
            dismissButton = {
                TextButton(onClick = { discardDialogOpen = false }) { Text("Συνέχεια επεξεργασίας") }
            },
        )
    }
}

@Composable
internal fun S3ChoiceField(
    label: String,
    selectedId: String,
    choices: List<Pair<String, String>>,
    enabled: Boolean = true,
    choiceIcon: ((String) -> ImageVector?)? = null,
    placeholder: String? = null,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val identityCounts = choices.groupingBy { it.first }.eachCount()
    // Never show an unrelated first choice as the owner's selected value.
    // A deleted/renamed historic filter still represents an active selection.
    val selectedLabel = when {
        identityCounts[selectedId]?.let { it > 1 } == true -> "Η επιλογή δεν είναι μοναδική"
        else -> choices.firstOrNull { it.first == selectedId }?.second
            ?: placeholder
            ?: if (selectedId.isNotBlank()) "Η επιλογή δεν είναι πλέον διαθέσιμη"
                else "Επίλεξε επιλογή"
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        MyFinHubSelectorButton(
            label = label,
            onClick = { if (enabled && choices.isNotEmpty()) expanded = true },
            enabled = enabled && choices.isNotEmpty(),
        ) {
            choiceIcon?.takeIf { identityCounts[selectedId] == 1 }?.invoke(selectedId)?.let { vector ->
                Icon(vector, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            Text(selectedLabel, modifier = Modifier.weight(1f))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (id, text) ->
                val uniqueIdentity = identityCounts[id] == 1
                val vector = choiceIcon?.invoke(id)
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(text)
                            if (!uniqueIdentity) {
                                Text(
                                    "Μη μοναδική ταυτότητα · μόνο προβολή",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    },
                    enabled = enabled && uniqueIdentity,
                    leadingIcon = if (vector == null) null else {
                        { Icon(vector, contentDescription = null) }
                    },
                    trailingIcon = if (uniqueIdentity && id == selectedId) {
                        { Text("Επιλεγμένο", style = MaterialTheme.typography.labelSmall) }
                    } else null,
                    modifier = Modifier.semantics {
                        selected = uniqueIdentity && id == selectedId
                    },
                    onClick = {
                        expanded = false
                        onSelected(id)
                    },
                )
            }
        }
    }
}

@Composable
private fun S3ActivityMonthHeader(rawDate: String) {
    val date = runCatching { LocalDate.parse(rawDate.take(10)) }.getOrNull()
    val locale = Locale.forLanguageTag("el-GR")
    val label = date?.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
        ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
        ?: rawDate
    Text(
        text = label,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(top = MyFinHubSpacing.md, bottom = MyFinHubSpacing.xxs),
    )
}

@Composable
private fun S3ActivityDayHeader(rawDate: String) {
    val date = runCatching { LocalDate.parse(rawDate.take(10)) }.getOrNull()
    val today = LocalDate.now()
    val locale = Locale.forLanguageTag("el-GR")
    val label = when (date) {
        today -> "Σήμερα"
        today.minusDays(1) -> "Χθες"
        null -> rawDate
        else -> date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = MyFinHubSpacing.xxs),
    )
}

private fun formatActivityDate(raw: String?): String {
    if (raw.isNullOrBlank()) return "—"
    return runCatching {
        LocalDate.parse(raw.take(10)).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("el-GR")))
    }.getOrDefault(raw)
}

private fun ActivityItem.s3Tone(): FinanceTone = when {
    pendingSync -> FinanceTone.Neutral
    sharedPurchase != null -> if (sharedPurchase.personalCents > 0L) FinanceTone.Expense else FinanceTone.Neutral
    // Use signed canonical flow, not the original import type. A confirmed
    // expense-as-refund must render positive, while neutral reviews stay neutral.
    financeIncomeContribution != null && financeExpenseContribution != null -> when {
        ledgerKind == "transfer" -> FinanceTone.Neutral
        financeIncomeContribution > 0.0 || financeExpenseContribution < 0.0 -> FinanceTone.Income
        financeExpenseContribution > 0.0 -> FinanceTone.Expense
        else -> FinanceTone.Neutral
    }
    kind == ActivityKind.TRANSFER -> FinanceTone.Neutral
    kind == ActivityKind.EXPENSE -> FinanceTone.Expense
    kind == ActivityKind.INCOME -> FinanceTone.Income
    kind == ActivityKind.CARD_PAYMENT -> FinanceTone.Transfer
    else -> FinanceTone.Neutral
}

private fun ActivityKind.s3Icon() = when (this) {
    ActivityKind.EXPENSE -> MyFinHubIcons.Expense
    ActivityKind.INCOME -> MyFinHubIcons.Income
    ActivityKind.TRANSFER -> MyFinHubIcons.Transfer
    ActivityKind.CARD_PAYMENT -> MyFinHubIcons.Card
}

private fun activityRunningBalanceAccountLabel(id: String, options: List<ActivityAccountOption>): String =
    if (id == "credit-card") "Συνολικό πιστωτικό καθολικό"
    else options.singleOrNull { it.id == id }?.label ?: "Λογαριασμός"

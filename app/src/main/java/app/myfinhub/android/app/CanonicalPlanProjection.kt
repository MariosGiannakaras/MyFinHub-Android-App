package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalAccount
import app.myfinhub.android.core.data.CanonicalCashFlowForecast
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.availableMoney
import app.myfinhub.android.core.data.cashFlowForecast
import app.myfinhub.android.core.data.activeCanonicalRecurringItems
import app.myfinhub.android.core.data.allCanonicalRecurringItems
import app.myfinhub.android.core.data.canonicalWebRecurringManagementOrder
import app.myfinhub.android.core.data.canonicalRecurringPaymentHistory
import app.myfinhub.android.core.data.canonicalRecurringActualPayments
import app.myfinhub.android.core.data.canonicalExpectedAmount
import app.myfinhub.android.core.data.canonicalTypicalRecurringPaymentDay
import app.myfinhub.android.core.data.nextCanonicalRecurringDate
import app.myfinhub.android.core.data.hasExpandedRecurringProjection
import app.myfinhub.android.core.data.expandedRecurringCycles
import app.myfinhub.android.core.data.canonicalRecurringPriceAt
import app.myfinhub.android.core.data.canonicalDatedPricePoints
import app.myfinhub.android.core.data.canonicalRecurringEditSource
import app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull
import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.core.data.recurringCycleRemaining
import app.myfinhub.android.core.data.bool
import app.myfinhub.android.core.data.canonicalAccounts
import app.myfinhub.android.core.data.canonicalBudgetProjectedCommitments
import app.myfinhub.android.core.data.customCashAccountCanBeDeleted
import app.myfinhub.android.core.data.canonicalCategoryTaxonomy
import app.myfinhub.android.core.data.canonicalExplicitNativeCategoryIcon
import app.myfinhub.android.core.data.CANONICAL_CATEGORY_ICON_PACKS
import app.myfinhub.android.designsystem.WebCategoryIconPolicy
import app.myfinhub.android.core.data.canonicalCounterpartyDirectory
import app.myfinhub.android.core.data.canonicalScheduled
import app.myfinhub.android.core.data.canonicalScheduledManagementOrder
import app.myfinhub.android.core.data.canonicalLifecycle
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.obj
import app.myfinhub.android.core.data.overallBudget
import app.myfinhub.android.core.data.categoryBudgetSpending
import app.myfinhub.android.core.data.webBudgetProgress
import app.myfinhub.android.core.data.canonicalTransactionRuleOverview
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.settingsObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import app.myfinhub.android.core.ui.financialAccountDisplayName
import app.myfinhub.android.feature.plan.BudgetDraft
import app.myfinhub.android.feature.plan.CategoryBudget
import app.myfinhub.android.feature.plan.PlanUiState
import app.myfinhub.android.feature.plan.PlanningRule
import app.myfinhub.android.feature.plan.PlannedFlow
import app.myfinhub.android.feature.plan.PlannedItem
import app.myfinhub.android.feature.plan.PlannedKind
import app.myfinhub.android.feature.plan.PlannedUrgency
import app.myfinhub.android.feature.plan.RecurringManageItem
import app.myfinhub.android.feature.plan.RecurringActualPaymentRow
import app.myfinhub.android.feature.plan.RecurringPricePointRow
import app.myfinhub.android.feature.plan.ScheduledManageItem
import app.myfinhub.android.feature.plan.ScheduledAccountOption
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Builds the production Plan projection from canonical finance data.
 *
 * The forecast is intentionally explainable: current available money + expected income − pending
 * obligations ± the net available-money impact of scheduled transfers. Recurring obligations are
 * included once per next occurrence. Independently keyed scheduled/recurring records are retained:
 * matching display fields do not establish a canonical relationship between obligations.
 */
/**
 * One accepted 30-day canonical movement trace for both the spendable headline
 * and the full portfolio detail. Savings/reserves contribute to portfolio, not
 * spendable cash; a transfer between them changes only the spendable headline.
 * Rejected/unsafe scheduled, recurring, loan or dated-event rows never leak
 * into the headline through the legacy list of actionable obligations.
 */
/** A payer must have one physical canonical identity, including against credit IDs. */
internal fun canonicalPlanPaymentAccountOptions(
    accounts: List<CanonicalAccount>,
): List<ScheduledAccountOption> {
    val counts = accounts.groupingBy(CanonicalAccount::id).eachCount()
    return accounts.filter {
        it.id.isNotBlank() && it.kind != "credit" && counts[it.id] == 1
    }.map { account ->
        ScheduledAccountOption(
            account.id,
            financialAccountDisplayName(
                account.id, account.name, account.kind, account.providerId,
            ),
        )
    }
}

internal data class SpendablePlanForecast(
    val income: Double,
    val outflow: Double,
    val transferImpact: Double,
    val closingBalance: Double,
)

internal fun spendablePlanForecast(
    forecast: CanonicalCashFlowForecast?,
    availableAccountIds: Set<String>,
    openingBalance: Double,
): SpendablePlanForecast {
    if (forecast == null) return SpendablePlanForecast(0.0, 0.0, 0.0, openingBalance)
    var income = 0.0
    var outflow = 0.0
    var transferImpact = 0.0
    forecast.movements.forEach { movement ->
        val eligible = movement.legs.filter { it.accountId in availableAccountIds }
        // Neutral two-sided movements (including scheduled transfers) move
        // money between accounts without changing the overall portfolio.
        if (movement.legs.size >= 2 && abs(movement.portfolioDelta) < 0.005) {
            transferImpact += eligible.sumOf { it.amount }
        } else {
            eligible.forEach { leg ->
                if (leg.amount >= 0.0) income += leg.amount
                else outflow -= leg.amount
            }
        }
    }
    // Read the accepted canonical final account balances, rather than
    // recomputing from unverified item rows or reapplying finance movements.
    val closing = forecast.accounts.filter { it.accountId in availableAccountIds }
        .sumOf { it.projected }
    return SpendablePlanForecast(income, outflow, transferImpact, closing)
}

internal fun projectCanonicalPlanState(
    document: CanonicalFinanceDocument,
    today: LocalDate,
    previous: PlanUiState?,
    lockedBudgetMonthIso: String? = null,
): PlanUiState {
    val month = (previous?.budgetSelectedMonthIso ?: lockedBudgetMonthIso)
        ?.takeIf(String::isNotBlank)
        ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        ?: YearMonth.from(today)
    val canonicalBudget = document.overallBudget(month.toString())
    val overallBudgetCandidates = document.state.array("budgets")
        .filterIsInstance<JsonObject>()
        .filter { it.string("month") == month.toString() && it.string("scope") == "overall" }
    val editableOverallBudgetId = overallBudgetCandidates.singleOrNull()
        ?.string("id")?.takeIf(String::isNotBlank)
    val budgetProgressRows = document.webBudgetProgress(month.toString(), today.toString())
    // The Web category picker uses the owner's canonical expense taxonomy, not fixed Android labels.
    val iconSettings = document.settingsObject()
    val nativeIconPack = iconSettings.string("categoryIconPack")
        ?.takeIf { it in CANONICAL_CATEGORY_ICON_PACKS } ?: "lucide"
    fun iconTextMap(field: String): Map<String, String> =
        iconSettings.obj(field).mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.toMap()
    fun iconSelections(field: String): Map<String, Map<String, String>> =
        iconSettings.obj(field).mapNotNull { (key, value) ->
            val entry = value as? JsonObject ?: return@mapNotNull null
            key to entry.mapNotNull { (pack, raw) ->
                (raw as? JsonPrimitive)?.contentOrNull?.let { pack to it }
            }.toMap()
        }.toMap()
    val legacyWithoutPack = iconSettings.string("categoryIconPack") == null
    val categoryIconLegacy = iconTextMap("categoryIcons")
    val subcategoryIconLegacy = iconTextMap("subcategoryIcons")
    val categoryIconSelections = iconSelections("categoryIconPackSelections")
    val subcategoryIconSelections = iconSelections("subcategoryIconPackSelections")
    val activityCatalogGlyphOverrides = buildMap<String, String> {
        val pack = iconSettings.string("categoryIconPack")
        for ((legacy, selections) in listOf(categoryIconLegacy to categoryIconSelections, subcategoryIconLegacy to subcategoryIconSelections)) {
            for (key in legacy.keys + selections.keys) {
                WebCategoryIconPolicy.explicit(pack, legacy[key], selections[key])?.let { put(key, it) }
            }
        }
        // Historic rows may retain old category labels after a non-destructive rename/move.
        // Resolve the remembered glyph using the identity record's current label and parent.
        val records = iconSettings.obj("categoryIdentities").mapNotNull { (id, raw) ->
            (raw as? JsonObject)?.let { id to it }
        }.toMap()
        fun labels(record: JsonObject): List<String> = listOfNotNull(record.string("label")) +
            record.array("aliases").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val resolvedAliases = mutableMapOf<String, MutableSet<String>>()
        for ((_, record) in records) {
            val kind = record.string("kind") ?: continue
            if (kind !in listOf("expense", "income")) continue
            val label = record.string("label") ?: continue
            val parentId = record.string("parentId")
            if (parentId == null) {
                get("$kind:$label")?.let { glyph ->
                    labels(record).forEach { old ->
                        resolvedAliases.getOrPut("$kind:$old") { mutableSetOf() }.add(glyph)
                    }
                }
            } else {
                val parent = records[parentId] ?: continue
                val parentLabel = parent.string("label") ?: continue
                val glyph = get("$kind:$parentLabel:$label") ?: get("$kind:$parentLabel") ?: continue
                val parents = listOf(parentId) + record.array("parentAliases")
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                for (oldParent in parents.mapNotNull(records::get).flatMap(::labels)) {
                    for (oldLabel in labels(record)) {
                        resolvedAliases.getOrPut("$kind:$oldParent:$oldLabel") { mutableSetOf() }.add(glyph)
                    }
                }
            }
        }
        // Ambiguous aliases are never used to assign a confident icon.
        for ((key, glyphs) in resolvedAliases) {
            if (glyphs.size == 1 && key !in this) put(key, glyphs.single())
        }
    }
    val nativeGlyphOverrides = buildMap<String, String> {
        for (kind in listOf("expense", "income")) {
            val treeField = if (kind == "expense") "expenseCategoryTree" else "incomeCategoryTree"
            iconSettings.array(treeField).filterIsInstance<JsonObject>().forEach { row ->
                val name = row.string("name") ?: return@forEach
                canonicalExplicitNativeCategoryIcon(
                    nativeIconPack, kind, name, null,
                    categoryIconLegacy, categoryIconSelections, legacyWithoutPack,
                )?.let { put("$kind:$name", it) }
                row.array("subcategories").forEach { raw ->
                    val child = (raw as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    canonicalExplicitNativeCategoryIcon(
                        nativeIconPack, kind, name, child,
                        subcategoryIconLegacy, subcategoryIconSelections, legacyWithoutPack,
                    )?.let { put("$kind:$name:$child", it) }
                }
            }
        }
    }
    val expenseCategoryRows = document.settingsObject().array("expenseCategoryTree")
        .mapNotNull { it as? JsonObject }
    val expenseCategoryTree = expenseCategoryRows.mapNotNull { it.string("name")?.trim() }
        .filter { it.isNotEmpty() }
    val ruleSubcategories = expenseCategoryRows
        .mapNotNull { row ->
            val name = row.string("name")?.trim()?.takeIf(String::isNotEmpty)
                ?: return@mapNotNull null
            name to row.array("subcategories")
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }.distinct()
        }.toMap()
    val flatExpenseCategories = document.settingsObject().array("expenseCategories")
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
        .filter { it.isNotEmpty() }
    val allowedBudgetCategories =
        (if (expenseCategoryTree.isNotEmpty()) expenseCategoryTree else flatExpenseCategories)
            .distinct()
    val categorizedBudgetTotal = document.categoryBudgetSpending(month.toString(), today.toString())
        .values.sum().coerceAtLeast(0.0)
    // H7 production forecast is a fixed, explainable 30-day window. Legacy preview-only
    // horizon controls must never change canonical production semantics.
    val horizonDays = 30
    val horizonEnd = today.plusDays(horizonDays.toLong())
    val items = canonicalPlannedItems(document, today)
    val accountsById = document.canonicalAccounts().associateBy(CanonicalAccount::id)
    val availableAccountIds = accountsById.values.filter {
        it.kind != "credit" && !it.excludeFromAvailable
    }.mapTo(mutableSetOf(), CanonicalAccount::id)
    val startBalance = document.availableMoney(today.toString())
    // Web portfolio windows remain a separate projection from the existing H7 spendable headline.
    val webForecasts = if (document.canonicalAccounts().any { it.kind != "credit" }) {
        listOf(30, 60, 90).map { document.cashFlowForecast(today, it) }
    } else {
        emptyList()
    }
    val webThirty = webForecasts.firstOrNull()?.projectedPortfolio ?: 0.0
    val spendableForecast = spendablePlanForecast(
        webForecasts.firstOrNull(), availableAccountIds, startBalance,
    )

    val recurringIdentityCounts = document.allCanonicalRecurringItems().groupingBy { it.id }.eachCount()
    val management = document.canonicalWebRecurringManagementOrder(today).map { recurring ->
        val payments = document.canonicalRecurringPaymentHistory(recurring.id, today)
        // Historical duplicate IDs remain viewable but cannot uniquely own payments.
        val unique = recurringIdentityCounts[recurring.id] == 1
        val actualToDate = if (unique) document.canonicalRecurringActualPayments(
            recurring.id, "0001-01-01", today.toString(),
        ) else null
        val actualThisMonth = if (unique) document.canonicalRecurringActualPayments(
            recurring.id, month.atDay(1).toString(), today.toString(),
        ) else null
        val expanded = document.hasExpandedRecurringProjection(recurring)
        val cycles = if (expanded) document.expandedRecurringCycles(recurring, today) else null
        val price = if (expanded) recurring.canonicalRecurringPriceAt(today) else null
        RecurringManageItem(
            id = recurring.id,
            title = recurring.name,
            amount = if (expanded) price?.amount ?: Double.NaN else recurring.amount,
            explicitCyclePayment = expanded,
            hasDatedPriceHistory = recurring.priceHistory != null,
            priceEditSource = if (unique && (recurring.priceHistory == null || recurring.canonicalDatedPricePoints() != null))
                document.canonicalRecurringEditSource(recurring.id) else null,
            priceReviewAsOf = today.toString(),
            datedPricePoints = recurring.canonicalDatedPricePoints().orEmpty().map { point ->
                RecurringPricePointRow(point.date.toString(), point.price.amount,
                    point.price.confidence == "estimated", point.price.min, point.price.max)
            },
            status = recurring.effectiveStatus,
            nextDueDateIso = (if (expanded) cycles?.overdue?.firstOrNull() ?: cycles?.next
                else document.nextCanonicalRecurringDate(recurring, today))?.toString().orEmpty(),
            category = recurring.category,
            subcategory = recurring.subcategory,
            accountId = recurring.accountId,
            cadenceLabel = recurring.cadenceLabel,
            logoAssetKey = recurring.logoAssetKey,
            source = recurring.source,
            endDateIso = recurring.endDate,
            paymentCount = payments.paymentCount,
            lastPaymentDateIso = payments.lastPaymentDateIso,
            typicalPaymentDay = document.canonicalTypicalRecurringPaymentDay(recurring, today),
            lastActualPaymentDateIso = actualToDate?.lastPaymentDateIso,
            lastActualPaymentAmount = actualToDate?.lastPaymentAmount,
            actualPaidThisMonth = actualThisMonth?.takeIf { it.count > 0 }?.totalAmount,
            actualPaymentsThisMonth = actualThisMonth?.count ?: 0,
            actualPaymentHistory = actualToDate?.records.orEmpty().map { record ->
                RecurringActualPaymentRow(
                    eventId = record.eventId, dateIso = record.dateIso, amount = record.amount,
                    legacyTransactionId = record.legacyTransactionId,
                    cycleDueDateIso = record.cycleDueDateIso,
                    cycleSettled = record.cycleSettled,
                )
            },
            amountMode = if (expanded && price != null) {
                if (price.confidence == "estimated") "variable" else "fixed"
            } else recurring.amountMode,
            estimateMin = if (expanded) price?.min else recurring.estimateMin,
            estimateMax = if (expanded) price?.max else recurring.estimateMax,
            // Malformed imported ranges are not quietly presented as fixed bills.
            amountValidationError = if (expanded) {
                if (price == null) "Δεν υπάρχει έγκυρη τιμή παγίου για αυτή την ημερομηνία." else null
            } else runCatching { recurring.canonicalExpectedAmount() }
                .exceptionOrNull()?.let { error ->
                    (error as? IllegalArgumentException)?.message ?: "Μη έγκυρο ποσό παγίου."
                },
            recurrenceUnit = recurring.recurrenceUnit ?: "month",
            recurrenceInterval = recurring.recurrenceInterval,
            day = recurring.day,
            firstExpectedDateIso = recurring.firstExpectedDate,
        )
    }
    return PlanUiState(
        items = items,
        recurringManageItems = management,
        scheduledAccounts = canonicalPlanPaymentAccountOptions(document.canonicalAccounts()),
        scheduledManageItems = document.canonicalScheduledManagementOrder().map { row ->
            ScheduledManageItem(
                id = row.id,
                title = row.note.ifBlank { scheduledPlanKindLabel(row.kind) },
                kind = row.kind,
                dueDateIso = row.dueDate,
                amount = row.amount,
                status = row.canonicalLifecycle(today.toString()),
                accountId = row.accountId,
                fromAccountId = row.fromAccountId,
                toAccountId = row.toAccountId,
            )
        },
        forecastScenarioBaselines = webForecasts.associateBy { it.horizonDays },
        forecastWindows = webForecasts.map { f ->
            app.myfinhub.android.feature.plan.ForecastWindow(
                days = f.horizonDays,
                label = f.horizonDays.toString() + " ημέρες",
                expectedIncome = f.movements.sumOf { it.portfolioDelta.coerceAtLeast(0.0) },
                expectedOutflow = -f.movements.sumOf { it.portfolioDelta.coerceAtMost(0.0) },
                balanceDeltaFromThirtyDays = f.projectedPortfolio - webThirty,
                projectedPortfolio = f.projectedPortfolio,
                minimumPortfolio = f.minimumPortfolio,
                accountsWithLowBalance = f.accounts.count { it.firstLowDate != null },
                accountsWithNegativeBalance = f.accounts.count { it.firstNegativeDate != null },
                omittedSourceCount = f.omitted.size,
                omittedWarnings = f.omitted,
                sourceCounts = f.sourceCounts,
                currentPortfolio = f.currentPortfolio,
                minimumPortfolioDateIso = f.minimumPortfolioDate.toString(),
                insufficientData = f.insufficientData,
                // Never resample or rederive canonical projections in the UI.
                portfolioTimeline = f.points.map { point ->
                    app.myfinhub.android.feature.plan.ForecastPortfolioPoint(
                        dateIso = point.date.toString(),
                        portfolio = point.portfolio,
                        balancesByAccount = point.balances,
                    )
                },
                accountBreakdown = f.accounts.map { account ->
                    val real = accountsById[account.accountId]
                    app.myfinhub.android.feature.plan.ForecastAccountBreakdown(
                        accountId = account.accountId,
                        accountLabel = real?.let {
                            financialAccountDisplayName(it.id, it.name, it.kind, it.providerId)
                        } ?: account.accountId,
                        current = account.current,
                        projected = account.projected,
                        minimum = account.minimum,
                        firstLowDateIso = account.firstLowDate?.toString(),
                        firstNegativeDateIso = account.firstNegativeDate?.toString(),
                    )
                },
                knownMovements = f.movements.map { movement ->
                    app.myfinhub.android.feature.plan.ForecastKnownMovement(
                        id = movement.id,
                        dateIso = movement.date.toString(),
                        label = movement.label,
                        source = movement.source,
                        portfolioDelta = movement.portfolioDelta,
                        accountImpacts = movement.legs.map { leg ->
                            val real = accountsById[leg.accountId]
                            app.myfinhub.android.feature.plan.ForecastAccountImpact(
                                accountId = leg.accountId,
                                accountLabel = real?.let {
                                    financialAccountDisplayName(it.id, it.name, it.kind, it.providerId)
                                } ?: leg.accountId,
                                delta = leg.amount,
                            )
                        },
                    )
                },
            )
        },
        // Read-only Web Settings > Rules. Existing history is never rewritten.
        counterpartyDirectory = document.canonicalCounterpartyDirectory(),
        managedAccounts = document.canonicalAccounts().filter { it.kind != "credit" },
        deletableCustomCashAccountIds = document.canonicalAccounts()
            .filter { it.kind == "cash" && document.customCashAccountCanBeDeleted(it.id) }
            .map { it.id }.toSet(),
        defaultAccountIds = listOf(
            "defaultExpenseAccount", "defaultIncomeAccount", "defaultLoanAccount",
        ).associateWith { document.settingsObject().string(it).orEmpty() },
        rulePreviewEvents = document.state.array("events")
            .filterIsInstance<JsonObject>(),
        rules = document.canonicalTransactionRuleOverview().map { entry ->
            PlanningRule(
                id = entry.id, title = entry.name,
                description = "Όταν " + entry.condition + " · Τότε " +
                    entry.action + " · " + entry.scopeLabel,
                enabled = entry.enabled, warning = entry.invalidReason,
                historicalMatchCount = entry.historicalMatchCount,
                priority = entry.priority,
                matchDescription = entry.matchDescription,
                matchMerchant = entry.matchMerchant,
                matchAccountId = entry.matchAccountId,
                matchMode = entry.matchMode,
                actionCategory = entry.actionCategory,
                actionSubcategory = entry.actionSubcategory,
                actionNote = entry.actionNote,
                scopes = entry.scopes,
            )
        },
        expenseTaxonomy = document.canonicalCategoryTaxonomy("expense"),
        incomeTaxonomy = document.canonicalCategoryTaxonomy("income"),
        categoryIconPack = nativeIconPack,
        categoryGlyphOverrides = nativeGlyphOverrides,
        activityCatalogGlyphOverrides = activityCatalogGlyphOverrides,
        categoryIconColors = document.settingsObject().obj("categoryIconColors")
            .mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
            }.toMap(),
        subcategoryIconColors = document.settingsObject().obj("subcategoryIconColors")
            .mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
            }.toMap(),
        budgetCategories = allowedBudgetCategories,
        ruleSubcategories = ruleSubcategories,
        categoryBudgets = budgetProgressRows.filter { it.scope == "category" && !it.category.isNullOrBlank() }
            .map { row ->
                CategoryBudget(
                    id = row.id,
                    name = row.category.orEmpty(),
                    monthlyLimitText = row.baseLimit.toPlainPlanMoney(),
                    alertThresholdText = (row.alertThreshold * 100).roundToInt().toString(),
                    spent = row.used,
                    rawSpent = row.rawUsed,
                    remaining = row.remaining,
                    status = row.status,
                    effectiveLimit = row.limit,
                    carried = row.carried,
                    carryover = row.carryover,
                    projectedDue = row.projectedDue,
                    projectedRemaining = row.projectedRemaining,
                    projectedStatus = row.projectedStatus,
                )
            },
        subcategoryBudgets = budgetProgressRows
            .filter { it.scope == "subcategory" &&
                !it.category.isNullOrBlank() && !it.subcategory.isNullOrBlank() }
            .map { row ->
                CategoryBudget(
                    id = row.id,
                    name = row.category.orEmpty() + " › " + row.subcategory.orEmpty(),
                    monthlyLimitText = row.baseLimit.toPlainPlanMoney(),
                    alertThresholdText = (row.alertThreshold * 100).roundToInt().toString(),
                    spent = row.used,
                    rawSpent = row.rawUsed,
                    remaining = row.remaining,
                    status = row.status,
                    effectiveLimit = row.limit,
                    carried = row.carried,
                    carryover = row.carryover,
                    projectedDue = row.projectedDue,
                    projectedRemaining = row.projectedRemaining,
                    projectedStatus = row.projectedStatus,
                    category = row.category,
                    subcategory = row.subcategory,
                )
            },
        budget = BudgetDraft(
            monthlyLimitText = canonicalBudget?.amount?.toPlainPlanMoney() ?: "",
            alertThresholdText = (canonicalBudget?.alertThreshold ?: 80).toString(),
        ),
        overallBudgetId = editableOverallBudgetId,
        forecastHorizonDays = horizonDays,
        forecastStartDateIso = today.toString(),
        forecastEndDateIso = horizonEnd.toString(),
        forecastStartBalance = startBalance,
        forecastExpectedIncome = spendableForecast.income,
        forecastObligations = spendableForecast.outflow,
        forecastTransferImpact = spendableForecast.transferImpact,
        forecastEndBalance = spendableForecast.closingBalance,
        forecastEndDateLabel = horizonEnd.format(
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("el-GR")),
        ),
        budgetSpent = categorizedBudgetTotal,
        budgetProjectedDue = budgetProgressRows.firstOrNull { it.scope == "overall" }
            ?.projectedDue ?: 0.0,
        budgetProjectedRemaining = budgetProgressRows.firstOrNull { it.scope == "overall" }
            ?.projectedRemaining ?: 0.0,
        budgetProjectedStatus = budgetProgressRows.firstOrNull { it.scope == "overall" }
            ?.projectedStatus ?: "ok",
        budgetKnownCommitments = document.canonicalBudgetProjectedCommitments(
            month.toString(), today.toString(),
        ),
        budgetMonthLabel = month.atDay(1).format(
            DateTimeFormatter.ofPattern("MMM yyyy", Locale.forLanguageTag("el-GR")),
        ),
        budgetSelectedMonthIso = month.toString(),
        message = previous?.message,
    )
}

internal fun canonicalPlannedItems(
    document: CanonicalFinanceDocument,
    today: LocalDate,
): List<PlannedItem> {
    val accounts = document.canonicalAccounts()
    val accountNames = accounts.associate { account ->
        account.id to financialAccountDisplayName(account.id, account.name, account.kind, account.providerId)
    }
    val scheduled = document.canonicalScheduled()
        .filter { it.status == "pending" }
        .map { item ->
            val dueDate = item.dueDate.toLocalDateOrNull()
            PlannedItem(
                id = item.id,
                title = item.note.ifBlank { scheduledPlanKindLabel(item.kind) },
                dueLabel = dueDate?.let { formatPlanDueDate(it, today) } ?: item.dueDate.ifBlank { "Χωρίς ημερομηνία" },
                dueDateIso = dueDate?.toString().orEmpty(),
                amount = item.amount,
                kind = PlannedKind.SCHEDULED,
                flow = when (item.kind) {
                    "income" -> PlannedFlow.INCOME
                    "transfer" -> PlannedFlow.TRANSFER
                    else -> PlannedFlow.OBLIGATION
                },
                category = item.category.orEmpty(),
                accountLabel = when (item.kind) {
                    "transfer" -> transferRouteLabel(item.fromAccountId, item.toAccountId, accountNames)
                    else -> item.accountId?.let(accountNames::get).orEmpty()
                },
                urgency = urgencyFor(dueDate, today),
            )
        }

    val recurring = document.activeCanonicalRecurringItems().mapNotNull { item ->
        val expanded = document.hasExpandedRecurringProjection(item)
        val cycles = if (expanded) document.expandedRecurringCycles(item, today) else null
        val dueDate = if (expanded) cycles?.overdue?.firstOrNull() ?: cycles?.next
            else document.nextCanonicalRecurringDate(item, today)
        val amount = if (expanded) {
            val due = dueDate ?: return@mapNotNull null
            document.recurringCycleRemaining(item, due, today)?.takeIf { it > 0.0 }
                ?: return@mapNotNull null
        } else item.amount
        PlannedItem(
            id = item.id,
            title = item.name,
            dueLabel = dueDate?.let { formatPlanDueDate(it, today) } ?: "Επαναλαμβανόμενο",
            dueDateIso = dueDate?.toString().orEmpty(),
            amount = amount,
            kind = PlannedKind.RECURRING,
            flow = PlannedFlow.OBLIGATION,
            category = item.category,
            accountLabel = accountNames[item.accountId].orEmpty(),
            note = item.note,
            urgency = urgencyFor(dueDate, today),
        )
    }

    return (scheduled + recurring)
        .sortedWith(
            compareBy<PlannedItem> { it.dueDateIso.ifBlank { "9999-12-31" } }
                .thenBy { it.title.lowercase(Locale.forLanguageTag("el-GR")) }
                .thenBy { it.id },
        )
}

private fun urgencyFor(dueDate: LocalDate?, today: LocalDate): PlannedUrgency = when {
    dueDate == null -> PlannedUrgency.LATER
    dueDate.isBefore(today) -> PlannedUrgency.OVERDUE
    !dueDate.isAfter(today.plusDays(7)) -> PlannedUrgency.THIS_WEEK
    else -> PlannedUrgency.LATER
}

private fun transferRouteLabel(
    fromAccountId: String?,
    toAccountId: String?,
    accountNames: Map<String, String>,
): String {
    val from = fromAccountId?.let(accountNames::get)
    val to = toAccountId?.let(accountNames::get)
    return when {
        from != null && to != null -> "Από $from → Προς $to"
        from != null -> "Από $from"
        to != null -> "Προς $to"
        else -> ""
    }
}

private fun formatPlanDueDate(date: LocalDate, today: LocalDate): String {
    val pattern = if (date.year == today.year) "d MMM" else "d MMM yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag("el-GR")))
}

private fun scheduledPlanKindLabel(kind: String): String = when (kind) {
    "expense" -> "Προγραμματισμένο έξοδο"
    "income" -> "Προγραμματισμένο έσοδο"
    "transfer" -> "Προγραμματισμένη μεταφορά"
    else -> "Προγραμματισμένη κίνηση"
}

private fun String?.toLocalDateOrNull(): LocalDate? = this
    ?.takeIf(String::isNotBlank)
    ?.let { raw -> runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() }

private fun Double.toPlainPlanMoney(): String = if (this % 1.0 == 0.0) {
    toLong().toString()
} else {
    String.format(Locale.US, "%.2f", this)
}


/** Read navigation only: exact current service, payment and physical event.
 * Never route historical allocations, stale/ambiguous or pending rows. */
internal fun recurringPaymentActivityTarget(
    plan: PlanUiState,
    activity: ActivityUiState,
    serviceId: String,
    payment: RecurringActualPaymentRow,
): String? {
    if (payment.legacyTransactionId != null || serviceId.isBlank()) return null
    val service = plan.recurringManageItems.singleOrNull { it.id == serviceId } ?: return null
    if (service.actualPaymentHistory.singleOrNull { it.eventId == payment.eventId } != payment) return null
    val item = activity.uniqueItem(payment.eventId) ?: return null
    if (item.isLegacyTransaction || item.canonicalSourceOrdinal < 0 || item.canonicalKind != "expense" ||
        item.pendingSync || item.recurringPaymentServiceId != serviceId ||
        item.rawDate != payment.dateIso || item.recurringCycleDueDate != payment.cycleDueDateIso ||
        item.recurringCycleSettled != payment.cycleSettled) return null
    val cents = exactCanonicalMoneyCentsOrNull(payment.amount)?.takeIf { it > 0 } ?: return null
    return item.id.takeIf { exactCanonicalMoneyCentsOrNull(abs(item.amount)) == cents }
}

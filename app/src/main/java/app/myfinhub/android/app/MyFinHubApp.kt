package app.myfinhub.android.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import app.myfinhub.android.designsystem.MyFinHubTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import app.myfinhub.android.designsystem.LocalFinancialProviderCatalog
import app.myfinhub.android.designsystem.LocalRecurringServiceAssets
import app.myfinhub.android.core.network.AccountMetadataRecord
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.ActivityEditScreen
import app.myfinhub.android.feature.activity.ActivityLedgerScreen
import app.myfinhub.android.feature.activity.rememberActivityLedgerViewportState
import app.myfinhub.android.feature.activity.rememberActivityRowBalances
import app.myfinhub.android.feature.activity.ActivityReadDetailScreen
import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.feature.activity.ActivityViewModel
import app.myfinhub.android.feature.home.HomeAction
import app.myfinhub.android.feature.home.HomeAttentionAction
import app.myfinhub.android.feature.home.HomeAttentionDetailScreen
import app.myfinhub.android.feature.home.HomeUiState
import app.myfinhub.android.feature.home.HomeViewModel
import app.myfinhub.android.feature.home.ProductionHomeScreen
import app.myfinhub.android.feature.insights.InsightsScreen
import app.myfinhub.android.feature.insights.InsightsUiState
import app.myfinhub.android.feature.insights.InsightsViewModel
import app.myfinhub.android.feature.money.CanonicalAccountDetailScreen
import app.myfinhub.android.feature.money.CanonicalCardCreateScreen
import app.myfinhub.android.feature.money.CanonicalCardDetailScreen
import app.myfinhub.android.feature.money.CanonicalCardSecureDetailsScreen
import app.myfinhub.android.feature.money.CardCreateRequest
import app.myfinhub.android.feature.money.CardSecretCleanupUiState
import app.myfinhub.android.feature.money.accountActivityItems
import app.myfinhub.android.feature.money.CanonicalLendingScreen
import app.myfinhub.android.feature.money.CanonicalLoansScreen
import app.myfinhub.android.feature.money.CanonicalNetPositionScreen
import app.myfinhub.android.feature.money.CanonicalWalletScreen
import app.myfinhub.android.feature.money.canOpenCreditStatementPayment
import app.myfinhub.android.feature.money.canOpenDebitCardQuickEntry
import app.myfinhub.android.feature.money.canOpenCreditCardQuickEntry
import app.myfinhub.android.feature.money.CanonicalSavingsScreen
import app.myfinhub.android.feature.money.CardSecretUiState
import app.myfinhub.android.feature.money.MoneyUiState
import app.myfinhub.android.feature.money.uniqueActiveCardForRoute
import app.myfinhub.android.feature.money.uniqueAccountForRoute
import app.myfinhub.android.feature.money.MoneyViewModel
import app.myfinhub.android.feature.plan.CanonicalBudget2026Screen
import app.myfinhub.android.feature.plan.CanonicalPlan2026Screen
import app.myfinhub.android.feature.plan.CanonicalPlanForecastScreen
import app.myfinhub.android.feature.plan.MobileRecurringOverviewScreen
import app.myfinhub.android.feature.plan.CanonicalRecurringManagementScreen
import app.myfinhub.android.feature.plan.RecurringManageItem
import app.myfinhub.android.feature.plan.CanonicalScheduledManagementScreen
import app.myfinhub.android.feature.plan.PlannedKind
import app.myfinhub.android.feature.plan.ScheduledCreateRequest
import app.myfinhub.android.feature.plan.PlanUiState
import app.myfinhub.android.feature.plan.PlanAction
import app.myfinhub.android.feature.plan.PlanViewModel
import app.myfinhub.android.feature.plan.PlannedFlow
import app.myfinhub.android.feature.plan.PlannedItem
import app.myfinhub.android.feature.receipt.LocalReceiptImportController
import app.myfinhub.android.feature.quickentry.ProductionQuickEntryScreen
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.QuickEntryBackGuard
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.fundingChoices
import app.myfinhub.android.feature.quickentry.QuickEntryViewModel
import app.myfinhub.android.feature.utilities.AppDiagnosticsSnapshot
import app.myfinhub.android.feature.utilities.FrontendUtilitiesAction
import app.myfinhub.android.feature.utilities.FrontendUtilitiesUiState
import app.myfinhub.android.feature.utilities.NoticeHistoryScreen
import app.myfinhub.android.core.ui.PrivacySafeNoticeRecord
import app.myfinhub.android.feature.utilities.ProductionDiagnosticsScreen
import app.myfinhub.android.feature.utilities.MobileDeviceSettingsScreen
import app.myfinhub.android.feature.utilities.reduceFrontendUtilities

@Composable
fun MyFinHubApp(
    homeViewModel: HomeViewModel = viewModel(),
    activityViewModel: ActivityViewModel = viewModel(),
    quickEntryViewModel: QuickEntryViewModel = viewModel(),
    moneyViewModel: MoneyViewModel = viewModel(),
    planViewModel: PlanViewModel = viewModel(),
    insightsViewModel: InsightsViewModel = viewModel(),
) {
    val homeState by homeViewModel.state.collectAsStateWithLifecycle()
    val activityState by activityViewModel.state.collectAsStateWithLifecycle()
    val quickEntryState by quickEntryViewModel.state.collectAsStateWithLifecycle()
    val moneyState by moneyViewModel.state.collectAsStateWithLifecycle()
    val planState by planViewModel.state.collectAsStateWithLifecycle()
    val insightsState by insightsViewModel.state.collectAsStateWithLifecycle()

    MyFinHubTheme {
        MyFinHubAppContent(
            homeState = homeState,
            onHomeAction = homeViewModel::onAction,
            activityState = activityState,
            onActivityAction = activityViewModel::onAction,
            quickEntryState = quickEntryState,
            onQuickEntryAction = quickEntryViewModel::onAction,
            moneyState = moneyState,
            onDeleteCard = moneyViewModel::deleteCard,
            planState = planState,
            onPlanAction = planViewModel::onAction,
            insightsState = insightsState,
        )
    }
}

@Composable
internal fun MyFinHubAppContent(
    homeState: HomeUiState,
    onHomeAction: (HomeAction) -> Unit,
    accountMetadata: Map<String, AccountMetadataRecord> = emptyMap(),
    accountMetadataLoaded: Boolean = false,
    onSaveAccountIban: ((String, String?, Long) -> Unit)? = null,
    accountMetadataSaving: Boolean = false,
    activityState: ActivityUiState = ActivityUiState(),
    activityHistoricalBalance: ((app.myfinhub.android.feature.activity.ActivityItem) -> Double?)? = null,
    activityRunningBalances: ((app.myfinhub.android.feature.activity.ActivityItem) -> Map<String, Double>)? = null,
    activityRunningBalanceLookup: (suspend (app.myfinhub.android.feature.activity.ActivityItem) -> Map<String, Double>)? = null,
    onActivityAction: (ActivityAction) -> Unit = {},
    activityMutationInFlight: Boolean = false,
    activityMutationBlocked: Boolean = false,
    expenseCorrectionCompletion: Long = 0,
    quickEntryState: QuickEntryUiState = QuickEntryUiState(),
    onQuickEntryAction: (QuickEntryAction) -> Unit = {},
    quickEntryMutationInFlight: Boolean = false,
    quickEntryMutationBlocked: Boolean = false,
    moneyState: MoneyUiState = MoneyUiState(),
    financialProviderCatalog: List<app.myfinhub.android.core.network.FinancialProviderRecord> = emptyList(),
    recurringServiceAssets: List<app.myfinhub.android.core.network.RecurringServiceAssetRecord> = emptyList(),
    backupFinanceDocument: JsonObject? = null,
    backupPendingChangeCount: Int = 0,
    backupMutationBlocked: Boolean = false,
    backupOffline: Boolean = false,
    deviceSessions: DeviceSessionsUiSnapshot = DeviceSessionsUiSnapshot(),
    serverHistory: app.myfinhub.android.core.network.ServerFinanceHistorySummary? = null,
    serverHistoryEnabled: Boolean = false,
    serverHistoryLoaded: Boolean = false,
    onRefreshServerHistory: () -> Unit = {},
    accountSecurityEnabled: Boolean = false,
    accountSecuritySaving: Boolean = false,
    accountSecurityFeedback: String? = null,
    onChangeAccountSecurity: ((app.myfinhub.android.core.network.WebAccountSecurityChange) -> Unit)? = null,
    onRevokeDeviceSession: ((String) -> Unit)? = null,
    cardSecretState: CardSecretUiState = CardSecretUiState.Hidden(),
    cardSecretAccessAllowed: Boolean = true,
    cardSecretCleanupState: CardSecretCleanupUiState = CardSecretCleanupUiState.Idle,
    onCardDetailOpened: (String) -> Unit = {},
    onCardDetailClosed: (String) -> Unit = {},
    onRevealCardSecrets: () -> Unit = {},
    onHideCardSecrets: () -> Unit = {},
    onSaveEditedCardSecrets: (String, CharArray?, CharArray?, CharArray?) -> Unit = { _, pan, expiry, cvv ->
        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
    },
    onSaveCardDetails: (String, CharArray, CharArray, CharArray) -> Unit = { _, pan, expiry, cvv ->
        pan.fill('\u0000'); expiry.fill('\u0000'); cvv.fill('\u0000')
    },
    onRetryCardSecretCleanup: (String) -> Unit = {},
    onDeleteCard: (String) -> Unit = {},
    onRestoreCard: (String) -> Unit = {},
    onCreateCard: (CardCreateRequest) -> Unit = {},
    onSaveCardProfile: ((app.myfinhub.android.feature.money.CardProfileEditRequest) -> Unit)? = null,
    onSaveCreditBillingSettings: ((app.myfinhub.android.feature.money.CreditBillingSettingsRequest) -> Unit)? = null,
    onAddCreditRateVersion: ((app.myfinhub.android.feature.money.CreditRateVersionRequest) -> Unit)? = null,
    planState: PlanUiState = PlanUiState(),
    onPlanAction: (PlanAction) -> Unit = {},
    onSaveBudget: (String, String) -> Unit = { _, _ -> },
    onSaveCategoryBudget: (app.myfinhub.android.feature.plan.CategoryBudgetEditRequest) -> Unit = {},
    onDeleteCategoryBudget: (String) -> Unit = {},
    onSaveSubcategoryBudget: (app.myfinhub.android.feature.plan.SubcategoryBudgetEditRequest) -> Unit = {},
    onDeleteSubcategoryBudget: (String) -> Unit = {},
    onDeleteOverallBudget: (String) -> Unit = {},
    onSaveMonthlySavingsRate: ((String) -> Unit)? = null,
    onToggleTransactionRule: ((String, Boolean) -> Unit)? = null,
    onSaveTransactionRule: ((app.myfinhub.android.feature.utilities.TransactionRuleEditRequest) -> Unit)? = null,
    onSaveCounterparty: ((app.myfinhub.android.feature.utilities.CanonicalCounterpartyEditRequest) -> Unit)? = null,
    onSaveManagedAccount: ((app.myfinhub.android.feature.utilities.ManagedAccountEditRequest) -> Unit)? = null,
    onDeleteUnusedCustomCashAccount: ((String) -> Unit)? = null,
    onReorderCategoryTaxonomy: ((String, String, String?, Int) -> Unit)? = null,
    onAddCategoryTaxonomy: ((String, String, String?) -> Unit)? = null,
    onRenameCategoryTaxonomy: ((String, String, String?, String) -> Unit)? = null,
    onMoveSubcategoryTaxonomy: ((String, String, String, String) -> Unit)? = null,
    onRetireCategoryTaxonomy: ((String, String, String?) -> Unit)? = null,
    onSetCategoryIconColor: ((String, String, String?, String?) -> Unit)? = null,
    onSetCategoryIconPack: ((String) -> Unit)? = null,
    onSetCategoryIconGlyph: ((String, String, String?, String?) -> Unit)? = null,
    onSetDefaultManagedAccount: ((String, String) -> Unit)? = null,
    onLinkActivityCounterparty: ((String, String?) -> Unit)? = null,
    onDeleteTransactionRule: ((String) -> Unit)? = null,
    onReorderTransactionRule: ((String, Int) -> Unit)? = null,
    onSetRecurringStatus: (String, String) -> Unit = { _, _ -> },
    onCreateRecurring: (app.myfinhub.android.feature.plan.RecurringCreateRequest) -> Unit = {},
    onEditRecurring: (String, app.myfinhub.android.feature.plan.RecurringCreateRequest) -> Unit = { _, _ -> },
    onEditRecurringPrice: ((app.myfinhub.android.feature.plan.RecurringPriceEditRequest) -> Unit)? = null,
    onEditRecurringDefinition: ((app.myfinhub.android.feature.plan.RecurringDefinitionEditRequest) -> Unit)? = null,
    onCreateScheduled: (ScheduledCreateRequest) -> Unit = {},
    onCompleteScheduled: (app.myfinhub.android.feature.plan.ScheduledCompletionRequest) -> Unit = {},
    onCloseScheduled: (String, String) -> Unit = { _, _ -> },
    onRecordLoanPayment: (String, String, String, Int, Double?, String?) -> Unit = { _, _, _, _, _, _ -> },
    onManageLoanLiability: ((LoanLiabilityEditorReview, LoanLiabilityEditorAction) -> Unit)? = null,
    onSaveLoanMetadata: ((app.myfinhub.android.feature.money.LoanMetadataEditRequest) -> Unit)? = null,
    onConfirmLendingPlan: ((app.myfinhub.android.core.data.CanonicalLendingPlanReview) -> Unit)? = null,
    onWriteOffLending: ((app.myfinhub.android.core.data.CanonicalLendingWriteOffReview, String) -> Unit)? = null,
    onSetLendingArchive: ((app.myfinhub.android.core.data.CanonicalLendingArchiveReview) -> Unit)? = null,
    onSaveSavingsGoal: ((String?, String, String, String?) -> Unit)? = null,
    onDeleteSavingsGoal: ((String) -> Unit)? = null,
    planMutationInFlight: Boolean = false,
    planMutationBlocked: Boolean = false,
    insightsState: InsightsUiState = InsightsUiState(),
    onEditExpenseAnalysis: ((app.myfinhub.android.core.data.ExpenseAnalysisEditRequest) -> Unit)? = null,
    diagnostics: AppDiagnosticsSnapshot? = null,
    noticeHistory: List<PrivacySafeNoticeRecord> = emptyList(),
    onLogout: (() -> Unit)? = null,
    // Internal test-only entry for exercising retained Plan/Insights routes without
    // exposing them as mobile tabs or weakening installed-state migration.
    legacyTestInitialDestination: TopLevelDestination? = null,
    onRenameDeviceSession: ((String, String) -> Unit)? = null,
) {
    // Display server-owned provider names only for exact canonical provider IDs.
    // Never use a matching label as a surrogate owner ID or load an unverified URL.
    val homeProviderState = remember(homeState, financialProviderCatalog) {
        homeState.copy(accounts = homeState.accounts.map { account ->
            account.copy(institution = canonicalCatalogProviderName(
                account.providerId, account.institution, financialProviderCatalog,
            ))
        })
    }
    val moneyProviderState = remember(moneyState, financialProviderCatalog) {
        moneyState.copy(accounts = moneyState.accounts.map { account ->
            account.copy(institution = canonicalCatalogProviderName(
                account.providerId, account.institution, financialProviderCatalog,
            ))
        })
    }

    var currentDestination by rememberSaveable {
        mutableStateOf(legacyTestInitialDestination ?: TopLevelDestination.HOME)
    }
    // Older installed versions persisted the five-tab selection. Safely restore
    // a visible primary destination. The optional internal test-only entry lets
    // regression tests exercise hidden legacy screens without adding tabs.
    LaunchedEffect(currentDestination, legacyTestInitialDestination) {
        if (legacyTestInitialDestination == null &&
            currentDestination !in primaryMobileDestinations
        ) {
            currentDestination = TopLevelDestination.HOME
        }
    }
    var walletAccountsRequest by rememberSaveable { mutableStateOf(0) }
    var insightsPeriodId by rememberSaveable { mutableStateOf(insightsState.defaultPeriodId) }
    var frontendUtilitiesState by remember { mutableStateOf(FrontendUtilitiesUiState()) }

    val onFrontendUtilitiesAction: (FrontendUtilitiesAction) -> Unit = { action ->
        frontendUtilitiesState = reduceFrontendUtilities(frontendUtilitiesState, action)
    }
    val homeBackStack = rememberNavBackStack(AppRoute.Home)
    val activityBackStack = rememberNavBackStack(AppRoute.Activity)
    // Keep only the primary Activity viewport at the shell's lifetime. This
    // survives opening a detail or switching tabs, and observes filters while
    // Activity is absent (e.g. Home's account-specific history shortcut).
    val activityLedgerViewportState = rememberActivityLedgerViewportState(activityState)
    val moneyBackStack = rememberNavBackStack(AppRoute.Money)
    val planBackStack = rememberNavBackStack(AppRoute.Plan)
    val insightsBackStack = rememberNavBackStack(AppRoute.Insights)

    val activeBackStack: NavBackStack<NavKey> = when (currentDestination) {
        TopLevelDestination.HOME -> homeBackStack
        TopLevelDestination.ACTIVITY -> activityBackStack
        TopLevelDestination.MONEY -> moneyBackStack
        TopLevelDestination.PLAN -> planBackStack
        TopLevelDestination.INSIGHTS -> insightsBackStack
    }
    val receiptImport = LocalReceiptImportController.current
    val reviewedReceipt = receiptImport?.prefill
    val hasUnsavedDraft = quickEntryState.dirty && !quickEntryState.persisted && !quickEntryState.pendingSync
    val mayApplyReview = !quickEntryMutationInFlight && !quickEntryMutationBlocked
    val liveMayApplyReview by rememberUpdatedState(mayApplyReview)
    val liveHasUnsavedDraft by rememberUpdatedState(hasUnsavedDraft)
    val liveQuickEntryState by rememberUpdatedState(quickEntryState)
    val liveReviewedReceipt by rememberUpdatedState(reviewedReceipt)
    val liveBackStack by rememberUpdatedState(activeBackStack)
    val receiptScope = rememberCoroutineScope()
    var applyingReceipt by remember { mutableStateOf(false) }
    suspend fun applyReviewedReceipt(replaceConfirmed: Boolean) {
        val proposal = reviewedReceipt ?: return
        val controller = receiptImport ?: return
        if (!mayApplyReview || applyingReceipt) return
        // Explicit replacement applies only to the draft the user confirmed.
        val expectedDraft = quickEntryState.takeIf { replaceConfirmed }
        applyingReceipt = true
        try {
            if (controller.applyReviewed {
                    liveMayApplyReview && liveReviewedReceipt == proposal &&
                        (!liveHasUnsavedDraft || expectedDraft == liveQuickEntryState)
                }) {
                onQuickEntryAction(QuickEntryAction.ReceiptPrefilled(proposal))
                liveBackStack.pushIfNew(AppRoute.QuickEntry)
            }
        } finally { applyingReceipt = false }
    }
    LaunchedEffect(reviewedReceipt, hasUnsavedDraft, mayApplyReview) {
        if (!hasUnsavedDraft) applyReviewedReceipt(replaceConfirmed = false)
    }
    if (reviewedReceipt != null && hasUnsavedDraft) {
        AlertDialog(
            onDismissRequest = { receiptImport?.dismissReviewed?.invoke() },
            title = { Text("Αντικατάσταση καταχώρισης;") },
            text = { Text("Υπάρχει μη αποθηκευμένη καταχώριση. Θέλεις να την αντικαταστήσεις με την εισαγωγή που έλεγξες;") },
            confirmButton = {
                TextButton(onClick = { receiptScope.launch { applyReviewedReceipt(replaceConfirmed = true) } },
                    enabled = mayApplyReview && !applyingReceipt) {
                    Text("Αντικατάσταση")
                }
            },
            dismissButton = {
                TextButton(onClick = { receiptImport?.dismissReviewed?.invoke() }) { Text("Διατήρηση καταχώρισης") }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.Inherit),
        )
    }
    val activeRoute = activeBackStack.lastOrNull() as? AppRoute
    val hideVaultForRoute = shouldHideCardSecretsForRoute(currentDestination, activeRoute)
    // Frame-local guard: an outgoing Nav3 scene cannot render a prior wallet PAN/CVV
    // after the active route changes, even before the asynchronous controller revoke.
    val cardSecretStateForRoute = if (hideVaultForRoute) CardSecretUiState.Hidden()
        else cardSecretState

    // Revoke both exposed values and in-flight reads. Key this effect by whether
    // the controller currently contains a reveal/pending read as well as the route:
    // bearer refresh can start a new GET while the non-vault destination stays put.
    val vaultNeedsRevocation = hideVaultForRoute &&
        (cardSecretState is CardSecretUiState.Revealed ||
            cardSecretState is CardSecretUiState.Loading)
    LaunchedEffect(hideVaultForRoute, vaultNeedsRevocation) {
        if (vaultNeedsRevocation) onHideCardSecrets()
    }

    fun openFastExpense(backStack: NavBackStack<NavKey>) {
        onQuickEntryAction(QuickEntryAction.StartBlank())
        backStack.pushIfNew(AppRoute.QuickEntry)
    }

    // One source of truth for every read-only card/history event destination.
    val fullActivityIdCounts = remember(activityState.items) {
        activityState.items.groupingBy { it.id }.eachCount()
    }
    val fullStatementIdCounts = remember(
        moneyState.creditStatementSourceIdCounts,
        moneyState.creditStatementsByCard,
    ) {
        // When production supplied raw identity counts, never infer uniqueness
        // from only the currently renderable active-card projections. Missing,
        // archived and malformed foreign records must still block collision.
        moneyState.creditStatementSourceIdCounts
            ?: moneyState.creditStatementsByCard.values.flatten()
                .groupingBy { it.id }.eachCount()
    }
    val navigationContent: @Composable () -> Unit = {
        CompositionLocalProvider(
            LocalFinancialProviderCatalog provides financialProviderCatalog,
            LocalRecurringServiceAssets provides recurringServiceAssets,
        ) {
        NavDisplay(
            backStack = activeBackStack,
            onBack = {
                if (activeBackStack.size > 1) activeBackStack.removeLastOrNull()
            },
            entryProvider = entryProvider {
                entry<AppRoute.Home> {
                    ProductionHomeScreen(
                        state = homeProviderState,
                        financeCacheMode = backupOffline,
                        pendingFinanceChanges = backupPendingChangeCount,
                        accountMetadata = accountMetadata,
                        accountMetadataLoaded = accountMetadataLoaded,
                        onAction = onHomeAction,
                        onOpenAttention = { id ->
                            if (homeState.uniqueAttention(id) != null) {
                                homeBackStack.pushIfNew(AppRoute.HomeAttention(id))
                            }
                        },
                        onOpenSettings = { homeBackStack.pushIfNew(AppRoute.Settings) },
                        pendingBankSmsCount = receiptImport?.pendingBankSmsCount ?: 0,
                        onOpenBankSms = receiptImport?.openBankInbox?.takeIf { app.myfinhub.android.BuildConfig.BANK_SMS_CAPTURE_ENABLED },
                        onOpenQuickEntry = { openFastExpense(homeBackStack) },
                        onAccountQuickEntry = { accountId, role ->
                            if (moneyProviderState.uniqueAccountForRoute(accountId) != null) {
                                onQuickEntryAction(
                                    if (role == app.myfinhub.android.feature.home.HomePrimaryRole.SAVINGS) {
                                        QuickEntryAction.StartBlank(QuickEntryKind.SAVING, destinationId = accountId)
                                    } else {
                                        QuickEntryAction.StartBlank(accountId = accountId)
                                    },
                                )
                                homeBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onAccountTransactions = { accountId ->
                            if (moneyProviderState.uniqueAccountForRoute(accountId) != null) {
                                onActivityAction(ActivityAction.ApplyFilters(
                                    type = app.myfinhub.android.feature.activity.ActivityFilter.ALL,
                                    accountId = accountId, category = null,
                                    dateFrom = null, dateTo = null,
                                ))
                                activityBackStack.popToRoot()
                                currentDestination = TopLevelDestination.ACTIVITY
                            }
                        },
                        onOpenAccount = { accountId ->
                            if (moneyProviderState.uniqueAccountForRoute(accountId) != null) {
                                homeBackStack.pushIfNew(AppRoute.AccountDetail(accountId))
                            }
                        },
                        onOpenAllAccounts = { homeBackStack.pushIfNew(AppRoute.Accounts) },
                        canOpenRecent = activityState::isUniqueMutationTarget,
                        onOpenRecent = { eventId ->
                            if (activityState.isUniqueMutationTarget(eventId)) {
                                homeBackStack.pushIfNew(AppRoute.ActivityDetail(eventId))
                            }
                        },
                    )
                }
                entry<AppRoute.HomeAttention> { route ->
                    HomeAttentionDetailScreen(
                        item = homeState.uniqueAttention(route.attentionId),
                        onMarkReviewed = {
                            if (homeState.uniqueAttention(route.attentionId) != null) {
                                onHomeAction(HomeAction.DismissAttention(route.attentionId))
                                homeBackStack.removeLastOrNull()
                            }
                        },
                        onBack = { homeBackStack.removeLastOrNull() },
                        onOpenAction = {
                            val current = homeState.uniqueAttention(route.attentionId)
                            if (current != null) {
                                homeBackStack.popToRoot()
                                if (current.action == HomeAttentionAction.ACTIVITY) {
                                    currentDestination = TopLevelDestination.ACTIVITY
                                    activityBackStack.popToRoot()
                                } else {
                                    // A contextual scheduled-item action does not need a Plan tab.
                                    homeBackStack.pushIfNew(AppRoute.PlanScheduled)
                                }
                            }
                        },
                    )
                }
                entry<AppRoute.Settings> {
                    MobileDeviceSettingsScreen(
                        onBack = { homeBackStack.removeLastOrNull() },
                        onLogout = onLogout,
                        deviceSessions = deviceSessions,
                        onRenameDeviceSession = onRenameDeviceSession,
                        onRevokeDeviceSession = onRevokeDeviceSession,
                        noticeHistoryCount = noticeHistory.size,
                        onOpenBankSms = receiptImport?.openBankInbox?.takeIf { app.myfinhub.android.BuildConfig.BANK_SMS_CAPTURE_ENABLED },
                        pendingBankSmsCount = receiptImport?.pendingBankSmsCount ?: 0,
                        bankSmsSupported = app.myfinhub.android.BuildConfig.BANK_SMS_CAPTURE_ENABLED,
                        onOpenNoticeHistory = {
                            homeBackStack.pushIfNew(AppRoute.NoticeHistory)
                        },
                        onOpenDiagnostics = diagnostics?.let {
                            { homeBackStack.pushIfNew(AppRoute.Diagnostics); Unit }
                        },
                    )
                }
                entry<AppRoute.Accounts> {
                    CanonicalWalletScreen(
                        state = moneyProviderState,
                        accountsOnly = true,
                        onBack = { homeBackStack.removeLastOrNull() },
                        accountMetadata = accountMetadata,
                        accountMetadataLoaded = accountMetadataLoaded,
                        onOpenAccount = { id ->
                            if (moneyProviderState.uniqueAccountForRoute(id) != null) {
                                homeBackStack.pushIfNew(AppRoute.AccountDetail(id))
                            }
                        },
                        onOpenNetPosition = { homeBackStack.pushIfNew(AppRoute.NetPosition) },
                        onOpenCard = { id ->
                            if (moneyState.uniqueActiveCardForRoute(id) != null) {
                                currentDestination = TopLevelDestination.MONEY
                                moneyBackStack.pushIfNew(AppRoute.CardDetail(id))
                            }
                        },
                        onAddCard = {
                            currentDestination = TopLevelDestination.MONEY
                            moneyBackStack.pushIfNew(AppRoute.CardCreate)
                        },
                        onOpenLoans = { homeBackStack.pushIfNew(AppRoute.Loans) },
                        onOpenLending = { homeBackStack.pushIfNew(AppRoute.Lending) },
                    )
                }
                entry<AppRoute.NoticeHistory> {
                    NoticeHistoryScreen(
                        entries = noticeHistory,
                        onBack = { homeBackStack.removeLastOrNull() },
                    )
                }
                entry<AppRoute.Diagnostics> {
                    val snapshot = diagnostics
                    if (snapshot != null) {
                        ProductionDiagnosticsScreen(
                            diagnostics = snapshot,
                            onBack = { homeBackStack.removeLastOrNull() },
                        )
                    } else {
                        LaunchedEffect(Unit) { homeBackStack.removeLastOrNull() }
                    }
                }
                entry<AppRoute.Activity> {
                    ActivityLedgerScreen(
                            state = activityState,
                            listState = activityLedgerViewportState,
                            runningBalances = activityRunningBalances,
                            runningBalanceLookup = activityRunningBalanceLookup,
                            financeCacheMode = backupOffline,
                            pendingFinanceChanges = backupPendingChangeCount,
                            categoryIconColors = planState.categoryIconColors,
                            subcategoryIconColors = planState.subcategoryIconColors,
                            categoryGlyphOverrides = planState.categoryGlyphOverrides,
                            categoryCatalogPack = planState.categoryIconPack,
                            categoryCatalogGlyphOverrides = planState.activityCatalogGlyphOverrides,
                            onAction = onActivityAction,
                            onOpenDetail = { eventId ->
                                if (activityState.isUniqueMutationTarget(eventId)) {
                                    activityBackStack.pushIfNew(AppRoute.ActivityDetail(eventId))
                                }
                            },
                            onOpenQuickEntry = { openFastExpense(activityBackStack) },
                        )
                }
                entry<AppRoute.ActivityDetail> { route ->
                    val item = activityState.readItem(route.eventId)
                    val balances = if (item != null) {
                        rememberActivityRowBalances(item, activityRunningBalances, activityRunningBalanceLookup)
                    } else null
                    ActivityReadDetailScreen(
                        item = item,
                        accountOptions = activityState.accountOptions,
                        mutationBlocked = activityMutationBlocked || item?.linkedFeeInvalid == true || item?.sharedPurchaseReadOnly == true || item?.recurringCycleProtected == true || item?.isCanonicalCreditHistory == true || item?.isUnsupportedCanonicalEvent == true ||
                            !activityState.isUniqueMutationTarget(route.eventId),
                        historicalBalance = if (activityRunningBalanceLookup == null) {
                            item?.let { activityHistoricalBalance?.invoke(it) }
                        } else null,
                        runningBalances = balances,
                        counterpartyRows = planState.counterpartyDirectory,
                        onChooseCounterparty = onLinkActivityCounterparty?.let { callback ->
                            { selectedId ->
                                if (activityState.canMutateCurrentActivity(route.eventId, activityMutationBlocked)) {
                                    callback(route.eventId, selectedId)
                                }
                            }
                        },
                        onBack = { activeBackStack.removeLastOrNull() },
                        onEdit = {
                            if (activityState.canMutateCurrentActivity(route.eventId, activityMutationBlocked)) {
                                activeBackStack.pushIfNew(AppRoute.ActivityEdit(route.eventId))
                            }
                        },
                        onDelete = {
                            if (activityState.canMutateCurrentActivity(route.eventId, activityMutationBlocked)) {
                                onActivityAction(ActivityAction.Delete(route.eventId))
                            }
                        },
                        onDeleted = { activeBackStack.removeLastOrNull() },
                        onManageSharedPurchase = if (app.myfinhub.android.core.data.SHARED_PURCHASE_WRITES_ENABLED &&
                            item?.sharedPurchaseReview != null && item.id == route.eventId &&
                            activityState.isUniqueMutationTarget(route.eventId)) {
                            { action -> onActivityAction(action) }
                        } else null,
                        onOpenCreditContext = item?.creditContextCardId?.takeIf { cardId ->
                            moneyState.uniqueActiveCardForRoute(cardId)?.canonicalKind == "credit"
                        }?.let { cardId ->
                            {
                                if (activityState.uniqueItem(route.eventId)?.creditContextCardId == cardId &&
                                    moneyState.uniqueActiveCardForRoute(cardId)?.canonicalKind == "credit") {
                                    currentDestination = TopLevelDestination.MONEY
                                    moneyBackStack.pushIfNew(AppRoute.CardDetail(cardId))
                                }
                            }
                        },
                        sharedPurchaseActionsBlocked = activityMutationBlocked || item?.pendingSync != false,
                        sharedPurchaseCategories = activityState.expenseCategories,
                        onManageRecurringCycle = if (app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED &&
                            item?.recurringCycleReview != null && item.id == route.eventId &&
                            activityState.isUniqueMutationTarget(route.eventId)) {
                            { action -> onActivityAction(action) }
                        } else null,
                        recurringCycleActionsBlocked = activityMutationBlocked || item?.pendingSync != false,
                        onDeleteLinkedFee = { group ->
                            if (activityState.canMutateCurrentActivity(route.eventId, activityMutationBlocked))
                                onActivityAction(ActivityAction.Delete(route.eventId, group))
                        },
                    )
                }
                entry<AppRoute.ActivityEdit> { route ->
                    val item = activityState.uniqueItem(route.eventId)
                    ActivityEditScreen(
                        item = item,
                        categoryOptions = item?.let(activityState::categoryOptionsFor).orEmpty(),
                        accountOptions = activityState.accountOptions,
                        incomeCategoryOptions = activityState.incomeCategories,
                        expenseCategoryOptions = activityState.expenseCategories,
                        categoryGlyphOverrides = planState.categoryGlyphOverrides,
                        mutationInFlight = activityMutationInFlight,
                        mutationBlocked = activityMutationBlocked || item?.linkedFeeInvalid == true || item?.sharedPurchaseReadOnly == true || item?.recurringCycleProtected == true || item?.isCanonicalCreditHistory == true || item?.isUnsupportedCanonicalEvent == true ||
                            !activityState.isUniqueMutationTarget(route.eventId),
                        onBack = { activeBackStack.removeLastOrNull() },
                        onSave = { date, note, category, subcategory, legacy ->
                            if (activityState.canMutateCurrentActivity(
                                    route.eventId, activityMutationBlocked || activityMutationInFlight,
                                )
                            ) {
                                onActivityAction(
                                    ActivityAction.SaveEdit(
                                        id = route.eventId,
                                        note = note,
                                        category = category,
                                        date = date,
                                        subcategory = subcategory,
                                        legacy = legacy,
                                    ),
                                )
                            }
                        },
                        onSaved = { activeBackStack.removeLastOrNull() },
                        expenseFundingChoices = quickEntryState.fundingChoices(),
                        eventAccountOptions = quickEntryState.accounts,
                        reconciliationDocument = remember(backupFinanceDocument) {
                            backupFinanceDocument?.let { app.myfinhub.android.core.data.CanonicalFinanceDocument(it) }
                        },
                        eventPaymentSourceIds = activityState.eventPaymentSourceIds,
                        expenseCorrectionCompletion = expenseCorrectionCompletion,
                        onSaveExpense = { date, note, category, subcategory, correction ->
                            if (activityState.canMutateCurrentActivity(
                                    route.eventId, activityMutationBlocked || activityMutationInFlight,
                                )
                            ) onActivityAction(ActivityAction.SaveEdit(
                                id = route.eventId, note = note, category = category,
                                date = date, subcategory = subcategory, expenseCorrection = correction,
                            ))
                        },
                        onSaveEvent = { date, note, category, subcategory, correction ->
                            if (activityState.canMutateCurrentActivity(
                                    route.eventId, activityMutationBlocked || activityMutationInFlight,
                                )
                            ) onActivityAction(ActivityAction.SaveEdit(
                                id = route.eventId, note = note, category = category,
                                date = date, subcategory = subcategory, eventCorrection = correction,
                            ))
                        },
                        onSaveLinkedFee = { date, note, category, subcategory, group ->
                            if (activityState.canMutateCurrentActivity(
                                    route.eventId, activityMutationBlocked || activityMutationInFlight,
                                )
                            ) onActivityAction(ActivityAction.SaveEdit(
                                id = route.eventId, note = note, category = category,
                                date = date, subcategory = subcategory, expectedLinkedFee = group,
                            ))
                        },
                        onSaveLinkedFeeFinancial = { date, note, category, subcategory, group, correction ->
                            if (activityState.canMutateCurrentActivity(
                                    route.eventId, activityMutationBlocked || activityMutationInFlight,
                                )
                            ) onActivityAction(ActivityAction.SaveEdit(
                                id = route.eventId, note = note, category = category,
                                date = date, subcategory = subcategory, expectedLinkedFee = group,
                                linkedFeeCorrection = correction,
                            ))
                        },
                    )
                }
                entry<AppRoute.CategoryActivity> { route ->
                    ActivityLedgerScreen(
                        runningBalances = activityRunningBalances,
                        runningBalanceLookup = activityRunningBalanceLookup,
                        financeCacheMode = backupOffline,
                        pendingFinanceChanges = backupPendingChangeCount,
                        categoryIconColors = planState.categoryIconColors,
                        subcategoryIconColors = planState.subcategoryIconColors,
                        categoryGlyphOverrides = planState.categoryGlyphOverrides,
                        categoryCatalogPack = planState.categoryIconPack,
                        categoryCatalogGlyphOverrides = planState.activityCatalogGlyphOverrides,
                        state = activityState.forCategories(
                            categories = route.categories.ifEmpty { listOf(route.category) },
                            label = route.category,
                            start = route.start,
                            end = route.end,
                        ),
                        onAction = onActivityAction,
                        onOpenDetail = { eventId ->
                            if (activityState.isUniqueMutationTarget(eventId)) {
                                activeBackStack.pushIfNew(AppRoute.ActivityDetail(eventId))
                            }
                        },
                        onOpenQuickEntry = { openFastExpense(activeBackStack) },
                        onBack = { activeBackStack.removeLastOrNull() },
                    )
                }
                entry<AppRoute.QuickEntry> {
                    QuickEntryBackGuard(
                        state = quickEntryState,
                        onAction = onQuickEntryAction,
                        onExit = { activeBackStack.removeLastOrNull() },
                        mutationInFlight = quickEntryMutationInFlight,
                    ) { requestExit ->
                        ProductionQuickEntryScreen(
                            state = quickEntryState,
                            onAction = onQuickEntryAction,
                            onBack = requestExit,
                            mutationInFlight = quickEntryMutationInFlight,
                            mutationBlocked = quickEntryMutationBlocked,
                            categoryGlyphOverrides = planState.categoryGlyphOverrides,
                        )
                    }
                }
                entry<AppRoute.Money> {
                    CanonicalWalletScreen(
                        state = moneyProviderState,
                        cardsOnly = true,
                        companionMode = true,
                        financeCacheMode = backupOffline,
                        pendingFinanceChanges = backupPendingChangeCount,
                        transactionEntryEnabled = !quickEntryMutationInFlight,
                        onOpenQuickEntry = {
                            if (!quickEntryMutationInFlight) openFastExpense(moneyBackStack)
                        },
                        onAddDebitExpense = { cardId ->
                            if (!quickEntryMutationInFlight &&
                                canOpenDebitCardQuickEntry(moneyState.uniqueActiveCardForRoute(cardId))
                            ) {
                                onQuickEntryAction(QuickEntryAction.StartDebitExpense)
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onOpenAccount = { accountId ->
                            if (moneyProviderState.uniqueAccountForRoute(accountId) != null) {
                                moneyBackStack.pushIfNew(AppRoute.AccountDetail(accountId))
                            }
                        },
                        accountMetadata = accountMetadata,
                        accountMetadataLoaded = accountMetadataLoaded,
                        onOpenNetPosition = { moneyBackStack.pushIfNew(AppRoute.NetPosition) },
                        onOpenCard = { cardId ->
                            if (moneyState.uniqueActiveCardForRoute(cardId) != null) {
                                moneyBackStack.pushIfNew(AppRoute.CardDetail(cardId))
                            }
                        },
                        onPayCreditCard = { cardId ->
                            if (!quickEntryMutationInFlight && canOpenCreditCardQuickEntry(
                                    moneyState.uniqueActiveCardForRoute(cardId), payment = true,
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.StartBlank(QuickEntryKind.CARD_PAYMENT, cardId = cardId))
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onPayCreditStatement = { cardId, statementId, remaining ->
                            if (!quickEntryMutationInFlight && canOpenCreditCardQuickEntry(
                                    moneyState.uniqueActiveCardForRoute(cardId), payment = true,
                                ) && canOpenCreditStatementPayment(
                                    cardId, statementId, remaining,
                                    moneyState.creditStatementsByCard[cardId].orEmpty(),
                                    fullStatementIdCounts,
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.Reset)
                                onQuickEntryAction(QuickEntryAction.SelectKind(QuickEntryKind.CARD_PAYMENT))
                                onQuickEntryAction(QuickEntryAction.CardChanged(cardId))
                                onQuickEntryAction(QuickEntryAction.StatementChanged(statementId))
                                onQuickEntryAction(QuickEntryAction.AmountChanged(remaining.toString()))
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onAddCreditPurchase = { cardId ->
                            if (!quickEntryMutationInFlight && canOpenCreditCardQuickEntry(
                                    moneyState.uniqueActiveCardForRoute(cardId), payment = false,
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.StartBlank(QuickEntryKind.CARD_PURCHASE, cardId = cardId))
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onOpenCreditActivity = { eventId ->
                            if (activityState.isUniqueMutationTarget(eventId)) {
                                activeBackStack.pushIfNew(AppRoute.ActivityDetail(eventId))
                            }
                        },
                        fullActivityIdCounts = fullActivityIdCounts,
                        onAddCard = { moneyBackStack.pushIfNew(AppRoute.CardCreate) },
                        cardSecretState = cardSecretStateForRoute,
                        onCardActiveChanged = onCardDetailOpened,
                        onDeleteCard = onDeleteCard,
                        onRestoreCard = onRestoreCard,
                        onOpenLoans = { moneyBackStack.pushIfNew(AppRoute.Loans) },
                        onOpenLending = { moneyBackStack.pushIfNew(AppRoute.Lending) },
                    )
                }
                entry<AppRoute.AccountDetail> { route ->
                    val account = moneyProviderState.uniqueAccountForRoute(route.accountId)
                    CanonicalAccountDetailScreen(
                        account = account,
                        ibanRecord = account?.let { accountMetadata[it.id] },
                        accountMetadataLoaded = accountMetadataLoaded,
                        onSaveAccountIban = onSaveAccountIban?.let { save ->
                            { id: String, iban: String?, reviewedRevision: Long ->
                                // The root revalidates the live account, visibility, session
                                // and reviewed revision before accepting the mutation.
                                if (id == route.accountId &&
                                    moneyProviderState.uniqueAccountForRoute(id) != null &&
                                    accountMetadataLoaded && !accountMetadataSaving &&
                                    (accountMetadata[id]?.revision ?: 0L) == reviewedRevision
                                ) save(id, iban, reviewedRevision)
                            }
                        },
                        accountMetadataSaving = accountMetadataSaving,
                        activityItems = if (account == null) emptyList()
                            else accountActivityItems(route.accountId, activityState.items),
                        fullActivityIdCounts = fullActivityIdCounts,
                        categoryGlyphOverrides = planState.categoryGlyphOverrides,
                        onBack = { activeBackStack.removeLastOrNull() },
                        onOpenActivity = { eventId ->
                            if (activityState.isUniqueMutationTarget(eventId)) {
                                activeBackStack.pushIfNew(AppRoute.ActivityDetail(eventId))
                            }
                        },
                        onNewTransaction = {
                            if (moneyProviderState.uniqueAccountForRoute(route.accountId) != null) {
                                onQuickEntryAction(QuickEntryAction.StartBlank(accountId = route.accountId))
                                activeBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                    )
                }
                entry<AppRoute.NetPosition> {
                    CanonicalNetPositionScreen(
                        state = moneyProviderState,
                        onBack = { activeBackStack.removeLastOrNull() },
                    )
                }
                entry<AppRoute.CardCreate> {
                    CanonicalCardCreateScreen(
                        cards = moneyState.cards,
                        financialProviderCatalog = financialProviderCatalog,
                        onCreate = onCreateCard,
                        onSaveCardDetails = onSaveCardDetails,
                        onBack = { moneyBackStack.removeLastOrNull() },
                        mutationInFlight = planMutationInFlight,
                        mutationBlocked = planMutationBlocked,
                    )
                }
                entry<AppRoute.CardDetail> { route ->
                    val card = moneyState.uniqueActiveCardForRoute(route.cardId)
                    CanonicalCardDetailScreen(
                        companionMode = true,
                        cardId = route.cardId,
                        card = card,
                        statements = moneyState.creditStatementsByCard[route.cardId].orEmpty(),
                        fullStatementIdCounts = fullStatementIdCounts,
                        cleanupState = cardSecretCleanupState,
                        onRetryCleanup = onRetryCardSecretCleanup,
                        onOpenSecureDetails = { cardId ->
                            if (cardId == route.cardId &&
                                moneyState.uniqueActiveCardForRoute(cardId) != null
                            ) moneyBackStack.pushIfNew(AppRoute.CardSecureDetails(cardId))
                        },
                        onRemoveCard = onDeleteCard,
                        onSaveCardProfile = onSaveCardProfile,
                        onSaveCreditBillingSettings = onSaveCreditBillingSettings,
                        onAddCreditRateVersion = onAddCreditRateVersion,
                        profileMutationBlocked = planMutationInFlight || planMutationBlocked,
                        cardProviderOptions = financialProviderCatalog.map {
                            it.id to it.displayName
                        },
                        onAddPurchase = {
                            if (canOpenCreditCardQuickEntry(
                                    moneyState.uniqueActiveCardForRoute(route.cardId), payment = false,
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.StartBlank(QuickEntryKind.CARD_PURCHASE, cardId = route.cardId))
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onPayCard = {
                            if (canOpenCreditCardQuickEntry(
                                    moneyState.uniqueActiveCardForRoute(route.cardId), payment = true,
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.StartBlank(QuickEntryKind.CARD_PAYMENT, cardId = route.cardId))
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onPayStatement = { statementId, remaining ->
                            if (canOpenCreditCardQuickEntry(
                                    moneyState.uniqueActiveCardForRoute(route.cardId), payment = true,
                                ) && canOpenCreditStatementPayment(
                                    route.cardId, statementId, remaining,
                                    moneyState.creditStatementsByCard[route.cardId].orEmpty(),
                                    fullStatementIdCounts,
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.Reset)
                                onQuickEntryAction(QuickEntryAction.SelectKind(QuickEntryKind.CARD_PAYMENT))
                                onQuickEntryAction(QuickEntryAction.CardChanged(route.cardId))
                                onQuickEntryAction(QuickEntryAction.StatementChanged(statementId))
                                onQuickEntryAction(QuickEntryAction.AmountChanged(remaining.toString()))
                                moneyBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onBack = { moneyBackStack.removeLastOrNull() },
                        onOpenActivity = { eventId ->
                            if (activityState.isUniqueMutationTarget(eventId)) {
                                activeBackStack.pushIfNew(AppRoute.ActivityDetail(eventId))
                            }
                        },
                        fullActivityIdCounts = fullActivityIdCounts,
                    )
                }
                entry<AppRoute.CardSecureDetails> { route ->
                    val safeCard = moneyState.uniqueActiveCardForRoute(route.cardId)
                    val hasUniqueCard = safeCard != null
                    // Catalog refresh may invalidate a card while this route is open.
                    // Revoke read authority and clear any old reveal before reusing ID.
                    DisposableEffect(route.cardId, hasUniqueCard) {
                        if (hasUniqueCard) onCardDetailOpened(route.cardId)
                        onDispose {
                            if (hasUniqueCard) onCardDetailClosed(route.cardId)
                        }
                    }
                    CanonicalCardSecureDetailsScreen(
                        cardId = route.cardId,
                        card = safeCard,
                        secretState = if (hasUniqueCard) cardSecretStateForRoute
                            else CardSecretUiState.Hidden(route.cardId),
                        serverAccessAllowed = hasUniqueCard && cardSecretAccessAllowed,
                        onReveal = {
                            if (moneyState.uniqueActiveCardForRoute(route.cardId) != null) {
                                onRevealCardSecrets()
                            }
                        },
                        onSaveEditedSecrets = { id, pan, expiry, cvv ->
                            if (id == route.cardId && cardSecretAccessAllowed &&
                                moneyState.uniqueActiveCardForRoute(id) != null
                            ) {
                                onSaveEditedCardSecrets(id, pan, expiry, cvv)
                            } else {
                                pan?.fill('\u0000')
                                expiry?.fill('\u0000')
                                cvv?.fill('\u0000')
                            }
                        },
                        onBack = { moneyBackStack.removeLastOrNull() },
                    )
                }
                entry<AppRoute.Savings> {
                    CanonicalSavingsScreen(
                        state = moneyState,
                        onBack = { activeBackStack.removeLastOrNull() },
                        onSaveGoal = onSaveSavingsGoal,
                        onDeleteGoal = onDeleteSavingsGoal,
                        onSaveMonthlySavingsRate = onSaveMonthlySavingsRate,
                        mutationBlocked = planMutationInFlight || planMutationBlocked,
                    )
                }
                entry<AppRoute.Loans> {
                    CanonicalLoansScreen(
                        state = moneyState,
                        onBack = { activeBackStack.removeLastOrNull() },
                        onRecordPayment = onRecordLoanPayment,
                        onSaveLoanMetadata = onSaveLoanMetadata,
                        liabilityDocument = if (app.myfinhub.android.core.data.LOAN_LIABILITY_WRITES_ENABLED) {
                            remember(backupFinanceDocument) {
                                backupFinanceDocument?.let { app.myfinhub.android.core.data.CanonicalFinanceDocument(it) }
                            }
                        } else null,
                        liabilityCategories = quickEntryState.expenseCategories,
                        onManageLiability = onManageLoanLiability.takeIf {
                            app.myfinhub.android.core.data.LOAN_LIABILITY_WRITES_ENABLED
                        },
                        expenseCategories = planState.budgetCategories,
                        mutationBlocked = planMutationInFlight || planMutationBlocked,
                    )
                }
                entry<AppRoute.Lending> {
                    CanonicalLendingScreen(
                        state = moneyState,
                        lendingDocument = remember(backupFinanceDocument) {
                            backupFinanceDocument?.let { app.myfinhub.android.core.data.CanonicalFinanceDocument(it) }
                        },
                        onConfirmLendingPlan = onConfirmLendingPlan,
                        onWriteOff = onWriteOffLending,
                        onSetArchive = onSetLendingArchive,
                        onBack = { activeBackStack.removeLastOrNull() },
                        mutationBlocked = planMutationInFlight || planMutationBlocked,
                        onRecordRepayment = { lending ->
                            if (!planMutationInFlight && !planMutationBlocked &&
                                moneyState.lendingItems.count { it.personLabel == lending.personLabel } == 1 &&
                                lending.amount > 0.005
                            ) {
                                onQuickEntryAction(QuickEntryAction.Reset)
                                onQuickEntryAction(QuickEntryAction.SelectKind(QuickEntryKind.REPAYMENT))
                                onQuickEntryAction(QuickEntryAction.AmountChanged(lending.amount.toString()))
                                onQuickEntryAction(QuickEntryAction.PersonChanged(lending.personLabel))
                                if (lending.note.isNotBlank()) {
                                    onQuickEntryAction(QuickEntryAction.NoteChanged(lending.note))
                                }
                                activeBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                        onRecordLending = { person ->
                            if (!planMutationInFlight && !planMutationBlocked &&
                                person.isNotBlank() && (
                                    moneyState.lendingItems.any { it.personLabel == person } ||
                                    moneyState.lendingHistory.any { it.personLabel == person } ||
                                    person in moneyState.archivedLendingPeople ||
                                    person in moneyState.knownLendingPeople
                                )
                            ) {
                                onQuickEntryAction(QuickEntryAction.Reset)
                                onQuickEntryAction(QuickEntryAction.SelectKind(QuickEntryKind.LENDING))
                                onQuickEntryAction(QuickEntryAction.PersonChanged(person))
                                activeBackStack.pushIfNew(AppRoute.QuickEntry)
                            }
                        },
                    )
                }
                entry<AppRoute.Plan> {
                    CanonicalPlan2026Screen(
                        state = planState,
                        onOpenForecast = { planBackStack.pushIfNew(AppRoute.PlanForecast) },
                        onOpenBudget = { planBackStack.pushIfNew(AppRoute.PlanBudgets) },
                        onOpenRecurring = { planBackStack.pushIfNew(AppRoute.PlanRecurring) },
                        onOpenScheduled = { planBackStack.pushIfNew(AppRoute.PlanScheduled) },
                        onOpenSavings = { planBackStack.pushIfNew(AppRoute.Savings) },
                        onOpenLoans = { planBackStack.pushIfNew(AppRoute.Loans) },
                        onOpenLending = { planBackStack.pushIfNew(AppRoute.Lending) },
                    )
                }
                entry<AppRoute.PlanRecurring> {
                    MobileRecurringOverviewScreen(
                        items = planState.recurringManageItems,
                        onBack = { planBackStack.removeLastOrNull() },
                        onOpenManagement = { planBackStack.pushIfNew(AppRoute.PlanRecurringManage) },
                        canOpenPayment = { service, payment ->
                            recurringPaymentActivityTarget(planState, activityState, service, payment) != null
                        },
                        onOpenPayment = { service, payment ->
                            recurringPaymentActivityTarget(planState, activityState, service, payment)?.let {
                                activeBackStack.pushIfNew(AppRoute.ActivityDetail(it))
                            }
                        },
                    )
                }
                entry<AppRoute.PlanRecurringManage> {
                    val payerIdCounts = quickEntryState.accounts
                        .groupingBy { it.id }.eachCount()
                    val eligiblePayers = quickEntryState.accounts.filter {
                        it.id.isNotBlank() && it.kind != "credit" &&
                            payerIdCounts[it.id] == 1
                    }.map { it.id }.toSet()
                    CanonicalRecurringManagementScreen(
                        state = planState,
                        onBack = { planBackStack.removeLastOrNull() },
                        onStatusChanged = onSetRecurringStatus,
                        onCreate = onCreateRecurring,
                        onEdit = onEditRecurring,
                        onEditPrice = onEditRecurringPrice,
                        onEditDefinition = onEditRecurringDefinition,
                        onRecordPayment = { recurring ->
                            val current = planState.recurringManageItems
                                .singleOrNull { it.id == recurring.id }
                            if (!planMutationInFlight && !planMutationBlocked &&
                                current != null && current.status == "active"
                            ) {
                                val actions = recurringPaymentQuickEntryPrefillActions(
                                    current, quickEntryState,
                                )
                                if (actions.isNotEmpty()) {
                                    actions.forEach(onQuickEntryAction)
                                    planBackStack.pushIfNew(AppRoute.QuickEntry)
                                }
                            }
                        },
                        mutationBlocked = planMutationInFlight || planMutationBlocked,
                        paymentAccountAvailable = eligiblePayers.isNotEmpty(),
                        paymentAccountIds = eligiblePayers,
                        canOpenPayment = { service, payment ->
                            recurringPaymentActivityTarget(planState, activityState, service, payment) != null
                        },
                        onOpenPayment = { service, payment ->
                            recurringPaymentActivityTarget(planState, activityState, service, payment)?.let {
                                activeBackStack.pushIfNew(AppRoute.ActivityDetail(it))
                            }
                        },
                    )
                }
                entry<AppRoute.PlanScheduled> {
                    CanonicalScheduledManagementScreen(
                        state = planState,
                        onBack = { activeBackStack.removeLastOrNull() },
                        onCreate = onCreateScheduled,
                        onComplete = onCompleteScheduled,
                        onClose = onCloseScheduled,
                        mutationBlocked = planMutationInFlight || planMutationBlocked,
                    )
                }
                entry<AppRoute.PlanForecast> {
                    CanonicalPlanForecastScreen(
                        state = planState,
                        onBack = { planBackStack.removeLastOrNull() },
                        onRecordItem = { item ->
                            if (!planMutationInFlight && !planMutationBlocked) {
                                when (item.kind) {
                                    PlannedKind.SCHEDULED -> {
                                        // Closing a pending scheduled item must remain
                                        // inside the canonical Scheduled lifecycle.
                                        planBackStack.pushIfNew(AppRoute.PlanScheduled)
                                    }
                                    PlannedKind.RECURRING -> {
                                        val actions = forecastRecurringPaymentQuickEntryActions(
                                            item, planState, quickEntryState,
                                        )
                                        if (actions.isNotEmpty()) {
                                            actions.forEach(onQuickEntryAction)
                                            planBackStack.pushIfNew(AppRoute.QuickEntry)
                                        }
                                    }
                                }
                            }
                        },
                        canRecordItem = { item ->
                            !planMutationInFlight && !planMutationBlocked &&
                                (item.kind != PlannedKind.RECURRING ||
                                    forecastRecurringPaymentQuickEntryActions(
                                        item, planState, quickEntryState,
                                    ).isNotEmpty())
                        },
                    )
                }
                entry<AppRoute.PlanBudgets> {
                    CanonicalBudget2026Screen(
                        state = planState,
                        onSaveBudget = onSaveBudget,
                        onShiftBudgetMonth = { delta ->
                            onPlanAction(PlanAction.ShiftBudgetMonth(delta))
                        },
                        onSelectBudgetMonth = { monthIso ->
                            onPlanAction(PlanAction.SelectBudgetMonth(monthIso))
                        },
                        onSaveCategoryBudget = onSaveCategoryBudget,
                        onDeleteCategoryBudget = onDeleteCategoryBudget,
                        onSaveSubcategoryBudget = onSaveSubcategoryBudget,
                        onDeleteSubcategoryBudget = onDeleteSubcategoryBudget,
                        onDeleteOverallBudget = onDeleteOverallBudget,
                        mutationInFlight = planMutationInFlight,
                        mutationBlocked = planMutationBlocked,
                        onBack = { planBackStack.removeLastOrNull() },
                    )
                }
                entry<AppRoute.Insights> {
                    InsightsScreen(
                        state = insightsState,
                        categoryGlyphOverrides = planState.categoryGlyphOverrides,
                        selectedPeriodId = insightsPeriodId,
                        onPeriodSelected = { insightsPeriodId = it },
                        onOpenSupportingActivity = {
                            currentDestination = TopLevelDestination.ACTIVITY
                            activityBackStack.popToRoot()
                        },
                        onOpenNetPosition = { insightsBackStack.pushIfNew(AppRoute.NetPosition) },
                        onEditExpenseAnalysis = onEditExpenseAnalysis,
                        expenseAnalysisMutationBlocked = planMutationInFlight || planMutationBlocked,
                        onOpenCategoryActivity = { category, start, end ->
                            insightsBackStack.pushIfNew(
                                AppRoute.CategoryActivity(
                                    category = category.name,
                                    start = start,
                                    end = end,
                                    categories = category.sourceCategories,
                                ),
                            )
                        },
                    )
                }
            },
        )
        }
    }

    if (activeRoute?.showsGlobalNavigation == true) {
        // The default secondaryContainer matches our navigation background.
        // Use the existing accented container so selection has a visible pill.
        val colors = MaterialTheme.colorScheme
        val navigationItemColors = NavigationSuiteDefaults.itemColors(
            navigationBarItemColors = NavigationBarItemDefaults.colors(
                selectedIconColor = colors.onPrimary,
                selectedTextColor = colors.primary,
                indicatorColor = colors.primary,
            ),
            navigationRailItemColors = NavigationRailItemDefaults.colors(
                selectedIconColor = colors.onPrimary,
                selectedTextColor = colors.primary,
                indicatorColor = colors.primary,
            ),
        )
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                primaryMobileDestinations.forEach { destination ->
                    item(
                        selected = currentDestination == destination,
                        colors = navigationItemColors,
                        onClick = {
                            if (currentDestination == destination) {
                                activeBackStack.popToRoot()
                            } else {
                                currentDestination = destination
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = null,
                                modifier = Modifier.testTag("primary_navigation_${destination.name}"),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(destination.label),
                                maxLines = 2,
                                overflow = TextOverflow.Clip,
                            )
                        },
                        alwaysShowLabel = true,
                    )
                }
            },
        ) {
            navigationContent()
        }
    } else {
        navigationContent()
    }
}

/**
 * Open an editable recurring EXPENSE draft, never book a transaction. A
 * historical missing/ambiguous/credit payer is not silently substituted.
 * A variable estimate is not a recorded payment amount.
 */
internal fun recurringPaymentQuickEntryPrefillActions(
    recurring: RecurringManageItem,
    quickEntryState: QuickEntryUiState,
): List<QuickEntryAction> {
    if (recurring.id.isBlank() || recurring.id != recurring.id.trim() ||
        recurring.status != "active" ||
        quickEntryState.accounts.count { it.id == recurring.accountId } != 1 ||
        quickEntryState.accounts.none {
            it.id == recurring.accountId && it.id.isNotBlank() && it.kind != "credit"
        }
    ) return emptyList()
    return buildList {
        add(QuickEntryAction.Reset)
        add(QuickEntryAction.SelectKind(QuickEntryKind.EXPENSE))
        add(QuickEntryAction.RecurringChanged(recurring.id, recurring.category))
        add(QuickEntryAction.AccountChanged(recurring.accountId))
        add(QuickEntryAction.NoteChanged(recurring.title.trim().ifEmpty { "Πάγια πληρωμή" }))
        // A late legacy payment must never silently settle the posting month's
        // cycle. Route the selected arrear through the explicit reviewed recipe,
        // even before the definition itself has dated/cycle metadata.
        val overdue = recurring.overdueDueDateIso
        if (recurring.explicitCyclePayment || overdue != null) {
            add(QuickEntryAction.StartRecurringCycle(overdue ?: recurring.nextDueDateIso))
        } else if (recurring.amountMode == "fixed" && recurring.amountValidationError == null &&
            recurring.amount.isFinite() && recurring.amount > 0.0 &&
            recurring.amount.toString().toCurrencyCentsOrNull() != null
        ) {
            add(QuickEntryAction.AmountChanged(recurring.amount.toString()))
        }
    }
}

/**
 * Forecast rows are projections, not authoritative payment owners. Resolve
 * exactly one current recurring record and eligible payer before opening
 * Quick Entry. Never convert a variable forecast estimate into a payment.
 * The onClick path revalidates after any state changes.
 */
internal fun forecastRecurringPaymentQuickEntryActions(
    item: PlannedItem,
    state: PlanUiState,
    quickEntryState: QuickEntryUiState,
): List<QuickEntryAction> {
    if (item.kind != PlannedKind.RECURRING || item.flow != PlannedFlow.OBLIGATION ||
        item.id.isBlank()
    ) return emptyList()
    val current = state.items.singleOrNull {
        it.kind == PlannedKind.RECURRING && it.id == item.id
    } ?: return emptyList()
    // A changed due date is not the selected obligation. Do not silently
    // retarget a stale forecast tap, even if the service ID still exists.
    if (current.flow != PlannedFlow.OBLIGATION || current.dueDateIso != item.dueDateIso)
        return emptyList()
    val owner = state.recurringManageItems.singleOrNull { it.id == item.id }
        ?: return emptyList()
    val due = owner.overdueDueDateIso ?: owner.nextDueDateIso
    if (due.isNotBlank() && due != item.dueDateIso) return emptyList()
    return recurringPaymentQuickEntryPrefillActions(owner, quickEntryState)
}

internal fun plannedItemQuickEntryPrefillActions(
    item: PlannedItem,
    quickEntryState: QuickEntryUiState,
): List<QuickEntryAction> {
    val kind = when (item.flow) {
        PlannedFlow.OBLIGATION -> QuickEntryKind.EXPENSE
        PlannedFlow.INCOME -> QuickEntryKind.INCOME
        PlannedFlow.TRANSFER -> return emptyList()
    }
    val categoryOptions = when (kind) {
        QuickEntryKind.INCOME -> quickEntryState.incomeCategories
        else -> quickEntryState.expenseCategories
    }
    return buildList {
        add(QuickEntryAction.Reset)
        add(QuickEntryAction.SelectKind(kind))
        add(QuickEntryAction.AmountChanged(item.amount.toString()))
        if (item.category.isNotBlank() && categoryOptions.any { option -> option.name == item.category }) {
            add(QuickEntryAction.CategoryChanged(item.category))
        }
        add(QuickEntryAction.NoteChanged(item.note.ifBlank { item.title }))
    }
}

private fun NavBackStack<NavKey>.pushIfNew(route: NavKey) {
    if (lastOrNull() != route) add(route)
}

private fun NavBackStack<NavKey>.popToRoot() {
    while (size > 1) removeLastOrNull()
}

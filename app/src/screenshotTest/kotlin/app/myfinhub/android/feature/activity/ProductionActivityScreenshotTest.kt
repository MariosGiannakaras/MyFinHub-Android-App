package app.myfinhub.android.feature.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.quickentry.QuickEntryAccountOption
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "category_activity_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun CategoryActivityLightScreenshot() { CategoryActivityFixture(false) }

@PreviewTest
@Preview(name = "category_activity_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun CategoryActivityDarkScreenshot() { CategoryActivityFixture(true) }

@PreviewTest
@Preview(name = "category_activity_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun CategoryActivityLargeFontScreenshot() { CategoryActivityFixture(false) }

@Composable
private fun CategoryActivityFixture(darkTheme: Boolean) {
    val state = ActivityUiState(items = listOf(
        ActivityItem("refund", "10 Σεπ", ActivityKind.INCOME, "Επιστροφή αγοράς", "Μερική επιστροφή", 5.0,
            "Μετρητά", "Τρόφιμα", rawDate = "2026-09-10", categoryContributions = mapOf("Τρόφιμα" to -5.0)),
        ActivityItem("split", "1 Σεπ", ActivityKind.EXPENSE, "Εβδομαδιαίες αγορές", "Μοιρασμένη κίνηση", -100.0,
            "Πειραιώς Μισθοδοσίας", null, rawDate = "2026-09-01", categoryContributions = mapOf("Τρόφιμα" to 20.0)),
    )).forCategory("Τρόφιμα", "2026-09-01", "2026-09-10")
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityLedgerScreen(state, {}, {}, {}, onBack = {})
    }
}

@PreviewTest
@Preview(name = "production_activity_pending_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityPendingLightScreenshot() { ProductionActivityPendingFixture(false) }

@PreviewTest
@Preview(name = "production_activity_pending_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityPendingDarkScreenshot() { ProductionActivityPendingFixture(true) }

@PreviewTest
@Preview(name = "production_activity_pending_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityPendingLargeFontScreenshot() { ProductionActivityPendingFixture(false) }

@PreviewTest
@Preview(name = "production_activity_account_filter_sheet", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityAccountFilterSheetScreenshot() {
    MyFinHubTheme(darkTheme = false) {
        ActivityFilterSheetContent(
            state = activityFixtureState().copy(typeFilterId = "card_purchase"),
            onApply = { _, _, _, _, _ -> },
            onReset = {},
        )
    }
}

@PreviewTest
@Preview(name = "production_activity_pending_detail", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityPendingDetailScreenshot() { ProductionActivityPendingDetailFixture(false) }

@PreviewTest
@Preview(name = "production_activity_pending_detail_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityPendingDetailDarkScreenshot() { ProductionActivityPendingDetailFixture(true) }

@PreviewTest
@Preview(name = "production_activity_pending_detail_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityPendingDetailLargeFontScreenshot() { ProductionActivityPendingDetailFixture(false) }

@Composable
private fun ProductionActivityPendingDetailFixture(darkTheme: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityReadDetailScreen(
            item = pendingActivityItems().first(),
            accountOptions = activityAccountOptions(),
            mutationBlocked = false,
            onBack = {},
            onEdit = {},
            onDelete = {},
            onDeleted = {},
        )
    }
}

@PreviewTest
@Preview(name = "production_activity_edit", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityEditScreenshot() { ProductionActivityEditFixture(false) }

@PreviewTest
@Preview(name = "production_activity_edit_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityEditDarkScreenshot() { ProductionActivityEditFixture(true) }

@PreviewTest
@Preview(name = "production_activity_edit_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityEditLargeFontScreenshot() { ProductionActivityEditFixture(false) }

@Composable
private fun ProductionActivityEditFixture(darkTheme: Boolean) {
    val item = pendingActivityItems().first { !it.pendingSync && it.kind == ActivityKind.EXPENSE }
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item,
            categoryOptions = listOf(
                ActivityCategoryOption("Έξοδος", listOf("Καφές")),
                ActivityCategoryOption("Μεταφορές", listOf("Εισιτήριο")),
            ),
            mutationInFlight = false,
            mutationBlocked = false,
            onBack = {},
            onSave = { _, _, _, _, _ -> },
            onSaved = {},
        )
    }
}

@PreviewTest
@Preview(name = "production_activity_no_match_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityNoMatchLargeFontScreenshot() {
    MyFinHubTheme(darkTheme = false) {
        ActivityLedgerScreen(
            state = activityFixtureState().copy(query = "ανύπαρκτη κίνηση"),
            onAction = {},
            onOpenDetail = {},
            onOpenQuickEntry = {},
        )
    }
}

@PreviewTest
@Preview(name = "production_activity_true_empty", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityTrueEmptyScreenshot() {
    MyFinHubTheme(darkTheme = false) {
        ActivityLedgerScreen(
            state = activityFixtureState().copy(items = emptyList()),
            onAction = {},
            onOpenDetail = {},
            onOpenQuickEntry = {},
        )
    }
}

@Composable
private fun ProductionActivityPendingFixture(darkTheme: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityLedgerScreen(
            state = activityFixtureState(),
            onAction = {},
            onOpenDetail = {},
            onOpenQuickEntry = {},
        )
    }
}

private fun activityFixtureState() = ActivityUiState(
    items = pendingActivityItems(),
    expenseCategories = listOf(
        ActivityCategoryOption("Έξοδος", listOf("Καφές")),
        ActivityCategoryOption("Τρόφιμα"),
        ActivityCategoryOption("Μεταφορές", listOf("Εισιτήριο")),
    ),
    incomeCategories = listOf(ActivityCategoryOption("Μισθός")),
    accountOptions = activityAccountOptions(),
)

private fun activityAccountOptions(): List<ActivityAccountOption> = listOf(
    ActivityAccountOption("piraeus-payroll", "Πειραιώς Μισθοδοσίας"),
    ActivityAccountOption("cash", "Μετρητά"),
    ActivityAccountOption("piraeus-savings", "Πειραιώς Αποταμίευση"),
)

private fun pendingActivityItems(): List<ActivityItem> = listOf(
    ActivityItem(
        id = "evt-offline-coffee",
        dateLabel = "Σήμερα, 08:45",
        kind = ActivityKind.EXPENSE,
        title = "Καφές",
        subtitle = "Πρωινός καφές",
        amount = -5.00,
        accountLabel = "Πειραιώς Μισθοδοσίας",
        category = "Έξοδος",
        pendingSync = true,
        pendingLabel = "Εκκρεμεί διαγραφή",
        rawDate = "2026-09-07",
        accountId = "piraeus-payroll",
    ),
    ActivityItem(
        id = "evt-offline-market",
        dateLabel = "Σήμερα, 08:32",
        kind = ActivityKind.EXPENSE,
        title = "Σούπερ μάρκετ",
        subtitle = "Μικρές αγορές",
        amount = -18.40,
        accountLabel = "Πειραιώς Μισθοδοσίας",
        category = "Τρόφιμα",
        pendingSync = true,
        pendingLabel = "Εκκρεμεί επεξεργασία",
        rawDate = "2026-09-07",
        accountId = "piraeus-payroll",
    ),
    ActivityItem(
        id = "evt-transfer",
        dateLabel = "Σήμερα, 08:10",
        kind = ActivityKind.TRANSFER,
        title = "Μεταφορά στην αποταμίευση",
        subtitle = "Εσωτερική μεταφορά",
        amount = 250.00,
        accountLabel = "Πειραιώς Μισθοδοσίας → Πειραιώς Αποταμίευση",
        category = "Αποταμίευση",
        rawDate = "2026-09-07",
        fromAccountId = "piraeus-payroll",
        toAccountId = "piraeus-savings",
    ),
    ActivityItem(
        id = "evt-synced-expense",
        dateLabel = "Χθες, 19:10",
        kind = ActivityKind.EXPENSE,
        title = "Μετακίνηση",
        subtitle = "Εισιτήριο",
        amount = -3.60,
        accountLabel = "Μετρητά",
        category = "Μεταφορές",
        rawDate = "2026-09-06",
        accountId = "cash",
        cardId = "card-credit",
        cardLabel = "Πιστωτική • 1881",
        canonicalKind = "card_purchase",
        typeLabel = "Αγορά με κάρτα",
    ),
    ActivityItem(
        id = "evt-synced-income",
        dateLabel = "2 Σεπ, 10:00",
        kind = ActivityKind.INCOME,
        title = "Μισθός",
        subtitle = "Μηνιαία πίστωση",
        amount = 1840.00,
        accountLabel = "Πειραιώς Μισθοδοσίας",
        category = "Μισθός",
        rawDate = "2026-09-02",
        accountId = "piraeus-payroll",
    ),
)

@PreviewTest
@Preview(name = "production_activity_expense_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityExpenseCorrectionLightScreenshot() { ProductionActivityExpenseCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_expense_correction_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityExpenseCorrectionDarkScreenshot() { ProductionActivityExpenseCorrectionFixture(true) }

@PreviewTest
@Preview(name = "production_activity_expense_correction_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityExpenseCorrectionLargeFontScreenshot() { ProductionActivityExpenseCorrectionFixture(false) }

@Composable
private fun ProductionActivityExpenseCorrectionFixture(darkTheme: Boolean) {
    val snapshot = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"mixed","kind":"expense","date":"2026-10-20","note":"Εβδομαδιαίες αγορές",
         "amount":20,"category":"Τρόφιμα","accountId":"cash","cardId":"visa","creditDelta":-7.65,
         "funding":[{"kind":"account","sourceId":"cash","amount":12.35},
                    {"kind":"credit","sourceId":"visa","amount":7.65}],
         "legs":[{"accountId":"cash","amount":-12.35},{"accountId":"credit-card","amount":-7.65}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val item = ActivityItem("mixed", "20 Οκτ", ActivityKind.EXPENSE, "Εβδομαδιαίες αγορές",
        "Εβδομαδιαίες αγορές", -20.0, "Μετρητά + Πιστωτική", "Τρόφιμα",
        rawDate = "2026-10-20", accountId = "cash", cardId = "visa",
        fundingSources = listOf(ActivityFundingSource("Μετρητά", 12.35),
            ActivityFundingSource("Πιστωτική • 1881", 7.65)),
        expenseCorrectionSnapshot = snapshot)
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item, categoryOptions = listOf(ActivityCategoryOption("Τρόφιμα", emptyList())),
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {},
            expenseFundingChoices = listOf("account:cash" to "Μετρητά",
                "credit:visa" to "Πιστωτική • 1881"),
            onSaveExpense = { _, _, _, _, _ -> },
        )
    }
}


@PreviewTest
@Preview(name = "production_activity_event_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityEventCorrectionLightScreenshot() { ProductionActivityEventCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_event_correction_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityEventCorrectionDarkLargeFontScreenshot() { ProductionActivityEventCorrectionFixture(true) }

@Composable
private fun ProductionActivityEventCorrectionFixture(darkTheme: Boolean) {
    val snapshot = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"transfer","kind":"transfer","date":"2026-10-20","note":"Μεταφορά σε μετρητά",
         "amount":40,"fromAccountId":"bank","toAccountId":"cash",
         "legs":[{"accountId":"bank","amount":-40},{"accountId":"cash","amount":40}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val item = ActivityItem("transfer", "20 Οκτ", ActivityKind.TRANSFER, "Μεταφορά σε μετρητά",
        "Μεταφορά σε μετρητά", 40.0, "Πειραιώς → Μετρητά", null,
        rawDate = "2026-10-20", fromAccountId = "bank", toAccountId = "cash",
        eventCorrectionSnapshot = snapshot)
    val accounts = listOf(QuickEntryAccountOption("bank", "Πειραιώς", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item, categoryOptions = emptyList(),
            accountOptions = accounts.map { ActivityAccountOption(it.id, it.label) },
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {},
            eventAccountOptions = accounts, onSaveEvent = { _, _, _, _, _ -> },
        )
    }
}

@PreviewTest
@Preview(name = "production_activity_split_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivitySplitCorrectionLightScreenshot() { ProductionActivitySplitCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_split_correction_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivitySplitCorrectionDarkLargeFontScreenshot() { ProductionActivitySplitCorrectionFixture(true) }

@Composable
private fun ProductionActivitySplitCorrectionFixture(darkTheme: Boolean) {
    val snapshot = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"split","kind":"split","date":"2026-10-20","note":"Αγορές",
         "amount":20,"accountId":"bank","legs":[{"accountId":"bank","amount":-20}],
         "parts":[{"id":"market","label":"Σούπερ μάρκετ","category":"Τρόφιμα","amount":12.35,"kind":"expense"},
                  {"id":"parking","label":"Στάθμευση","category":"Μετακίνηση","amount":7.65,"kind":"expense"}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val item = ActivityItem("split", "20 Οκτ", ActivityKind.EXPENSE, "Αγορές", "Αγορές",
        -20.0, "Πειραιώς", null, rawDate = "2026-10-20", accountId = "bank",
        canonicalKind = "split", eventCorrectionSnapshot = snapshot)
    val accounts = listOf(QuickEntryAccountOption("bank", "Πειραιώς", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item, categoryOptions = emptyList(),
            expenseCategoryOptions = listOf(ActivityCategoryOption("Τρόφιμα"),
                ActivityCategoryOption("Μετακίνηση"), ActivityCategoryOption("Άλλο")),
            accountOptions = accounts.map { ActivityAccountOption(it.id, it.label) },
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {},
            eventAccountOptions = accounts, onSaveEvent = { _, _, _, _, _ -> },
        )
    }
}


@PreviewTest
@Preview(name = "production_activity_linked_fee_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityLinkedFeeCorrectionLightScreenshot() { ProductionActivityLinkedFeeCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_linked_fee_correction_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityLinkedFeeCorrectionDarkLargeFontScreenshot() { ProductionActivityLinkedFeeCorrectionFixture(true) }

@Composable
private fun ProductionActivityLinkedFeeCorrectionFixture(darkTheme: Boolean) {
    val principal = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"transfer","kind":"transfer","date":"2026-10-20","note":"Μεταφορά σε μετρητά",
         "amount":40,"fromAccountId":"bank","toAccountId":"cash",
         "legs":[{"accountId":"bank","amount":-40},{"accountId":"cash","amount":40}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val fee = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"transfer:fee","kind":"expense","date":"2026-10-20","note":"Προμήθεια",
         "amount":2.35,"accountId":"bank","category":"Άλλο","feeForEventId":"transfer",
         "legs":[{"accountId":"bank","amount":-2.35}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val item = ActivityItem("transfer", "20 Οκτ", ActivityKind.TRANSFER, "Μεταφορά σε μετρητά",
        "Μεταφορά σε μετρητά", 40.0, "Πειραιώς → Μετρητά", null,
        rawDate = "2026-10-20", fromAccountId = "bank", toAccountId = "cash",
        linkedFeeGroup = app.myfinhub.android.core.data.CanonicalLinkedFeeGroup(principal, fee))
    val accounts = listOf(QuickEntryAccountOption("bank", "Πειραιώς", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item, categoryOptions = emptyList(),
            accountOptions = accounts.map { ActivityAccountOption(it.id, it.label) },
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {},
            eventAccountOptions = accounts, onSaveLinkedFee = { _, _, _, _, _ -> },
            onSaveLinkedFeeFinancial = { _, _, _, _, _, _ -> },
        )
    }
}


@PreviewTest
@Preview(name = "production_activity_loan_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityLoanCorrectionLightScreenshot() { ProductionActivityLoanCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_loan_correction_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityLoanCorrectionDarkLargeFontScreenshot() { ProductionActivityLoanCorrectionFixture(true) }

@Composable
private fun ProductionActivityLoanCorrectionFixture(darkTheme: Boolean) {
    val snapshot = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"loan-payment","kind":"expense","date":"2026-10-20","note":"Δόση: Laptop",
         "loanId":"laptop","installmentCount":1,"amount":83.47,"accountId":"bank",
         "category":"Τεχνολογία","subcategory":"Υπολογιστές","legs":[{"accountId":"bank","amount":-83.47}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val item = ActivityItem("loan-payment", "20 Οκτ", ActivityKind.EXPENSE, "Δόση: Laptop",
        "Δόση: Laptop", -83.47, "Πειραιώς", "Τεχνολογία", rawDate = "2026-10-20", accountId = "bank",
        subcategory = "Υπολογιστές", eventCorrectionSnapshot = snapshot, linkedLoanPayment = true)
    val accounts = listOf(QuickEntryAccountOption("bank", "Πειραιώς", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item, categoryOptions = listOf(ActivityCategoryOption("Τεχνολογία", listOf("Υπολογιστές"))),
            accountOptions = accounts.map { ActivityAccountOption(it.id, it.label) },
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {},
            eventAccountOptions = accounts, onSaveEvent = { _, _, _, _, _ -> },
        )
    }
}


@PreviewTest
@Preview(name = "production_activity_recurring_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityRecurringCorrectionLightScreenshot() { ProductionActivityPlanPaymentCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_scheduled_correction_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityScheduledCorrectionDarkLargeFontScreenshot() { ProductionActivityPlanPaymentCorrectionFixture(true) }

@Composable
private fun ProductionActivityPlanPaymentCorrectionFixture(scheduled: Boolean) {
    val baseSnapshot = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"plan-payment","kind":"expense","date":"2026-10-20","note":"Πληρωμή internet",
         "amount":36.75,"accountId":"bank","category":"Σπίτι",
         "legs":[{"accountId":"bank","amount":-36.75}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val snapshot = if (scheduled) baseSnapshot else kotlinx.serialization.json.JsonObject(
        baseSnapshot + ("recurringId" to kotlinx.serialization.json.JsonPrimitive("internet")))
    val plan = if (scheduled) kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"internet-plan","kind":"expense","status":"completed","completedEventId":"plan-payment",
         "dueDate":"2026-10-19","amount":37,"accountId":"bank"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject else null
    val item = ActivityItem("plan-payment", "20 Οκτ", ActivityKind.EXPENSE, "Πληρωμή internet",
        "Πληρωμή internet", -36.75, "Πειραιώς", "Σπίτι", rawDate = "2026-10-20", accountId = "bank",
        eventCorrectionSnapshot = snapshot, scheduledCorrectionSnapshot = plan, linkedPlanPayment = true)
    val accounts = listOf(QuickEntryAccountOption("bank", "Πειραιώς", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))
    MyFinHubTheme(darkTheme = scheduled) {
        ActivityEditScreen(
            item = item, categoryOptions = listOf(ActivityCategoryOption("Σπίτι")),
            accountOptions = accounts.map { ActivityAccountOption(it.id, it.label) },
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {},
            eventAccountOptions = accounts, onSaveEvent = { _, _, _, _, _ -> },
        )
    }
}


@PreviewTest
@Preview(name = "production_activity_reconciliation_correction_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionActivityReconciliationCorrectionLightScreenshot() { ProductionActivityReconciliationCorrectionFixture(false) }

@PreviewTest
@Preview(name = "production_activity_reconciliation_correction_dark_large_font", widthDp = 412, heightDp = 915,
    fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionActivityReconciliationCorrectionDarkLargeFontScreenshot() { ProductionActivityReconciliationCorrectionFixture(true) }

@Composable
private fun ProductionActivityReconciliationCorrectionFixture(darkTheme: Boolean) {
    val adjustment = kotlinx.serialization.json.Json.parseToJsonElement("""
        {"id":"adjust","kind":"reconciliation","date":"2026-10-20","note":"Συμφωνία υπολοίπου",
         "amount":15.75,"accountId":"bank","legs":[{"accountId":"bank","amount":-15.75}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()) as kotlinx.serialization.json.JsonObject
    val document = app.myfinhub.android.core.data.CanonicalFinanceDocument(
        kotlinx.serialization.json.Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"bank","kind":"bank"},{"id":"cash","kind":"cash"}],
               "snapshots":[{"date":"2026-10-01","balances":{"bank":1000,"cash":100}}]},
             "state":{"events":[
                 {"id":"expense","kind":"expense","date":"2026-10-18","amount":20,"note":"Αγορά",
                  "accountId":"bank","legs":[{"accountId":"bank","amount":-20}]},$adjustment]}}
        """.trimIndent()) as kotlinx.serialization.json.JsonObject)
    val item = ActivityItem("adjust", "20 Οκτ", ActivityKind.TRANSFER, "Συμφωνία υπολοίπου",
        "Συμφωνία υπολοίπου", -15.75, "Πειραιώς", null, rawDate = "2026-10-20", accountId = "bank",
        canonicalKind = "reconciliation", eventCorrectionSnapshot = adjustment)
    val accounts = listOf(QuickEntryAccountOption("bank", "Πειραιώς", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityEditScreen(
            item = item, categoryOptions = emptyList(),
            accountOptions = accounts.map { ActivityAccountOption(it.id, it.label) },
            mutationInFlight = false, mutationBlocked = false, onBack = {},
            onSave = { _, _, _, _, _ -> }, onSaved = {}, eventAccountOptions = accounts,
            onSaveEvent = { _, _, _, _, _ -> }, reconciliationDocument = document,
        )
    }
}

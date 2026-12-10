package app.myfinhub.android.feature.activity

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import app.myfinhub.android.core.data.CanonicalEventCorrection
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.EditCanonicalActivity
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.updated
import app.myfinhub.android.core.data.withMutableState
import app.myfinhub.android.core.data.uniqueCorrectableEvent
import app.myfinhub.android.core.data.CanonicalLinkedFeeGroup
import app.myfinhub.android.core.data.CanonicalLinkedFeeCorrection
import app.myfinhub.android.core.data.CanonicalExpenseCorrection
import app.myfinhub.android.core.data.CanonicalPurchaseFundingDraft
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.quickentry.QuickEntryAccountOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ActivityExpenseCorrectionComposeTest {
    @get:Rule val rule = createComposeRule()

    private val original = Json.parseToJsonElement("""
        {"id":"purchase","kind":"expense","date":"2026-10-20","note":"Αγορά",
         "amount":20,"category":"Τρόφιμα","accountId":"cash","cardId":"visa","creditDelta":-7.65,
         "funding":[{"kind":"account","sourceId":"cash","amount":12.35},
                    {"kind":"credit","sourceId":"visa","amount":7.65}],
         "legs":[{"accountId":"cash","amount":-12.35},{"accountId":"credit-card","amount":-7.65}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()).jsonObject

    private val item = ActivityItem(
        id = "purchase", dateLabel = "20 Οκτ", kind = ActivityKind.EXPENSE,
        title = "Αγορά", subtitle = "Αγορά", amount = -20.0,
        accountLabel = "Μετρητά + Πιστωτική", category = "Τρόφιμα", rawDate = "2026-10-20",
        accountId = "cash", cardId = "visa",
        expenseCorrectionSnapshot = original,
        fundingSources = listOf(ActivityFundingSource("Μετρητά", 12.35),
            ActivityFundingSource("Πιστωτική", 7.65)),
    )
    private val choices = listOf("account:cash" to "Μετρητά", "credit:visa" to "Πιστωτική")

    @Test fun exactSourceCorrectionUsesTheOriginalSnapshotAndDisallowsFractionalCents() {
        val writes = mutableListOf<CanonicalExpenseCorrection>()
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = item, categoryOptions = emptyList(),
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected financial correction") },
                onSaved = {}, expenseFundingChoices = choices,
                onSaveExpense = { _, _, _, _, correction -> writes += correction },
            )
        } }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        val field = rule.onNodeWithTag("activity_expense_funding_amount_1")
        field.performScrollTo().performTextReplacement("9,751")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        field.performTextReplacement("9,75")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(original, writes.single().expected)
            assertEquals(listOf(CanonicalPurchaseFundingDraft("account", "cash", 12.35),
                CanonicalPurchaseFundingDraft("credit", "visa", 9.75)), writes.single().sources)
        }
    }

    @Test fun aRejectedCorrectionUnlocksSaveWithoutFalselyNavigatingAway() {
        val completed = mutableStateOf(0L)
        var saves = 0
        var navigations = 0
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = item, categoryOptions = emptyList(),
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected financial correction") },
                onSaved = { navigations++ }, expenseFundingChoices = choices,
                expenseCorrectionCompletion = completed.value,
                onSaveExpense = { _, _, _, _, _ -> saves++ },
            )
        } }
        rule.onNodeWithTag("activity_expense_funding_amount_0").performScrollTo().performTextReplacement("13,35")
        // This verifies the submit/rejection state machine rather than IME
        // animation/touch placement; the preceding test covers physical click.
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle {
            assertEquals(1, saves)
            assertEquals(0, navigations)
            completed.value++
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle {
            assertEquals(2, saves)
            assertEquals(0, navigations)
        }
    }

    @Test fun refreshedEventCannotRetargetAnOpenCorrection() {
        val current = mutableStateOf(item)
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("No write expected") },
                onSaved = {}, expenseFundingChoices = choices,
                onSaveExpense = { _, _, _, _, _ -> error("Stale write") },
            )
        } }
        rule.onNodeWithTag("activity_expense_funding_amount_0").performScrollTo().performTextReplacement("13,35")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            current.value = item.copy(expenseCorrectionSnapshot = JsonObject(original +
                ("updatedAt" to JsonPrimitive("2026-10-20T09:00:00Z"))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η αγορά άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }
    private val transfer = Json.parseToJsonElement("""
        {"id":"transfer","kind":"transfer","date":"2026-10-20","note":"Μεταφορά",
         "amount":40,"fromAccountId":"bank","toAccountId":"cash",
         "legs":[{"accountId":"bank","amount":-40},{"accountId":"cash","amount":40}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()).jsonObject

    private val transferItem = ActivityItem(
        id = "transfer", dateLabel = "20 Οκτ", kind = ActivityKind.TRANSFER,
        title = "Μεταφορά", subtitle = "Μεταφορά", amount = 40.0,
        accountLabel = "Τράπεζα → Μετρητά", category = null, rawDate = "2026-10-20",
        fromAccountId = "bank", toAccountId = "cash", eventCorrectionSnapshot = transfer,
    )
    private val eventAccounts = listOf(QuickEntryAccountOption("bank", "Τράπεζα", "bank"),
        QuickEntryAccountOption("cash", "Μετρητά", "cash"))

    @Test fun ordinaryTransferCorrectionSendsExactAmountAndRejectsAnOpenStaleSnapshot() {
        val current = mutableStateOf(transferItem)
        val writes = mutableListOf<CanonicalEventCorrection>()
        val completion = mutableStateOf(0L)
        var navigations = 0
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected event correction") },
                onSaved = { navigations++ }, eventAccountOptions = eventAccounts,
                expenseCorrectionCompletion = completion.value,
                onSaveEvent = { _, _, _, _, correction -> writes += correction },
            )
        } }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        val field = rule.onNodeWithTag("activity_event_correction_amount")
        field.performScrollTo().performTextReplacement("43,211")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        field.performTextReplacement("43,21")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(transfer, writes.single().expected)
            assertEquals(43.21, writes.single().fields.amount, 0.001)
            assertEquals("bank", writes.single().fields.fromAccountId)
            assertEquals("cash", writes.single().fields.toAccountId)
            completion.value++
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(0, navigations)
            current.value = transferItem.copy(eventCorrectionSnapshot = JsonObject(transfer +
                ("updatedAt" to JsonPrimitive("2026-10-20T09:00:00Z"))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η κίνηση άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }

    @Test fun linkedFeeEditorRequiresBothExactAmountsAndWaitsForBothRows() {
        val fee = Json.parseToJsonElement("""
            {"id":"transfer:fee","kind":"expense","date":"2026-10-20","note":"Προμήθεια",
             "amount":2.35,"accountId":"bank","category":"Άλλο","feeForEventId":"transfer",
             "legs":[{"accountId":"bank","amount":-2.35}],
             "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
        """.trimIndent()).jsonObject
        val group = CanonicalLinkedFeeGroup(transfer, fee)
        val current = mutableStateOf(transferItem.copy(eventCorrectionSnapshot = null, linkedFeeGroup = group))
        val writes = mutableListOf<CanonicalLinkedFeeCorrection>()
        val completion = mutableStateOf(0L)
        var navigations = 0
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected group correction") },
                onSaved = { navigations++ }, eventAccountOptions = eventAccounts,
                expenseCorrectionCompletion = completion.value,
                onSaveLinkedFee = { _, _, _, _, _ -> error("Expected financial group correction") },
                onSaveLinkedFeeFinancial = { _, _, _, _, expected, correction ->
                    assertEquals(group, expected)
                    writes += correction
                },
            )
        } }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        val principalField = rule.onNodeWithTag("activity_event_correction_amount")
        val feeField = rule.onNodeWithTag("activity_linked_fee_correction_amount")
        principalField.performScrollTo().performTextReplacement("43,21")
        feeField.performScrollTo().performTextReplacement("3,201")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        feeField.performTextReplacement("3,20")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(43.21, writes.single().principalFields.amount, 0.001)
            assertEquals(3.20, writes.single().feeAmount, 0.001)
            completion.value++
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(0, navigations)
            current.value = current.value.copy(linkedFeeGroup = CanonicalLinkedFeeGroup(transfer,
                JsonObject(fee + ("note" to JsonPrimitive("Web changed fee")))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η συνδεδεμένη κίνηση άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }

    @Test fun linkedLoanInstallmentEditorUsesAmountAndCountWithoutSelectingCreditCard() {
        val snapshot = Json.parseToJsonElement("""
            {"id":"loan-payment","kind":"expense","date":"2026-10-20","note":"Δόση: Laptop",
             "loanId":"regular","installmentCount":1,"amount":71.25,"accountId":"bank","category":"Άλλο",
             "legs":[{"accountId":"bank","amount":-71.25}],"source":"user","createdAt":"2026-10-20T08:00:00Z",
             "updatedAt":"2026-10-20T08:00:00Z"}
        """.trimIndent()).jsonObject
        val current = mutableStateOf(transferItem.copy(
            id = "loan-payment", canonicalKind = "expense", note = "Δόση: Laptop",
            amount = -71.25, accountId = "bank", fromAccountId = null, toAccountId = null,
            category = "Άλλο", accountLabel = "Τράπεζα",
            eventCorrectionSnapshot = snapshot, linkedLoanPayment = true,
        ))
        val writes = mutableListOf<CanonicalEventCorrection>()
        val completion = mutableStateOf(0L)
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected loan correction") },
                onSaved = { error("Unpersisted request must not navigate") },
                eventAccountOptions = eventAccounts, expenseCorrectionCompletion = completion.value,
                onSaveEvent = { _, _, _, _, correction -> writes += correction },
            )
        } }
        rule.onNodeWithText("Πιστωτική κάρτα").assertDoesNotExist()
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        val amount = rule.onNodeWithTag("activity_event_correction_amount")
        val count = rule.onNodeWithTag("activity_loan_correction_count")
        amount.performScrollTo().performTextReplacement("91,25")
        count.performScrollTo().performTextReplacement("0")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        count.performTextReplacement("2")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(snapshot, writes.single().expected)
            assertEquals(91.25, writes.single().fields.amount, 0.001)
            assertEquals(2, writes.single().fields.installmentCount)
            assertEquals(null, writes.single().fields.cardId)
            completion.value++
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            current.value = current.value.copy(eventCorrectionSnapshot = JsonObject(snapshot +
                ("updatedAt" to JsonPrimitive("2026-10-20T09:00:00Z"))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η κίνηση άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }

    @Test fun splitCorrectionComputesExactTotalAndKeepsExistingPartIds() {
        val snapshot = Json.parseToJsonElement("""
            {"id":"split","kind":"split","date":"2026-10-20","note":"Αγορές",
             "amount":15,"accountId":"cash","legs":[{"accountId":"cash","amount":-15}],
             "parts":[{"id":"food","label":"Market","category":"Τρόφιμα","amount":10.10,"kind":"expense"},
                      {"id":"parking","label":"Parking","category":"Μετακίνηση","amount":4.90,"kind":"expense"}],
             "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
        """.trimIndent()).jsonObject
        val current = mutableStateOf(ActivityItem("split", "20 Οκτ", ActivityKind.EXPENSE, "Αγορές",
            "Αγορές", -15.0, "Μετρητά", null, rawDate = "2026-10-20", accountId = "cash",
            canonicalKind = "split", eventCorrectionSnapshot = snapshot))
        val writes = mutableListOf<CanonicalEventCorrection>()
        val completion = mutableStateOf(0L)
        var navigations = 0
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                expenseCategoryOptions = listOf(ActivityCategoryOption("Τρόφιμα"), ActivityCategoryOption("Μετακίνηση")),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected split correction") },
                onSaved = { navigations++ }, eventAccountOptions = eventAccounts,
                expenseCorrectionCompletion = completion.value,
                onSaveEvent = { _, _, _, _, edit -> writes += edit },
            )
        } }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        val first = rule.onNodeWithTag("activity_split_correction_amount_0")
        first.performScrollTo().performTextReplacement("12,351")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        first.performTextReplacement("12,35")
        val second = rule.onNodeWithTag("activity_split_correction_amount_1")
        second.performScrollTo().performTextReplacement("7.65")
        rule.onNodeWithText("Προσθήκη μέρους").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick) { click -> check(click()) }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithTag("activity_split_correction_amount_2").performScrollTo()
            .performTextReplacement("0,30")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.onNodeWithText("Αφαίρεση μέρους 3").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick) { click -> check(click()) }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, writes.size)
            val requested = writes.single()
            assertEquals(snapshot, requested.expected)
            assertEquals(20.0, requested.fields.amount, 0.001)
            assertEquals(listOf("food", "parking"), requested.fields.parts.map { it.id })
            assertEquals(listOf(12.35, 7.65), requested.fields.parts.map { it.amount })
            assertEquals("cash", requested.fields.accountId)
            completion.value++
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(0, navigations)
            current.value = current.value.copy(eventCorrectionSnapshot = JsonObject(snapshot +
                ("updatedAt" to JsonPrimitive("2026-10-20T09:00:00Z"))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η κίνηση άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }

    @Test fun scheduledEditSendsOriginalCompletionSnapshotAndRejectsChangedPlan() {
        val plan = Json.parseToJsonElement("""
            {"id":"plan","kind":"transfer","status":"completed","completedEventId":"transfer",
             "dueDate":"2026-10-19","amount":35,"fromAccountId":"bank","toAccountId":"cash"}
        """.trimIndent()).jsonObject
        val current = mutableStateOf(transferItem.copy(scheduledCorrectionSnapshot = plan, linkedPlanPayment = true))
        val writes = mutableListOf<CanonicalEventCorrection>()
        val completion = mutableStateOf(0L)
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected event correction") },
                onSaved = {}, eventAccountOptions = eventAccounts,
                expenseCorrectionCompletion = completion.value,
                onSaveEvent = { _, _, _, _, correction -> writes += correction },
            )
        } }
        rule.onNodeWithTag("activity_event_correction_amount").performScrollTo().performTextReplacement("43,21")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(plan, writes.single().expectedScheduled)
            assertEquals(43.21, writes.single().fields.amount, 0.001)
            completion.value++
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            current.value = current.value.copy(scheduledCorrectionSnapshot = JsonObject(plan +
                ("amount" to JsonPrimitive(37))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η κίνηση άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }

    @Test fun recurringExpenseUsesSingleSourceCorrectionRatherThanIndependentPurchase() {
        val recurring = Json.parseToJsonElement("""
            {"id":"recurring","kind":"expense","date":"2026-10-20","note":"Πάγιο",
             "amount":40,"accountId":"bank","recurringId":"rent",
             "legs":[{"accountId":"bank","amount":-40}]}
        """.trimIndent()).jsonObject
        val paid = ActivityItem("recurring", "20 Οκτ", ActivityKind.EXPENSE, "Πάγιο",
            "Πάγιο", -40.0, "Τράπεζα", null, rawDate = "2026-10-20", accountId = "bank",
            eventCorrectionSnapshot = recurring, linkedPlanPayment = true)
        val writes = mutableListOf<CanonicalEventCorrection>()
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = paid, categoryOptions = emptyList(),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected event correction") },
                onSaved = {}, eventAccountOptions = eventAccounts,
                onSaveEvent = { _, _, _, _, correction -> writes += correction },
            )
        } }
        rule.onNodeWithTag("activity_event_correction_amount").performScrollTo().performTextReplacement("35,55")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(recurring, writes.single().expected)
            assertEquals("bank", writes.single().fields.accountId)
            assertEquals(35.55, writes.single().fields.amount, 0.001)
            assertEquals(null, writes.single().expectedScheduled)
        }
    }

    @Test fun reconciliationEditorRequiresFreshReviewAndSavesTheSignedReplacement() {
        val adjustment = Json.parseToJsonElement("""
            {"id":"adjust","kind":"reconciliation","date":"2026-10-20","note":"Συμφωνία",
             "amount":15.75,"accountId":"bank","legs":[{"accountId":"bank","amount":-15.75}],
             "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
        """).jsonObject
        val source = mutableStateOf(CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"bank","kind":"bank"},{"id":"cash","kind":"cash"}],
               "snapshots":[{"date":"2026-10-01","balances":{"bank":1000,"cash":100}}]},
             "state":{"events":[$adjustment]}}
        """).jsonObject))
        val current = mutableStateOf(ActivityItem("adjust", "20 Οκτ", ActivityKind.TRANSFER,
            "Συμφωνία", "Συμφωνία", -15.75, "Τράπεζα", null,
            rawDate = "2026-10-20", accountId = "bank", canonicalKind = "reconciliation",
            eventCorrectionSnapshot = adjustment))
        val writes = mutableListOf<CanonicalEventCorrection>()
        val completion = mutableStateOf(0L)
        var saved = 0
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                accountOptions = eventAccounts.map { ActivityAccountOption(it.id, it.label) },
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected reviewed event correction") },
                onSaved = { saved++ }, eventAccountOptions = eventAccounts,
                expenseCorrectionCompletion = completion.value,
                reconciliationDocument = source.value,
                onSaveEvent = { date, note, category, subcategory, correction ->
                    writes += correction
                    source.value = EditCanonicalActivity("adjust", note, category, "2026-10-21T08:00:00Z",
                        date = date, subcategory = subcategory, eventCorrection = correction).apply(source.value)
                    current.value = current.value.copy(amount = 20.75,
                        eventCorrectionSnapshot = source.value.uniqueCorrectableEvent("adjust"))
                    completion.value++
                },
            )
        } }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithTag("activity_reconciliation_balance").performScrollTo().performTextReplacement("1015,75")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithTag("reconciliation_confirm").performScrollTo().assertIsOff().performClick().assertIsOn()
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            val late = Json.parseToJsonElement("""
                {"id":"late","kind":"expense","date":"2026-10-19","amount":5,"accountId":"bank",
                 "legs":[{"accountId":"bank","amount":-5}]}
            """).jsonObject
            val doc = source.value
            source.value = doc.withMutableState(doc.state.updated("events",
                JsonArray(doc.state.array("events") + late)), "2026-10-21T07:00:00Z")
        }
        rule.onNodeWithTag("reconciliation_confirm").assertIsOff()
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithTag("reconciliation_confirm").performScrollTo().performClick().assertIsOn()
        rule.onNodeWithTag("reconciliation_statement_amount").performScrollTo().performTextReplacement("5,00")
        rule.onNodeWithTag("reconciliation_confirm").performScrollTo().assertIsOff()
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithTag("reconciliation_confirm").performScrollTo().assertIsOff().performClick().assertIsOn()
        // The save action is a fixed Scaffold bottom bar, not a scroll child.
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(adjustment, writes.single().expected)
            assertEquals(JsonPrimitive(2075L), writes.single().reconciliationReview?.get("differenceCents"))
            assertEquals(JsonPrimitive(500L), writes.single().reconciliationReview?.get("statementMovementCents"))
            assertEquals(1, saved)
        }
    }
}

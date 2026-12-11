package app.myfinhub.android.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.canonicalRecurringEditSource
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.plan.PlanUiState
import app.myfinhub.android.feature.plan.PlannedItem
import app.myfinhub.android.feature.plan.PlannedFlow
import app.myfinhub.android.feature.plan.PlannedKind
import app.myfinhub.android.feature.plan.RecurringCreateRequest
import app.myfinhub.android.feature.plan.RecurringManageItem
import app.myfinhub.android.feature.plan.ScheduledAccountOption
import app.myfinhub.android.feature.quickentry.QuickEntryAccountOption
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.reduceQuickEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** Production Android Plan routing, source-bound actions, no real finance write. */
class NativeRecurringManagementJourneyComposeTest {
    @get:Rule val rule = createComposeRule()
    private val cash = QuickEntryAccountOption("cash", "Μετρητά", "cash")
    private val bill = RecurringManageItem(
        id = "bill", title = "Ρεύμα", amount = 45.5, status = "active",
        accountId = "cash", category = "Σπίτι", nextDueDateIso = "2026-11-30",
    )
    private fun plan(item: RecurringManageItem = bill) = PlanUiState(
        recurringManageItems = listOf(item),
        scheduledAccounts = listOf(ScheduledAccountOption("cash", "Μετρητά")),
    )
    private fun enterManagement() {
        rule.onNodeWithTag("s7_plan_root")
            .performScrollToNode(hasTestTag("s7_recurring_management_link"))
        rule.onNodeWithTag("s7_recurring_management_link").performClick()
        rule.onNodeWithTag("mobile_recurring_overview").assertExists()
        rule.onNodeWithTag("mobile_recurring_manage_open").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_management_root").assertExists()
    }

    @Test fun livePlanEnablesExistingNativeRecurringEditLifecycleAndSafeReturnToHistory() {
        val statuses = mutableListOf<Pair<String,String>>()
        val edits = mutableListOf<Pair<String,RecurringCreateRequest>>()
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = plan(),
                quickEntryState = QuickEntryUiState(accounts = listOf(cash)),
                onSetRecurringStatus = { id,status -> statuses += id to status },
                onEditRecurring = { id,value -> edits += id to value },
            )
        } }
        enterManagement()
        rule.onNodeWithTag("recurring_edit_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_create_name").assertExists()
        rule.onNodeWithText("Ακύρωση").performClick()
        rule.onNodeWithTag("recurring_more_actions_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_toggle_bill").performClick()
        rule.runOnIdle {
            assertEquals(listOf("bill" to "paused"), statuses)
            assertEquals(0, edits.size)
        }
        rule.onNodeWithContentDescription("Πίσω").performClick()
        rule.onNodeWithTag("mobile_recurring_overview").assertExists()
        rule.onNodeWithTag("mobile_recurring_card_0").assertExists()
    }

    @Test fun liveRecurringPaymentOpensEditableLinkedDraftWithoutPostingMoney() {
        var quick by mutableStateOf(QuickEntryUiState(
            accounts = listOf(cash), accountId = "cash",
            defaultExpenseAccountId = "cash",
        ))
        val actions = mutableListOf<QuickEntryAction>()
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = plan(), quickEntryState = quick,
                onQuickEntryAction = { action ->
                    actions += action
                    quick = reduceQuickEntry(quick,action)
                },
            )
        } }
        enterManagement()
        rule.onNodeWithTag("recurring_record_payment_bill").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(QuickEntryKind.EXPENSE, quick.kind)
            assertEquals("bill", quick.recurringId)
            assertEquals("cash", quick.accountId)
            assertEquals("Ρεύμα", quick.note)
            assertEquals(45.5, quick.amount ?: 0.0, 0.001)
            assertFalse(actions.any { it == QuickEntryAction.Save })
            assertFalse(quick.persisted)
        }
        // The actual Quick Entry screen opens; no financial event was saved.
        rule.onNodeWithContentDescription("Πίσω").assertExists()
    }

    @Test fun paymentHistoryOpensCanonicalDetailAndReturnsToEachPlanContext() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","name":"Cash","kind":"cash"}],
              "recurring":[{"id":"bill","name":"Synthetic bill","active":true,"amount":20,
                "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
                "amountMode":"fixed","priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
                {"effectiveDate":"2026-12-01","amount":20,"amountMode":"fixed"}]}]},
              "state":{"events":[{"id":"payment","kind":"expense","recurringId":"bill",
                "date":"2026-12-02","amount":4,"category":"Home","accountId":"cash","note":"Actual payment",
                "legs":[{"accountId":"cash","amount":-4}],
                "recurringCycle":{"dueDate":"2026-11-30","settled":false}}]}}
        """.trimIndent()).jsonObject)
        val product = projectCanonicalProduct(document, LocalDate.parse("2026-12-09"))
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = product.planState, activityState = product.activityState,
                quickEntryState = product.quickEntryState,
                onActivityAction = { error("History navigation must not mutate") },
            )
        } }
        rule.onNodeWithTag("s7_plan_root").performScrollToNode(hasTestTag("s7_recurring_management_link"))
        rule.onNodeWithTag("s7_recurring_management_link").performClick()
        rule.onNodeWithTag("mobile_recurring_payment_0_0").performScrollTo().performClick()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Μερική πληρωμή"))
        rule.onNodeWithContentDescription("Πίσω").performClick()
        rule.onNodeWithTag("mobile_recurring_overview").assertExists()
        rule.onNodeWithTag("mobile_recurring_manage_open").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_edit_bill").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("recurring_actual_history_bill_0").performScrollTo().performClick()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Μερική πληρωμή"))
        rule.onNodeWithContentDescription("Πίσω").performClick()
        rule.onNodeWithTag("recurring_management_root").assertExists()
    }

    @Test fun datedPriceEditorValidatesRangeAndOnlyDispatchesReviewedExplicitSave() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","name":"Cash","kind":"cash"}],
              "recurring":[{"id":"bill","name":"Synthetic bill","active":true,"amount":20,
                "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
                "amountMode":"fixed","priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
                {"effectiveDate":"2027-01-01","amount":20,"amountMode":"fixed"}]}]},
              "state":{"events":[]}}
        """.trimIndent()).jsonObject)
        val product = projectCanonicalProduct(doc, LocalDate.parse("2026-12-09"))
        val requests = mutableListOf<app.myfinhub.android.feature.plan.RecurringPriceEditRequest>()
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = product.planState, activityState = product.activityState,
                quickEntryState = product.quickEntryState,
                onEditRecurringPrice = { requests += it },
            )
        } }
        enterManagement()
        rule.onNodeWithTag("recurring_price_edit_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_price_amount").performScrollTo().performTextReplacement("0")
        rule.onNodeWithTag("recurring_price_save").assertIsNotEnabled()
        rule.onNodeWithTag("recurring_price_amount").performTextReplacement("12,50")
        rule.onNodeWithTag("recurring_price_variable").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_price_min").performScrollTo().performTextReplacement("15")
        rule.onNodeWithTag("recurring_price_save").assertIsNotEnabled()
        rule.onNodeWithTag("recurring_price_min").performTextReplacement("10")
        rule.onNodeWithTag("recurring_price_max").performScrollTo().performTextReplacement("15")
        rule.runOnIdle { assertEquals(0, requests.size) }
        rule.onNodeWithTag("recurring_price_save").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, requests.size)
            val request = requests.single()
            assertEquals("bill", request.recurringId)
            assertEquals("2026-12-09", request.draft.effectiveDate)
            assertEquals(12.5, request.draft.amount, 0.001)
            assertEquals("variable", request.draft.amountMode)
            assertEquals(product.planState.recurringManageItems.single().priceEditSource, request.source)
        }
    }

    @Test fun reviewedRecurringEditorsRequireFreshOpeningAfterSyncBlockOrSourceChange() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","name":"Cash","kind":"cash"}],
              "recurring":[{"id":"bill","name":"Synthetic bill","active":true,"amount":20,
                "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
                "amountMode":"fixed","priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
                {"effectiveDate":"2027-01-01","amount":20,"amountMode":"fixed"}]}]},
              "state":{"events":[]}}
        """.trimIndent()).jsonObject)
        val today = LocalDate.parse("2026-12-09")
        val plan = projectCanonicalProduct(doc,today).planState
        val current = mutableStateOf(plan)
        val blocked = mutableStateOf(false)
        val prices = mutableListOf<app.myfinhub.android.feature.plan.RecurringPriceEditRequest>()
        val definitions = mutableListOf<app.myfinhub.android.feature.plan.RecurringDefinitionEditRequest>()
        rule.setContent { MyFinHubTheme {
            app.myfinhub.android.feature.plan.CanonicalRecurringManagementScreen(
                state=current.value,onBack={},onStatusChanged={_,_->},mutationBlocked=blocked.value,
                onEditPrice={prices+=it},onEditDefinition={definitions+=it})
        } }
        rule.onNodeWithTag("recurring_price_edit_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_price_amount").performScrollTo().performTextReplacement("12,50")
        rule.onNodeWithTag("recurring_price_save").assertIsEnabled()
        rule.runOnIdle { blocked.value = true }
        rule.onNodeWithText("Η εγγραφή δεν είναι πλέον διαθέσιμη").assertExists()
        rule.runOnIdle { blocked.value = false }
        rule.onNodeWithTag("recurring_price_save").assertDoesNotExist()
        rule.onNodeWithText("Εντάξει").performClick()
        rule.onNodeWithTag("recurring_edit_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_create_name").performScrollTo().performTextReplacement("Changed draft")
        val source = requireNotNull(doc.canonicalRecurringEditSource("bill"))
        val changed = app.myfinhub.android.core.data.ReviewedRecurringDefinitionEdit.prepare(doc,"bill",source,
            app.myfinhub.android.core.data.RecurringDefinitionChange.Status("paused"),"2026-12-09T12:00:00Z").apply(doc)
        rule.runOnIdle { current.value = projectCanonicalProduct(changed,today).planState }
        rule.onNodeWithText("Η εγγραφή δεν είναι πλέον διαθέσιμη").assertExists()
        rule.runOnIdle { current.value = plan }
        rule.onNodeWithTag("recurring_create_save").assertDoesNotExist()
        rule.onNodeWithText("Εντάξει").performClick()
        rule.runOnIdle { assertEquals(0,prices.size); assertEquals(0,definitions.size) }
    }

    @Test fun protectedDefinitionEditorSeparatesMetadataFromPriceAndRoutesStatus() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","name":"Cash","kind":"cash"}],
              "recurring":[{"id":"bill","name":"Synthetic bill","active":true,"amount":20,
                "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
                "amountMode":"fixed","priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
                {"effectiveDate":"2027-01-01","amount":20,"amountMode":"fixed"}]}]},
              "state":{"events":[]}}
        """.trimIndent()).jsonObject)
        val product = projectCanonicalProduct(doc, LocalDate.parse("2026-12-09"))
        val requests = mutableListOf<app.myfinhub.android.feature.plan.RecurringDefinitionEditRequest>()
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = product.planState, activityState = product.activityState,
                quickEntryState = product.quickEntryState,
                onEditRecurring = { _, _ -> error("Protected definition must not use legacy editor") },
                onSetRecurringStatus = { _, _ -> error("Protected status must not use legacy writer") },
                onEditRecurringDefinition = { requests += it },
            )
        } }
        enterManagement()
        rule.onNodeWithTag("recurring_edit_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_create_amount").assertDoesNotExist()
        rule.onNodeWithTag("recurring_create_name").performScrollTo().performTextReplacement("Νέο όνομα")
        listOf("recurring_create_account", "recurring_create_unit", "recurring_create_interval",
            "recurring_create_day", "recurring_create_first_date", "recurring_create_end_date").forEach { tag ->
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithTag("recurring_create_save").assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, requests.size) }
        rule.onNodeWithTag("recurring_create_save").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, requests.size)
            val change = requests.single().change as app.myfinhub.android.core.data.RecurringDefinitionChange.Metadata
            assertEquals("Νέο όνομα", change.name)
            assertEquals(product.planState.recurringManageItems.single().priceEditSource,requests.single().source)
        }
        rule.onNodeWithTag("recurring_more_actions_bill").performScrollTo().performClick()
        rule.onNodeWithTag("recurring_toggle_bill").performClick()
        rule.runOnIdle {
            assertEquals(2, requests.size)
            assertEquals(app.myfinhub.android.core.data.RecurringDefinitionChange.Status("paused"),requests.last().change)
        }
    }

    @Test fun missingOrAmbiguousPayerDisablesLiveFinancialAction() {
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = plan(bill.copy(accountId = "deleted-account")),
                quickEntryState = QuickEntryUiState(accounts = listOf(cash)),
                onQuickEntryAction = { error("A missing recurring payer must never prefill Quick Entry") },
            )
        } }
        enterManagement()
        rule.onNodeWithTag("recurring_invalid_payment_account_bill").performScrollTo().assertExists()
        rule.onNodeWithTag("recurring_record_payment_bill").assertIsNotEnabled()
    }
    @Test fun productionRouteCreatesRecurringOnlyAfterExplicitFormSave() {
        val created = mutableListOf<RecurringCreateRequest>()
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = plan(), quickEntryState = QuickEntryUiState(accounts = listOf(cash)),
                onCreateRecurring = { created += it },
            )
        } }
        enterManagement()
        rule.onNodeWithTag("recurring_create_open").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(0, created.size) }
        rule.onNodeWithTag("recurring_create_name").performScrollTo()
            .performTextInput("Ασφάλεια κατοικίας")
        rule.onNodeWithTag("recurring_create_amount").performScrollTo()
            .performTextInput("85")
        rule.onNodeWithTag("recurring_create_save").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0, created.size) }
        rule.onNodeWithTag("recurring_create_account").performScrollTo().performClick()
        rule.onNodeWithText("Μετρητά").performClick()
        rule.onNodeWithTag("recurring_create_save").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, created.size)
            assertEquals("Ασφάλεια κατοικίας", created.single().name)
            assertEquals(85.0, created.single().amount, 0.001)
            assertEquals("cash", created.single().accountId)
        }
    }


    @Test fun forecastRecurringVariablePaymentUsesExactCurrentSourceWithoutBookingEstimate() {
        val projected = PlannedItem(
            id = "bill", title = "Ρεύμα", dueLabel = "30 Νοε",
            amount = 200.0, kind = PlannedKind.RECURRING,
            flow = PlannedFlow.OBLIGATION, dueDateIso = "2026-11-30",
        )
        val variable = bill.copy(
            amount = 125.0, amountMode = "variable",
            estimateMin = 80.0, estimateMax = 150.0,
        )
        val today = "2026-11-06"
        val ui = plan(variable).copy(
            items = listOf(projected),
            forecastStartDateIso = today,
            forecastEndDateIso = "2026-12-06",
            forecastHorizonDays = 30,
        )
        var quick by mutableStateOf(QuickEntryUiState(
            accounts = listOf(cash), accountId = "cash",
            defaultExpenseAccountId = "cash", amountText = "999",
        ))
        val changes = mutableListOf<QuickEntryAction>()
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = ui, quickEntryState = quick,
                onQuickEntryAction = { action ->
                    changes += action
                    quick = reduceQuickEntry(quick, action)
                },
            )
        } }
        rule.onNodeWithTag("s7_plan_root")
            .performScrollToNode(hasTestTag("s7_forecast_link"))
        rule.onNodeWithTag("s7_forecast_link").performClick()
        rule.onNodeWithTag("s7_forecast_expand").performClick()
        rule.onNodeWithTag("s7_forecast_record_RECURRING:bill").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(QuickEntryKind.EXPENSE, quick.kind)
            assertEquals("bill", quick.recurringId)
            assertEquals("cash", quick.accountId)
            assertEquals("", quick.amountText)
            assertEquals("Ρεύμα", quick.note)
            assertFalse(changes.contains(QuickEntryAction.Save))
            assertFalse(quick.persisted)
        }
    }

    @Test fun forecastPaymentDisabledWhenHistoricalRecurringPayerIsMissing() {
        val projected = PlannedItem(
            id = "bill", title = "Ρεύμα", dueLabel = "30 Νοε",
            amount = 45.5, kind = PlannedKind.RECURRING,
            flow = PlannedFlow.OBLIGATION, dueDateIso = "2026-11-30",
        )
        val ui = plan(bill.copy(accountId = "deleted")).copy(
            items = listOf(projected),
            forecastStartDateIso = "2026-11-06",
            forecastEndDateIso = "2026-12-06",
            forecastHorizonDays = 30,
        )
        rule.setContent { MyFinHubTheme {
            MyFinHubAppContent(
                legacyTestInitialDestination = TopLevelDestination.PLAN,
                homeState = syntheticHomeUiState(), onHomeAction = {},
                planState = ui,
                quickEntryState = QuickEntryUiState(accounts = listOf(cash)),
                onQuickEntryAction = { error("Orphaned recurring Forecast payer must never post") },
            )
        } }
        rule.onNodeWithTag("s7_plan_root")
            .performScrollToNode(hasTestTag("s7_forecast_link"))
        rule.onNodeWithTag("s7_forecast_link").performClick()
        rule.onNodeWithTag("s7_forecast_expand").performClick()
        rule.onNodeWithTag("s7_forecast_record_RECURRING:bill").performScrollTo()
            .assertIsNotEnabled()
    }


}

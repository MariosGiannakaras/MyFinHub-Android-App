package app.myfinhub.android.feature.plan

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class S7PlanSurfaceTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val obligation = PlannedItem(
        id = "rent",
        title = "Ενοίκιο",
        dueLabel = "8 Σεπ",
        amount = 680.0,
        kind = PlannedKind.SCHEDULED,
        flow = PlannedFlow.OBLIGATION,
        category = "Στέγαση",
        dueDateIso = "2026-09-08",
        urgency = PlannedUrgency.OVERDUE,
    )
    private val state = PlanUiState(
        items = listOf(obligation),
        budget = BudgetDraft("800", "80"),
        forecastHorizonDays = 30,
        forecastStartDateIso = "2026-09-10",
        forecastEndDateIso = "2026-10-10",
        forecastStartBalance = 1_200.0,
        forecastObligations = 680.0,
        forecastEndBalance = 520.0,
        budgetSpent = 700.0,
        budgetMonthLabel = "Σεπ 2026",
    )

    @Test
    fun plan_exposesUrgencyForecastAndBudget_asDecisionHierarchy() {
        composeRule.setContent { MyFinHubTheme { CanonicalPlan2026Screen(state, {}, {}) } }
        composeRule.onNodeWithText("Ληξιπρόθεσμες υποχρεώσεις").assertIsDisplayed()
        composeRule.onNodeWithTag("s7_forecast_link").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("s7_budget_link").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun forecast_contextualRecording_returnsExactCanonicalSource() {
        var recorded: PlannedItem? = null
        composeRule.setContent {
            MyFinHubTheme { CanonicalPlanForecastScreen(state, onBack = {}, onRecordItem = { recorded = it }) }
        }
        composeRule.onNodeWithTag("s7_forecast_expand").performClick()
        composeRule.onNodeWithTag("s7_forecast_record_SCHEDULED:rent").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals("rent", recorded?.id) }
    }

    @Test
    fun budget_usesProgressWarning_withoutPushNotificationPromise() {
        composeRule.setContent { MyFinHubTheme { CanonicalBudget2026Screen(state, { _, _ -> }, {}) } }
        composeRule.onNodeWithTag("s7_budget_threshold_warning").assertIsDisplayed()
        composeRule.onNodeWithText("Θα ειδοποιείσαι", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Όριο προειδοποίησης").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun budget_saveIsChangeDriven_andBlocksDuplicateSubmitWhileInFlight() {
        val submitted = mutableListOf<Pair<String, String>>()
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalBudget2026Screen(
                    state = state,
                    onSaveBudget = { limit, threshold -> submitted += limit to threshold },
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithTag("s7_budget_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("s7_budget_limit").performScrollTo()
            .performTextReplacement("850")
        composeRule.onNodeWithTag("s7_budget_limit").assertTextContains("850")
        // Exercise the real semantic action, not a coordinate tap on the
        // bottom bar while the IME is resizing the hosted emulator window.
        composeRule.onNodeWithTag("s7_budget_save").assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick) { click -> assertTrue(click()) }
        composeRule.runOnIdle { assertEquals(listOf("850" to "80"), submitted) }
        composeRule.onNodeWithTag("s7_budget_save").assertIsNotEnabled()
        composeRule.onNodeWithText("Αναμονή επιβεβαίωσης…").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, submitted.size) }
    }

    @Test
    fun budget_inFlightState_disablesFieldsAndShowsProgressCopy() {
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalBudget2026Screen(
                    state = state,
                    onSaveBudget = { _, _ -> },
                    onBack = {},
                    mutationInFlight = true,
                )
            }
        }
        composeRule.onNodeWithTag("s7_budget_save").assertIsNotEnabled()
        composeRule.onNodeWithText("Αποθήκευση…").assertIsDisplayed()
        composeRule.onNodeWithTag("s7_budget_limit").assertIsNotEnabled()
        composeRule.onNodeWithTag("s7_budget_threshold").assertIsNotEnabled()
    }
    @Test
    fun categoryEditorEmitsIdentityScopedLimitAndKeepsCategory() {
        val writes = mutableListOf<CategoryBudgetEditRequest>()
        val category = CategoryBudget(id = "food", name = "Τρόφιμα",
            monthlyLimitText = "120", alertThresholdText = "80", spent = 50.0)
        composeRule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(
                state = state.copy(categoryBudgets = listOf(category)),
                onSaveBudget = { _, _ -> }, onBack = {},
                onSaveCategoryBudget = { writes += it },
            )
        } }
        composeRule.onNodeWithTag("s7_category_budget_edit_food").performScrollTo().performClick()
        composeRule.onNodeWithTag("s7_category_editor_name").assertIsNotEnabled()
        composeRule.onNodeWithTag("s7_category_editor_amount").performTextReplacement("150")
        composeRule.onNodeWithTag("s7_category_editor_save").assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals("food", writes.single().budgetId)
            assertEquals("Τρόφιμα", writes.single().category)
            assertEquals("150", writes.single().monthlyLimitText)
        }
    }

    @Test
    fun createCategoryBudgetRequiresValidInputAndExplicitConfirmation() {
        val writes = mutableListOf<CategoryBudgetEditRequest>()
        composeRule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(state, { _, _ -> }, {},
                onSaveCategoryBudget = { writes += it })
        } }
        composeRule.onNodeWithTag("s7_category_budget_create").performScrollTo().performClick()
        composeRule.onNodeWithTag("s7_category_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("s7_category_editor_name").performTextInput("Μετακινήσεις")
        composeRule.onNodeWithTag("s7_category_editor_amount").performTextInput("55.50")
        composeRule.onNodeWithTag("s7_category_editor_save").assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1,writes.size)
            assertEquals(null,writes.single().budgetId)
            assertEquals("Μετακινήσεις",writes.single().category)
        }
    }

    @Test
    fun historicalScheduledDuplicateIdsRemainVisibleWithoutUnsafeForecastActions() {
        val first = obligation.copy(id = "legacy", title = "Παλαιό Α",
            dueDateIso = "2026-09-08", urgency = PlannedUrgency.OVERDUE)
        val second = obligation.copy(id = "legacy", title = "Παλαιό Β",
            dueDateIso = "2026-10-01", urgency = PlannedUrgency.LATER)
        val rows = state.copy(items = listOf(first, second))
        var recorded = false
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalPlanForecastScreen(rows, onBack = {},
                    onRecordItem = { recorded = true })
            }
        }
        composeRule.onNodeWithTag("s7_forecast_expand").performClick()
        composeRule.onNodeWithTag("s7_forecast_record_SCHEDULED:legacy_duplicate_0")
            .performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("s7_forecast_record_SCHEDULED:legacy_duplicate_1")
            .performScrollTo().assertIsNotEnabled()
        composeRule.runOnIdle { assertEquals(false, recorded) }
    }


    @Test fun forecastExplainsOmittedInvalidSourcesWithoutInventingMoney() {
        val warning = "Η προγραμματισμένη κίνηση «Corrupt scheduled» " +
            "δεν προβλήθηκε επειδή το ποσό της δεν είναι έγκυρο."
        val window = ForecastWindow(
            days = 30, label = "30 ημέρες",
            expectedIncome = 0.0, expectedOutflow = 45.0,
            balanceDeltaFromThirtyDays = 0.0,
            projectedPortfolio = 955.0, minimumPortfolio = 955.0,
            omittedSourceCount = 1, omittedWarnings = listOf(warning),
            currentPortfolio = 1000.0,
            sourceCounts = mapOf("scheduled" to 1),
        )
        composeRule.setContent { MyFinHubTheme {
            CanonicalPlanForecastScreen(state.copy(
                forecastWindows = listOf(window),
            ), onBack = {})
        } }
        composeRule.onNodeWithTag("s7_forecast_root")
            .performScrollToNode(hasTestTag("s7_forecast_omitted_toggle_30"))
        composeRule.onNodeWithText("1 κινήσεις παραλείφθηκαν", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("s7_forecast_omitted_toggle_30").performClick()
        composeRule.onNodeWithText("Corrupt scheduled", substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("opaque", substring = true).assertDoesNotExist()
    }



    @Test fun forecastSpendableSummaryDisclosesOmissionsAndCanonicalSourceScope() {
        val omitted = ForecastWindow(
            days = 30, label = "30 ημέρες",
            expectedIncome = 100.0, expectedOutflow = 20.0,
            balanceDeltaFromThirtyDays = 0.0,
            currentPortfolio = 1_500.0, projectedPortfolio = 1_580.0,
            minimumPortfolio = 1_500.0, omittedSourceCount = 1,
            omittedWarnings = listOf("Η δόση «Άγνωστο δάνειο» δεν προβλήθηκε."),
        )
        composeRule.setContent { MyFinHubTheme {
            CanonicalPlanForecastScreen(
                state.copy(
                    forecastWindows = listOf(omitted),
                    forecastExpectedIncome = 100.0,
                    forecastObligations = 20.0,
                    forecastEndBalance = 1_280.0,
                ),
                onBack = {},
            )
        } }
        composeRule.onNodeWithTag("s7_forecast_spendable_partial").assertIsDisplayed()
        composeRule.onNodeWithText("Προγραμματισμένα έσοδα").assertIsDisplayed()
        composeRule.onNodeWithText("Υποχρεώσεις").assertIsDisplayed()
        composeRule.onNodeWithText("1 γνωστές ροές παραλείφθηκαν", substring = true)
            .assertIsDisplayed()
    }

    @Test fun cumulativeOverflowWarningIsVisibleWithoutExposingMovementId() {
        val warning = "Η κίνηση πρόβλεψης «Large savings income» " +
            "δεν προβλήθηκε επειδή θα δημιουργούσε μη έγκυρο υπόλοιπο."
        val window = ForecastWindow(
            days = 30, label = "30 ημέρες", expectedIncome = 0.0,
            expectedOutflow = 0.0, balanceDeltaFromThirtyDays = 0.0,
            projectedPortfolio = 1000.0, minimumPortfolio = 1000.0,
            omittedSourceCount = 1, omittedWarnings = listOf(warning),
            currentPortfolio = 1000.0, sourceCounts = emptyMap(),
        )
        composeRule.setContent { MyFinHubTheme {
            CanonicalPlanForecastScreen(state.copy(forecastWindows = listOf(window)), onBack = {})
        } }
        composeRule.onNodeWithTag("s7_forecast_root")
            .performScrollToNode(hasTestTag("s7_forecast_omitted_toggle_30"))
        composeRule.onNodeWithTag("s7_forecast_omitted_toggle_30").performClick()
        composeRule.onNodeWithText("Large savings income", substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("forecast-scheduled-second", substring = true).assertDoesNotExist()
    }
}

package app.myfinhub.android.feature.plan

import androidx.compose.ui.test.performTextReplacement
import androidx.compose.runtime.mutableStateOf
import app.myfinhub.android.app.rememberOwnerProductStateHolder
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Rule
import org.junit.Test

/** Real native read-only category budget progress is reviewable and explicitly net-of-refunds. */
class WebCategoryBudgetComposeTest {
    @get:Rule val rule=createComposeRule()

    @Test fun netRefundAndRemainingAreReadOnlyAndPeriodBudgetsPaginatePastTwentyFour() {
        val rows=(1..25).map { i ->
            CategoryBudget(
                id=i.toString(),name="Κατηγορία $i",
                monthlyLimitText="100",alertThresholdText="80",
                spent=if(i==1) 0.0 else 50.0,
                rawSpent=if(i==1) -30.0 else 50.0,
                remaining=if(i==1) 100.0 else 50.0,
            )
        }
        rule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(
                state=PlanUiState(categoryBudgets=rows),
                onSaveBudget={_,_->error("Read-only budget list")},
                onBack={},
            )
        } }
        rule.onNodeWithTag("s7_category_budget_refunds_0")
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("s7_category_budget_remaining_0")
            .assertIsDisplayed()
        // The 25th LazyColumn item is initially beyond the composed viewport.
        // Scroll the LazyList by index so Compose materializes the button.
        rule.onNodeWithTag("s7_budget_root").performScrollToIndex(25)
        rule.onNodeWithTag("s7_category_budget_more").performClick()
        rule.onNodeWithTag("s7_category_budget_25")
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun corruptedImportedBudgetValuesDoNotRenderNaNOrAnInfiniteProgressCard() {
        rule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(
                state = PlanUiState(
                    budget = BudgetDraft("Infinity", "80"),
                    budgetSpent = Double.NaN,
                    budgetProjectedDue = Double.POSITIVE_INFINITY,
                ),
                onSaveBudget = { _, _ -> error("Invalid source must not dispatch") },
                onBack = {},
            )
        } }
        assertTrue(runCatching { rule.onNodeWithText("Πρόοδος μήνα").fetchSemanticsNode() }.isFailure)
        assertTrue(runCatching {
            rule.onNodeWithText("Γνωστές εκκρεμείς υποχρεώσεις:").fetchSemanticsNode()
        }.isFailure)
        rule.onNodeWithTag("s7_budget_root").assertIsDisplayed()
    }

    @Test fun corruptedImportedCategoryAndSubcategoryRowsShowWarningNotFakeZeroProgress() {
        rule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(
                state = PlanUiState(
                    categoryBudgets = listOf(
                        CategoryBudget("bad-cat", "Εισαγόμενη κατηγορία", "Infinity", "80",
                            spent = Double.NaN, projectedDue = Double.POSITIVE_INFINITY),
                    ),
                    subcategoryBudgets = listOf(
                        CategoryBudget("bad-sub", "Εισαγόμενη υποκατηγορία", "100", "80",
                            spent = Double.POSITIVE_INFINITY,
                            remaining = Double.NaN, projectedRemaining = Double.NaN,
                            category = "Τρόφιμα", subcategory = "Αρτοποιείο"),
                    ),
                ),
                onSaveBudget = { _, _ -> error("Invalid read-only source must not save") },
                onBack = {},
            )
        } }
        rule.onNodeWithTag("s7_category_budget_invalid_0")
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("s7_subcategory_budget_invalid_0")
            .performScrollTo().assertIsDisplayed()
        assertTrue(runCatching {
            rule.onNodeWithText("Infinity", substring = true).fetchSemanticsNode()
        }.isFailure)
        assertTrue(runCatching {
            rule.onNodeWithText("NaN", substring = true).fetchSemanticsNode()
        }.isFailure)
    }

    @Test fun subcentMonthlyLimitCannotDispatchARealBudgetMutation() {
        var saveCount = 0
        rule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(
                state = PlanUiState(budget = BudgetDraft("900", "80")),
                onSaveBudget = { _, _ -> saveCount++ },
                onBack = {},
            )
        } }
        rule.onNodeWithTag("s7_budget_limit").performScrollTo()
            .performTextClearance()
        rule.onNodeWithTag("s7_budget_limit").performTextInput("900.001")
        rule.onNodeWithTag("s7_budget_save").performClick()
        rule.runOnIdle { assertEquals(0, saveCount) }
        rule.onNodeWithText("Το μηνιαίο όριο πρέπει να είναι θετικό ποσό με έως δύο δεκαδικά.")
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun seededWebCategoryBudgetDisplaysExceededAndNetSpendingWithoutDraftSave() {
        val state=PlanUiState(
            budget=BudgetDraft("900","80"),
            categoryBudgets=listOf(
                CategoryBudget("food","Τρόφιμα","150","80",spent=175.0),
                CategoryBudget("refund","Εστιατόρια","50","75",spent=0.0),
            ),
            budgetMonthLabel="Οκτ 2026",
            budgetSpent=175.0,
        )
        rule.setContent { MyFinHubTheme {
            CanonicalBudget2026Screen(state,onSaveBudget={_,_->},onBack={})
        } }
        rule.onNodeWithTag("s7_category_budget_food").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Υπέρβαση ορίου").assertIsDisplayed()
        rule.onNodeWithTag("s7_category_budget_refund").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Εστιατόρια").assertIsDisplayed()
    }
    @Test fun lockRestoresCategoryEditorWithoutReinterpretingItsTarget() {
        val unlocked = mutableStateOf(true)
        val calls = mutableListOf<CategoryBudgetEditRequest>()
        val state = PlanUiState(categoryBudgets = listOf(
            CategoryBudget("groceries", "Τρόφιμα", "100", "80", spent = 0.0),
        ))
        rule.setContent { MyFinHubTheme {
            val holder = rememberOwnerProductStateHolder("owner")
            if (unlocked.value) holder.SaveableStateProvider("product") {
                CanonicalBudget2026Screen(
                    state = state, onSaveBudget = { _, _ -> }, onBack = {},
                    onSaveCategoryBudget = { calls += it },
                )
            }
        } }
        rule.onNodeWithTag("s7_category_budget_edit_groceries").performScrollTo().performClick()
        rule.onNodeWithTag("s7_category_editor_amount").performTextReplacement("135")
        rule.runOnIdle { unlocked.value = false }
        rule.onNodeWithTag("s7_category_editor_save").assertDoesNotExist()
        rule.runOnIdle { unlocked.value = true }
        rule.onNodeWithTag("s7_category_editor_save").performClick()
        rule.runOnIdle {
            assertEquals(1, calls.size)
            assertEquals("groceries", calls.single().budgetId)
            assertEquals("135", calls.single().monthlyLimitText)
        }
    }

    @Test fun restoredEditorCannotBecomeNewBudgetWhenItsTargetDisappears() {
        val unlocked = mutableStateOf(true)
        val state = mutableStateOf(PlanUiState(categoryBudgets = listOf(
            CategoryBudget("groceries", "Τρόφιμα", "100", "80", spent = 0.0),
        )))
        var saves = 0
        rule.setContent { MyFinHubTheme {
            val holder = rememberOwnerProductStateHolder("owner")
            if (unlocked.value) holder.SaveableStateProvider("product") {
                CanonicalBudget2026Screen(
                    state = state.value, onSaveBudget = { _, _ -> }, onBack = {},
                    onSaveCategoryBudget = { saves++ },
                )
            }
        } }
        rule.onNodeWithTag("s7_category_budget_edit_groceries").performScrollTo().performClick()
        rule.onNodeWithTag("s7_category_editor_amount").performTextReplacement("135")
        rule.runOnIdle { unlocked.value = false }
        rule.onNodeWithTag("s7_category_editor_save").assertDoesNotExist()
        rule.runOnIdle {
            state.value = state.value.copy(categoryBudgets = emptyList())
            unlocked.value = true
        }
        rule.onNodeWithText("Η εγγραφή δεν είναι πλέον διαθέσιμη").assertIsDisplayed()
        rule.onNodeWithTag("s7_category_editor_save").assertDoesNotExist()
        rule.onNodeWithText("Εντάξει").performClick()
        rule.runOnIdle { assertEquals(0, saves) }
    }

}

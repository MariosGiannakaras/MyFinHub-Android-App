package app.myfinhub.android.feature.insights

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import app.myfinhub.android.core.data.CanonicalExpenseCategoryChoice
import app.myfinhub.android.core.data.CanonicalClassifiedAllocation
import app.myfinhub.android.core.data.ExpenseAnalysisEditRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import androidx.compose.ui.test.onNodeWithText
import app.myfinhub.android.core.data.CanonicalExpenseAnalysis
import app.myfinhub.android.core.data.CanonicalExpenseAnalysisRow
import app.myfinhub.android.core.data.CanonicalExpenseClass
import app.myfinhub.android.feature.money.financialPositionAmount
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Rule
import org.junit.Test

class ExpenseAnalysisCardComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun maskedAnalysisDoesNotExposeAmountsRatiosOrAllocationDisclosure() {
        val analysis = CanonicalExpenseAnalysis(
            listOf(CanonicalExpenseAnalysisRow(CanonicalExpenseClass.NEEDS,1234.56,0.5)),
            emptyList(),2469.12,12.34,0.005,1234.56,
        )
        rule.setContent { MyFinHubTheme { ExpenseAnalysisCard(analysis,false) } }
        rule.onNodeWithText("Ανάγκες και επιθυμίες").assertExists()
        rule.onNodeWithText(financialPositionAmount(1234.56,true),substring=true).assertDoesNotExist()
        rule.onNodeWithText("50",substring=true).assertDoesNotExist()
        rule.onNodeWithText("Προβολή ταξινομημένων κινήσεων").assertDoesNotExist()
    }

    @Test fun blockedAndChangedSourceCannotResurrectAnalyticalDraftAndRefundDoesNotInherit() {
        val category = CanonicalExpenseCategoryChoice("food","Synthetic food",
            Json.parseToJsonElement("""{"id":"food","kind":"expense","label":"Synthetic food"}""").jsonObject,
            CanonicalExpenseClass.NEEDS)
        val refund = CanonicalClassifiedAllocation("event:refund",null,null,"2026-12-01",
            "Synthetic food",null,"Synthetic refund",-7.01,CanonicalExpenseClass.WANTS,CanonicalExpenseClass.WANTS,true)
        val analysis = CanonicalExpenseAnalysis(
            listOf(CanonicalExpenseAnalysisRow(CanonicalExpenseClass.WANTS,-7.01,-0.07)),
            listOf(refund),100.0,0.0,0.0,-7.01,listOf(category),"2026-12","2026-12-09",true)
        val current = mutableStateOf(analysis)
        val blocked = mutableStateOf(false)
        val submitted = mutableListOf<ExpenseAnalysisEditRequest>()
        rule.setContent { MyFinHubTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ExpenseAnalysisCard(current.value,true,{ submitted += it },blocked.value)
            }
        } }
        rule.onNodeWithTag("expense_category_defaults").performScrollTo().performClick()
        rule.onNodeWithTag("expense_category_food").performScrollTo().performClick()
        rule.onNodeWithTag("expense_choice_wants").performClick()
        rule.runOnIdle { blocked.value = true }
        rule.onNodeWithText("Η ταξινόμηση άλλαξε").assertExists()
        rule.runOnIdle { blocked.value = false }
        rule.onNodeWithTag("expense_choice_confirm").assertDoesNotExist()
        rule.onNodeWithText("Κλείσιμο").performClick()
        rule.onNodeWithTag("expense_analysis_details").performScrollTo().performClick()
        rule.onNodeWithTag("expense_allocation_edit").performScrollTo().performClick()
        rule.onNodeWithText("Χωρίς ρητή ταξινόμηση").assertExists()
        rule.onNodeWithText("Αυτόματη (μόνο προεπιλογή)").assertDoesNotExist()
        rule.onNodeWithTag("expense_choice_inherit").performClick()
        rule.runOnIdle { current.value = analysis.copy(allocations=listOf(refund.copy(note="Changed"))) }
        rule.onNodeWithText("Η κίνηση άλλαξε").assertExists()
        rule.runOnIdle { current.value = analysis }
        rule.onNodeWithTag("expense_choice_confirm").assertDoesNotExist()
        rule.onNodeWithText("Κλείσιμο").performClick()
        rule.runOnIdle { assertTrue(submitted.isEmpty()) }
        rule.onNodeWithTag("expense_allocation_edit").performScrollTo().performClick()
        rule.onNodeWithTag("expense_choice_inherit").performClick()
        rule.onNodeWithTag("expense_choice_confirm").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf(ExpenseAnalysisEditRequest.Allocation("2026-12","2026-12-09",refund,null)),submitted)
        }
    }

    @Test fun editorRequiresExplicitConfirmationAndHidingAmountsDiscardsOpenDraft() {
        val category = CanonicalExpenseCategoryChoice("food","Synthetic food",
            Json.parseToJsonElement("""{"id":"food","kind":"expense","label":"Synthetic food"}""").jsonObject,
            CanonicalExpenseClass.NEEDS)
        val row = CanonicalClassifiedAllocation("event:expense","part","Synthetic part","2026-12-01",
            "Synthetic food",null,"Synthetic private note",7.01,CanonicalExpenseClass.NEEDS,null,true)
        val analysis = CanonicalExpenseAnalysis(
            listOf(CanonicalExpenseAnalysisRow(CanonicalExpenseClass.NEEDS,7.01,0.07)),
            listOf(row),100.0,0.0,0.0,7.01,listOf(category),"2026-12","2026-12-09",true)
        val visible = mutableStateOf(true)
        val blocked = mutableStateOf(false)
        val submitted = mutableListOf<ExpenseAnalysisEditRequest>()
        rule.setContent { MyFinHubTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ExpenseAnalysisCard(analysis,visible.value,{ submitted += it },blocked.value)
            }
        } }
        rule.onNodeWithTag("expense_category_defaults").performScrollTo().performClick()
        rule.onNodeWithTag("expense_category_food").performScrollTo().performClick()
        rule.onNodeWithTag("expense_choice_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("expense_choice_wants").performClick()
        rule.runOnIdle { assertTrue(submitted.isEmpty()) }
        rule.onNodeWithTag("expense_choice_confirm").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf(ExpenseAnalysisEditRequest.Category(category,CanonicalExpenseClass.WANTS)),submitted)
        }
        rule.onNodeWithTag("expense_analysis_details").performScrollTo().performClick()
        rule.onNodeWithTag("expense_allocation_edit").performScrollTo().performClick()
        rule.onNodeWithTag("expense_choice_unclassified").performClick()
        rule.runOnIdle { visible.value = false }
        rule.onNodeWithTag("expense_choice_confirm").assertDoesNotExist()
        rule.onNodeWithText("Synthetic private note").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1,submitted.size); visible.value = true; blocked.value = true }
        rule.onNodeWithTag("expense_allocation_edit").performScrollTo().assertIsNotEnabled()
        rule.runOnIdle { blocked.value = false }
        rule.onNodeWithTag("expense_allocation_edit").performScrollTo().performClick()
        rule.onNodeWithTag("expense_choice_unclassified").performClick()
        rule.onNodeWithTag("expense_choice_confirm").performClick()
        rule.runOnIdle {
            assertEquals(ExpenseAnalysisEditRequest.Allocation("2026-12","2026-12-09",row,
                CanonicalExpenseClass.UNCLASSIFIED),submitted.last())
            assertEquals(2,submitted.size)
        }
    }
}

package app.myfinhub.android.feature.insights

import androidx.compose.ui.test.junit4.v2.createComposeRule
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
}

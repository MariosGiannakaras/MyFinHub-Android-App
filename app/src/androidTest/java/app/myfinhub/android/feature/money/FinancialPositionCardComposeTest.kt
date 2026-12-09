package app.myfinhub.android.feature.money

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.myfinhub.android.core.data.CanonicalFinancialPosition
import app.myfinhub.android.core.data.CanonicalFinancialPositionAmounts
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FinancialPositionCardComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun incompleteFinancialPositionMasksAllAmountsAndDoesNotClaimCompleteNetWorth() {
        val position = CanonicalFinancialPosition("2026-12-01",
            CanonicalFinancialPositionAmounts(3900.0,5000.0,300.0,5300.0,60.0,100.0,2000.0,2160.0,3140.0),
            unknownLoanIds=listOf("legacy"))
        compose.setContent {
            MyFinHubTheme {
                FinancialPositionCard(position, amountsVisible=false)
            }
        }
        compose.onNodeWithText("Καθαρή περιουσία · γνωστό μέρος").assertIsDisplayed()
        compose.onNodeWithText(financialPositionAmount(3140.0,true)).assertDoesNotExist()
        compose.onNodeWithText(financialPositionAmount(2000.0,true)).assertDoesNotExist()
    }
}

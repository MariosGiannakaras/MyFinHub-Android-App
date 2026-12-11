package app.myfinhub.android.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FinanceLoadingScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun slowDarkLoadingShowsRecoveryOnlyForAuthorizedInitialRead() {
        val retryAvailable = mutableStateOf(false)
        var retries = 0
        composeRule.setContent {
            MyFinHubTheme(darkTheme = true) {
                FinanceLoadingScreen(
                    retryAvailable = retryAvailable.value,
                    onRetry = { retries += 1 },
                    slowAfterMillis = 1L,
                    phase = FinanceStartupPhase.PROJECT,
                )
            }
        }
        composeRule.onNodeWithText("Φόρτωση των οικονομικών δεδομένων…").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Η φόρτωση αργεί περισσότερο από το αναμενόμενο.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Επεξεργασία οικονομικών δεδομένων").assertIsDisplayed()
        composeRule.onNodeWithText("Δοκιμή ξανά").assertDoesNotExist()
        composeRule.runOnIdle { retryAvailable.value = true }
        composeRule.onNodeWithText("Δοκιμή ξανά").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, retries) }
    }
}

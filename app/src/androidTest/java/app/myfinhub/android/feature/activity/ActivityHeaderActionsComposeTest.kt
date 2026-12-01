package app.myfinhub.android.feature.activity

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ActivityHeaderActionsComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun actionsRemainAvailableDeepInTransactionHistory() {
        var entryOpens = 0
        val rows = List(60) { index ->
            syntheticActivityItems().first().copy(id = "synthetic-$index", title = "Κίνηση $index")
        }
        compose.setContent {
            MyFinHubTheme {
                ActivityLedgerScreen(
                    state = ActivityUiState(items = rows),
                    onAction = {}, onOpenDetail = {},
                    onOpenQuickEntry = { entryOpens++ },
                )
            }
        }
        compose.onNodeWithTag("activity_header_new_entry").assertIsDisplayed().performClick()
        compose.onNodeWithTag("activity_header_filters").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, entryOpens) }
        compose.onNodeWithTag("activity_list").performScrollToIndex(30)
        compose.onNodeWithTag("activity_header_new_entry").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, entryOpens) }
        compose.onNodeWithTag("activity_header_filters").assertIsDisplayed().performClick()
        compose.onNodeWithText("Φίλτρα κινήσεων").assertIsDisplayed()
    }

    @Test fun activeFilterCountIsAvailableFromThePersistentHeader() {
        compose.setContent {
            MyFinHubTheme {
                ActivityLedgerScreen(
                    state = ActivityUiState(query = "search", typeFilterId = "expense", accountFilterId = "cash"),
                    onAction = {}, onOpenDetail = {}, onOpenQuickEntry = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Φίλτρα (2)").assertIsDisplayed().performClick()
        compose.onNodeWithText("Φίλτρα κινήσεων").assertIsDisplayed()
    }
}

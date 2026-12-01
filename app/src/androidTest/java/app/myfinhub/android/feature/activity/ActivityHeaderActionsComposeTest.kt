package app.myfinhub.android.feature.activity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import app.myfinhub.android.app.MyFinHubAppContent
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.home.syntheticHomeUiState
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

    @Test fun changingAppliedFiltersFromDeepHistoryReturnsToTheResultScope() {
        val rows = List(60) { index ->
            syntheticActivityItems().first().copy(id = "expense-$index", title = "Κίνηση $index")
        }
        var state by mutableStateOf(ActivityUiState(items = rows))
        compose.setContent {
            MyFinHubTheme {
                ActivityLedgerScreen(
                    state = state,
                    onAction = { state = reduceActivity(state, it) },
                    onOpenDetail = {}, onOpenQuickEntry = {},
                )
            }
        }
        val ledger = compose.onNodeWithTag("activity_list")
        ledger.performScrollToIndex(30)
        compose.onNodeWithTag("activity_search").assertDoesNotExist()
        compose.onNodeWithTag("activity_header_filters").performClick()
        compose.onNodeWithText("Όλοι οι τύποι").performClick()
        compose.onNodeWithText("Έξοδο").performClick()
        compose.onNodeWithText("Εφαρμογή").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("expense", state.typeFilterId)
            // Filtering all expenses leaves every stable row identity intact.
            assertEquals(60, state.visibleItems.size)
        }
        compose.onNodeWithTag("activity_search").assertIsDisplayed()
        compose.onNodeWithContentDescription("Φίλτρα (1)").assertIsDisplayed()
        compose.onNodeWithTag("activity_filtered_summary").assertExists()

        ledger.performScrollToIndex(30)
        compose.onNodeWithTag("activity_header_filters").performClick()
        // Applying the exact same scope must not reset a reading position.
        compose.onNodeWithText("Εφαρμογή").performScrollTo().performClick()
        compose.onNodeWithTag("activity_search").assertDoesNotExist()

        compose.onNodeWithTag("activity_header_filters").performClick()
        compose.onNodeWithText("Επαναφορά").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, state.activeFilterCount) }
        compose.onNodeWithTag("activity_search").assertIsDisplayed()
    }

    @Test fun unchangedLedgerScopePreservesReadingPositionAcrossRefreshAndRestoration() {
        val rows = List(60) { index ->
            syntheticActivityItems().first().copy(id = "expense-$index", title = "Κίνηση $index")
        }
        var state by mutableStateOf(ActivityUiState(items = rows))
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            MyFinHubTheme {
                ActivityLedgerScreen(
                    state = state,
                    onAction = { state = reduceActivity(state, it) },
                    onOpenDetail = {}, onOpenQuickEntry = {},
                )
            }
        }
        compose.onNodeWithTag("activity_list").performScrollToIndex(30)
        compose.onNodeWithTag("activity_search").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(items = rows.map { it.copy(amount = -10.0) }) }
        compose.onNodeWithTag("activity_search").assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("activity_search").assertDoesNotExist()

        // Actual committed scope changes (including sort) override the restored viewport.
        compose.runOnIdle { state = reduceActivity(state, ActivityAction.ToggleSortDirection) }
        compose.onNodeWithTag("activity_search").assertIsDisplayed()
    }

    @Test fun returningFromTransactionDetailsKeepsTheSameHistoryPosition() {
        val rows = List(60) { index ->
            syntheticActivityItems().first().copy(id = "expense-$index", title = "Κίνηση $index")
        }
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    activityState = ActivityUiState(items = rows),
                    onActivityAction = {},
                )
            }
        }
        compose.onNodeWithText("Κινήσεις").performClick()
        val target = "activity_ledger_source_0_30"
        compose.onNodeWithTag("activity_list").performScrollToNode(hasTestTag(target))
        compose.onNodeWithTag(target).assertIsDisplayed().performClick()
        compose.onNodeWithText("Λεπτομέρειες κίνησης").assertIsDisplayed()
        compose.onNodeWithContentDescription("Πίσω").performClick()
        compose.onNodeWithTag(target).assertIsDisplayed()
        compose.onNodeWithTag("activity_search").assertDoesNotExist()
    }
}

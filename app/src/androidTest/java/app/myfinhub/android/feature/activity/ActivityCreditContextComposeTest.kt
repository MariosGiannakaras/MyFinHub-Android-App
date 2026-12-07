package app.myfinhub.android.feature.activity

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ActivityCreditContextComposeTest {
    @get:Rule val rule = createComposeRule()

    private fun history(cardId: String?) = ActivityItem(
        id = "purchase", dateLabel = "12 Νοε", kind = ActivityKind.EXPENSE,
        title = "Πιστωτική", subtitle = "", amount = -10.0, accountLabel = "—",
        category = null, rawDate = "2026-11-12", canonicalKind = "card_purchase",
        canonicalSourceOrdinal = 0, creditContextCardId = cardId,
        creditContextLabel = if (cardId == null) "Ιστορική πιστωτική" else "Active",
    )

    @Test fun activeHistoryOpensCardInsteadOfGenericMutation() {
        var opens = 0
        var edits = 0
        var deletes = 0
        rule.setContent {
            MyFinHubTheme {
                ActivityReadDetailScreen(history("active"), emptyList(), mutationBlocked = true,
                    onBack = {}, onEdit = { edits++ }, onDelete = { deletes++ }, onDeleted = {},
                    onOpenCreditContext = { opens++ })
            }
        }
        // Exercise the real read-detail action after scrolling to the lazy item.
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasTestTag("activity_open_credit_context"))
        rule.onNodeWithTag("activity_open_credit_context").performClick()
        rule.onNodeWithText("Επεξεργασία").assertDoesNotExist()
        rule.onNodeWithText("Διαγραφή κίνησης").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, opens)
            assertEquals(0, edits)
            assertEquals(0, deletes)
        }
    }

    @Test fun unavailableHistoryIsReadOnlyEvenWithStaleCallback() {
        var opens = 0
        rule.setContent {
            MyFinHubTheme {
                ActivityReadDetailScreen(history(null), emptyList(), mutationBlocked = true,
                    onBack = {}, onEdit = {}, onDelete = {}, onDeleted = {},
                    onOpenCreditContext = { opens++ })
            }
        }
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(
            hasText("Ιστορική κίνηση μόνο για προβολή. Δεν υπάρχει διαθέσιμη ενεργή πιστωτική κάρτα."))
        rule.onNodeWithTag("activity_open_credit_context").assertDoesNotExist()
        rule.onNodeWithText("Επεξεργασία").assertDoesNotExist()
        rule.onNodeWithText("Διαγραφή κίνησης").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, opens) }
    }

    @Test fun unknownCanonicalEventShowsReadOnlyEvenWithUnblockedStaleCallbacks() {
        var edits = 0
        var deletes = 0
        rule.setContent {
            MyFinHubTheme {
                ActivityReadDetailScreen(history(null).copy(canonicalKind = "future_posting"), emptyList(),
                    mutationBlocked = false, onBack = {}, onEdit = { edits++ },
                    onDelete = { deletes++ }, onDeleted = {})
            }
        }
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(
            hasText("Ο τύπος της κίνησης δεν υποστηρίζεται από αυτή την έκδοση. Η κίνηση είναι μόνο για προβολή."))
        rule.onNodeWithText("Επεξεργασία").assertDoesNotExist()
        rule.onNodeWithText("Διαγραφή κίνησης").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(0, edits)
            assertEquals(0, deletes)
        }
    }

}

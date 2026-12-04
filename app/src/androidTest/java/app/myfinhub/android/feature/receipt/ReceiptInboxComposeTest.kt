package app.myfinhub.android.feature.receipt

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptInboxComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun explicitLocalLinkSurvivesReopenAndChangedPurchaseIsMarkedStale() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.noBackupFilesDir, "receipt-ui-test-${UUID.randomUUID()}")
        val store = ReceiptInboxStore(context, directory)
        val owner = "synthetic-owner"
        val draft = ReceiptInboxDraft.fromReviewed(ReceiptPrefill("17.43", "2026-12-01", "TEST STORE"))
        val item = ActivityItem(
            id = "purchase", dateLabel = "2026-12-01", kind = ActivityKind.EXPENSE,
            title = "Synthetic purchase", subtitle = "", amount = -17.43, accountLabel = "Bank",
            category = "Food", rawDate = "2026-12-01", canonicalKind = "expense",
            financeExpenseContribution = 17.43,
        )
        val items = mutableStateOf(listOf(item))
        fun awaitTag(tag: String) = rule.waitUntil(10_000) {
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            assertTrue(store.save(owner, draft) { true })
            rule.setContent {
                MyFinHubTheme {
                    ReceiptInboxDialog(
                        owner, store, items.value, mayEdit = { true },
                        mayAssociate = { receiptAssociationMatches(it, items.value) },
                        onDismiss = {},
                    )
                }
            }
            awaitTag("receipt_inbox_draft")
            rule.onNodeWithTag("receipt_inbox_draft").performClick()
            rule.onNodeWithTag("receipt_inbox_link").performScrollTo().assertIsNotEnabled()
            rule.onNodeWithTag("receipt_inbox_candidate").performScrollTo().performClick()
            rule.onNodeWithTag("receipt_inbox_link").performScrollTo().assertIsEnabled()
            assertNull(store.list(owner).single().association)
            rule.onNodeWithTag("receipt_inbox_link").performClick()
            awaitTag("receipt_inbox_linked")
            rule.onNodeWithTag("receipt_inbox_linked").performScrollTo().assertIsDisplayed()
            assertEquals("purchase", ReceiptInboxStore(context, directory).list(owner).single().association?.sourceId)
            rule.runOnIdle { items.value = listOf(item.copy(amount = -18.00)) }
            rule.onNodeWithTag("receipt_inbox_stale").performScrollTo().assertIsDisplayed()
        } finally { directory.deleteRecursively() }
    }
}

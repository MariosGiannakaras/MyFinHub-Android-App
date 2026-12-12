package app.myfinhub.android.feature.activity

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.ui.test.onNodeWithText
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Rule
import org.junit.Test

class ActivityRunningBalanceComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun replacingAsyncLookupHidesPriorRevisionUntilFreshResult() {
        val transfer = ActivityItem(
            id = "transfer", rawDate = "2026-12-01", dateLabel = "1 Δεκ",
            kind = ActivityKind.TRANSFER, title = "Transfer", subtitle = "",
            amount = 5.0, accountLabel = "Bank → Cash", category = null,
            fromAccountId = "bank", toAccountId = "cash",
            legAccountIds = setOf("bank", "cash"), canonicalSourceOrdinal = 0,
        )
        val state = ActivityUiState(items = listOf(transfer), accountFilterId = "cash",
            accountOptions = listOf(ActivityAccountOption("bank", "Bank"), ActivityAccountOption("cash", "Cash")))
        val fresh = CompletableDeferred<Map<String, Double>>()
        val lookup = mutableStateOf<suspend (ActivityItem) -> Map<String, Double>>({ mapOf("cash" to 105.0) })
        rule.setContent { MyFinHubTheme {
            ActivityLedgerScreen(state = state, onAction = {}, onOpenDetail = {}, onOpenQuickEntry = {},
                runningBalanceLookup = lookup.value)
        } }
        val label = "Υπόλ. μετά · Cash:"
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle { lookup.value = { fresh.await() } }
        rule.onNodeWithText(label, substring = true).assertDoesNotExist()
        fresh.complete(mapOf("cash" to 205.0))
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(label, substring = true).assertExists()
    }

    @Test fun filteredTransferUsesSelectedAccountAndPendingRowHidesBalance() {
        val transfer = ActivityItem(
            id = "transfer", rawDate = "2026-12-01", dateLabel = "1 Δεκ",
            kind = ActivityKind.TRANSFER, title = "Transfer", subtitle = "",
            amount = 5.0, accountLabel = "Bank → Cash", category = null,
            fromAccountId = "bank", toAccountId = "cash",
            legAccountIds = setOf("bank","cash"), canonicalSourceOrdinal = 0,
        )
        val pending = transfer.copy(id = "pending", canonicalSourceOrdinal = 1, pendingSync = true)
        val state = ActivityUiState(items = listOf(transfer,pending), accountFilterId = "cash",
            accountOptions = listOf(ActivityAccountOption("bank","Bank"),ActivityAccountOption("cash","Cash")))
        rule.setContent { MyFinHubTheme {
            ActivityLedgerScreen(state = state, onAction = {}, onOpenDetail = {}, onOpenQuickEntry = {},
                runningBalances = { mapOf("bank" to 195.0,"cash" to 105.0) })
        } }
        rule.onNodeWithText("Υπόλ. μετά · Cash:", substring = true).assertExists()
        rule.onNodeWithText("Υπόλ. μετά · Bank:", substring = true).assertDoesNotExist()
    }
}

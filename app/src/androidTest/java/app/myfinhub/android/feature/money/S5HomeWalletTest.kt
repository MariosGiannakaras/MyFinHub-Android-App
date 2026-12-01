package app.myfinhub.android.feature.money

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.runtime.mutableStateOf
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.home.ProductionHomeScreen
import app.myfinhub.android.feature.home.syntheticHomeUiState
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class S5HomeWalletTest {
    @Test
    fun homeCashIdentityDisplaysOneLabelAndWalletContext() {
        composeRule.setContent {
            MyFinHubTheme {
                ProductionHomeScreen(
                    state = syntheticHomeUiState(),
                    onAction = {},
                    onOpenAttention = {},
                    onOpenSettings = {},
                    onOpenQuickEntry = {},
                    amountsVisibleOverride = true,
                )
            }
        }
        // Web dashboard uses account title and wallet fallback, not the same title twice.
        composeRule.onNodeWithTag("home_list").performScrollToNode(hasText("Πορτοφόλι"))
        composeRule.onAllNodesWithText("Μετρητά", useUnmergedTree = true).assertCountEquals(1)
        composeRule.onNodeWithText("Πορτοφόλι").assertIsDisplayed()
    }

    @Test
    fun hiddenCanonicalScheduledIdCollisionDisablesItsHomeAttentionAction() {
        val original = syntheticHomeUiState()
        val id = original.attentionItems.first().id
        val sourceCounts = original.attentionItems.associate { it.id to 1 } + (id to 2)
        var opened = 0
        composeRule.setContent {
            MyFinHubTheme {
                ProductionHomeScreen(
                    state = original.copy(attentionSourceIdCounts = sourceCounts),
                    onAction = {},
                    onOpenAttention = { opened++ },
                    onOpenQuickEntry = {},
                    amountsVisibleOverride = false,
                )
            }
        }
        composeRule.onNodeWithTag("home_list")
            .performScrollToNode(hasTestTag("home_attention_row_0"))
        composeRule.onNodeWithTag("home_attention_row_0").assertIsNotEnabled()
        composeRule.onNodeWithText(
            "Μη έγκυρη ή διπλή ταυτότητα υποχρέωσης · δεν ανοίγει.",
        ).assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(opened == 0) }
    }

    @Test
    fun canonicalHiddenAccountCollisionDisablesPrimaryHomeActions() {
        val state = syntheticHomeUiState().copy(
            accountSourceIdCounts = mapOf(
                "cash" to 1,
                "piraeus-payroll" to 2, // Includes a hidden credit-kind source row.
                "piraeus-savings" to 1,
                "revolut-main" to 1,
            ),
        )
        composeRule.setContent {
            MyFinHubTheme {
                ProductionHomeScreen(
                    state = state,
                    onAction = {},
                    onOpenAttention = {},
                    onOpenQuickEntry = {},
                    onOpenSettings = {},
                    amountsVisibleOverride = true,
                )
            }
        }
        composeRule.onNodeWithTag("home_list")
            .performScrollToNode(hasTestTag("home_account_quick_entry_piraeus-payroll"))
        composeRule.onNodeWithTag("home_account_quick_entry_piraeus-payroll")
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("home_primary_account_identity_warning_PAYROLL")
            .assertIsDisplayed()
    }

    @Test
    fun homePrimaryAccounts_keepWebChartsAndSavingsTargetWhileAmountsAreHidden() {
        composeRule.setContent {
            MyFinHubTheme {
                ProductionHomeScreen(
                    state = syntheticHomeUiState(),
                    onAction = {},
                    onOpenAttention = {},
                    onOpenSettings = {},
                    onOpenQuickEntry = {},
                    amountsVisibleOverride = false,
                )
            }
        }
        // All three primary roles must retain their real Web-equivalent trends,
        // even when numerical balances and the 30-day delta are masked.
        listOf("cash", "piraeus-payroll", "piraeus-savings").forEach { id ->
            composeRule.onNodeWithTag("home_list")
                .performScrollToNode(hasTestTag("home_account_history_$id"))
            composeRule.onNodeWithTag("home_account_history_$id").assertIsDisplayed()
            composeRule.onNodeWithTag("home_list")
                .performScrollToNode(hasTestTag("home_account_delta_$id"))
            composeRule.onNodeWithTag("home_account_delta_$id").assertIsDisplayed()
            composeRule.onNodeWithTag("home_list")
                .performScrollToNode(hasTestTag("home_account_quick_entry_$id"))
            composeRule.onNodeWithTag("home_account_quick_entry_$id").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("home_list")
            .performScrollToNode(hasTestTag("home_savings_legend"))
        composeRule.onNodeWithTag("home_savings_legend").assertIsDisplayed()
        composeRule.onNodeWithText("Σύγκριση προηγ. μήνα").assertIsDisplayed()
        composeRule.onNodeWithText("Στόχος").assertIsDisplayed()
        composeRule.onNodeWithText("Η εξέλιξη υπολοίπου είναι κρυφή").assertDoesNotExist()
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactHome_disclosesEveryObligationAndKeepsAccountsReachable() {
        val original = syntheticHomeUiState()
        val state = original.copy(attentionItems = List(8) { index ->
            original.attentionItems.first().copy(id = "attention-$index", title = "Εκκρεμότητα $index")
        })
        var opened: String? = null

        composeRule.setContent {
            MyFinHubTheme {
                ProductionHomeScreen(
                    state = state,
                    onAction = {},
                    onOpenAttention = { opened = it },
                    onOpenSettings = {},
                    onOpenQuickEntry = {},
                    amountsVisibleOverride = true,
                )
            }
        }

        composeRule.onNodeWithText("Διαθέσιμα τώρα").assertIsDisplayed()
        composeRule.onNodeWithTag("home_global_quick_entry").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Ρυθμίσεις").assertIsDisplayed()
        val list = composeRule.onNodeWithTag("home_list")
        list.performScrollToNode(hasTestTag("home_attention_show_more"))
        composeRule.onNodeWithTag("home_attention_row_0").assertExists()
        composeRule.onNodeWithText("Χρειάζεται προσοχή · 8").assertExists()
        composeRule.onNodeWithText("Όλες οι εκκρεμότητες · 7 ακόμη").assertIsDisplayed()
        composeRule.onNodeWithTag("home_attention_row_1").assertDoesNotExist()
        composeRule.onNodeWithTag("home_attention_show_more").performClick()
        list.performScrollToNode(hasTestTag("home_attention_row_7"))
        composeRule.onNodeWithTag("home_attention_row_7").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertTrue(opened == "attention-7") }
        list.performScrollToNode(hasTestTag("home_attention_collapse"))
        composeRule.onNodeWithTag("home_attention_collapse").performClick()
        composeRule.onNodeWithTag("home_attention_row_1").assertDoesNotExist()
        list.performScrollToNode(hasText("Λοιποί λογαριασμοί"))
        composeRule.onNodeWithText("Λοιποί λογαριασμοί").assertIsDisplayed()
        composeRule.onNodeWithText("Όλοι οι λογαριασμοί").assertDoesNotExist()
    }

    @Test
    fun companionHome_opensAndroidSettingsShortcut() {
        val settingsOpened = AtomicBoolean(false)
        composeRule.setContent {
            MyFinHubTheme {
                ProductionHomeScreen(
                    state = syntheticHomeUiState(),
                    onAction = {},
                    onOpenAttention = {},
                    onOpenQuickEntry = {},
                    onOpenSettings = { settingsOpened.set(true) },
                    amountsVisibleOverride = false,
                )
            }
        }

        composeRule.onNodeWithContentDescription("Ρυθμίσεις").assertIsDisplayed()
        composeRule.onNodeWithTag("home_settings").performClick()
        assertTrue(settingsOpened.get())
    }

    @Test
    fun walletUsesCanonicalAvailableScopeAndOpensAccount() {
        val openedAccount = AtomicBoolean(false)
        val state = syntheticMoneyUiState().copy(
            accounts = syntheticMoneyAccounts() + MoneyAccount(
                id = "reserve",
                name = "Αποθεματικό",
                balance = 500.0,
                kind = "Τράπεζα",
                canonicalKind = "bank",
                excludeFromAvailable = true,
            ),
        )

        composeRule.setContent {
            MyFinHubTheme {
                CanonicalWalletScreen(
                    state = state,
                    onOpenAccount = { openedAccount.set(true) },
                    onOpenNetPosition = {},
                    onOpenCard = {},
                    onAddCard = {},
                    onOpenLoans = {},
                    onOpenLending = {},
                    amountsVisibleOverride = true,
                )
            }
        }

        composeRule.onNodeWithText("Διαθέσιμα καθημερινά").assertIsDisplayed()
        composeRule.onNodeWithText("Καθημερινά").assertIsDisplayed()
        composeRule.onNodeWithText("Κύριος λογαριασμός").assertIsDisplayed().performClick()
        assertTrue(openedAccount.get())
    }

    @Test
    fun allAccountsRequestReturnsAnExistingWalletToAccountsSection() {
        val accountsRequest = mutableStateOf(0)
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalWalletScreen(
                    state = syntheticMoneyUiState(),
                    accountsRequest = accountsRequest.value,
                    onOpenAccount = {},
                    onOpenNetPosition = {},
                    onOpenCard = {},
                    onAddCard = {},
                    onOpenLoans = {},
                    onOpenLending = {},
                    amountsVisibleOverride = true,
                )
            }
        }

        composeRule.onNodeWithText("Κάρτες").performClick()
        composeRule.onNodeWithText("Νέα κάρτα").assertIsDisplayed()
        composeRule.runOnIdle { accountsRequest.value += 1 }
        composeRule.onNodeWithText("Διαθέσιμα καθημερινά").assertIsDisplayed()
    }

    @Test
    fun netPositionShowsCanonicalAsOfDate() {
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalNetPositionScreen(
                    state = syntheticMoneyUiState().copy(asOfDate = "2026-09-13"),
                    onBack = {},
                    amountsVisibleOverride = true,
                )
            }
        }

        composeRule.onNodeWithText("Εικόνα έως", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Περιουσιακά στοιχεία").assertIsDisplayed()
        composeRule.onNodeWithText("Υποχρεώσεις").assertIsDisplayed()
    }

    @Test
    fun accountLedgerShowsAccountRelativeTransferSigns() {
        val sourceAccount = MoneyAccount("source", "Κύριος", 500.0, "Τράπεζα", canonicalKind = "bank")
        val transfer = ActivityItem(
            id = "transfer",
            dateLabel = "Σήμερα",
            kind = ActivityKind.TRANSFER,
            title = "Μεταφορά",
            subtitle = "Προς αποταμίευση",
            amount = 20.0,
            accountLabel = "Κύριος → Αποταμίευση",
            category = null,
            rawDate = "2026-09-13",
            fromAccountId = "source",
            toAccountId = "saving",
        )

        composeRule.setContent {
            MyFinHubTheme {
                CanonicalAccountDetailScreen(
                    account = sourceAccount,
                    activityItems = accountActivityItems("source", listOf(transfer)),
                    onBack = {},
                    onOpenActivity = {},
                    referenceDate = LocalDate.of(2026, 9, 13),
                    amountsVisibleOverride = true,
                )
            }
        }

        composeRule.onNodeWithText("-20,00", substring = true).assertIsDisplayed()
    }

    @Test
    fun accountLedgerHidesAllAmountsWhenPrivacyIsEnabled() {
        val account = MoneyAccount("source", "Κύριος", 500.0, "Τράπεζα", canonicalKind = "bank")
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalAccountDetailScreen(
                    account = account,
                    activityItems = emptyList(),
                    onBack = {},
                    onOpenActivity = {},
                    referenceDate = LocalDate.of(2026, 9, 13),
                    amountsVisibleOverride = false,
                )
            }
        }
        assertTrue(composeRule.onAllNodesWithText("•••• €").fetchSemanticsNodes().isNotEmpty())
    }
}

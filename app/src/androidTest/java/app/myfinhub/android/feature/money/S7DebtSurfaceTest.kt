package app.myfinhub.android.feature.money

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalLendingArchiveReview
import app.myfinhub.android.core.data.SetCanonicalLendingArchive
import app.myfinhub.android.app.projectCanonicalProduct
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class S7DebtSurfaceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aggregateOnlyDebt_remainsVisibleWithoutInventingEmptyDetail() {
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalWalletScreen(
                    state = MoneyUiState(
                        loanOutstanding = 4_240.0,
                        lendingReceivable = 310.0,
                        aggregateCreditOutstanding = 875.0,
                    ),
                    initiallyShowDebts = true,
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
        composeRule.onNodeWithText("Πιστωτικό χρέος").assertIsDisplayed()
        composeRule.onNodeWithText("Δάνεια").assertIsDisplayed()
        composeRule.onNodeWithText("Απαιτήσεις").assertIsDisplayed()
        composeRule.onNodeWithText("Συνολικό υπόλοιπο · χωρίς αναλυτικές εγγραφές").assertIsDisplayed()
    }

    @Test
    fun availableLendingItem_recordsRepaymentThroughExplicitAction() {
        var recorded: LendingItem? = null
        val item = LendingItem("lend-1", "Νίκος", 80.0, "20 Σεπ", "Καφές")
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalLendingScreen(
                    state = MoneyUiState(lendingReceivable = 80.0, lendingItems = listOf(item)),
                    onBack = {},
                    onRecordRepayment = { recorded = it },
                )
            }
        }
        composeRule.onNodeWithTag("lending_select_person").performScrollTo().performClick()
        composeRule.onNodeWithTag("lending_record_repayment").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals("lend-1", recorded?.id) }
    }

    @Test
    fun settledHistoryDoesNotShowMissingDetailsOrOfferNewRepayment() {
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalLendingScreen(
                    state = MoneyUiState(
                        lendingReceivable = 0.0,
                        lendingHistory = listOf(
                            LendingHistoryItem("settled", "Νίκος", "2026-10-11",
                                "repaid", 40.0, "Ιστορικό επιστροφής", 0.0),
                        ),
                    ),
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("Ιστορικό δανεικών").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ιστορικό επιστροφής").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Καταχώριση επιστροφής").assertDoesNotExist()
        composeRule.onNodeWithText("Δεν υπάρχουν αναλυτικά στοιχεία απαιτήσεων").assertDoesNotExist()
    }

    @Test
    fun lendingHistoryRendersDistinctLegacyRowsAndKeepsRepaymentActionOnPerson() {
        val current = LendingItem("person-anna", "Άννα", 65.0, "")
        val history = listOf(
            LendingHistoryItem("historical-shared", "Άννα", "2026-10-11",
                "repaid", 25.0, "Επιστροφή λογαριασμού", 65.0),
            LendingHistoryItem("historical-shared", "Άννα", "2026-10-09",
                "forgiven", 10.0, "Ιστορική διαγραφή", 90.0),
        )
        var selected: LendingItem? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalLendingScreen(
                    state = MoneyUiState(
                        lendingReceivable = 65.0,
                        lendingItems = listOf(current),
                        lendingHistory = history,
                    ),
                    onBack = {},
                    onRecordRepayment = { selected = it },
                )
            }
        }
        composeRule.onNodeWithTag("lending_select_person").performScrollTo().performClick()
        composeRule.onNodeWithTag("lending_record_repayment").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals("person-anna", selected?.id) }
        composeRule.onNodeWithText("Ιστορικό δανεικών").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Επιστροφή λογαριασμού").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ιστορική διαγραφή").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun archivedPeopleRemainAccessibleWithHistoryAndRepaymentWithoutChangingAggregate() {
        val active = LendingItem("active", "Άννα", 30.0, "")
        val archived = LendingItem("archive", "Νίκος", 80.0, "")
        var recorded: LendingItem? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalLendingScreen(
                    state = MoneyUiState(
                        lendingReceivable = 110.0,
                        lendingItems = listOf(active, archived),
                        archivedLendingPeople = setOf("Νίκος"),
                        lendingHistory = listOf(
                            LendingHistoryItem("a", "Άννα", "2026-10-11", "lent", 30.0,
                                "Ενεργή κίνηση", 30.0),
                            LendingHistoryItem("b", "Νίκος", "2026-10-09", "lent", 80.0,
                                "Αρχειοθετημένη κίνηση", 80.0),
                        ),
                    ),
                    onBack = {},
                    onRecordRepayment = { recorded = it },
                )
            }
        }
        composeRule.onNodeWithTag("lending_totals").assertIsDisplayed()
        composeRule.onNodeWithText("Το σύνολο περιλαμβάνει και τις αρχειοθετημένες απαιτήσεις.")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasText("Άννα"))
        composeRule.onNodeWithText("Άννα").assertIsDisplayed()
        composeRule.onNodeWithText("Νίκος").assertDoesNotExist()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag("lending_archive_toggle"))
        composeRule.onNodeWithTag("lending_archive_toggle").performClick()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasText("Αρχείο προσώπων"))
        composeRule.onNodeWithText("Αρχείο προσώπων").assertIsDisplayed()
        composeRule.onNodeWithText("Άννα").assertDoesNotExist()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasText("Νίκος"))
        composeRule.onNodeWithText("Νίκος").assertIsDisplayed()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag("lending_select_person"))
        composeRule.onNodeWithTag("lending_select_person").performClick()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag("lending_record_repayment"))
        composeRule.onNodeWithTag("lending_record_repayment").performClick()
        composeRule.runOnIdle { assertEquals("archive", recorded?.id) }
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasText("Αρχειοθετημένη κίνηση"))
        composeRule.onNodeWithText("Αρχειοθετημένη κίνηση").assertIsDisplayed()
        composeRule.onNodeWithText("Ενεργή κίνηση").assertDoesNotExist()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag("lending_archive_toggle"))
        composeRule.onNodeWithTag("lending_archive_toggle").performClick()
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasText("Άννα"))
        composeRule.onNodeWithText("Άννα").assertIsDisplayed()
        composeRule.onNodeWithTag("lending_record_repayment").assertDoesNotExist()
    }


    @Test
    fun synchronizedArchiveChangeClearsSelectedPersonAndKeepsExplicitEntryAvailableInArchive() {
        val person = LendingItem("active", "Νίκος", 80.0, "")
        val state = mutableStateOf(MoneyUiState(
            lendingReceivable = 80.0, lendingItems = listOf(person),
        ))
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalLendingScreen(state = state.value, onBack = {})
            }
        }
        composeRule.onNodeWithTag("lending_archive_list")
            .performScrollToNode(hasTestTag("lending_select_person"))
        composeRule.onNodeWithTag("lending_select_person").performClick()
        composeRule.onNodeWithTag("lending_archive_list")
            .performScrollToNode(hasTestTag("lending_record_repayment"))
        composeRule.onNodeWithTag("lending_record_repayment").assertIsDisplayed()
        composeRule.runOnIdle {
            state.value = state.value.copy(archivedLendingPeople = setOf("Νίκος"))
        }
        composeRule.onNodeWithTag("lending_record_repayment").assertDoesNotExist()
        composeRule.onNodeWithTag("lending_archive_list")
            .performScrollToNode(hasTestTag("lending_archive_toggle"))
        composeRule.onNodeWithTag("lending_archive_toggle").performClick()
        composeRule.onNodeWithTag("lending_archive_list")
            .performScrollToNode(hasTestTag("lending_select_person"))
        // Selection must not resurrect when the user explicitly opens the archive.
        composeRule.onNodeWithTag("lending_record_repayment").assertDoesNotExist()
        composeRule.onNodeWithTag("lending_select_person").performClick()
        composeRule.onNodeWithTag("lending_archive_list")
            .performScrollToNode(hasTestTag("lending_record_repayment"))
        composeRule.onNodeWithTag("lending_record_repayment").assertIsDisplayed()
    }

    @Test
    fun archiveAndRestoreRequireExplicitConfirmationAndPreserveRepayment() {
        val initial = CanonicalFinanceDocument(Json.parseToJsonElement(
            """{"seed":{"lending":[{"person":"Νίκος","outstanding":80,"entries":[]}]},"state":{"events":[]}}"""
        ).jsonObject)
        val document = mutableStateOf(initial)
        val blocked = mutableStateOf(false)
        val date = LocalDate.parse("2026-12-13")
        val actions = mutableListOf<CanonicalLendingArchiveReview>()
        var repaid: LendingItem? = null
        composeRule.setContent {
            MyFinHubTheme {
                val money = projectCanonicalProduct(document.value, date).moneyState
                CanonicalLendingScreen(
                    state = money, onBack = {}, lendingDocument = document.value,
                    mutationBlocked = blocked.value, onRecordRepayment = { repaid = it },
                    onSetArchive = {
                        actions.add(it)
                        document.value = SetCanonicalLendingArchive(it, "2026-12-13T10:00:00Z").apply(document.value)
                    },
                )
            }
        }
        fun tap(tag: String) {
            composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag(tag))
            composeRule.onNodeWithTag(tag).performClick()
        }
        tap("lending_select_person")
        tap("lending_archive_open")
        tap("lending_archive_cancel")
        composeRule.runOnIdle { assertEquals(0, actions.size) }
        tap("lending_archive_open")
        composeRule.runOnIdle { blocked.value = true }
        composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag("lending_archive_confirm"))
        composeRule.onNodeWithTag("lending_archive_confirm").assertIsNotEnabled()
        composeRule.runOnIdle { blocked.value = false }
        tap("lending_archive_confirm")
        composeRule.runOnIdle { assertEquals(true, actions.single().archived) }
        tap("lending_archive_toggle")
        tap("lending_select_person")
        tap("lending_record_repayment")
        composeRule.runOnIdle { assertEquals(80.0, repaid?.amount ?: -1.0, 0.001) }
        tap("lending_archive_open")
        tap("lending_archive_confirm")
        composeRule.runOnIdle {
            assertEquals(listOf(true, false), actions.map { it.archived })
            assertEquals(80.0, projectCanonicalProduct(document.value, date).moneyState.lendingReceivable, 0.001)
        }
    }

    @Test
    fun zeroBalanceSeedPersonRemainsSelectableAfterArchiveAndRestoreWithoutRepayment() {
        val document = mutableStateOf(CanonicalFinanceDocument(Json.parseToJsonElement(
            """{"seed":{"lending":[{"person":"Μάρκος","outstanding":0,"entries":[]}]},"state":{"events":[]}}"""
        ).jsonObject))
        val date = LocalDate.parse("2026-12-14")
        var newLendingPerson: String? = null
        val actions = mutableListOf<Boolean>()
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalLendingScreen(
                    state = projectCanonicalProduct(document.value, date).moneyState,
                    onBack = {}, lendingDocument = document.value,
                    onRecordLending = { newLendingPerson = it },
                    onSetArchive = {
                        actions.add(it.archived)
                        document.value = SetCanonicalLendingArchive(it, "2026-12-14T10:00:00Z").apply(document.value)
                    },
                )
            }
        }
        fun tap(tag: String) {
            composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasTestTag(tag))
            composeRule.onNodeWithTag(tag).performClick()
        }
        fun assertPersonWithoutRepayment() {
            composeRule.onNodeWithTag("lending_archive_list").performScrollToNode(hasText("Μάρκος"))
            composeRule.onNodeWithText("Μάρκος").assertIsDisplayed()
            composeRule.onNodeWithText("Χωρίς ενεργή απαίτηση").assertIsDisplayed()
            tap("lending_select_person")
            composeRule.onNodeWithTag("lending_record_repayment").assertDoesNotExist()
        }
        assertPersonWithoutRepayment()
        tap("lending_archive_open")
        tap("lending_archive_confirm")
        tap("lending_archive_toggle")
        assertPersonWithoutRepayment()
        tap("lending_archive_open")
        tap("lending_archive_confirm")
        assertPersonWithoutRepayment()
        tap("lending_record_new")
        composeRule.runOnIdle {
            assertEquals(listOf(true, false), actions)
            assertEquals("Μάρκος", newLendingPerson)
            val money = projectCanonicalProduct(document.value, date).moneyState
            assertEquals(setOf("Μάρκος"), money.knownLendingPeople)
            assertEquals(0.0, money.lendingReceivable, 0.001)
            assertEquals(0, money.lendingItems.size)
            assertEquals(0, money.lendingHistory.size)
            assertEquals(0, money.archivedLendingPeople.size)
        }
    }

}

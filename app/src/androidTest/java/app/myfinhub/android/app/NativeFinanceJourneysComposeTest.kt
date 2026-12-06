package app.myfinhub.android.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import app.myfinhub.android.core.data.CanonicalCreditStatementView
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.money.syntheticMoneyCards
import app.myfinhub.android.feature.money.syntheticMoneyUiState
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.QuickEntryCardOption
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.QuickEntryStatementOption
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.reduceQuickEntry
import app.myfinhub.android.feature.receipt.LocalReceiptImportController
import app.myfinhub.android.feature.receipt.ReceiptImportController
import app.myfinhub.android.feature.receipt.ReceiptPrefill
import app.myfinhub.android.feature.bankalert.BankAlertParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Real top-level navigation + production screens, not stand-alone callback mocks.
 * These read-only fixture journeys never persist or mutate financial records.
 */
class NativeFinanceJourneysComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun incomingReviewedBankAlertRequiresConsentBeforeReplacingActiveDraft() {
        var entry by mutableStateOf(QuickEntryUiState())
        var prefill by mutableStateOf<ReceiptPrefill?>(null)
        var blocked by mutableStateOf(false)
        val reviewed = ReceiptPrefill("13.00", "2026-11-26", "Synthetic bank shop",
            bankAlertKind = BankAlertParser.Kind.PURCHASE, bankSmsInboxId = "synthetic-inbox")
        rule.setContent {
            MyFinHubTheme {
                CompositionLocalProvider(LocalReceiptImportController provides ReceiptImportController(
                    open = {}, prefill = prefill, applyReviewed = { mayApply ->
                        if (prefill == null || !mayApply()) false else { prefill = null; true }
                    }, dismissReviewed = { prefill = null },
                )) {
                    MyFinHubAppContent(
                        homeState = syntheticHomeUiState(), onHomeAction = {},
                        quickEntryState = entry, quickEntryMutationBlocked = blocked,
                        onQuickEntryAction = { entry = reduceQuickEntry(entry, it) },
                    )
                }
            }
        }
        rule.onNodeWithTag("home_list").performScrollToNode(hasTestTag("home_global_quick_entry"))
        rule.onNodeWithTag("home_global_quick_entry").performClick()
        rule.runOnIdle {
            entry = reduceQuickEntry(entry, QuickEntryAction.AmountChanged("7.20"))
            entry = reduceQuickEntry(entry, QuickEntryAction.NoteChanged("Original draft"))
            prefill = reviewed
        }
        rule.onNodeWithText("Αντικατάσταση καταχώρισης;").assertIsDisplayed()
        rule.onNodeWithText("Διατήρηση καταχώρισης").performClick()
        rule.runOnIdle {
            assertEquals("7.20", entry.amountText)
            assertEquals("Original draft", entry.note)
            assertNull(prefill)
            assertNull(entry.bankSmsInboxId)
            prefill = reviewed
            blocked = true
        }
        rule.onNodeWithText("Αντικατάσταση καταχώρισης;").assertIsDisplayed()
        rule.onNodeWithText("Αντικατάσταση").assertIsNotEnabled()
        rule.runOnIdle { assertEquals("7.20", entry.amountText); blocked = false }
        rule.onNodeWithText("Αντικατάσταση").performClick()
        rule.onNodeWithTag("quick_entry_bank_fixed_kind").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Περισσότεροι τύποι").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals("13.00", entry.amountText)
            assertEquals("synthetic-inbox", entry.bankSmsInboxId)
            assertNull(prefill)
            assertFalse(entry.persisted)
            entry = reduceQuickEntry(entry, QuickEntryAction.Reset)
            prefill = reviewed.copy(merchant = "Clean review")
        }
        rule.waitForIdle()
        rule.onNodeWithText("Αντικατάσταση καταχώρισης;").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals("Clean review", entry.note)
            assertEquals("synthetic-inbox", entry.bankSmsInboxId)
            assertNull(prefill)
            assertFalse(entry.persisted)
        }
    }

    @Test fun homeScheduledAlertCannotChangeTargetOrDismissAfterSourceCollision() {
        val original = syntheticHomeUiState()
        val alert = original.attentionItems.first()
        var home by mutableStateOf(original)
        var dismissCalls = 0
        rule.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = home,
                    onHomeAction = { dismissCalls++ },
                )
            }
        }
        rule.onNodeWithTag("home_list")
            .performScrollToNode(hasTestTag("home_attention_row_0"))
        rule.onNodeWithTag("home_attention_row_0").performClick()
        rule.onNodeWithText("Απόκρυψη για τώρα").assertIsDisplayed()

        // A new source with the same ID invalidates an already-open detail
        // even when the colliding source is not among Home's first two alerts.
        rule.runOnIdle {
            home = home.copy(
                attentionSourceIdCounts = mapOf(alert.id to 2),
            )
        }
        rule.onNodeWithText("Αυτό το στοιχείο δεν είναι πλέον διαθέσιμο.")
            .assertIsDisplayed()
        rule.onNodeWithText("Απόκρυψη για τώρα").assertDoesNotExist()
        rule.onNodeWithText("Άνοιγμα πλάνου").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, dismissCalls) }
    }

    @Test fun companionCreditPaymentOpensSafeQuickEntryWithoutInventingStatementOrAmount() {
        val credit = syntheticMoneyCards().last().copy(canonicalKind = "credit")
        val statement = CanonicalCreditStatementView(
            id = "statement-real", cardId = credit.id,
            openDate = "2026-09-01", closeDate = "2026-09-30",
            dueDate = "2026-10-25", boundaryRule = "include-closing-day",
            purchaseIds = emptyList(), paymentIds = emptyList(),
            purchaseTotal = 80.0, paymentTotal = 0.0,
            remaining = 80.0, status = "due",
        )
        val wallet = syntheticMoneyUiState().copy(
            cards = listOf(credit),
            creditStatementsByCard = mapOf(credit.id to listOf(statement)),
            creditStatementSourceIdCounts = mapOf(statement.id to 1),
        )
        var entry by mutableStateOf(
            QuickEntryUiState(
                creditCards = listOf(QuickEntryCardOption(credit.id, "Πιστωτική • 1881")),
                creditStatements = listOf(QuickEntryStatementOption(
                    statement.id, credit.id, "25/10 · 80,00 €", 80.0)),
            ),
        )
        rule.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = wallet,
                    quickEntryState = entry,
                    onQuickEntryAction = { entry = reduceQuickEntry(entry, it) },
                )
            }
        }

        rule.onNodeWithTag("primary_navigation_MONEY", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("wallet_list")
            .performScrollToNode(hasTestTag("card_companion_payment"))
        rule.onNodeWithTag("card_companion_payment").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(QuickEntryKind.CARD_PAYMENT, entry.kind)
            assertEquals(credit.id, entry.cardId)
            // The compact Android action is card-level, not a particular Web statement.
            // Never silently prefill an arbitrary historical statement or amount.
            assertEquals("", entry.statementId)
            assertEquals("", entry.amountText)
        }
        rule.onNodeWithText("Πιστωτική κάρτα").assertExists()
    }

    @Test fun alreadyOpenedActivityDetailCannotMutateAfterSourceIdentityIsInvalidated() {
        val original = ActivityItem(
            id = "event-current", dateLabel = "30 Οκτ",
            kind = ActivityKind.EXPENSE, title = "Ελεγχόμενη κίνηση",
            subtitle = "", amount = -12.0, accountLabel = "Μετρητά",
            category = "Τρόφιμα", rawDate = "2026-10-30",
        )
        var ledger by mutableStateOf(ActivityUiState(items = listOf(original)))
        var dispatchedMutation = false
        rule.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    activityState = ledger,
                    onActivityAction = { dispatchedMutation = true },
                )
            }
        }

        rule.onNodeWithTag("primary_navigation_ACTIVITY", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Ελεγχόμενη κίνηση").performClick()
        rule.onNodeWithText("Λεπτομέρειες κίνησης").assertIsDisplayed()

        // A finance refresh replaces the canonical event with a padded imported ID.
        // Do not retain the prior details or permit edit/delete on a stale route.
        rule.runOnIdle {
            ledger = ledger.copy(items = listOf(original.copy(id = " event-current ")))
        }
        rule.onNodeWithText("Η κίνηση δεν είναι πλέον διαθέσιμη.").assertIsDisplayed()
        rule.onNodeWithText("Επεξεργασία").assertDoesNotExist()
        rule.onNodeWithText("Διαγραφή κίνησης").assertDoesNotExist()
        rule.runOnIdle { assertFalse(dispatchedMutation) }
    }

    @Test fun activityLedgerToEditorAndExplicitDeleteConfirmationUsesCurrentSourceId() {
        val row = ActivityItem(
            id = "event-journey", dateLabel = "30 Οκτ",
            kind = ActivityKind.EXPENSE, title = "Σούπερ μάρκετ",
            subtitle = "Αγορές", amount = -35.0,
            accountLabel = "Μετρητά", category = "Τρόφιμα",
            rawDate = "2026-10-30",
        )
        var action: ActivityAction? = null
        rule.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    activityState = ActivityUiState(items = listOf(row)),
                    onActivityAction = { action = it },
                )
            }
        }
        rule.onNodeWithTag("primary_navigation_ACTIVITY", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Σούπερ μάρκετ").performClick()
        rule.onNodeWithText("Λεπτομέρειες κίνησης").assertIsDisplayed()
        rule.onNodeWithText("Επεξεργασία").performClick()
        rule.onNodeWithText("Επεξεργασία κίνησης").assertIsDisplayed()
        rule.onNodeWithContentDescription("Πίσω").performClick()
        rule.onNodeWithText("Λεπτομέρειες κίνησης").assertIsDisplayed()

        rule.onNodeWithText("Διαγραφή κίνησης").performClick()
        rule.onNodeWithText("Διαγραφή κίνησης;").assertIsDisplayed()
        rule.runOnIdle { assertNull(action) }
        rule.onNodeWithText("Ακύρωση").performClick()
        rule.runOnIdle { assertNull(action) }
        rule.onNodeWithText("Διαγραφή κίνησης").performClick()
        rule.onNodeWithText("Διαγραφή").performClick()
        rule.runOnIdle { assertEquals(ActivityAction.Delete(row.id), action) }
    }
}

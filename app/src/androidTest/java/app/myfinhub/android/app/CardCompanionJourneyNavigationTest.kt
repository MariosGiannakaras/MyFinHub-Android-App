package app.myfinhub.android.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.money.CanonicalCardSecureDetailsScreen
import app.myfinhub.android.feature.money.CardSecretUiState
import app.myfinhub.android.feature.money.MoneyCard
import app.myfinhub.android.feature.money.MoneyUiState
import app.myfinhub.android.feature.money.VaultState
import app.myfinhub.android.feature.money.syntheticMoneyCards
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.QuickEntryAccountOption
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.reduceQuickEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** Actual native navigation: selected card -> detail -> purchase draft -> guarded Back -> Cards. */
class CardCompanionJourneyNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cardsPrimaryActionOpensPurchaseForTheSelectedCreditCard() {
        val debit = syntheticMoneyCards().first().copy(canonicalKind = "debit")
        val credit = syntheticMoneyCards().last().copy(canonicalKind = "credit")
        var draft by mutableStateOf(QuickEntryUiState())
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = MoneyUiState(cards = listOf(debit, credit)),
                    quickEntryState = draft,
                    onQuickEntryAction = { draft = reduceQuickEntry(draft, it) },
                )
            }
        }

        compose.onNodeWithText("Κάρτες").performClick()
        compose.onNodeWithTag("credit_card_dot_${credit.id}").performClick()
        compose.onNodeWithTag("wallet_list").performScrollToNode(hasTestTag("card_companion_context_title"))
        compose.onNodeWithTag("card_companion_context_title")
            .assertIsDisplayed()
            .assertTextEquals(credit.nickname)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Επιλεγμένη κάρτα").assertDoesNotExist()
        compose.onNodeWithTag("wallet_list").performScrollToNode(hasTestTag("cards_generic_transaction"))
        compose.onNodeWithTag("cards_generic_transaction").assertIsDisplayed()
        compose.onNodeWithTag("wallet_list").performScrollToNode(hasTestTag("cards_primary_action"))
        compose.onNodeWithTag("cards_primary_action").assertIsDisplayed()
        compose.onNodeWithText("Αγορά με πιστωτική").performClick()
        compose.onNodeWithText("Νέα κίνηση").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(QuickEntryKind.CARD_PURCHASE, draft.kind)
            assertEquals(credit.id, draft.cardId)
        }
    }

    @Test fun debitExpenseRequiresChoosingAnAccountDespiteAStaleSelection() {
        val debit = syntheticMoneyCards().first().copy(canonicalKind = "debit", bankId = "shared-bank")
        var draft by mutableStateOf(QuickEntryUiState(
            accounts = listOf(
                QuickEntryAccountOption("old-account", "Παλιός λογαριασμός", "bank"),
                QuickEntryAccountOption("new-account", "Άλλος λογαριασμός", "bank"),
            ),
            accountId = "old-account",
            defaultExpenseAccountId = "old-account",
        ))
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = MoneyUiState(cards = listOf(debit)),
                    quickEntryState = draft,
                    onQuickEntryAction = { draft = reduceQuickEntry(draft, it) },
                )
            }
        }

        compose.onNodeWithText("Κάρτες").performClick()
        compose.onNodeWithTag("wallet_list").performScrollToNode(hasTestTag("card_companion_context_title"))
        compose.onNodeWithTag("card_companion_context_title")
            .assertIsDisplayed().assertTextEquals(debit.nickname)
        compose.onNodeWithTag("wallet_list").performScrollToNode(hasTestTag("cards_primary_action"))
        compose.onNodeWithText("Έξοδο με χρεωστική").assertIsDisplayed().performClick()
        compose.onNodeWithText("Νέα κίνηση").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(QuickEntryKind.EXPENSE, draft.kind)
            assertEquals("", draft.accountId)
        }
        compose.onNodeWithContentDescription("Από λογαριασμό: Επιλογή. Αλλαγή επιλογής")
            .performScrollTo().performClick()
        compose.onNodeWithText("Άλλος λογαριασμός").performClick()
        compose.runOnIdle { assertEquals("new-account", draft.accountId) }
    }

    @Test fun archivedCollisionExposesOnlyGenericEntryAndProtectsAnInFlightDraft() {
        val credit = syntheticMoneyCards().last().copy(canonicalKind = "credit")
        var inFlight by mutableStateOf(true)
        var draft by mutableStateOf(QuickEntryUiState())
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = MoneyUiState(
                        cards = listOf(credit),
                        archivedCards = listOf(credit.copy(archivedAt = "2026-11-24")),
                    ),
                    quickEntryState = draft,
                    quickEntryMutationInFlight = inFlight,
                    onQuickEntryAction = { draft = reduceQuickEntry(draft, it) },
                )
            }
        }

        compose.onNodeWithText("Κάρτες").performClick()
        compose.onNodeWithTag("wallet_list").performScrollToNode(hasTestTag("cards_primary_action"))
        compose.onNodeWithText("Αγορά με πιστωτική").assertDoesNotExist()
        compose.onNodeWithTag("card_companion_payment").assertDoesNotExist()
        compose.onNodeWithText("Γενική καταχώριση κίνησης").assertIsNotEnabled()
        compose.runOnIdle { inFlight = false }
        compose.onNodeWithText("Γενική καταχώριση κίνησης").performClick()
        compose.onNodeWithText("Νέα κίνηση").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(QuickEntryKind.EXPENSE, draft.kind)
            assertEquals(false, draft.debitExpenseRequiresAccountChoice)
        }
    }

    @Test fun anOpenCardDetailFailsClosedIfTheCatalogIntroducesADuplicateId() {
        val card = MoneyCard(
            id = "credit", nickname = "Πιστωτική ταξιδιών", last4 = "1881",
            kind = "Πιστωτική", currentBalance = 120.0, limit = 1000.0,
            vaultState = VaultState.LOCKED, canonicalKind = "credit",
        )
        var cards by mutableStateOf(listOf(card))
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = MoneyUiState(cards = cards),
                )
            }
        }
        compose.onNodeWithText("Κάρτες").performClick()
        compose.onNodeWithTag("credit_card_credit").performClick()
        compose.onNodeWithText("Τρέχουσα οφειλή").assertIsDisplayed()
        // Remote data refresh introduces a second source row under the same ID.
        compose.runOnIdle { cards = listOf(card, card.copy(nickname = "Άλλη κάρτα")) }
        compose.onNodeWithText("Η κάρτα δεν είναι πλέον διαθέσιμη.").assertIsDisplayed()
        compose.onNodeWithTag("card_secure_details").assertDoesNotExist()
        compose.onNodeWithTag("card_detail_payment_action").assertDoesNotExist()
        compose.onNodeWithText("Επιστροφή στις κάρτες").performClick()
        compose.onNodeWithTag("credit_card_ambiguous_roster").assertIsDisplayed()
    }

    @Test fun cardDetailOpensUnifiedEditorAndDispatchesOneSelectedCardUpdate() {
        val credit = syntheticMoneyCards().last().copy(id = "credit", canonicalKind = "credit")
        var savedId: String? = null
        var sent: List<String?>? = null
        var writes = 0
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = MoneyUiState(cards = listOf(credit)),
                    cardSecretState = CardSecretUiState.Revealed("credit", "4242424242421881", "06/31", "731"),
                    onSaveEditedCardSecrets = { id, pan, expiry, cvv ->
                        writes++
                        savedId = id
                        sent = listOf(pan?.concatToString(), expiry?.concatToString(), cvv?.concatToString())
                        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                    },
                )
            }
        }
        compose.onNodeWithText("Κάρτες").performClick()
        compose.onNodeWithTag("credit_card_credit").performClick()
        compose.onNodeWithTag("card_secure_details").performScrollTo().performClick()
        compose.onNodeWithTag("card_secure_pan_editor").assertExists()
        compose.onNodeWithTag("card_secure_expiry_editor").assertExists()
        compose.onNodeWithTag("card_secure_cvv_editor").performScrollTo().performTextReplacement("987")
        compose.onNodeWithTag("card_secure_save").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, writes)
            assertEquals("credit", savedId)
            assertEquals(listOf(null, null, "987"), sent)
        }
    }

    @Test fun aMissingCardCannotRenderPreviousRevealedPanOrCallVaultActions() {
        var reveals = 0
        var writes = 0
        val pan = "4242424242421881"
        compose.setContent {
            MyFinHubTheme {
                CanonicalCardSecureDetailsScreen(
                    cardId = "credit",
                    card = null,
                    secretState = CardSecretUiState.Revealed("credit", pan, "06/31", "731"),
                    onReveal = { reveals++ },
                    onSaveEditedSecrets = { _, _, _, _ -> writes++ },
                    onBack = {},
                )
            }
        }
        compose.onNodeWithTag("card_secure_identity_unavailable").assertIsDisplayed()
        compose.onNodeWithText(pan, substring = true).assertDoesNotExist()
        compose.onNodeWithTag("card_secure_pan_editor").assertDoesNotExist()
        compose.onNodeWithTag("card_secure_save").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, reveals)
            assertEquals(0, writes)
        }
    }

    @Test fun selectedCreditCardPurchasePreservesContextAndToolbarBackGuardsDraft() {
        val debit = MoneyCard(
            id = "debit", nickname = "Χρεωστική καθημερινή", last4 = "4242",
            kind = "Χρεωστική", currentBalance = 0.0, limit = null, vaultState = VaultState.LOCKED,
            canonicalKind = "debit",
        )
        val credit = MoneyCard(
            id = "credit", nickname = "Πιστωτική ταξιδιών", last4 = "1881",
            kind = "Πιστωτική", currentBalance = 120.0, limit = 1000.0,
            vaultState = VaultState.LOCKED, canonicalKind = "credit",
        )
        var draft by mutableStateOf(QuickEntryUiState())
        compose.setContent {
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    moneyState = MoneyUiState(cards = listOf(debit, credit)),
                    quickEntryState = draft,
                    onQuickEntryAction = { draft = reduceQuickEntry(draft, it) },
                )
            }
        }

        compose.onNodeWithText("Κάρτες").performClick()
        compose.onNodeWithTag("credit_card_dot_credit").performClick()
        compose.onNodeWithTag("credit_card_credit").performClick()
        compose.onNodeWithText("Πιστωτική ταξιδιών").assertIsDisplayed()
        compose.onNodeWithTag("card_switcher").assertDoesNotExist()
        compose.onNodeWithText("Αλλαγή κάρτας").assertDoesNotExist()

        compose.onNodeWithText("Καταχώριση αγοράς").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(QuickEntryKind.CARD_PURCHASE, draft.kind)
            assertEquals("credit", draft.cardId)
        }
        compose.runOnIdle { assertFalse(draft.dirty) }
        compose.onNodeWithContentDescription("Πίσω").performClick()
        compose.onNodeWithText("Απόρριψη νέας κίνησης;").assertDoesNotExist()
        compose.onNodeWithText("Πιστωτική ταξιδιών").assertIsDisplayed()

        // Actual user input still requires the established discard guard.
        compose.onNodeWithText("Καταχώριση αγοράς").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("12")
        compose.runOnIdle { assertEquals("12", draft.amountText) }
        compose.onNodeWithContentDescription("Πίσω").performClick()
        compose.onNodeWithText("Απόρριψη νέας κίνησης;").assertIsDisplayed()
        compose.onNodeWithText("Παραμονή στην επεξεργασία").performClick()
        compose.runOnIdle { assertEquals("credit", draft.cardId) }
        compose.onNodeWithContentDescription("Πίσω").performClick()
        compose.onNodeWithText("Απόρριψη αλλαγών").performClick()

        compose.onNodeWithText("Πιστωτική ταξιδιών").assertIsDisplayed()
        compose.onNodeWithContentDescription("Πίσω").performClick()
        compose.onNodeWithTag("card_companion_summary").assertExists()
        // The chosen card name appears both on the card graphic and in its summary.
        // Inspect one visible instance without assuming the whole screen has only one.
        compose.onAllNodesWithText("Πιστωτική ταξιδιών")[0].assertIsDisplayed()
    }
}

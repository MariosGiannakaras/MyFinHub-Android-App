package app.myfinhub.android.feature.quickentry

import app.myfinhub.android.core.data.CanonicalReconciliationPreview

import androidx.activity.OnBackPressedDispatcher
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.InterceptPlatformTextInput
import kotlinx.coroutines.awaitCancellation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductionQuickEntryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun oneEditor_exposesTheRequiredFieldsForEveryCanonicalKind() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(
                    state = state,
                    onAction = {},
                    onBack = {},
                )
            }
        }

        QuickEntryKind.entries.forEach { kind ->
            composeRule.runOnIdle { state = validState(kind) }
            composeRule.waitForIdle()

            composeRule.onNodeWithText(kind.description).fetchSemanticsNode()
            when (kind) {
                QuickEntryKind.TRANSFER,
                QuickEntryKind.WITHDRAWAL,
                QuickEntryKind.SAVING -> {
                    composeRule.onNodeWithText("Από λογαριασμό").fetchSemanticsNode()
                    composeRule.onNodeWithText("Προς λογαριασμό").fetchSemanticsNode()
                }
                QuickEntryKind.CARD_PURCHASE -> {
                    composeRule.onNodeWithText("Πιστωτική κάρτα").fetchSemanticsNode()
                }
                QuickEntryKind.CARD_PAYMENT -> {
                    composeRule.onNodeWithText("Από λογαριασμό").fetchSemanticsNode()
                    composeRule.onNodeWithText("Πιστωτική κάρτα").fetchSemanticsNode()
                }
                QuickEntryKind.LENDING,
                QuickEntryKind.REPAYMENT -> composeRule.onNodeWithText("Πρόσωπο").fetchSemanticsNode()
                QuickEntryKind.RECONCILIATION -> {
                    composeRule.onNodeWithText(
                        "Καταχωρίζεται η διαφορά από το υπολογισμένο υπόλοιπο, όχι νέο έσοδο ή έξοδο.",
                    ).fetchSemanticsNode()
                }
                QuickEntryKind.SPLIT -> {
                    composeRule.onNodeWithText("Κατανομή ποσού").fetchSemanticsNode()
                }
                else -> Unit
            }
            val amountLabels = composeRule
                .onAllNodes(hasText(kind.amountHeading))
                .fetchSemanticsNodes()
            assertTrue(
                "${kind.name} should expose its type-specific amount field label",
                amountLabels.isNotEmpty(),
            )
        }
    }

    @Test
    fun mutationInFlight_disablesStickySaveAgainstDuplicateSubmission() {
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(
                    state = validState(QuickEntryKind.EXPENSE),
                    onAction = {},
                    onBack = {},
                    mutationInFlight = true,
                )
            }
        }

        composeRule.onNodeWithText("Καταχώριση…").assertIsNotEnabled()
        composeRule.onNodeWithText("Ποσό εξόδου").assertIsNotEnabled()
        composeRule.onNodeWithText("Περισσότεροι τύποι").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Πίσω").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_date_picker").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_submission_problem").assertDoesNotExist()
    }

    @Test
    fun pendingSubmissionBlocksToolbarAndSystemBackThenAllowsDiscardAfterFailure() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        var saving by mutableStateOf(false)
        var exits = 0
        var resets = 0
        lateinit var dispatcher: OnBackPressedDispatcher
        composeRule.setContent {
            val owner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
            SideEffect { dispatcher = owner.onBackPressedDispatcher }
            MyFinHubTheme {
                QuickEntryBackGuard(
                    state = state,
                    mutationInFlight = saving,
                    onAction = { if (it == QuickEntryAction.Reset) resets++ },
                    onExit = { exits++ },
                ) { requestExit ->
                    ProductionQuickEntryScreen(
                        state = state, onAction = {}, onBack = requestExit,
                        mutationInFlight = saving,
                    )
                }
            }
        }

        // A discard confirmation opened just before submission must disappear.
        composeRule.onNodeWithContentDescription("Πίσω").performClick()
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertExists()
        composeRule.runOnIdle { saving = true }
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Πίσω").assertIsNotEnabled()
        composeRule.runOnIdle { dispatcher.onBackPressed() }
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(0, exits)
            assertEquals(0, resets)
            saving = false
            state = state.copy(validationMessage = "Αποτυχία αποθήκευσης")
        }
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Πίσω").performClick()
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertExists()
        composeRule.onNodeWithText("Απόρριψη αλλαγών").performClick()
        composeRule.runOnIdle {
            assertEquals(1, exits)
            assertEquals(1, resets)
        }
    }

    @Test
    fun durableSaveStillAutomaticallyExitsEvenIfSavingFlagHasNotCleared() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        var exits = 0
        var resets = 0
        composeRule.setContent {
            MyFinHubTheme {
                QuickEntryBackGuard(
                    state = state,
                    mutationInFlight = true,
                    onAction = { if (it == QuickEntryAction.Reset) resets++ },
                    onExit = { exits++ },
                ) { requestExit ->
                    ProductionQuickEntryScreen(
                        state = state, onAction = {}, onBack = requestExit,
                        mutationInFlight = true,
                    )
                }
            }
        }
        composeRule.runOnIdle {
            assertEquals(0, exits)
            state = state.copy(persisted = true, dirty = false)
        }
        composeRule.runOnIdle {
            assertEquals(1, exits)
            assertEquals(0, resets)
        }
    }

    @Test
    fun cardPaymentOptimisticZeroDebtShowsPendingInsteadOfFalseRejection() {
        var state by mutableStateOf(validState(QuickEntryKind.CARD_PAYMENT).copy(
            amountText = "2", cardPaymentDebt = 2.0,
        ))
        var saving by mutableStateOf(false)
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(
                    state = state, onAction = {}, onBack = {}, mutationInFlight = saving,
                )
            }
        }

        composeRule.onNodeWithText("Οφειλή κάρτας:", substring = true).assertExists()
        composeRule.runOnIdle {
            // Exactly the optimistic projection after a 2€ repayment.
            state = state.copy(cardPaymentDebt = 0.0)
            saving = true
        }
        composeRule.onNodeWithText("Καταχώριση…").assertIsNotEnabled()
        composeRule.onNodeWithText("Η πληρωμή καταχωρίζεται…").assertExists()
        composeRule.onNodeWithText(
            "Δεν υπάρχει καταγεγραμμένη οφειλή για την επιλεγμένη ημερομηνία.",
        ).assertDoesNotExist()
        composeRule.runOnIdle { saving = false }
        // Zero debt still blocks a NEW attempt after the pending write ends.
        composeRule.onNodeWithText(
            "Δεν υπάρχει καταγεγραμμένη οφειλή για την επιλεγμένη ημερομηνία.",
        ).assertExists()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun blockingSyncIssueDisablesSaveWithGuidanceButKeepsDraftEditable() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        var blocked by mutableStateOf(true)
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(
                    state = state,
                    onAction = { state = reduceQuickEntry(state, it) },
                    onBack = {},
                    mutationBlocked = blocked,
                )
            }
        }

        composeRule.onNodeWithTag("quick_entry_mutation_blocked").assertExists()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        // Changing draft kind is still allowed. It must not turn Save on while
        // the unresolved issue blocks canonical finance writes.
        composeRule.onNodeWithTag("quick_entry_credit_purchase_shortcut").performClick()
        composeRule.onNodeWithText("Αγορά με κάρτα · Αλλαγή τύπου").assertIsEnabled()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { blocked = false }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
    }

    @Test
    fun lendingRepaymentShowsAsOfDebtAndBlocksOverpaymentBeforeSave() {
        var state by mutableStateOf(
            validState(QuickEntryKind.REPAYMENT).copy(
                person = "Άννα", lendingOutstanding = 10.0,
            ),
        )
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state = state, onAction = {}, onBack = {})
            }
        }

        composeRule.onNodeWithTag("quick_entry_lending_debt").assertExists()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { state = state.copy(amountText = "10,00") }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle { state = state.copy(lendingOutstanding = 0.0) }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun requiredAmountsAndLendingPersonGateSubmissionAndReconciliationRequiresReview() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(amountText = ""))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state = state, onAction = {}, onBack = {})
            }
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_submission_problem").assertExists()
        composeRule.runOnIdle { state = state.copy(amountText = "0") }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { state = state.copy(amountText = "15,00") }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.onNodeWithTag("quick_entry_submission_problem").assertDoesNotExist()
        composeRule.runOnIdle { state = validState(QuickEntryKind.LENDING).copy(person = "") }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { state = validState(QuickEntryKind.RECONCILIATION).copy(actualBalanceText = "") }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle {
            val preview = CanonicalReconciliationPreview(state.accountId, state.dateText, 100000,
                0, differenceCents = -100000)
            state = state.copy(actualBalanceText = "0", reconciliationPreview = preview)
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { state = reduceQuickEntry(state, QuickEntryAction.ConfirmReconciliation(true)) }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle {
            val preview = state.reconciliationPreview!!.copy(verifiedBalanceCents = 100000, differenceCents = 0)
            state = state.copy(actualBalanceText = "1000", reconciliationPreview = preview)
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun creditPurchaseShortcutSelectsCanonicalCardPurchaseInsteadOfSalaryExpense() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(
                    state = state,
                    onAction = { state = reduceQuickEntry(state, it) },
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithTag("quick_entry_credit_purchase_shortcut").performClick()
        composeRule.runOnIdle {
            assertEquals(QuickEntryKind.CARD_PURCHASE, state.kind)
            assertEquals("card-credit", state.cardId)
        }
        composeRule.onNodeWithText("Πιστωτική κάρτα").fetchSemanticsNode()
    }

    @Test
    fun purchaseShortcutIsContextualAndDoesNotPolluteIncomeOrTransfer() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state = state, onAction = {}, onBack = {})
            }
        }
        composeRule.onNodeWithTag("quick_entry_credit_purchase_shortcut").assertExists()
        composeRule.runOnIdle { state = validState(QuickEntryKind.INCOME) }
        composeRule.onNodeWithTag("quick_entry_credit_purchase_shortcut").assertDoesNotExist()
        composeRule.runOnIdle { state = validState(QuickEntryKind.TRANSFER) }
        composeRule.onNodeWithTag("quick_entry_credit_purchase_shortcut").assertDoesNotExist()
        composeRule.runOnIdle { state = validState(QuickEntryKind.EXPENSE).copy(creditCards = emptyList()) }
        composeRule.onNodeWithTag("quick_entry_credit_purchase_shortcut").assertDoesNotExist()
    }

    @Test
    fun duplicateCardOrAccountDisablesTheStickyTransactionSaveAction() {
        var state by mutableStateOf(validState(QuickEntryKind.CARD_PURCHASE))
        composeRule.setContent { MyFinHubTheme {
            ProductionQuickEntryScreen(state = state, onAction = {}, onBack = {})
        } }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle {
            val card = state.creditCards.single()
            state = state.copy(creditCards = listOf(card, card.copy(label = "Διπλή κάρτα")))
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle {
            val source = validState(QuickEntryKind.EXPENSE)
            state = source.copy(accounts = source.accounts + source.accounts.first())
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun fullDraftValidationGatesDateCardAndTransferSelections() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state = state, onAction = {}, onBack = {})
            }
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle { state = state.copy(dateText = "invalid-date") }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { state = validState(QuickEntryKind.CARD_PURCHASE).copy(cardId = "missing") }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle { state = validState(QuickEntryKind.TRANSFER).copy(toAccountId = "acc-main") }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun specialKindShowsOneActiveChoiceAndKeepsTheFullPickerAvailable() {
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(
                    state = validState(QuickEntryKind.CARD_PURCHASE),
                    onAction = {}, onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("Αγορά με κάρτα · Αλλαγή τύπου").assertIsEnabled()
        composeRule.onNodeWithText("Έξοδο").assertDoesNotExist()
    }

    @Test
    fun ordinaryAmountFieldRejectsOverprecisionAndNotationWithoutRounding() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(amountText = ""))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
            }
        }
        val amount = composeRule.onNodeWithTag("quick_entry_amount")
        for (valid in listOf("12,34", "12.34")) {
            amount.performTextReplacement(valid)
            composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
            composeRule.runOnIdle { assertEquals(12.34, state.amount ?: Double.NaN, 0.0) }
        }
        for (invalid in listOf("12.345", "1e2", "0x10", "0", "-1")) {
            amount.performTextReplacement(invalid)
            composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        }
    }

    @Test
    fun splitShowsReadOnlyTotalAndValidatesEachPartBeforeSaving() {
        var state by mutableStateOf(validState(QuickEntryKind.SPLIT).copy(
            amountText = "", splitParts = listOf(
                QuickEntrySplitPartDraft("p1", category = "Τρόφιμα"),
                QuickEntrySplitPartDraft("p2", category = "Τρόφιμα"),
            ),
        ))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
            }
        }
        composeRule.onNodeWithTag("quick_entry_amount").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_entry_split_total").assertExists()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_split_amount_1").performScrollTo().performTextReplacement("10,10")
        val second = composeRule.onNodeWithTag("quick_entry_split_amount_2")
        second.performScrollTo().performTextReplacement("4.90")
        composeRule.runOnIdle { assertEquals(1500L, state.splitTotalCents) }
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        second.performTextReplacement("4.901")
        composeRule.runOnIdle { assertEquals(null, state.splitTotalCents) }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun multiFundingEditorRequiresExactAmountsAndDistinctSourcesBeforeSaving() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(amountText = "20"))
        composeRule.setContent {
            MyFinHubTheme {
                ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
            }
        }
        composeRule.onNodeWithTag("quick_entry_multi_funding").performScrollTo().performClick()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle {
            state = reduceQuickEntry(state, QuickEntryAction.FundingSourceChanged("funding-2", "credit:card-credit"))
        }
        composeRule.onNodeWithTag("quick_entry_funding_amount_funding-1").performScrollTo().performTextReplacement("12,35")
        composeRule.onNodeWithTag("quick_entry_funding_amount_funding-2").performScrollTo().performTextReplacement("7.65")
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.onNodeWithTag("quick_entry_funding_amount_funding-2").performTextReplacement("7.64")
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals("12,35", state.fundingRows.first().amountText)
        }
    }

    @Test
    fun linkedFeeRequiresExactCentsAndExplicitExpenseCategory() {
        var state by mutableStateOf(validState(QuickEntryKind.TRANSFER))
        composeRule.setContent { MyFinHubTheme {
            ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
        } }
        // The editor autofocus opens the emulator IME and moves scroll bounds.
        // Exercise the real TextButton action without a coordinate-dependent tap
        // during IME resize, then verify the state and rendered form before input.
        composeRule.onNodeWithTag("quick_entry_linked_fee").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick) { click -> assertTrue(click()) }
        composeRule.runOnIdle {
            assertTrue(state.feeEnabled)
            assertEquals("", state.feeAmountText)
            assertEquals("", state.feeCategory)
        }
        composeRule.onNodeWithText("Αφαίρεση προμήθειας").assertExists()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        val feeAmount = composeRule.onNodeWithTag("quick_entry_fee_amount")
        feeAmount.performScrollTo().performTextReplacement("2,35")
        composeRule.runOnIdle { assertEquals("2,35", state.feeAmountText) }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        feeAmount.performScrollTo().performTextReplacement("2,351")
        composeRule.runOnIdle {
            assertEquals("2,351", state.feeAmountText)
            state = reduceQuickEntry(state, QuickEntryAction.FeeCategoryChanged("Τρόφιμα"))
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        feeAmount.performScrollTo().performTextReplacement("2,35")
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle {
            assertEquals("15,00", state.amountText)
            assertEquals("Τρόφιμα", state.canonicalLinkedFeeDraft()!!.category)
            assertEquals(2.35, state.canonicalLinkedFeeDraft()!!.amount, 0.001)
        }
    }

    @Test
    fun reconciliationReviewCheckboxEnablesSaveAndChangingSearchInvalidatesIt() {
        var state by mutableStateOf(validState(QuickEntryKind.RECONCILIATION).copy(reviewedReconciliation = null))
        composeRule.setContent { MyFinHubTheme {
            ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
        } }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.onNodeWithTag("reconciliation_confirm").performScrollTo().performClick()
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.onNodeWithTag("reconciliation_statement_amount").performScrollTo().performTextReplacement("12,34")
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun groupedExpenseEditorRequiresReviewAndShowsPersonalShare() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(
            amountText = "25", person = "", sharedPurchaseAvailable = true,
            expenseShareMode = QuickEntryExpenseShareMode.ADVANCE,
        ))
        composeRule.setContent { MyFinHubTheme {
            ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
        } }
        composeRule.onNodeWithTag("quick_entry_third_party_amount").performScrollTo().performTextReplacement("20")
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_advance_person").performScrollTo().performTextReplacement("Alex")
        composeRule.onNodeWithTag("quick_entry_personal_share").performScrollTo().fetchSemanticsNode()
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle {
            assertEquals(500L, state.personalShareCents)
            state = state.copy(sharedPurchaseAvailable = false)
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun reopeningSelectorAfterTemporaryMutationBlockStartsWithFreshSearch() {
        var inFlight by mutableStateOf(false)
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(
            amountText = "5.00", thirdPartyAmountText = "5.00", person = "",
            sharedPurchaseAvailable = true, expenseShareMode = QuickEntryExpenseShareMode.IMMEDIATE,
            accountId = "cash", reimbursementAccountId = "",
            accounts = listOf(QuickEntryAccountOption("cash", "Μετρητά", "cash"),
                QuickEntryAccountOption("payroll", "Λογαριασμός μισθοδοσίας", "bank")),
        ))
        composeRule.setContent { MyFinHubTheme {
            ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) },
                onBack = {}, mutationInFlight = inFlight)
        } }
        fun openSelector() {
            composeRule.onNodeWithContentDescription("Λογαριασμός άμεσης επιστροφής: Επιλογή. Αλλαγή επιλογής")
                .performScrollTo().assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("quick_entry_choice_search").fetchSemanticsNodes().size == 1
            }
        }
        openSelector()
        composeRule.onNodeWithTag("quick_entry_choice_search").performTextReplacement("no-match-123")
        composeRule.onNodeWithText("Δεν βρέθηκε επιλογή.").assertIsDisplayed()
        composeRule.runOnIdle { inFlight = true }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("quick_entry_choice_search").fetchSemanticsNodes().isEmpty()
        }
        composeRule.runOnIdle { inFlight = false }
        openSelector()
        composeRule.onNodeWithText("Λογαριασμός μισθοδοσίας").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals("payroll", state.reimbursementAccountId) }
    }

    @Test
    fun immediatePassThroughSearchesLongReturnAccountListAtLargeFont() {
        val longLabel = "Λογαριασμός μισθοδοσίας και καθημερινών πληρωμών"
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(
            amountText = "5.00", thirdPartyAmountText = "5.00", person = "",
            sharedPurchaseAvailable = true, expenseShareMode = QuickEntryExpenseShareMode.IMMEDIATE,
            accountId = "cash", reimbursementAccountId = "",
            accounts = listOf(QuickEntryAccountOption("cash", "Μετρητά", "cash")) +
                (1..25).map { QuickEntryAccountOption("bank-$it", "Λογαριασμός $it", "bank") } +
                QuickEntryAccountOption("payroll", longLabel, "bank"),
        ))
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                MyFinHubTheme(darkTheme = true) {
                    ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
                }
            }
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Λογαριασμός άμεσης επιστροφής: Επιλογή. Αλλαγή επιλογής")
            .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        // ModalBottomSheet attaches a separate Compose window. The click's idle
        // synchronization can finish before that new root is registered. Wait
        // for its unique search node rather than inputting into an absent root.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("quick_entry_choice_search").fetchSemanticsNodes().size == 1
        }
        composeRule.onNodeWithTag("quick_entry_choice_search").assertIsDisplayed()
            .performTextReplacement("μισθοδοσίας")
        composeRule.onNodeWithText(longLabel).assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle {
            assertEquals("payroll", state.reimbursementAccountId)
            assertEquals(0L, state.personalShareCents)
            assertEquals("cash", state.sharedPurchaseDraft().paymentAccountId)
            assertEquals("payroll", state.sharedPurchaseDraft().reimbursementAccountId)
            assertEquals("", state.sharedPurchaseDraft().category)
        }
    }

    @Test fun groupedSplitSubmitRequiresExactPersonalAmount() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(
            amountText = "25.01", thirdPartyAmountText = "20.02", person = "Alex",
            sharedPurchaseAvailable = true, expenseShareMode = QuickEntryExpenseShareMode.ADVANCE,
        ))
        composeRule.setContent { MyFinHubTheme {
            ProductionQuickEntryScreen(state, onAction = { state = reduceQuickEntry(state, it) }, onBack = {})
        } }
        composeRule.onNodeWithTag("quick_entry_personal_split_toggle").performScrollTo().performClick()
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_split_amount_1").performScrollTo().performTextReplacement("2.01")
        composeRule.onNodeWithTag("quick_entry_split_amount_2").performScrollTo().performTextReplacement("2.98")
        composeRule.onNodeWithText("Καταχώριση").assertIsEnabled()
        composeRule.runOnIdle {
            assertEquals(499L,state.splitTotalCents)
            assertEquals("25.01",state.amountText)
        }
        composeRule.onNodeWithTag("quick_entry_split_amount_2").performScrollTo().performTextReplacement("2.97")
        composeRule.onNodeWithText("Καταχώριση").assertIsNotEnabled()
    }

    @Test
    fun shortViewportLargeFontKeepsAmountAndStickySaveReachable() {
        var state by mutableStateOf(validState(QuickEntryKind.EXPENSE).copy(amountText = ""))
        var saves = 0
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                MyFinHubTheme(darkTheme = true) {
                    // Constrained content height only; this does not emulate actual IME insets.
                    // A fixed child viewport is not the Android window: do not
                    // apply a real full-window IME inset to this synthetic box.
                    InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                        Box(Modifier.fillMaxWidth().height(360.dp)) {
                            ProductionQuickEntryScreen(
                                state = state,
                                onAction = {
                                    if (it == QuickEntryAction.Save) saves++
                                    else state = reduceQuickEntry(state, it)
                                },
                                onBack = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.onNodeWithText("Καταχώριση").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_entry_amount").performScrollTo()
            .assertIsDisplayed().performTextReplacement("12,34")
        composeRule.onNodeWithText("Καταχώριση").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("quick_entry_date_picker").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Καταχώριση").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(1, saves)
            assertEquals("12,34", state.amountText)
        }
    }

    private fun validState(kind: QuickEntryKind): QuickEntryUiState = QuickEntryUiState(
        kind = kind,
        amountText = if (kind == QuickEntryKind.RECONCILIATION) "" else "15,00",
        category = if (kind == QuickEntryKind.INCOME) "Μισθός" else "Τρόφιμα",
        fromAccountId = "acc-main",
        toAccountId = when (kind) {
            QuickEntryKind.WITHDRAWAL -> "acc-cash"
            else -> "acc-save"
        },
        person = "Άννα",
        actualBalanceText = "1250,40",
        splitParts = listOf(
            QuickEntrySplitPartDraft("p1", category = "Τρόφιμα", amountText = "10,10"),
            QuickEntrySplitPartDraft("p2", category = "Μετακίνηση", amountText = "4,90"),
        ),
        dirty = true,
    ).let { draft ->
        if (kind == QuickEntryKind.RECONCILIATION) {
            val preview = CanonicalReconciliationPreview(draft.accountId, draft.dateText, 100000,
                125040, differenceCents = 25040)
            draft.copy(reconciliationPreview = preview, reviewedReconciliation = preview)
        } else draft
    }
}

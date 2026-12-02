package app.myfinhub.android.feature.quickentry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickEntryReducerTest {
    @Test
    fun ordinaryMoneyAcceptsBothDecimalSeparatorsWithoutSilentRounding() {
        listOf("12,34", "12.34").forEach { input ->
            val reviewed = reduceQuickEntry(QuickEntryUiState(amountText = input), QuickEntryAction.Save)
            assertNull(reviewed.validationMessage)
            assertEquals(12.34, reviewed.amount!!, 0.0001)
        }
        listOf("12.345", "1,2.3", "1e2").forEach { input ->
            assertFalse(QuickEntryUiState(amountText = input).canSubmitDraft())
        }
    }

    @Test
    fun oneExpenseCanUseTwoExplicitFundingSourcesAndRejectsMismatches() {
        var state = QuickEntryUiState(amountText = "20")
        val actions = listOf(
            QuickEntryAction.SetMultipleFunding(true),
            QuickEntryAction.FundingSourceChanged("funding-1", "account:acc-main"),
            QuickEntryAction.FundingAmountChanged("funding-1", "12,35"),
            QuickEntryAction.FundingSourceChanged("funding-2", "credit:card-credit"),
            QuickEntryAction.FundingAmountChanged("funding-2", "7.65"),
        )
        actions.forEach { state = reduceQuickEntry(state, it) }
        assertEquals(2000L, state.fundingTotalCents!!)
        assertTrue(state.canSubmitDraft())
        assertFalse(reduceQuickEntry(state,
            QuickEntryAction.FundingAmountChanged("funding-2", "7.64")).canSubmitDraft())
        assertFalse(reduceQuickEntry(state,
            QuickEntryAction.FundingSourceChanged("funding-2", "account:acc-main")).canSubmitDraft())
        assertTrue(reduceQuickEntry(state, QuickEntryAction.Reset).funding.isEmpty())
        assertTrue(reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.INCOME)).funding.isEmpty())
    }

    @Test
    fun ordinarySplitSuggestionsCanDeriveTotalWhenNoAmountWasEntered() {
        val state = QuickEntryUiState(kind = QuickEntryKind.SPLIT, note = "Τρόφιμα 5,20 €\nΨωμί 2.45 €")
        val suggested = reduceQuickEntry(state, QuickEntryAction.ApplySuggestedExpenseSplit)
        assertEquals(7.65, suggested.amount!!, 0.0001)
        assertTrue(suggested.canSubmitDraft())
        assertTrue(state.copy(amountText = "8").safeWebExpenseSplitSuggestions().isEmpty())
    }
    @Test
    fun blankRouteDefaultsArePristineAndDoNotLeakIntoGenericEntry() {
        val existing = QuickEntryUiState(
            kind = QuickEntryKind.INCOME, amountText = "12", note = "old",
            category = "Μισθός", accountId = "acc-cash", dirty = true,
        )
        val contextual = reduceQuickEntry(existing, QuickEntryAction.StartBlank(accountId = "acc-cash"))
        assertEquals("acc-cash", contextual.accountId)
        assertFalse(contextual.dirty)
        assertTrue(contextual.contextualStart)
        assertEquals("", contextual.amountText)
        assertEquals("", contextual.note)
        assertEquals(existing.expenseCategories.first().name, contextual.category)
        val edited = reduceQuickEntry(contextual, QuickEntryAction.AmountChanged("5"))
        assertTrue(edited.dirty)
        val generic = reduceQuickEntry(edited, QuickEntryAction.StartBlank())
        assertEquals(existing.defaultExpenseAccountId, generic.accountId)
        assertFalse(generic.dirty)
        assertFalse(generic.contextualStart)
        assertEquals("", generic.amountText)
        val purchase = reduceQuickEntry(generic, QuickEntryAction.StartBlank(
            QuickEntryKind.CARD_PURCHASE, cardId = "card-credit",
        ))
        assertEquals("card-credit", purchase.cardId)
        assertFalse(purchase.dirty)
        assertTrue(purchase.contextualStart)
        assertTrue(reduceQuickEntry(purchase, QuickEntryAction.NoteChanged("manual")).dirty)
        assertFalse(reduceQuickEntry(purchase, QuickEntryAction.Reset).contextualStart)
    }

    @Test
    fun cardPaymentCopyCoversPartialAsWellAsFullPayment() {
        assertEquals("Μερική ή πλήρης πληρωμή", QuickEntryKind.CARD_PAYMENT.description)
        assertEquals("Ποσό πληρωμής", QuickEntryKind.CARD_PAYMENT.amountHeading)
        assertEquals("card_payment", QuickEntryKind.CARD_PAYMENT.canonicalKind)
    }

    @Test
    fun creditPurchaseShortcutOnlyAppearsWithinExpenseWithAnAvailableCard() {
        assertTrue(showCreditPurchaseShortcut(QuickEntryKind.EXPENSE, true))
        assertFalse(showCreditPurchaseShortcut(QuickEntryKind.EXPENSE, false))
        assertFalse(showCreditPurchaseShortcut(QuickEntryKind.INCOME, true))
        assertFalse(showCreditPurchaseShortcut(QuickEntryKind.TRANSFER, true))
        assertFalse(showCreditPurchaseShortcut(QuickEntryKind.CARD_PURCHASE, true))
    }

    @Test
    fun selectedCreditStatementIsExplicitAndClearsOnCardOrDateChanges() {
        val statement = QuickEntryStatementOption("stmt-one", "card-credit", "Δήλωση", 35.0)
        val state = QuickEntryUiState(
            kind = QuickEntryKind.CARD_PAYMENT,
            amountText = "20",
            creditStatements = listOf(statement),
        )
        val selected = reduceQuickEntry(state, QuickEntryAction.StatementChanged("stmt-one"))
        assertEquals("stmt-one", selected.statementId)
        assertNull(reduceQuickEntry(selected, QuickEntryAction.Save).validationMessage)
        assertEquals("", reduceQuickEntry(selected, QuickEntryAction.CardChanged("other-card")).statementId)
        assertEquals("", reduceQuickEntry(selected, QuickEntryAction.DateChanged("2026-10-01")).statementId)
        assertEquals(
            "Η πληρωμή ξεπερνά το υπόλοιπο της επιλεγμένης δήλωσης.",
            reduceQuickEntry(selected.copy(amountText = "36"), QuickEntryAction.Save).validationMessage,
        )
        assertEquals(
            "Διάλεξε έγκυρη δήλωση της πιστωτικής κάρτας.",
            reduceQuickEntry(selected.copy(statementId = "wrong"), QuickEntryAction.Save).validationMessage,
        )
    }

    @Test
    fun contextualPrimaryAccount_becomesSourceWhenChangingToTransferOrCardPayment() {
        val state = QuickEntryUiState().copy(
            kind = QuickEntryKind.EXPENSE,
            accountId = "acc-cash",
            fromAccountId = "acc-main",
        )

        val transfer = reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.TRANSFER))
        val cardPayment = reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.CARD_PAYMENT))

        assertEquals("acc-cash", transfer.fromAccountId)
        assertEquals("acc-cash", cardPayment.fromAccountId)
    }

    @Test
    fun stickySaveRefusesDuplicateAndUntrimmedAccountOrCardTargets() {
        val draft = QuickEntryUiState(amountText = "12,50")
        val firstCard = draft.creditCards.single()
        val duplicateCard = draft.copy(kind = QuickEntryKind.CARD_PURCHASE,
            creditCards = listOf(firstCard, firstCard.copy(label = "Άλλη κάρτα")))
        assertFalse(duplicateCard.canSubmitDraft())
        assertEquals("Διάλεξε ενεργή πιστωτική κάρτα.",
            reduceQuickEntry(duplicateCard, QuickEntryAction.Save).validationMessage)
        val duplicateAccount = draft.copy(accounts = draft.accounts + draft.accounts.first())
        assertFalse(duplicateAccount.canSubmitDraft())
        assertFalse(duplicateAccount.copy(kind = QuickEntryKind.TRANSFER).canSubmitDraft())
        assertFalse(duplicateAccount.copy(kind = QuickEntryKind.CARD_PAYMENT, cardPaymentDebt = 20.0).canSubmitDraft())
        assertFalse(draft.copy(accountId = " acc-main ").canSubmitDraft())
        assertFalse(duplicateCard.copy(
            creditCards = listOf(firstCard.copy(id = " card-credit ")),
            cardId = " card-credit ",
        ).canSubmitDraft())
    }

    @Test
    fun changingTransactionKindNeverRetargetsAnAmbiguousChosenAccount() {
        val draft = QuickEntryUiState(amountText = "12,50")
        val ambiguous = draft.copy(accounts = draft.accounts + draft.accounts.first())
        val switched = reduceQuickEntry(ambiguous,
            QuickEntryAction.SelectKind(QuickEntryKind.INCOME))
        assertEquals("acc-main", switched.accountId)
        assertFalse(switched.canSubmitDraft())

        val transfer = ambiguous.copy(kind = QuickEntryKind.TRANSFER, fromAccountId = "acc-main")
        val newKind = reduceQuickEntry(transfer,
            QuickEntryAction.SelectKind(QuickEntryKind.CARD_PAYMENT))
        assertEquals("acc-main", newKind.fromAccountId)
        assertFalse(newKind.canSubmitDraft())
    }

    @Test
    fun transferRejectsDuplicatedDestinationEvenIfTheIdIsAlreadySelected() {
        val draft = QuickEntryUiState(kind = QuickEntryKind.TRANSFER,
            amountText = "5,00", fromAccountId = "acc-main", toAccountId = "acc-save")
        assertTrue(draft.canSubmitDraft())
        val duplicated = draft.copy(
            accounts = draft.accounts + draft.accounts.first { it.id == "acc-save" })
        assertFalse(duplicated.canSubmitDraft())
        assertEquals("Διάλεξε λογαριασμό προορισμού.",
            reduceQuickEntry(duplicated, QuickEntryAction.Save).validationMessage)
    }

    @Test
    fun stickySaveGateRejectsInvalidDateAccountCardAndTransfer() {
        val ordinary = QuickEntryUiState(amountText = "12,50")
        assertTrue(ordinary.canSubmitDraft())
        assertFalse(ordinary.copy(dateText = "invalid").canSubmitDraft())
        assertFalse(ordinary.copy(accountId = "missing").canSubmitDraft())

        val credit = reduceQuickEntry(ordinary, QuickEntryAction.SelectKind(QuickEntryKind.CARD_PURCHASE))
        assertTrue(credit.canSubmitDraft())
        assertFalse(credit.copy(cardId = "missing").canSubmitDraft())
        assertFalse(credit.copy(creditCards = emptyList()).canSubmitDraft())

        val transfer = reduceQuickEntry(ordinary, QuickEntryAction.SelectKind(QuickEntryKind.TRANSFER))
        assertTrue(transfer.canSubmitDraft())
        assertFalse(transfer.copy(toAccountId = transfer.fromAccountId).canSubmitDraft())

        val split = reduceQuickEntry(ordinary, QuickEntryAction.SelectKind(QuickEntryKind.SPLIT))
            .copy(amountText = "12,50")
        assertFalse(split.canSubmitDraft())
    }

    @Test
    fun stickySaveExplanationMatchesCanonicalValidation() {
        val valid = QuickEntryUiState(amountText = "12,50")
        assertEquals(null, valid.submissionProblem())
        listOf(
            valid.copy(amountText = ""),
            valid.copy(dateText = "invalid"),
            valid.copy(accountId = "missing"),
            reduceQuickEntry(valid, QuickEntryAction.SelectKind(QuickEntryKind.CARD_PURCHASE)).copy(cardId = "missing"),
            reduceQuickEntry(valid, QuickEntryAction.SelectKind(QuickEntryKind.TRANSFER)).let {
                it.copy(toAccountId = it.fromAccountId)
            },
        ).forEach { invalid ->
            assertFalse(invalid.canSubmitDraft())
            assertEquals(
                reduceQuickEntry(invalid, QuickEntryAction.Save).validationMessage,
                invalid.submissionProblem(),
            )
        }
    }

    @Test
    fun ordinaryEntry_rejectsMissingAmountButAllowsBlankDescription() {
        val invalid = reduceQuickEntry(
            QuickEntryUiState(note = ""),
            QuickEntryAction.Save,
        )
        assertEquals("Βάλε ποσό μεγαλύτερο από μηδέν.", invalid.validationMessage)

        val valid = reduceQuickEntry(
            QuickEntryUiState(amountText = "12,50", note = ""),
            QuickEntryAction.Save,
        )
        assertNull(valid.validationMessage)
        assertTrue(valid.savedSummary.orEmpty().contains("Έξοδο"))
        assertFalse(valid.persisted)
    }

    @Test
    fun locallyCommittedPreview_isRecognizedAsAwaitingSyncAndEditingStartsANewDraft() {
        val preview = reduceQuickEntry(
            QuickEntryUiState(amountText = "5", note = "Καφές", dirty = true),
            QuickEntryAction.Save,
        )
        val locallyCommitted = preview.copy(persisted = false, dirty = false)

        assertTrue(locallyCommitted.awaitingSync)
        assertFalse(locallyCommitted.persisted)

        val edited = reduceQuickEntry(locallyCommitted, QuickEntryAction.AmountChanged("6"))
        assertFalse(edited.awaitingSync)
        assertTrue(edited.dirty)
        assertNull(edited.savedSummary)
    }

    @Test
    fun serverPersistedEntry_isNotReportedAsAwaitingSync() {
        val state = QuickEntryUiState(
            amountText = "5",
            savedSummary = "Έξοδο · 5 € · Καφές",
            persisted = true,
            pendingSync = false,
            dirty = false,
        )

        assertFalse(state.awaitingSync)
    }

    @Test
    fun withdrawal_requiresCashDestination() {
        val result = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.WITHDRAWAL,
                amountText = "50",
                fromAccountId = "acc-main",
                toAccountId = "acc-save",
            ),
            QuickEntryAction.Save,
        )

        assertEquals("Η ανάληψη πρέπει να καταλήγει σε λογαριασμό μετρητών.", result.validationMessage)
    }

    @Test
    fun saving_requiresSavingsDestination() {
        val result = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.SAVING,
                amountText = "50",
                fromAccountId = "acc-main",
                toAccountId = "acc-cash",
            ),
            QuickEntryAction.Save,
        )

        assertEquals("Η αποταμίευση πρέπει να καταλήγει σε λογαριασμό αποταμίευσης.", result.validationMessage)
    }

    @Test
    fun lending_requiresPersonAndValidReturnChronology() {
        val missingPerson = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.LENDING,
                amountText = "30",
                person = "",
            ),
            QuickEntryAction.Save,
        )
        assertEquals("Συμπλήρωσε το πρόσωπο για τα δανεικά.", missingPerson.validationMessage)

        val earlyReturn = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.LENDING,
                amountText = "30",
                dateText = "2026-09-02",
                person = "Άννα",
                expectedReturnDateText = "2026-09-01",
            ),
            QuickEntryAction.Save,
        )
        assertEquals(
            "Η αναμενόμενη επιστροφή δεν μπορεί να είναι πριν από την ημερομηνία κίνησης.",
            earlyReturn.validationMessage,
        )
    }

    @Test
    fun reconciliation_requiresActualBalanceInsteadOfTransactionAmount() {
        val invalid = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.RECONCILIATION,
                amountText = "999",
                actualBalanceText = "",
            ),
            QuickEntryAction.Save,
        )
        assertEquals("Συμπλήρωσε έγκυρο πραγματικό υπόλοιπο.", invalid.validationMessage)

        val valid = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.RECONCILIATION,
                amountText = "",
                actualBalanceText = "1035,25",
            ),
            QuickEntryAction.Save,
        )
        assertNull(valid.validationMessage)
        assertTrue(valid.savedSummary.orEmpty().contains("1035,25"))
    }

    @Test
    fun split_derivesTotalFromActualCategorizedParts() {
        val result = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.SPLIT,
                amountText = "15,00",
                splitParts = listOf(
                    QuickEntrySplitPartDraft("p1", category = "Τρόφιμα", amountText = "10,10"),
                    QuickEntrySplitPartDraft("p2", category = "Μετακίνηση", amountText = "4,90"),
                ),
            ),
            QuickEntryAction.Save,
        )

        assertNull(result.validationMessage)
        assertEquals(15.0, result.amount ?: 0.0, 0.001)
        assertTrue(result.savedSummary.orEmpty().contains("15"))
        assertTrue(result.savedSummary.orEmpty().contains("2 μέρη"))
    }

    @Test
    fun split_rejectsInvalidPartAmount() {
        val result = reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.SPLIT,
                amountText = "10,00",
                splitParts = listOf(
                    QuickEntrySplitPartDraft("p1", category = "Τρόφιμα", amountText = "10"),
                    QuickEntrySplitPartDraft("p2", category = "Μετακίνηση", amountText = "0"),
                ),
            ),
            QuickEntryAction.Save,
        )

        assertEquals("Το ποσό στο μέρος 2 πρέπει να είναι θετικό.", result.validationMessage)
    }

    @Test
    fun changingDraftMarksDirtyAndResetClearsDraft() {
        val changed = reduceQuickEntry(
            QuickEntryUiState(dirty = false),
            QuickEntryAction.AmountChanged("42"),
        )
        assertTrue(changed.dirty)

        val reset = reduceQuickEntry(changed, QuickEntryAction.Reset)
        assertFalse(reset.dirty)
        assertFalse(reset.pendingSync)
        assertEquals("", reset.amountText)
        assertNull(reset.validationMessage)
        assertNull(reset.savedSummary)
    }

    @Test
    fun selectingIncomePreservesCompatibleAccountAndUsesIncomeTaxonomy() {
        val state = QuickEntryUiState(
            accountId = "acc-cash",
            category = "Τρόφιμα",
            defaultIncomeAccountId = "acc-main",
        )
        val result = reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.INCOME))

        assertEquals("acc-cash", result.accountId)
        assertEquals("Μισθός", result.category)
        assertTrue(result.dirty)
    }

    @Test
    fun allTwelveKinds_haveAValidCanonicalDraft() {
        QuickEntryKind.entries.forEach { kind ->
            val destination = when (kind) {
                QuickEntryKind.WITHDRAWAL -> "acc-cash"
                QuickEntryKind.SAVING -> "acc-save"
                else -> "acc-save"
            }
            val category = if (kind == QuickEntryKind.INCOME) "Μισθός" else "Τρόφιμα"
            val draft = QuickEntryUiState(
                kind = kind,
                amountText = if (kind == QuickEntryKind.RECONCILIATION) "" else "15,00",
                category = category,
                fromAccountId = "acc-main",
                toAccountId = destination,
                person = "Άννα",
                actualBalanceText = "1250,40",
                splitParts = listOf(
                    QuickEntrySplitPartDraft("p1", category = "Τρόφιμα", amountText = "10,10"),
                    QuickEntrySplitPartDraft("p2", category = "Μετακίνηση", amountText = "4,90"),
                ),
            )

            val result = reduceQuickEntry(draft, QuickEntryAction.Save)

            assertNull("${kind.name}: ${result.validationMessage}", result.validationMessage)
            assertTrue("${kind.name} did not create a preview", result.savedSummary != null)
        }
    }

    @Test
    fun kindSwitch_preservesCompatibleValuesAndClearsIncompatibleDraftFields() {
        val lending = QuickEntryUiState(
            kind = QuickEntryKind.LENDING,
            amountText = "42,50",
            dateText = "2026-09-13",
            note = "Κοινό δείπνο",
            accountId = "acc-cash",
            category = "Τρόφιμα",
            subcategory = "Καφές",
            person = "Άννα",
            expectedReturnDateText = "2026-09-20",
        )

        val repayment = reduceQuickEntry(lending, QuickEntryAction.SelectKind(QuickEntryKind.REPAYMENT))
        assertEquals("42,50", repayment.amountText)
        assertEquals("2026-09-13", repayment.dateText)
        assertEquals("Κοινό δείπνο", repayment.note)
        assertEquals("acc-cash", repayment.accountId)
        assertEquals("Τρόφιμα", repayment.category)
        assertEquals("Καφές", repayment.subcategory)
        assertEquals("Άννα", repayment.person)
        assertEquals("", repayment.expectedReturnDateText)

        val reconciliation = reduceQuickEntry(
            repayment.copy(actualBalanceText = "stale"),
            QuickEntryAction.SelectKind(QuickEntryKind.RECONCILIATION),
        )
        assertEquals("", reconciliation.amountText)
        assertEquals("", reconciliation.person)
        assertEquals("", reconciliation.expectedReturnDateText)
        assertEquals("", reconciliation.actualBalanceText)

        val expense = reduceQuickEntry(
            reconciliation.copy(actualBalanceText = "1000"),
            QuickEntryAction.SelectKind(QuickEntryKind.EXPENSE),
        )
        assertEquals("", expense.actualBalanceText)
    }

    @Test
    fun transferKindSwitch_keepsCompatibleRouteAndRepairsRestrictedDestination() {
        val transfer = QuickEntryUiState(
            kind = QuickEntryKind.TRANSFER,
            amountText = "20",
            fromAccountId = "acc-main",
            toAccountId = "acc-save",
        )

        val saving = reduceQuickEntry(transfer, QuickEntryAction.SelectKind(QuickEntryKind.SAVING))
        assertEquals("acc-main", saving.fromAccountId)
        assertEquals("acc-save", saving.toAccountId)
        assertEquals("20", saving.amountText)

        val withdrawal = reduceQuickEntry(saving, QuickEntryAction.SelectKind(QuickEntryKind.WITHDRAWAL))
        assertEquals("acc-main", withdrawal.fromAccountId)
        assertEquals("acc-cash", withdrawal.toAccountId)
        assertEquals("20", withdrawal.amountText)
    }

    @Test
    fun reviewedReceiptSplitRequiresDeclaredTotalWhileOrdinarySplitDerivesIt() {
        val base = QuickEntryUiState(
            kind = QuickEntryKind.SPLIT,
            amountText = "15,00",
            splitParts = listOf(
                QuickEntrySplitPartDraft("p1", category = "Τρόφιμα", amountText = "10,10"),
                QuickEntrySplitPartDraft("p2", category = "Μετακίνηση", amountText = "4,90"),
            ),
        )

        val valid = reduceQuickEntry(base, QuickEntryAction.Save)
        assertNull(valid.validationMessage)
        assertEquals(0.0, valid.splitRemaining ?: Double.NaN, 0.0)

        val derived = reduceQuickEntry(base.copy(amountText = ""), QuickEntryAction.Save)
        assertNull(derived.validationMessage)
        assertEquals(15.0, derived.amount!!, 0.001)
        val mismatched = reduceQuickEntry(base.copy(receiptDraft = true, amountText = "15,01"), QuickEntryAction.Save)
        assertEquals("Τα μέρη πρέπει να ισούνται ακριβώς με το συνολικό ποσό.", mismatched.validationMessage)

        val tooPrecise = reduceQuickEntry(base.copy(receiptDraft = true, amountText = "15,001"), QuickEntryAction.Save)
        assertEquals("Τα μέρη πρέπει να ισούνται ακριβώς με το συνολικό ποσό.", tooPrecise.validationMessage)
    }

    @Test
    fun selectingSplit_startsFreshAllocationButKeepsSharedDateAndNote() {
        val state = QuickEntryUiState(
            kind = QuickEntryKind.EXPENSE,
            amountText = "22",
            dateText = "2026-09-13",
            note = "Απόδειξη",
            splitParts = listOf(
                QuickEntrySplitPartDraft("stale-1", category = "Τρόφιμα", amountText = "22"),
                QuickEntrySplitPartDraft("stale-2", category = "Τρόφιμα", amountText = "1"),
            ),
        )

        val split = reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.SPLIT))

        assertEquals("", split.amountText)
        assertEquals("2026-09-13", split.dateText)
        assertEquals("Απόδειξη", split.note)
        assertEquals(listOf("part-1", "part-2"), split.splitParts.map { it.id })
        assertTrue(split.splitParts.all { it.amountText.isBlank() })
    }


    @Test
    fun selectingTheCurrentKind_doesNotCreateOrDestroyDraftState() {
        val state = QuickEntryUiState(
            kind = QuickEntryKind.SPLIT,
            amountText = "15,00",
            splitParts = listOf(
                QuickEntrySplitPartDraft("p1", category = "Τρόφιμα", amountText = "10,10"),
                QuickEntrySplitPartDraft("p2", category = "Μετακίνηση", amountText = "4,90"),
            ),
            dirty = false,
        )

        assertEquals(state, reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.SPLIT)))
    }

    @Test
    fun duplicateStatementIdsAcrossCardsCannotSelectArbitraryPaymentTarget() {
        val original = QuickEntryStatementOption("shared-id", "card-credit", "Πρώτη", 50.0)
        val foreign = QuickEntryStatementOption("shared-id", "foreign-card", "Δεύτερη", 80.0)
        val unique = QuickEntryStatementOption("valid-id", "card-credit", "Έγκυρη", 50.0)
        val state = QuickEntryUiState(
            kind = QuickEntryKind.CARD_PAYMENT,
            amountText = "20",
            statementId = "shared-id",
            creditStatements = listOf(original, foreign, unique),
        )
        assertEquals(
            "Διάλεξε έγκυρη δήλωση της πιστωτικής κάρτας.",
            reduceQuickEntry(state, QuickEntryAction.Save).validationMessage,
        )
        assertNull(reduceQuickEntry(
            state.copy(statementId = "valid-id"), QuickEntryAction.Save,
        ).validationMessage)
    }

    @Test
    fun payableStatementPickerExcludesDuplicateIdsAndUnsafeRemainingAmounts() {
        val options = listOf(
            QuickEntryStatementOption("same-id", "card-credit", "Πρώτη", 25.0),
            QuickEntryStatementOption("same-id", "another-card", "Δεύτερη", 40.0),
            QuickEntryStatementOption("paid", "card-credit", "Εξοφλημένη", 0.0),
            QuickEntryStatementOption("negative", "card-credit", "Αρνητική", -1.0),
            QuickEntryStatementOption("nan", "card-credit", "NaN", Double.NaN),
            QuickEntryStatementOption("infinite", "card-credit", "Infinity", Double.POSITIVE_INFINITY),
            QuickEntryStatementOption("", "card-credit", "Χωρίς ID", 20.0),
            QuickEntryStatementOption("unique", "card-credit", "Έγκυρη", 35.0),
        )
        assertEquals(
            listOf("unique"),
            payableCreditStatementOptions("card-credit", options).map { it.id },
        )
        assertEquals(
            emptyList<QuickEntryStatementOption>(),
            payableCreditStatementOptions("other-card", options),
        )
        for (id in listOf("same-id", "paid", "negative", "nan", "infinite")) {
            val result = reduceQuickEntry(
                QuickEntryUiState(
                    kind = QuickEntryKind.CARD_PAYMENT, amountText = "10",
                    cardId = "card-credit", statementId = id, creditStatements = options,
                ), QuickEntryAction.Save,
            )
            assertEquals("Διάλεξε έγκυρη δήλωση της πιστωτικής κάρτας.",
                result.validationMessage)
        }
        assertNull(reduceQuickEntry(
            QuickEntryUiState(
                kind = QuickEntryKind.CARD_PAYMENT, amountText = "10",
                cardId = "card-credit", statementId = "unique", creditStatements = options,
            ), QuickEntryAction.Save,
        ).validationMessage)
    }

}

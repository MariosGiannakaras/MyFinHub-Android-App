package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Web src/lib/loans.ts / ContextualQuickAdd.tsx: loanId and installmentCount
 * decorate existing expense, transfer, card_payment events, not a new EventKind.
 */
class WebLinkedLoanPaymentMutationParityTest {
    private val now = "2026-10-17T10:00:00Z"
    private val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
      {"seed":{"accounts":[
        {"id":"salary","kind":"bank","bankAccountCategory":"payroll","providerId":"piraeus"},
        {"id":"savings","kind":"bank","bankAccountCategory":"savings"}
       ],"snapshots":[{"date":"2026-10-01",
          "balances":{"salary":900,"savings":200}}],
       "loans":[
         {"id":"regular","name":"Laptop","total":300,"installment":100,
          "installments":3,"paidCount":1,"legacyPaidAmount":100,"kind":"installment",
          "expenseCategory":" Τεχνολογία ","expenseSubcategory":" Υπολογιστές "},
         {"id":"legacy","name":"Legacy","total":25,"installment":25,"installments":2},
         {"id":"liability","name":"Υποχρέωση","total":240,"installment":80,
          "installments":3,"accountingMode":"liability-repayment"},
         {"id":"help","name":"ΒΟΗΘΕΙΑ","total":200,"installment":200,
          "installments":1,"kind":"self-loan","source":"self-loan",
          "forgivenAmount":50}
       ],"transactions":[]},"state":{"events":[],"settings":{}}}
    """.trimIndent()).jsonObject)

    private fun raw(doc: CanonicalFinanceDocument): JsonObject =
        doc.state.array("events").single() as JsonObject

    @Test fun regularLoanSuggestionClampsButConfirmedCountAndActualAmountAreExplicit() {
        val plan = document.canonicalLoanInstallmentPaymentPlan("regular",99,"2026-10-17")!!
        assertEquals(2,plan.count)
        assertEquals(2,plan.firstInstallment)
        assertEquals(3,plan.lastInstallment)
        assertEquals(200.0,plan.amount,0.001)
        val mutation = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","loan-regular-1",now,requestedInstallments=2,actualAmount=200.0)
        val paid = mutation.apply(document)
        val event = paid.canonicalEvents().single()
        assertEquals("expense",event.kind)
        assertEquals("regular",event.loanId)
        assertEquals(2.0,raw(paid).number("installmentCount")!!,0.001)
        assertEquals("Τεχνολογία",event.category)
        assertEquals("Υπολογιστές",raw(paid).string("subcategory"))
        assertEquals(-200.0,event.legs.single().amount,0.001)
        assertEquals(0.0,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(0,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remainingInstallments)
        assertEquals(700.0,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals(paid.raw,mutation.apply(paid).raw)
    }

    @Test fun normalInstallmentLeavesBalanceAndDoesNotBackdateIntoEarlierSnapshot() {
        val paid = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","loan-single",now,actualAmount=83.47).apply(document)
        assertEquals(116.53,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(1,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remainingInstallments)
        assertEquals(200.0,document.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(200.0,paid.canonicalLoanBalanceRows("2026-10-16")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(83.47,paid.monthlyFlow("2026-10").expense,0.001)
        assertEquals(816.53,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals("regular",paid.canonicalEvents().single().loanId)
    }

    /** Already deployed legacy generic liability postings are read-only source facts. */
    private fun historicalLiability(): CanonicalFinanceDocument {
        val event = Json.parseToJsonElement("""
            {"id":"loan-liability","kind":"card_payment","date":"2026-10-17","amount":71.25,
             "note":"Δόση: Υποχρέωση","loanId":"liability","installmentCount":1,
             "fromAccountId":"salary","legs":[{"accountId":"salary","amount":-71.25},
              {"accountId":"credit-card","amount":71.25}],"creditDelta":71.25,
             "source":"user","createdAt":"2026-10-17T10:00:00Z","updatedAt":"2026-10-17T10:00:00Z"}
        """.trimIndent()).jsonObject
        return CanonicalFinanceDocument(document.raw.updated("state",
            document.state.updated("events", JsonArray(listOf(event)))))
    }

    @Test fun historicalLiabilityRemainsReadableButNewAndEditedPostingRejected() {
        val paid = historicalLiability()
        val event = paid.canonicalEvents().single()
        assertEquals("card_payment",event.kind)
        assertEquals("liability",event.loanId)
        assertNull(event.cardId)
        assertEquals(1.0,raw(paid).number("installmentCount")!!,0.001)
        assertEquals(-71.25,event.legs.first().amount,0.001)
        assertEquals(71.25,event.legs.last().amount,0.001)
        assertEquals(71.25,event.creditDelta,0.001)
        assertEquals(168.75,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="liability" }.remaining,0.001)
        assertEquals(0.0,paid.monthlyFlow("2026-10").expense,0.001)
        assertEquals(828.75,paid.accountBalances("2026-10-17").getValue("salary"),0.001)
        assertEquals(1,paid.canonicalLoanPaymentHistory().getValue("liability").size)
        assertNull(loanPaymentCorrectionFields(raw(paid)))
        assertTrue("loan-liability" !in paid.correctableEventSnapshots())
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalLoanPaymentMutation(document,"liability","2026-10-17",
                "salary","new-liability",now,actualAmount=71.25)
        }
        val replay = AppendCanonicalEvent(raw(paid),now)
        assertEquals(paid.raw,replay.apply(paid).raw) // exact previously accepted receipt
        val pending = PendingCanonicalMutationIntent.fromMutation(replay, "historical-receipt")
        assertTrue(pending.isSatisfiedBy(paid))
        assertThrows(IllegalArgumentException::class.java) { replay.apply(document) }
        val different = AppendCanonicalEvent(raw(paid).updated("note", JsonPrimitive("conflict")), now)
        assertThrows(IllegalArgumentException::class.java) { different.apply(paid) }
        val duplicate = paid.copy(raw = paid.raw.updated("state", paid.state.updated("events",
            JsonArray(paid.state.array("events") + raw(paid)))))
        assertTrue(!pending.isSatisfiedBy(duplicate))
        assertThrows(IllegalArgumentException::class.java) { replay.apply(duplicate) }
        val referenced = JsonObject(mapOf("id" to JsonPrimitive("ref"),
            "repaymentForEventId" to JsonPrimitive("loan-liability")))
        val grouped = paid.copy(raw = paid.raw.updated("state", paid.state.updated("events",
            JsonArray(paid.state.array("events") + referenced))))
        assertTrue(!pending.isSatisfiedBy(grouped))
        assertThrows(IllegalArgumentException::class.java) { replay.apply(grouped) }
        assertThrows(IllegalArgumentException::class.java) {
            paid.withMutableState(paid.state.updated("events",JsonArray(listOf(
                raw(paid).updated("note",JsonPrimitive("Changed"))))),now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditCanonicalActivity("loan-liability","Changed","",now).apply(paid)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeleteCanonicalActivity("loan-liability",now).apply(paid)
        }
        val unrelated = paid.state.updated("settings",JsonObject(mapOf("newSetting" to JsonPrimitive(true))))
        assertEquals(raw(paid),raw(paid.withMutableState(unrelated,now)))
    }

    @Test fun selfLoanReturnsMoneyToSavingsAndCountsOnlyRecognizableTransfer() {
        val paid = createCanonicalLoanPaymentMutation(document,"help","2026-10-17",
            "salary","help-return",now,actualAmount=60.0).apply(document)
        val event = paid.canonicalEvents().single()
        assertEquals("transfer",event.kind)
        assertEquals("help",event.loanId)
        assertTrue(event.note.startsWith("ΕΠΙΣΤΡΟΦΗ:"))
        assertEquals(2,event.legs.size)
        assertEquals(-60.0,event.legs.first().amount,0.001)
        assertEquals(60.0,event.legs.last().amount,0.001)
        assertEquals(840.0,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals(260.0,paid.accountBalances("2026-10-17")["savings"]!!,0.001)
        assertEquals(90.0,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="help" }.remaining,0.001)
        assertEquals(0.0,paid.monthlyFlow("2026-10").expense,0.001)
    }

    private fun correction(
        source: CanonicalFinanceDocument, id: String, date: String? = null,
        change: (CanonicalEventCorrectionFields) -> CanonicalEventCorrectionFields,
    ): EditCanonicalActivity {
        val expected = requireNotNull(source.uniqueCorrectableEvent(id))
        return EditCanonicalActivity(id, expected.string("note").orEmpty(), expected.string("category").orEmpty(),
            "2026-10-19T10:00:00Z", date = date, subcategory = expected.string("subcategory"),
            eventCorrection = CanonicalEventCorrection(expected, change(requireNotNull(loanPaymentCorrectionFields(expected)))))
    }

    @Test fun installmentCorrectionChangesActualAmountCountSourceAndDateWithoutDuplicatingPayment() {
        val paid = createCanonicalLoanPaymentMutation(document, "regular", "2026-10-17", "salary",
            "installment", now, requestedInstallments = 2, actualAmount = 83.47).apply(document)
        val edit = correction(paid, "installment", "2026-10-18") {
            it.copy(amount = 95.26, accountId = "savings", installmentCount = 1)
        }
        val intent = PendingCanonicalMutationIntent.fromMutation(edit, "correct-installment")
        assertEquals(edit, intent.asMutation())
        assertTrue(!intent.isSatisfiedBy(paid))
        val fixed = intent.asMutation().apply(paid)
        assertEquals("regular", raw(fixed).string("loanId"))
        for (key in listOf("id", "kind", "loanId", "source", "createdAt", "category", "subcategory")) {
            assertEquals(raw(paid)[key], raw(fixed)[key])
        }
        assertEquals(95.26, raw(fixed).number("amount")!!, 0.001)
        assertEquals(1.0, raw(fixed).number("installmentCount")!!, 0.001)
        assertEquals(200.0, fixed.canonicalLoanBalanceRows("2026-10-17").single { it.id == "regular" }.remaining, 0.001)
        val row = fixed.canonicalLoanBalanceRows("2026-10-18").single { it.id == "regular" }
        assertEquals(104.74, row.remaining, 0.001)
        assertEquals(1, row.remainingInstallments)
        assertEquals(900.0, fixed.accountBalances("2026-10-18").getValue("salary"), 0.001)
        assertEquals(104.74, fixed.accountBalances("2026-10-18").getValue("savings"), 0.001)
        assertEquals(95.26, fixed.monthlyFlow("2026-10").expense, 0.001)
        val history = fixed.canonicalLoanPaymentHistory().getValue("regular").single()
        assertEquals("installment", history.eventId)
        assertEquals(1, history.installmentCount)
        assertEquals(95.26, history.amount, 0.001)
        assertTrue(intent.isSatisfiedBy(fixed))
        assertEquals(fixed.raw, intent.asMutation().apply(fixed).raw)
        val next = PendingCanonicalMutationIntent.fromMutation(correction(fixed, "installment") {
            it.copy(amount = 96.0)
        }, "next-correction")
        assertEquals(listOf(intent, next), compactPendingMutationIntents(listOf(intent), next))
        val stale = paid.copy(raw = paid.raw.updated("state", paid.state.updated("events",
            JsonArray(listOf(raw(paid).updated("note", JsonPrimitive("Web changed note")))))))
        assertTrue(!intent.isSatisfiedBy(stale))
        assertTrue(runCatching { intent.asMutation().apply(stale) }.isFailure)
        for (bad in listOf(0.0, 95.261, 200.01)) assertTrue(runCatching {
            correction(paid, "installment") { it.copy(amount = bad) }.apply(paid)
        }.isFailure)
    }

    @Test fun earlierLoanCorrectionCannotConsumeLaterRecordedAmountOrCount() {
        val first = createCanonicalLoanPaymentMutation(document, "regular", "2026-10-17", "salary",
            "early", now, actualAmount = 70.0).apply(document)
        val both = createCanonicalLoanPaymentMutation(first, "regular", "2026-10-20", "salary",
            "later", now, actualAmount = 60.0).apply(first)
        assertTrue(runCatching { correction(both, "early") { it.copy(amount = 140.01) }.apply(both) }.isFailure)
        assertTrue(runCatching { correction(both, "early") { it.copy(installmentCount = 2) }.apply(both) }.isFailure)
        val fixed = correction(both, "early") { it.copy(amount = 125.0) }.apply(both)
        assertEquals(15.0, fixed.canonicalLoanBalanceRows().single { it.id == "regular" }.remaining, 0.001)
        assertEquals(0, fixed.canonicalLoanBalanceRows().single { it.id == "regular" }.remainingInstallments)
        assertEquals(2, fixed.canonicalLoanPaymentHistory().getValue("regular").size)
    }

    @Test fun selfLoanCorrectionRetainsKindAndLedgerSemantics() {
        val returned = createCanonicalLoanPaymentMutation(document, "help", "2026-10-17", "salary",
            "return-event", now, actualAmount = 60.0).apply(document)
        val returnEdit = correction(returned, "return-event") { it.copy(amount = 73.47) }
        val corrected = returnEdit.apply(returned)
        assertEquals("transfer", raw(corrected).string("kind"))
        assertNull(raw(corrected).number("installmentCount"))
        assertEquals(76.53, corrected.canonicalLoanBalanceRows().single { it.id == "help" }.remaining, 0.001)
        assertEquals(273.47, corrected.accountBalances("2026-10-17").getValue("savings"), 0.001)
        assertTrue(runCatching { returnEdit.copy(note = "Unrecognized").apply(returned) }.isFailure)
        assertTrue(runCatching { correction(returned, "return-event") {
            it.copy(toAccountId = "salary")
        }.apply(returned) }.isFailure)
        assertTrue(runCatching { EditCanonicalActivity("return-event", "Unrecognized", "", now)
            .apply(returned) }.isFailure)
        assertTrue(runCatching { EditCanonicalActivity("return-event", raw(returned).string("note").orEmpty(),
            "", now, date = "2026-10-19").apply(returned) }.isFailure)
    }

    @Test fun loanCorrectionsRequireUniqueCompatibleLoanAndIndependentKnownEvent() {
        val paid = createCanonicalLoanPaymentMutation(document, "regular", "2026-10-17", "salary",
            "installment", now, actualAmount = 50.0).apply(document)
        val event = raw(paid)
        val edit = correction(paid, "installment") { it.copy(amount = 51.0) }
        fun withRows(vararg rows: JsonObject) = paid.copy(raw = paid.raw.updated("state",
            paid.state.updated("events", JsonArray(rows.toList()))))
        val scheduled = paid.state.updated("scheduled", JsonArray(listOf(
            JsonObject(mapOf("completedEventId" to JsonPrimitive("installment"))))))
        val duplicateLoan = paid.state.updated("customLoans",
            JsonArray(listOf(requireNotNull(paid.canonicalLoanDefinition("regular")))))
        for (invalid in listOf(withRows(event, event),
            withRows(event.updated("recurringId", JsonPrimitive("recurring"))),
            withRows(event.updated("installmentCount", JsonPrimitive(1.5))),
            withRows(event.updated("loanId", JsonPrimitive("missing"))),
            paid.copy(raw = paid.raw.updated("state", scheduled)),
            paid.copy(raw = paid.raw.updated("state", duplicateLoan)),
        )) {
            assertTrue(invalid.correctableEventSnapshots().isEmpty())
            assertTrue(runCatching { edit.apply(invalid) }.isFailure)
        }
    }

    @Test fun fallbackPurposeAndZeroPresetUseActualPositiveAmount() {
        val mutation = createCanonicalLoanPaymentMutation(document,"legacy","2026-10-17",
            "salary","partial",now,actualAmount=12.34)
        val paid = mutation.apply(document)
        assertEquals("Άλλο",paid.canonicalEvents().single().category)
        assertNull(raw(paid).string("subcategory"))
        assertEquals(12.66,paid.canonicalLoanBalanceRows("2026-10-17").single { it.id=="legacy" }.remaining,0.001)
        val row = requireNotNull(document.canonicalLoanDefinition("legacy")).updated("installment",JsonPrimitive(0))
        val zero = document.copy(raw = document.raw.updated("state",
            document.state.updated("loanOverrides",JsonObject(mapOf("legacy" to row)))))
        assertEquals(0.0,zero.canonicalLoanInstallmentPaymentPlan("legacy",1,"2026-10-17")!!.amount,0.001)
        assertEquals(12.34,mutation.apply(zero).canonicalEvents().single().amount,0.001)
    }

    @Test fun pendingReplayRejectsDifferentReceiptAndChangedOutstandingOrInstallmentCount() {
        val first = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","first",now,actualAmount=83.47)
        val stale = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","stale",now,requestedInstallments=2,actualAmount=150.0)
        val pending = PendingCanonicalMutationIntent.fromMutation(first,"loan-intent")
        val paid = pending.asMutation().apply(document)
        assertTrue(pending.isSatisfiedBy(paid))
        assertEquals(paid.raw,pending.asMutation().apply(paid).raw)
        assertThrows(IllegalArgumentException::class.java) { stale.apply(paid) }
        val forged = paid.copy(raw = paid.raw.updated("state", paid.state.updated("events",
            JsonArray(listOf(raw(paid).updated("amount",JsonPrimitive(83.48)))))))
        assertTrue(!pending.isSatisfiedBy(forged))
        assertThrows(IllegalArgumentException::class.java) { pending.asMutation().apply(forged) }
        val duplicate = paid.copy(raw = paid.raw.updated("state",paid.state.updated("events",
            JsonArray(listOf(raw(paid),raw(paid))))))
        assertTrue(!pending.isSatisfiedBy(duplicate))
        assertThrows(IllegalArgumentException::class.java) { pending.asMutation().apply(duplicate) }
    }

    @Test fun exactConfirmedAmountAndCountAreRequiredWithoutRoundingOrSilentClamping() {
        for (invalid in listOf(null,0.0,-1.0,12.345,200.01,Double.NaN,Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
                    "salary","invalid",now,actualAmount=invalid)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
                "salary","invalid-count",now,requestedInstallments=3,actualAmount=100.0)
        }
    }

    @Test fun rejectsForgeryOverpaymentWrongAccountAndUnlinkedInstallmentCount() {
        fun bad(draft: CanonicalTransactionEntryDraft) = assertThrows(
            IllegalArgumentException::class.java
        ) { createCanonicalTransactionEntryMutation(document,draft,"invalid",now) }
        bad(CanonicalTransactionEntryDraft(kind="expense",date="2026-10-17",
            amount=100.0,accountId="salary",loanId="unknown",installmentCount=1))
        bad(CanonicalTransactionEntryDraft(kind="expense",date="2026-10-17",
            amount=200.01,accountId="salary",loanId="regular",installmentCount=1))
        bad(CanonicalTransactionEntryDraft(kind="expense",date="2026-10-17",
            amount=100.0,accountId="salary",installmentCount=1))
        bad(CanonicalTransactionEntryDraft(kind="transfer",date="2026-10-17",
            amount=60.0,fromAccountId="salary",toAccountId="salary",loanId="help",
            note="ΕΠΙΣΤΡΟΦΗ: ΒΟΗΘΕΙΑ"))
        bad(CanonicalTransactionEntryDraft(kind="card_payment",date="2026-10-17",
            amount=80.0,fromAccountId="salary",loanId="liability",
            cardId="unrelated-card",installmentCount=1))
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalLoanPaymentMutation(document,"help","2026-10-17",
                "salary","over-help",now,actualAmount=151.0)
        }
    }
}

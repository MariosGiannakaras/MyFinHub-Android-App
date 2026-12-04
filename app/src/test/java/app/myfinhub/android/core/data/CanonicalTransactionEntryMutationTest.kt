package app.myfinhub.android.core.data

import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.app.projectPendingUi
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalTransactionEntryMutationTest {
    private val document = transactionEntryFixture()
    private val now = "2026-09-02T10:00:00Z"

    private fun mixedDraft() = CanonicalTransactionEntryDraft(
        kind = "expense", date = "2026-09-02", amount = 20.0, category = "Τρόφιμα",
        funding = listOf(
            CanonicalPurchaseFundingDraft("account", "acc-cash", 12.35),
            CanonicalPurchaseFundingDraft("credit", "card-credit", 7.65),
        ),
    )

    private fun transferWithFee() = CanonicalTransactionEntryDraft(
        kind = "transfer", date = "2026-09-02", amount = 40.0,
        fromAccountId = "acc-main", toAccountId = "acc-cash",
        linkedFee = CanonicalLinkedFeeDraft(2.35, "Άλλο"),
    )

    @Test
    fun linkedTransferFeeCountsOnlyCommissionAndReplaysAtomically() {
        val mutation = createCanonicalTransactionEntryMutation(document, transferWithFee(), "transfer", now)
        val pending = PendingCanonicalMutationIntent.fromMutation(mutation, "transfer-intent")
        assertEquals(setOf("transfer", "transfer:fee"), pending.affectedTransactionIds)
        assertTrue(!pending.isSatisfiedBy(document))
        val result = pending.asMutation().apply(document)
        assertEquals(2, result.canonicalEvents().size)
        assertEquals(2.35, result.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(957.65, result.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(140.0, result.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        val group = requireNotNull(result.linkedFeeGroup("transfer"))
        assertTrue(group.matches(requireNotNull(result.linkedFeeGroup("transfer:fee"))))
        assertEquals("transfer", group.fee.string("feeForEventId"))
        assertEquals(result.raw, pending.asMutation().apply(result).raw)
        assertTrue(pending.isSatisfiedBy(result))

        val principalOnly = AppendCanonicalEvent(group.principal, now).apply(document)
        assertTrue(!pending.isSatisfiedBy(principalOnly))
        assertTrue(runCatching { pending.asMutation().apply(principalOnly) }.isFailure)
        assertTrue(runCatching { AppendCanonicalEvent(group.fee, now).apply(document) }.isFailure)
    }

    @Test
    fun linkedFeeGroupDateEditAndDeleteRetainBothIdentitiesAndRejectStaleReplay() {
        val result = createCanonicalTransactionEntryMutation(document, transferWithFee(), "transfer", now).apply(document)
        val group = requireNotNull(result.linkedFeeGroup("transfer"))
        val edit = EditCanonicalActivity("transfer", "Moved", "", "2026-09-03T10:00:00Z",
            date = "2026-09-03", expectedLinkedFee = group)
        val intent = PendingCanonicalMutationIntent.fromMutation(edit, "group-date")
        assertTrue(!intent.isSatisfiedBy(result))
        val edited = intent.asMutation().apply(result)
        assertEquals(setOf("2026-09-03"), edited.canonicalEvents().map { it.date }.toSet())
        assertEquals(group.ids, edited.canonicalEvents().map { it.id }.toSet())
        assertTrue(intent.isSatisfiedBy(edited))
        assertEquals(edited.raw, intent.asMutation().apply(edited).raw)
        assertTrue(runCatching { EditCanonicalActivity("transfer:fee", "Unsafe", "Άλλο", now,
            date = "2026-09-05").apply(result) }.isFailure)
        assertTrue(runCatching { DeleteCanonicalActivity("transfer", now).apply(result) }.isFailure)

        val stale = result.copy(raw = JsonObject(result.raw + ("state" to result.state.updated("events",
            JsonArray(listOf(group.principal, group.fee.updated("note", JsonPrimitive("Web changed fee"))))))))
        assertTrue(!intent.isSatisfiedBy(stale))
        assertTrue(runCatching { intent.asMutation().apply(stale) }.isFailure)

        val deleteGroup = requireNotNull(edited.linkedFeeGroup("transfer"))
        val deletion = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("transfer", now, deleteGroup), "delete-pair")
        val removed = deletion.asMutation().apply(edited)
        assertTrue(deletion.isSatisfiedBy(removed))
        assertEquals(setOf("transfer", "transfer:fee"), deletion.deletedTransactionIds)
        assertTrue(removed.canonicalEvents().isEmpty())
        assertEquals(document.accountBalances("2026-09-03"), removed.accountBalances("2026-09-03"))
        assertEquals(listOf(intent, deletion), compactPendingMutationIntents(listOf(intent), deletion))

        val feeOnly = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("transfer:fee", now, group), "delete-fee")
        val noFee = feeOnly.asMutation().apply(result)
        assertEquals(setOf("transfer:fee"), feeOnly.deletedTransactionIds)
        assertEquals(setOf("transfer", "transfer:fee"), feeOnly.affectedTransactionIds)
        assertTrue(feeOnly.isSatisfiedBy(noFee))
        assertEquals("transfer", noFee.canonicalEvents().single().id)
        assertEquals(0.0, noFee.monthlyFlow("2026-09").expense, 0.001)
    }

    @Test
    fun linkedFinancialCorrectionChangesBothLedgerRowsAndReplaysOneAtomicIntent() {
        val result = createCanonicalTransactionEntryMutation(document, transferWithFee(), "transfer", now).apply(document)
        val group = requireNotNull(result.linkedFeeGroup("transfer"))
        val original = requireNotNull(group.financialCorrectionFields())
        val correction = original.copy(principalFields = original.principalFields.copy(
            amount = 45.20, fromAccountId = "acc-cash", toAccountId = "acc-save"), feeAmount = 3.20)
        val mutation = EditCanonicalActivity("transfer:fee", "Corrected fee", "Μετακίνηση", "2026-09-03T10:00:00Z",
            date = "2026-09-03", expectedLinkedFee = group, linkedFeeCorrection = correction)
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "correct-pair")
        assertEquals(group.ids, intent.affectedTransactionIds)
        assertEquals(mutation, intent.asMutation())
        assertTrue(!intent.isSatisfiedBy(result))
        val fixed = intent.asMutation().apply(result)
        val edited = requireNotNull(fixed.linkedFeeGroup("transfer:fee"))
        assertEquals(group.ids, edited.ids)
        assertEquals(correction, edited.financialCorrectionFields())
        for (key in listOf("id", "kind", "createdAt", "source")) {
            assertEquals(group.principal[key], edited.principal[key])
            assertEquals(group.fee[key], edited.fee[key])
        }
        assertEquals(group.principal.string("note"), edited.principal.string("note"))
        assertEquals("Corrected fee", edited.fee.string("note"))
        assertEquals("transfer", edited.fee.string("feeForEventId"))
        assertEquals("acc-cash", edited.fee.string("accountId"))
        assertEquals("2026-09-03", edited.principal.string("date"))
        assertEquals("2026-09-03", edited.fee.string("date"))
        assertEquals(1000.0, fixed.accountBalances("2026-09-03").getValue("acc-main"), 0.001)
        assertEquals(51.60, fixed.accountBalances("2026-09-03").getValue("acc-cash"), 0.001)
        assertEquals(545.20, fixed.accountBalances("2026-09-03").getValue("acc-save"), 0.001)
        assertEquals(3.20, fixed.monthlyFlow("2026-09").expense, 0.001)
        assertTrue(intent.isSatisfiedBy(fixed))
        assertEquals(fixed.raw, intent.asMutation().apply(fixed).raw)
        val partial = fixed.copy(raw = JsonObject(fixed.raw + ("state" to fixed.state.updated("events",
            JsonArray(listOf(edited.principal, group.fee))))))
        assertTrue(!intent.isSatisfiedBy(partial))
        assertTrue(runCatching { intent.asMutation().apply(partial) }.isFailure)
        val stale = result.copy(raw = JsonObject(result.raw + ("state" to result.state.updated("events",
            JsonArray(listOf(group.principal, group.fee.updated("note", JsonPrimitive("Web edit"))))))))
        assertTrue(!intent.isSatisfiedBy(stale))
        assertTrue(runCatching { intent.asMutation().apply(stale) }.isFailure)
        for (bad in listOf(correction.copy(feeAmount = 0.0), correction.copy(feeAmount = 3.201),
            correction.copy(principalFields = correction.principalFields.copy(amount = 45.201)),
            correction.copy(principalFields = correction.principalFields.copy(toAccountId = "acc-cash")),
            correction.copy(principalFields = correction.principalFields.copy(fromAccountId = "missing")),
        )) assertTrue(runCatching { mutation.copy(linkedFeeCorrection = bad).apply(result) }.isFailure)
        val unknownFee = group.fee.updated("externalLink", JsonPrimitive("unknown"))
        val unknownGroup = CanonicalLinkedFeeGroup(group.principal, unknownFee)
        assertEquals(null, unknownGroup.financialCorrectionFields())
        assertTrue(runCatching { mutation.copy(expectedLinkedFee = null).apply(result) }.isFailure)
        val second = PendingCanonicalMutationIntent.fromMutation(mutation.copy(expectedLinkedFee = edited,
            date = "2026-09-04", linkedFeeCorrection = correction.copy(feeAmount = 4.0)), "second")
        assertEquals(listOf(intent, second), compactPendingMutationIntents(listOf(intent), second))
    }

    @Test
    fun linkedFinancialPaymentCorrectionExcludesOldPrincipalButNotFeeFromDatedDebt() {
        val purchased = appendOrdinary(document, "purchase", "card_purchase", 50.0, card = "card-credit")
        val result = createCanonicalTransactionEntryMutation(purchased,
            CanonicalTransactionEntryDraft(kind = "card_payment", date = "2026-09-02", amount = 20.0,
                fromAccountId = "acc-main", cardId = "card-credit", linkedFee = CanonicalLinkedFeeDraft(1.25, "Άλλο")),
            "payment", now).apply(purchased)
        val group = requireNotNull(result.linkedFeeGroup("payment"))
        val original = requireNotNull(group.financialCorrectionFields())
        val correction = original.copy(principalFields = original.principalFields.copy(amount = 49.0), feeAmount = 2.50)
        val mutation = EditCanonicalActivity("payment", group.principal.string("note").orEmpty(), "",
            "2026-09-03T10:00:00Z", expectedLinkedFee = group, linkedFeeCorrection = correction)
        val fixed = mutation.apply(result)
        assertEquals(1.0, fixed.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
        assertEquals(52.50, fixed.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(948.50, fixed.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "payment-edit")
        assertTrue(intent.isSatisfiedBy(fixed))
        assertEquals(fixed.raw, intent.asMutation().apply(fixed).raw)
        assertTrue(runCatching { mutation.copy(linkedFeeCorrection = correction.copy(
            principalFields = correction.principalFields.copy(amount = 50.01))).apply(result) }.isFailure)
        assertTrue(runCatching { mutation.copy(linkedFeeCorrection = correction.copy(
            principalFields = correction.principalFields.copy(fromAccountId = "acc-cash"))).apply(result) }.isFailure)
        assertTrue(runCatching { mutation.copy(date = "2026-09-01").apply(result) }.isFailure)
    }

    @Test
    fun linkedFinancialCorrectionRetainsExplicitStatementAllocation() {
        val configured = document.copy(raw = JsonObject(document.raw + ("state" to
            document.state.updated("cards", JsonArray(document.state.array("cards").map { row ->
                if ((row as? JsonObject)?.string("id") == "card-credit") JsonObject(row.jsonObject + mapOf(
                    "statementClosingDay" to JsonPrimitive(25), "statementDueDay" to JsonPrimitive(5),
                    "statementBoundaryRule" to JsonPrimitive("next-cycle"))) else row
            })))))
        val purchased = appendOrdinary(configured, "purchase", "card_purchase", 100.0, card = "card-credit")
        val statementId = canonicalCreditStatementId("card-credit", LocalDate.parse("2026-09-25"))
        // A later purchase supplies additional card debt, not additional debt to the selected statement.
        val nextCycle = appendOrdinary(purchased, "purchase-next", "card_purchase", 50.0, card = "card-credit",
            date = "2026-10-02")
        val paid = createCanonicalTransactionEntryMutation(nextCycle,
            CanonicalTransactionEntryDraft(kind = "card_payment", date = "2026-10-02", amount = 20.0,
                fromAccountId = "acc-main", cardId = "card-credit", statementId = statementId,
                linkedFee = CanonicalLinkedFeeDraft(1.25, "Άλλο")), "payment", now).apply(nextCycle)
        val group = requireNotNull(paid.linkedFeeGroup("payment"))
        val original = requireNotNull(group.financialCorrectionFields())
        val correction = original.copy(principalFields = original.principalFields.copy(amount = 90.0), feeAmount = 2.0)
        val mutation = EditCanonicalActivity("payment", group.principal.string("note").orEmpty(), "",
            "2026-10-03T10:00:00Z", expectedLinkedFee = group, linkedFeeCorrection = correction)
        val fixed = mutation.apply(paid)
        assertEquals(statementId, fixed.linkedFeeGroup("payment")?.principal?.string("statementId"))
        assertEquals(paid.state.array("creditStatements"), fixed.state.array("creditStatements"))
        assertEquals(60.0, fixed.creditDebtForCardAt("card-credit", "2026-10-02"), 0.001)
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "payment-statement-edit")
        assertTrue(intent.isSatisfiedBy(fixed))
        assertTrue(runCatching { mutation.copy(linkedFeeCorrection = correction.copy(
            principalFields = correction.principalFields.copy(amount = 100.01))).apply(paid) }.isFailure)
        assertTrue(runCatching { mutation.copy(linkedFeeCorrection = correction.copy(
            principalFields = correction.principalFields.copy(cardId = "card-debit"))).apply(paid) }.isFailure)
    }

    @Test
    fun linkedFeePendingProjectionMarksBothRowsButRestoresOnlyDeletedRows() {
        val today = LocalDate.parse("2026-09-02")
        val append = PendingCanonicalMutationIntent.fromMutation(
            createCanonicalTransactionEntryMutation(document, transferWithFee(), "transfer", now), "append-pair")
        val appended = append.asMutation().apply(document)
        val projected = projectPendingUi(projectCanonicalProduct(appended, today), document, listOf(append), today)
        assertEquals(setOf("transfer", "transfer:fee"),
            projected.activityState.items.filter { it.pendingSync }.map { it.id }.toSet())
        val group = requireNotNull(appended.linkedFeeGroup("transfer"))
        for (target in group.ids) {
            val delete = PendingCanonicalMutationIntent.fromMutation(DeleteCanonicalActivity(target, now, group), "delete")
            val removed = delete.asMutation().apply(appended)
            val pending = projectPendingUi(projectCanonicalProduct(removed, today), appended, listOf(delete), today)
            val items = pending.activityState.items.filter { it.id in group.ids }
            assertEquals(2, items.size)
            assertTrue(items.all { it.pendingSync })
            assertEquals(delete.deletedTransactionIds,
                items.filter { it.pendingLabel == "Εκκρεμεί διαγραφή" }.map { it.id }.toSet())
        }
    }

    @Test
    fun linkedFeeRejectsInvalidCategoryFractionalAmountAndDuplicatePair() {
        val draft = transferWithFee()
        for (invalid in listOf(
            draft.copy(linkedFee = CanonicalLinkedFeeDraft(2.351, "Άλλο")),
            draft.copy(linkedFee = CanonicalLinkedFeeDraft(0.0, "Άλλο")),
            draft.copy(linkedFee = CanonicalLinkedFeeDraft(2.35, "Missing")),
            draft.copy(kind = "income", accountId = "acc-main", fromAccountId = null, toAccountId = null),
        )) assertTrue(runCatching { createCanonicalTransactionEntryMutation(document, invalid, "invalid", now) }.isFailure)
        val mutation = createCanonicalTransactionEntryMutation(document, draft, "transfer", now)
        val result = mutation.apply(document)
        val group = requireNotNull(result.linkedFeeGroup("transfer"))
        val duplicate = result.copy(raw = JsonObject(result.raw + ("state" to result.state.updated("events",
            JsonArray(listOf(group.principal, group.fee, group.fee.updated("id", JsonPrimitive("duplicate"))))))))
        assertTrue(runCatching { mutation.apply(duplicate) }.isFailure)
        assertTrue(runCatching { DeleteCanonicalActivity("transfer", now, group).apply(duplicate) }.isFailure)
    }

    @Test
    fun linkedCreditPaymentFeeDoesNotReduceCardDebtOrDoubleCountPrincipal() {
        val purchased = createCanonicalTransactionEntryMutation(document,
            CanonicalTransactionEntryDraft(kind = "card_purchase", date = "2026-09-02", amount = 50.0,
                cardId = "card-credit", category = "Τρόφιμα"), "purchase", now).apply(document)
        val payment = createCanonicalTransactionEntryMutation(purchased,
            CanonicalTransactionEntryDraft(kind = "card_payment", date = "2026-09-02", amount = 20.0,
                fromAccountId = "acc-main", cardId = "card-credit", linkedFee = CanonicalLinkedFeeDraft(1.25, "Άλλο")),
            "payment", now)
        val result = payment.apply(purchased)
        assertEquals(30.0, result.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
        assertEquals(51.25, result.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(978.75, result.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(3, result.canonicalEvents().size)
        assertEquals(result.raw, payment.apply(result).raw)
        val group = requireNotNull(result.linkedFeeGroup("payment"))
        assertTrue(runCatching {
            EditCanonicalActivity("payment", "Moved", "", now,
                date = "2026-09-01", expectedLinkedFee = group).apply(result)
        }.isFailure)
    }

    @Test
    fun mixedFundingIsOneExpenseAndReplayDoesNotDuplicateIt() {
        val mutation = createCanonicalTransactionEntryMutation(document, mixedDraft(), "mixed", now)
        val pending = PendingCanonicalMutationIntent.fromMutation(mutation, "intent-mixed")
        val result = pending.asMutation().apply(document)
        val event = result.canonicalEvents().single()
        assertEquals("mixed", event.id)
        assertEquals("expense", event.kind)
        assertEquals("acc-cash", event.accountId)
        assertEquals("card-credit", event.cardId)
        assertEquals(listOf(-12.35, -7.65), event.legs.map { it.amount })
        assertEquals(mixedDraft().funding, event.funding)
        assertEquals(20.0, result.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(87.65, result.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(7.65, result.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
        assertEquals(result.raw, pending.asMutation().apply(result).raw)

        val edited = EditCanonicalActivity("mixed", "New description", "Άλλο", now).apply(result)
        assertEquals(event.funding, edited.canonicalEvents().single().funding)
        assertEquals(event.legs, edited.canonicalEvents().single().legs)
        val deleted = DeleteCanonicalActivity("mixed", now).apply(edited)
        assertTrue(deleted.canonicalEvents().isEmpty())
        assertEquals(document.accountBalances("2026-09-02"), deleted.accountBalances("2026-09-02"))
        assertEquals(0.0, deleted.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
    }

    @Test
    fun mixedFundingReceiptCannotAcknowledgeDifferentAllocationWithSameTotalAndId() {
        val requested = createCanonicalTransactionEntryMutation(document, mixedDraft(), "mixed", now)
        val pending = PendingCanonicalMutationIntent.fromMutation(
            requested, "mixed-conflict", PendingMutationSyncState.NEEDS_REVIEW)
        val committed = requested.apply(document)
        assertTrue(pending.isSatisfiedBy(committed))
        assertEquals(committed.raw, pending.asMutation().apply(committed).raw)

        val changed = mixedDraft().copy(funding = listOf(
            CanonicalPurchaseFundingDraft("account", "acc-cash", 12.36),
            CanonicalPurchaseFundingDraft("credit", "card-credit", 7.64),
        ))
        val conflicting = createCanonicalTransactionEntryMutation(document, changed, "mixed", now).apply(document)
        assertTrue(!pending.isSatisfiedBy(conflicting))
        assertEquals(listOf(pending), reconcileSatisfiedPendingMutations(conflicting, listOf(pending)))
        assertTrue(runCatching { pending.asMutation().apply(conflicting) }.isFailure)
    }

    @Test
    fun mixedFundingRejectsDuplicateUnknownCardOrFractionalAmountsAndStaleReplay() {
        val valid = mixedDraft()
        listOf(
            valid.copy(amount = 20.01),
            valid.copy(funding = listOf(valid.funding.first(), valid.funding.first())),
            valid.copy(funding = listOf(valid.funding.first(), valid.funding.last().copy(sourceId = "card-debit"))),
            valid.copy(funding = listOf(valid.funding.first().copy(amount = 12.351), valid.funding.last())),
            valid.copy(funding = listOf(valid.funding.first().copy(sourceId = "missing"), valid.funding.last())),
            valid.copy(accountId = "acc-main"),
            valid.copy(kind = "split"),
        ).forEachIndexed { index, draft ->
            assertTrue("invalid draft $index", runCatching {
                createCanonicalTransactionEntryMutation(document, draft, "invalid-$index", now)
            }.isFailure)
        }
        val immutable = createCanonicalTransactionEntryMutation(document, valid, "stale", now)
        val cards = document.state.array("cards")
        val stale = document.copy(raw = JsonObject(document.raw + ("state" to JsonObject(
            document.state + ("cards" to JsonArray(cards.map {
                val row = it as JsonObject
                if (row.string("id") == "card-credit") JsonObject(row + ("active" to JsonPrimitive(false))) else row
            }))
        ))))
        assertTrue(runCatching { immutable.apply(stale) }.isFailure)
        assertEquals(0, stale.canonicalEvents().size)
    }

    @Test
    fun correctMixedExpenseReplacesLedgerExactlyOnceAndPendingReceiptChecksFinancialFields() {
        val original = createCanonicalTransactionEntryMutation(document, mixedDraft(), "mixed", now).apply(document)
        val snapshot = original.state.array("events").single() as JsonObject
        val correction = CanonicalExpenseCorrection(snapshot, listOf(
            CanonicalPurchaseFundingDraft("account", "acc-main", 30.25),
            CanonicalPurchaseFundingDraft("credit", "card-credit", 9.75),
        ))
        val pending = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("mixed", snapshot.string("note").orEmpty(), "Τρόφιμα",
                "2026-09-02T11:00:00Z", expenseCorrection = correction), "correct-mixed")
        assertTrue(!pending.isSatisfiedBy(original))
        val result = pending.asMutation().apply(original)
        assertTrue(pending.isSatisfiedBy(result))
        assertEquals(result.raw, pending.asMutation().apply(result).raw)
        val event = result.canonicalEvents().single()
        assertEquals("mixed", event.id)
        assertEquals(40.0, event.amount, 0.001)
        assertEquals(correction.sources, event.funding)
        assertEquals(40.0, result.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(100.0, result.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(969.75, result.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(9.75, result.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
        val updated = result.state.array("events").single() as JsonObject
        assertEquals(snapshot["createdAt"], updated["createdAt"])
        assertEquals(snapshot["source"], updated["source"])

        val normalized = updated.updated("amount", JsonPrimitive(40))
        assertTrue(sameExpenseSnapshot(updated, normalized))
        val nextPending = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("mixed", "Metadata only", "Άλλο", now), "later-edit")
        assertEquals(listOf(pending, nextPending),
            compactPendingMutationIntents(listOf(pending), nextPending))

        val single = EditCanonicalActivity("mixed", "Corrected", "Άλλο", "2026-09-02T12:00:00Z",
            expenseCorrection = CanonicalExpenseCorrection(updated,
                listOf(CanonicalPurchaseFundingDraft("account", "acc-cash", 18.0))))
            .apply(result)
        assertTrue(single.canonicalEvents().single().funding.isEmpty())
        assertEquals(null, single.canonicalEvents().single().cardId)
        assertEquals(18.0, single.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(82.0, single.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(0.0, single.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
        assertTrue(!pending.isSatisfiedBy(single))
        assertTrue(runCatching { pending.asMutation().apply(single) }.isFailure)
    }

    @Test
    fun expenseCorrectionRejectsStaleDeletedLinkedDuplicateAndInvalidSources() {
        val original = createCanonicalTransactionEntryMutation(document, mixedDraft(), "mixed", now).apply(document)
        val snapshot = original.state.array("events").single() as JsonObject
        fun changed(events: List<JsonObject>) = original.copy(raw = JsonObject(original.raw +
            ("state" to original.state.updated("events", JsonArray(events)))))
        val mutation = EditCanonicalActivity("mixed", "Corrected", "Άλλο", "2026-09-02T11:00:00Z",
            expenseCorrection = CanonicalExpenseCorrection(snapshot, mixedDraft().funding))
        val linked = snapshot.updated("feeForEventId", JsonPrimitive("transfer"))
        val recurring = snapshot.updated("recurringId", JsonPrimitive("recurring"))
        val stale = snapshot.updated("note", JsonPrimitive("Changed on Web"))
        listOf(changed(emptyList()), changed(listOf(snapshot, snapshot)),
            changed(listOf(linked)), changed(listOf(recurring)), changed(listOf(stale))).forEach {
            assertTrue(runCatching { mutation.apply(it) }.isFailure)
            assertTrue(!PendingCanonicalMutationIntent.fromMutation(mutation, "correct")
                .isSatisfiedBy(it))
        }
        listOf(
            listOf(CanonicalPurchaseFundingDraft("credit", "card-credit", 20.0)),
            listOf(CanonicalPurchaseFundingDraft("account", "missing", 20.0)),
            listOf(CanonicalPurchaseFundingDraft("account", "acc-main", 20.001)),
            listOf(CanonicalPurchaseFundingDraft("account", "acc-main", 0.0)),
            listOf(mixedDraft().funding.first(), mixedDraft().funding.first()),
        ).forEach { invalid ->
            assertTrue(runCatching { mutation.copy(expenseCorrection =
                CanonicalExpenseCorrection(snapshot, invalid)).apply(original) }.isFailure)
        }
    }

    @Test
    fun singleAccountExpenseCanBecomeMixedWithoutChangingEventId() {
        val original = createCanonicalTransactionEntryMutation(document, mixedDraft().copy(
            funding = emptyList(), accountId = "acc-main"), "ordinary", now).apply(document)
        val snapshot = original.state.array("events").single() as JsonObject
        val corrected = EditCanonicalActivity("ordinary", "Mixed now", "Άλλο", "2026-09-02T11:00:00Z",
            expenseCorrection = CanonicalExpenseCorrection(snapshot, mixedDraft().funding)).apply(original)
        assertEquals("ordinary", corrected.canonicalEvents().single().id)
        assertEquals(mixedDraft().funding, corrected.canonicalEvents().single().funding)
        assertEquals(20.0, corrected.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(1000.0, corrected.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(87.65, corrected.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
    }

    @Test
    fun twoRealAccountSourcesDoNotCreateCreditDebt() {
        val draft = mixedDraft().copy(funding = listOf(
            CanonicalPurchaseFundingDraft("account", "acc-cash", 12.35),
            CanonicalPurchaseFundingDraft("account", "acc-main", 7.65),
        ))
        val result = createCanonicalTransactionEntryMutation(document, draft, "two-accounts", now).apply(document)
        assertEquals(null, result.canonicalEvents().single().cardId)
        assertEquals(992.35, result.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(20.0, result.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(0.0, result.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
    }

    @Test
    fun incomeAndRefund_creditAssetButHaveDifferentFlowSemantics() {
        val income = event(
            CanonicalTransactionEntryDraft(
                kind = "income",
                date = "2026-09-02",
                amount = 100.0,
                category = "Μισθός",
                accountId = "acc-main",
            ),
            "evt-income",
        )
        val refund = event(
            CanonicalTransactionEntryDraft(
                kind = "refund",
                date = "2026-09-02",
                amount = 20.0,
                category = "Τρόφιμα",
                accountId = "acc-main",
            ),
            "evt-refund",
        )

        assertEquals(100.0, income.legs.single().amount, 0.001)
        assertEquals(20.0, refund.legs.single().amount, 0.001)
        val withIncome = createCanonicalTransactionEntryMutation(document, draftFor(income), "stable-income", now).apply(document)
        val withBoth = createCanonicalTransactionEntryMutation(withIncome, draftFor(refund), "stable-refund", now).apply(withIncome)
        val flow = withBoth.monthlyFlow("2026-09")
        assertEquals(100.0, flow.income, 0.001)
        assertEquals(0.0, flow.expense, 0.001)
        assertEquals(20.0, flow.refunds, 0.001)
    }

    @Test
    fun withdrawalAndSaving_moveAssetsWithoutCreatingExpense() {
        val withdrawalMutation = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "withdrawal",
                date = "2026-09-02",
                amount = 50.0,
                fromAccountId = "acc-main",
                toAccountId = "acc-cash",
            ),
            "evt-withdrawal",
            now,
        )
        val afterWithdrawal = withdrawalMutation.apply(document)
        val savingMutation = createCanonicalTransactionEntryMutation(
            afterWithdrawal,
            CanonicalTransactionEntryDraft(
                kind = "saving_cash_offset",
                date = "2026-09-02",
                amount = 75.0,
                fromAccountId = "acc-main",
                toAccountId = "acc-save",
            ),
            "evt-saving",
            now,
        )
        val result = savingMutation.apply(afterWithdrawal)
        val withdrawal = result.canonicalEvents().first { it.id == "evt-withdrawal" }
        val saving = result.canonicalEvents().first { it.id == "evt-saving" }

        assertEquals(listOf(-50.0, 50.0), withdrawal.legs.map { it.amount })
        assertEquals(listOf(-75.0, 75.0), saving.legs.map { it.amount })
        assertEquals(75.0, saving.savingAmount, 0.001)
        val flow = result.monthlyFlow("2026-09")
        assertEquals(0.0, flow.expense, 0.001)
        assertEquals(75.0, flow.saving, 0.001)
    }

    @Test
    fun lendingAndRepayment_adjustReceivableInOppositeDirections() {
        val afterLending = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "lending",
                date = "2026-09-02",
                amount = 80.0,
                accountId = "acc-main",
                person = "Άννα",
                expectedReturnDate = "2026-10-01",
            ),
            "evt-lend",
            now,
        ).apply(document)
        val result = createCanonicalTransactionEntryMutation(
            afterLending,
            CanonicalTransactionEntryDraft(
                kind = "repayment",
                date = "2026-09-02",
                amount = 30.0,
                accountId = "acc-main",
                person = "Άννα",
            ),
            "evt-repay",
            now,
        ).apply(afterLending)
        val lending = result.canonicalEvents().first { it.id == "evt-lend" }
        val repayment = result.canonicalEvents().first { it.id == "evt-repay" }

        assertEquals(-80.0, lending.legs.single().amount, 0.001)
        assertEquals(80.0, lending.receivableDelta, 0.001)
        assertEquals(30.0, repayment.legs.single().amount, 0.001)
        assertEquals(-30.0, repayment.receivableDelta, 0.001)
        assertEquals(50.0, result.lendingOutstandingForPerson("Άννα"), 0.001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun cardPurchaseCannotResolveDuplicateActiveCardAtWriteBoundary() {
        val rows = document.state.array("cards")
        val source = document.copy(raw = JsonObject(document.raw + ("state" to JsonObject(
            document.state + ("cards" to JsonArray(rows + rows.first()))
        ))))
        createCanonicalTransactionEntryMutation(source, CanonicalTransactionEntryDraft(
            kind = "card_purchase", date = "2026-09-02", amount = 5.0, cardId = "card-credit",
        ), "unsafe-duplicate-card", now)
    }

    @Test(expected = IllegalArgumentException::class)
    fun cardPurchaseCannotResolveArchivedIdCollisionAtWriteBoundary() {
        val rows = document.state.array("cards")
        val archived = JsonObject((rows.first() as JsonObject) + ("active" to JsonPrimitive(false)))
        val source = document.copy(raw = JsonObject(document.raw + ("state" to JsonObject(
            document.state + ("cards" to JsonArray(rows + archived))
        ))))
        createCanonicalTransactionEntryMutation(source, CanonicalTransactionEntryDraft(
            kind = "card_purchase", date = "2026-09-02", amount = 5.0, cardId = "card-credit",
        ), "unsafe-archived-card", now)
    }

    @Test(expected = IllegalArgumentException::class)
    fun expenseCannotResolveDuplicatePaymentAccountAtWriteBoundary() {
        val rows = document.seed.array("accounts")
        val source = document.copy(raw = JsonObject(document.raw + ("seed" to JsonObject(
            document.seed + ("accounts" to JsonArray(rows + rows.first()))
        ))))
        createCanonicalTransactionEntryMutation(source, CanonicalTransactionEntryDraft(
            kind = "expense", date = "2026-09-02", amount = 5.0, accountId = "acc-main",
        ), "unsafe-duplicate-account", now)
    }

    @Test
    fun cardPurchaseAndPayment_useExplicitCardAndCreditLiability() {
        val afterPurchase = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "card_purchase",
                date = "2026-09-02",
                amount = 42.5,
                category = "Τρόφιμα",
                cardId = "card-credit",
            ),
            "evt-card-purchase",
            now,
        ).apply(document)
        val result = createCanonicalTransactionEntryMutation(
            afterPurchase,
            CanonicalTransactionEntryDraft(
                kind = "card_payment",
                date = "2026-09-02",
                amount = 20.0,
                fromAccountId = "acc-main",
                cardId = "card-credit",
            ),
            "evt-card-payment",
            now,
        ).apply(afterPurchase)
        val purchase = result.canonicalEvents().first { it.id == "evt-card-purchase" }
        val payment = result.canonicalEvents().first { it.id == "evt-card-payment" }

        assertEquals("card-credit", purchase.cardId)
        assertEquals(CREDIT_ACCOUNT_ID, purchase.legs.single().accountId)
        assertEquals(-42.5, purchase.creditDelta, 0.001)
        assertEquals("card-credit", payment.cardId)
        assertEquals(listOf("acc-main", CREDIT_ACCOUNT_ID), payment.legs.map { it.accountId })
        assertEquals(listOf(-20.0, 20.0), payment.legs.map { it.amount })
        assertEquals(20.0, payment.creditDelta, 0.001)
        assertEquals(22.5, result.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
    }

    @Test
    fun reconciliation_recordsOnlyDifferenceFromCalculatedBalance() {
        val mutation = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "reconciliation",
                date = "2026-09-02",
                actualBalance = 1_035.25,
                accountId = "acc-main",
                reconciliationReview = document.manualReconciliationPreview("acc-main", "2026-09-02", 103525),
            ),
            "evt-reconcile",
            now,
        )
        val result = mutation.apply(document)
        val event = result.canonicalEvents().first { it.id == "evt-reconcile" }

        assertEquals(35.25, event.amount, 0.001)
        assertEquals(35.25, event.legs.single().amount, 0.001)
        assertEquals(0.0, result.monthlyFlow("2026-09").income, 0.001)
        assertEquals(0.0, result.monthlyFlow("2026-09").expense, 0.001)
    }

    @Test
    fun split_derivesParentAmountFromPartsAndKeepsPartCategories() {
        val mutation = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "split",
                date = "2026-09-02",
                accountId = "acc-main",
                parts = listOf(
                    CanonicalTransactionSplitDraft("part-1", "Market", "Τρόφιμα", "Σούπερ μάρκετ", 10.10),
                    CanonicalTransactionSplitDraft("part-2", "Parking", "Μετακίνηση", amount = 4.90),
                ),
            ),
            "evt-split",
            now,
        )
        val once = mutation.apply(document)
        val twice = mutation.apply(once)
        val event = once.canonicalEvents().first { it.id == "evt-split" }

        assertEquals(15.0, event.amount, 0.001)
        assertEquals(-15.0, event.legs.single().amount, 0.001)
        assertEquals(listOf("Τρόφιμα", "Μετακίνηση"), event.parts.map { it.category })
        assertEquals("Σούπερ μάρκετ", event.parts.first().subcategory)
        assertEquals(1, twice.canonicalEvents().count { it.id == "evt-split" })
    }

    @Test
    fun splitBlankCategoriesDefaultToWebOtherWithoutLosingCentsOrReplaySafety() {
        val mutation = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "split", date = "2026-09-02", accountId = "acc-main",
                parts = listOf(
                    CanonicalTransactionSplitDraft("fallback-1", "  Καφές  ", "", amount = 1.005),
                    CanonicalTransactionSplitDraft("fallback-2", " Σνακ ", "  ", amount = 2.675),
                    CanonicalTransactionSplitDraft("valid", "Market", " Τρόφιμα ", amount = 3.00),
                ),
            ),
            "evt-default-categories",
            now,
        )
        val applied = mutation.apply(document)
        val event = applied.canonicalEvents().single { it.id == "evt-default-categories" }
        assertEquals(6.69, event.amount, 0.001)
        assertEquals(-6.69, event.legs.single().amount, 0.001)
        assertEquals(listOf("Άλλο", "Άλλο", "Τρόφιμα"),
            event.parts.map { it.category })
        assertEquals(listOf("Καφές", "Σνακ", "Market"),
            event.parts.map { it.label })
        assertEquals(3.69, applied.categoryTotals("2026-09")["Άλλο"]!!, 0.001)
        assertEquals(3.00, applied.categoryTotals("2026-09")["Τρόφιμα"]!!, 0.001)
        assertEquals(applied.raw, mutation.apply(applied).raw)
    }

    @Test(expected = IllegalArgumentException::class)
    fun lending_rejectsExpectedReturnBeforeTransactionDate() {
        createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "lending",
                date = "2026-09-02",
                amount = 10.0,
                accountId = "acc-main",
                person = "Άννα",
                expectedReturnDate = "2026-09-01",
            ),
            "evt-invalid-date",
            now,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun repayment_rejectsPersonWithoutOutstandingDebt() {
        createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "repayment",
                date = "2026-09-02",
                amount = 10.0,
                accountId = "acc-main",
                person = "Άννα",
            ),
            "evt-no-person-debt",
            now,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun repayment_rejectsAmountAbovePersonOutstanding() {
        val afterLending = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "lending",
                date = "2026-09-02",
                amount = 20.0,
                accountId = "acc-main",
                person = "Άννα",
            ),
            "evt-lend-limit",
            now,
        ).apply(document)

        createCanonicalTransactionEntryMutation(
            afterLending,
            CanonicalTransactionEntryDraft(
                kind = "repayment",
                date = "2026-09-02",
                amount = 20.02,
                accountId = "acc-main",
                person = "Άννα",
            ),
            "evt-over-repay",
            now,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun cardPayment_rejectsCardWithoutOutstandingDebt() {
        createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "card_payment",
                date = "2026-09-02",
                amount = 10.0,
                fromAccountId = "acc-main",
                cardId = "card-credit",
            ),
            "evt-no-card-debt",
            now,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun cardPayment_rejectsAmountAboveCardDebt() {
        val afterPurchase = createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "card_purchase",
                date = "2026-09-02",
                amount = 10.0,
                cardId = "card-credit",
            ),
            "evt-card-limit",
            now,
        ).apply(document)

        createCanonicalTransactionEntryMutation(
            afterPurchase,
            CanonicalTransactionEntryDraft(
                kind = "card_payment",
                date = "2026-09-02",
                amount = 10.02,
                fromAccountId = "acc-main",
                cardId = "card-credit",
            ),
            "evt-over-card-payment",
            now,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun cardPayment_rejectsUnknownCardInsteadOfChoosingAnotherOne() {
        createCanonicalTransactionEntryMutation(
            document,
            CanonicalTransactionEntryDraft(
                kind = "card_payment",
                date = "2026-09-02",
                amount = 10.0,
                fromAccountId = "acc-main",
                cardId = "missing-card",
            ),
            "evt-invalid-card",
            now,
        )
    }

    private fun splitForCorrection(): CanonicalFinanceDocument =
        createCanonicalTransactionEntryMutation(document, CanonicalTransactionEntryDraft(
            kind = "split", date = "2026-09-02", accountId = "acc-main", note = "Αγορές",
            parts = listOf(
                CanonicalTransactionSplitDraft("part-1", "Market", "Τρόφιμα", "Σούπερ μάρκετ", 10.10),
                CanonicalTransactionSplitDraft("part-2", "Parking", "Μετακίνηση", amount = 4.90),
            ),
        ), "split-edit", now).apply(document)

    @Test
    fun splitCorrectionDerivesOneExpensePreservesIdsAndRebuildsCategoryAndAccountEffects() {
        val existing = splitForCorrection()
        val snapshot = requireNotNull(existing.uniqueCorrectableEvent("split-edit"))
        val original = requireNotNull(canonicalEventCorrectionFields(snapshot))
        val parts = listOf(original.parts[0].copy(amount = 12.35),
            original.parts[1].copy(category = "Άλλο", amount = 7.65),
            CanonicalTransactionSplitDraft("part-3", "Καφές", "Τρόφιμα", amount = 0.30))
        val edit = ordinaryEdit(existing, "split-edit") { it.copy(amount = 20.30, accountId = "acc-cash", parts = parts) }
        val intent = PendingCanonicalMutationIntent.fromMutation(edit, "split-correction")
        assertTrue(!intent.isSatisfiedBy(existing))
        val corrected = intent.asMutation().apply(existing)
        val actual = requireNotNull(corrected.uniqueCorrectableEvent("split-edit"))
        assertEquals(1, corrected.canonicalEvents().size)
        for (key in listOf("id", "kind", "createdAt", "source")) assertEquals(snapshot[key], actual[key])
        assertEquals(parts, canonicalEventCorrectionFields(actual)?.parts)
        assertEquals(1000.0, corrected.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(79.70, corrected.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(20.30, corrected.monthlyFlow("2026-09").expense, 0.001)
        val item = projectCanonicalProduct(corrected, LocalDate.parse("2026-09-02")).activityState.items.single()
        assertEquals(listOf(12.35, 7.65, 0.30), item.splitParts.map { it.amount })
        assertEquals(12.65, requireNotNull(item.categoryContributions).getValue("Τρόφιμα"), 0.001)
        assertEquals(7.65, requireNotNull(item.categoryContributions).getValue("Άλλο"), 0.001)
        assertTrue(intent.isSatisfiedBy(corrected))
        assertEquals(corrected.raw, intent.asMutation().apply(corrected).raw)
        val next = PendingCanonicalMutationIntent.fromMutation(ordinaryEdit(corrected,"split-edit") {
            it.copy(amount = 20.0, parts = it.parts.take(2))
        }, "split-remove")
        assertEquals(listOf(intent, next), compactPendingMutationIntents(listOf(intent), next))
        val removed = next.asMutation().apply(corrected)
        assertEquals(2, removed.canonicalEvents().single().parts.size)
        assertTrue(!intent.isSatisfiedBy(removed))
        assertTrue(runCatching { intent.asMutation().apply(removed) }.isFailure)
        assertTrue(next.isSatisfiedBy(removed))
        val deleted = DeleteCanonicalActivity("split-edit", now).apply(removed)
        assertEquals(0.0, deleted.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(100.0, deleted.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
    }

    @Test
    fun splitCorrectionRejectsSubcentDuplicateMissingSourceMismatchedTotalAndMalformedHistory() {
        val existing = splitForCorrection()
        val snapshot = requireNotNull(existing.uniqueCorrectableEvent("split-edit"))
        val fields = requireNotNull(canonicalEventCorrectionFields(snapshot))
        val invalid = listOf(
            fields.copy(amount = 15.01),
            fields.copy(accountId = "unknown", amount = 15.0),
            fields.copy(parts = listOf(fields.parts.first(), fields.parts.first()), amount = 20.20),
            fields.copy(parts = listOf(fields.parts.first()), amount = 10.10),
            fields.copy(parts = listOf(fields.parts.first().copy(amount = 10.101), fields.parts.last())),
            fields.copy(parts = listOf(fields.parts.first().copy(amount = 0.0), fields.parts.last()), amount = 4.90),
            fields.copy(cardId = "card-credit"),
        )
        invalid.forEach { bad ->
            assertTrue(runCatching { ordinaryEdit(existing, "split-edit") { bad }.apply(existing) }.isFailure)
        }
        fun altered(event: JsonObject) = existing.copy(raw = JsonObject(existing.raw +
            ("state" to existing.state.updated("events", JsonArray(listOf(event))))))
        val malformed = altered(snapshot.updated("amount", JsonPrimitive(15.01)))
        assertTrue(malformed.correctableEventSnapshots().isEmpty())
        val linked = altered(snapshot.updated("recurringId", JsonPrimitive("repeat")))
        assertTrue(linked.correctableEventSnapshots().isEmpty())
        val stale = altered(snapshot.updated("note", JsonPrimitive("Web αλλαγή")))
        val intent = PendingCanonicalMutationIntent.fromMutation(ordinaryEdit(existing, "split-edit") {
            it.copy(amount = 16.0, parts = listOf(it.parts.first().copy(amount = 11.10), it.parts.last()))
        }, "split-stale")
        assertTrue(!intent.isSatisfiedBy(stale))
        assertTrue(runCatching { intent.asMutation().apply(stale) }.isFailure)
    }

    private fun appendOrdinary(
        source: CanonicalFinanceDocument, id: String, kind: String, amount: Double,
        account: String? = null, from: String? = null, to: String? = null,
        card: String? = null, person: String? = null, due: String? = null,
        savingSource: String? = null, date: String = "2026-09-02",
        statementId: String? = null,
    ) = createCanonicalTransactionEntryMutation(source, CanonicalTransactionEntryDraft(
        kind = kind, date = date, amount = amount, accountId = account, fromAccountId = from,
        toAccountId = to, cardId = card, person = person, expectedReturnDate = due,
        savingSource = savingSource, statementId = statementId,
    ), id, now).apply(source)

    private fun ordinaryEdit(
        source: CanonicalFinanceDocument, id: String,
        date: String? = null,
        change: (CanonicalEventCorrectionFields) -> CanonicalEventCorrectionFields,
    ): EditCanonicalActivity {
        val original = requireNotNull(source.uniqueCorrectableEvent(id))
        return EditCanonicalActivity(id, original.string("note").orEmpty(),
            original.string("category").orEmpty(), "2026-09-03T10:00:00Z",
            date = date, subcategory = original.string("subcategory"),
            eventCorrection = CanonicalEventCorrection(original,
                change(requireNotNull(canonicalEventCorrectionFields(original)))))
    }

    @Test
    fun ordinaryIncomeRefundAndTransferCorrectionsReplaceOnlyTheirOriginalLedgerEffects() {
        val income = appendOrdinary(document, "income", "income", 20.0, account = "acc-main")
        val edit = ordinaryEdit(income, "income") { it.copy(amount = 31.23, accountId = "acc-cash") }
        val intent = PendingCanonicalMutationIntent.fromMutation(edit, "income-edit")
        assertTrue(!intent.isSatisfiedBy(income))
        val fixed = intent.asMutation().apply(income)
        val original = requireNotNull(income.uniqueCorrectableEvent("income"))
        val corrected = requireNotNull(fixed.uniqueCorrectableEvent("income"))
        for (key in listOf("id", "kind", "createdAt", "source")) assertEquals(original[key], corrected[key])
        assertEquals(1000.0, fixed.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(131.23, fixed.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(31.23, fixed.monthlyFlow("2026-09").income, 0.001)
        assertTrue(intent.isSatisfiedBy(fixed))
        assertEquals(fixed.raw, intent.asMutation().apply(fixed).raw)
        val second = PendingCanonicalMutationIntent.fromMutation(
            ordinaryEdit(fixed, "income") { it.copy(amount = 32.0) }, "second-edit")
        assertEquals(listOf(intent, second), compactPendingMutationIntents(listOf(intent), second))
        val stale = second.asMutation().apply(fixed)
        assertTrue(!intent.isSatisfiedBy(stale))
        assertTrue(runCatching { intent.asMutation().apply(stale) }.isFailure)
        assertTrue(runCatching {
            ordinaryEdit(income, "income") { it.copy(amount = 20.001) }.apply(income)
        }.isFailure)

        val refund = appendOrdinary(fixed, "refund", "refund", 10.0, account = "acc-main")
        val refundFixed = ordinaryEdit(refund, "refund") {
            it.copy(amount = 14.5, accountId = "acc-cash")
        }.apply(refund)
        assertEquals(14.5, refundFixed.monthlyFlow("2026-09").refunds, 0.001)
        val transfer = appendOrdinary(refundFixed, "transfer", "transfer", 40.0,
            from = "acc-main", to = "acc-save")
        val transferFixed = ordinaryEdit(transfer, "transfer") {
            it.copy(amount = 51.23, toAccountId = "acc-cash")
        }.apply(transfer)
        assertEquals(948.77, transferFixed.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(500.0, transferFixed.accountBalances("2026-09-02").getValue("acc-save"), 0.001)
        assertEquals(196.96, transferFixed.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(0.0, transferFixed.monthlyFlow("2026-09").expense, 0.001)
        assertEquals(setOf("income", "refund", "transfer"), transferFixed.correctableEventSnapshots().keys)
    }

    @Test
    fun ordinaryWithdrawalAndSavingCorrectionKeepRouteAndSavingProvenance() {
        val withdrawal = appendOrdinary(document, "withdraw", "withdrawal", 10.0,
            from = "acc-main", to = "acc-cash")
        assertTrue(runCatching {
            ordinaryEdit(withdrawal, "withdraw") { it.copy(toAccountId = "acc-save") }.apply(withdrawal)
        }.isFailure)
        val fixed = ordinaryEdit(withdrawal, "withdraw") { it.copy(amount = 20.0) }.apply(withdrawal)
        val saving = appendOrdinary(fixed, "saving", "saving_cash_offset", 25.0,
            from = "acc-main", to = "acc-save", savingSource = "pay_and_save")
        assertTrue(runCatching {
            ordinaryEdit(saving, "saving") { it.copy(fromAccountId = "acc-cash") }.apply(saving)
        }.isFailure)
        val saved = ordinaryEdit(saving, "saving") { it.copy(amount = 35.0) }.apply(saving)
        assertEquals("pay_and_save", saved.uniqueCorrectableEvent("saving")?.string("savingSource"))
        assertEquals(945.0, saved.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertEquals(120.0, saved.accountBalances("2026-09-02").getValue("acc-cash"), 0.001)
        assertEquals(535.0, saved.accountBalances("2026-09-02").getValue("acc-save"), 0.001)
        assertEquals(35.0, saved.monthlyFlow("2026-09").saving, 0.001)
    }

    @Test
    fun ordinaryLendingAndRepaymentExcludePriorEffectForDebtValidation() {
        val lending = appendOrdinary(document, "lend", "lending", 80.0,
            account = "acc-main", person = "Άννα", due = "2026-10-01")
        val lent = ordinaryEdit(lending, "lend") {
            it.copy(amount = 100.0, expectedReturnDate = "2026-10-05")
        }.apply(lending)
        assertEquals("2026-10-05", lent.uniqueCorrectableEvent("lend")?.string("expectedReturnDate"))
        assertTrue(runCatching {
            ordinaryEdit(lent, "lend") { it.copy(expectedReturnDate = "2026-09-01") }.apply(lent)
        }.isFailure)
        val repaid = appendOrdinary(lent, "repay", "repayment", 20.0,
            account = "acc-main", person = "Άννα")
        val fixed = ordinaryEdit(repaid, "repay") { it.copy(amount = 90.0) }.apply(repaid)
        assertEquals(10.0, fixed.lendingOutstandingForPerson("Άννα"), 0.001)
        assertEquals(990.0, fixed.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertTrue(runCatching {
            ordinaryEdit(repaid, "repay") { it.copy(amount = 100.01) }.apply(repaid)
        }.isFailure)
        assertTrue(runCatching {
            ordinaryEdit(repaid, "repay", "2026-09-01") { it }.apply(repaid)
        }.isFailure)
        assertTrue(runCatching {
            ordinaryEdit(repaid, "repay") { it.copy(person = "Άλλος") }.apply(repaid)
        }.isFailure)
    }

    @Test
    fun ordinaryCardPurchaseAndPaymentRespectDatedDebtAndPaymentProvider() {
        val purchase = appendOrdinary(document, "purchase", "card_purchase", 80.0, card = "card-credit")
        val purchased = ordinaryEdit(purchase, "purchase") { it.copy(amount = 100.0) }.apply(purchase)
        val paid = appendOrdinary(purchased, "payment", "card_payment", 20.0,
            from = "acc-main", card = "card-credit")
        val fixed = ordinaryEdit(paid, "payment") { it.copy(amount = 90.0) }.apply(paid)
        assertEquals(10.0, fixed.creditDebtForCardAt("card-credit", "2026-09-02"), 0.001)
        assertEquals(910.0, fixed.accountBalances("2026-09-02").getValue("acc-main"), 0.001)
        assertTrue(runCatching {
            ordinaryEdit(paid, "payment") { it.copy(amount = 100.01) }.apply(paid)
        }.isFailure)
        assertTrue(runCatching {
            ordinaryEdit(paid, "payment") { it.copy(fromAccountId = "acc-cash") }.apply(paid)
        }.isFailure)
        assertTrue(runCatching {
            ordinaryEdit(paid, "payment", "2026-09-01") { it }.apply(paid)
        }.isFailure)
    }

    @Test
    fun ordinaryCardCorrectionPreservesExistingStatementAndReassignsOnlyADatedPurchase() {
        val configured = document.copy(raw = JsonObject(document.raw + ("state" to
            document.state.updated("cards", JsonArray(document.state.array("cards").map { row ->
                if ((row as? JsonObject)?.string("id") == "card-credit") JsonObject(row.jsonObject + mapOf(
                    "statementClosingDay" to JsonPrimitive(25), "statementDueDay" to JsonPrimitive(5),
                    "statementBoundaryRule" to JsonPrimitive("next-cycle"))) else row
            })))))
        val purchase = appendOrdinary(configured, "purchase", "card_purchase", 100.0, card = "card-credit")
        val initialStatement = canonicalCreditStatementId("card-credit", LocalDate.parse("2026-09-25"))
        assertEquals(initialStatement, purchase.uniqueCorrectableEvent("purchase")?.string("statementId"))
        val sameCycle = ordinaryEdit(purchase, "purchase") { it.copy(amount = 120.0) }.apply(purchase)
        assertEquals(initialStatement, sameCycle.uniqueCorrectableEvent("purchase")?.string("statementId"))
        assertEquals(purchase.state.array("creditStatements"), sameCycle.state.array("creditStatements"))
        val nextCycle = ordinaryEdit(sameCycle, "purchase", "2026-10-02") { it }.apply(sameCycle)
        val newStatement = canonicalCreditStatementId("card-credit", LocalDate.parse("2026-10-25"))
        assertEquals(newStatement, nextCycle.uniqueCorrectableEvent("purchase")?.string("statementId"))
        assertEquals(2, nextCycle.state.array("creditStatements").size)
        val payment = appendOrdinary(sameCycle, "payment", "card_payment", 20.0,
            from = "acc-main", card = "card-credit", date = "2026-10-02", statementId = initialStatement)
        val paid = ordinaryEdit(payment, "payment") { it.copy(amount = 110.0) }.apply(payment)
        assertEquals(initialStatement, paid.uniqueCorrectableEvent("payment")?.string("statementId"))
        assertEquals(10.0, paid.creditDebtForCardAt("card-credit", "2026-10-02"), 0.001)
        assertTrue(runCatching {
            ordinaryEdit(payment, "payment") { it.copy(amount = 120.01) }.apply(payment)
        }.isFailure)
        assertTrue(runCatching {
            ordinaryEdit(payment, "payment") { it.copy(cardId = "card-debit") }.apply(payment)
        }.isFailure)
    }

    @Test
    fun ordinaryCorrectionsExcludeLinkedDuplicateScheduledAndMalformedEvents() {
        val linked = createCanonicalTransactionEntryMutation(document, transferWithFee(), "linked", now).apply(document)
        assertTrue(linked.correctableEventSnapshots().isEmpty())
        val income = appendOrdinary(document, "income", "income", 20.0, account = "acc-main")
        val original = requireNotNull(income.uniqueCorrectableEvent("income"))
        fun withRows(vararg rows: JsonObject) = income.copy(raw = JsonObject(income.raw +
            ("state" to income.state.updated("events", JsonArray(rows.toList())))))
        assertTrue(withRows(original, original).correctableEventSnapshots().isEmpty())
        assertTrue(withRows(original.updated("legs", JsonArray(emptyList()))).correctableEventSnapshots().isEmpty())
        assertTrue(withRows(original.updated("recurringId", JsonPrimitive("repeat"))).correctableEventSnapshots().isEmpty())
        val scheduled = income.copy(raw = JsonObject(income.raw + ("state" to income.state.updated(
            "scheduled", JsonArray(listOf(JsonObject(mapOf("completedEventId" to JsonPrimitive("income")))))))))
        assertTrue(scheduled.correctableEventSnapshots().isEmpty())
        val intent = PendingCanonicalMutationIntent.fromMutation(
            ordinaryEdit(income, "income") { it.copy(amount = 25.0) }, "blocked")
        assertTrue(!intent.isSatisfiedBy(scheduled))
        assertTrue(runCatching { intent.asMutation().apply(scheduled) }.isFailure)
    }

    private fun event(draft: CanonicalTransactionEntryDraft, id: String): CanonicalEvent {
        val result = createCanonicalTransactionEntryMutation(document, draft, id, now).apply(document)
        return result.canonicalEvents().first { it.id == id }
    }

    private fun draftFor(event: CanonicalEvent): CanonicalTransactionEntryDraft = CanonicalTransactionEntryDraft(
        kind = event.kind,
        date = event.date,
        amount = event.amount,
        note = event.note,
        category = event.category,
        accountId = event.accountId,
        fromAccountId = event.fromAccountId,
        toAccountId = event.toAccountId,
        cardId = event.cardId,
    )
}

private fun transactionEntryFixture(): CanonicalFinanceDocument = CanonicalFinanceDocument(
    Json.parseToJsonElement(
        """
        {
          "app":"MyFinHub",
          "schemaVersion":3,
          "updatedAt":"2026-09-02T00:00:00Z",
          "seed":{
            "accounts":[
              {"id":"acc-main","name":"Κύριος","kind":"bank","providerId":"piraeus"},
              {"id":"acc-save","name":"Αποταμίευση","kind":"savings"},
              {"id":"acc-cash","name":"Μετρητά","kind":"cash"}
            ],
            "snapshots":[{"date":"2026-09-01","balances":{"acc-main":1000.0,"acc-save":500.0,"acc-cash":100.0}}],
            "transactions":[],
            "recurring":[],
            "loans":[],
            "lending":[]
          },
          "state":{
            "deleted":[],
            "overrides":{},
            "customTransactions":[],
            "settings":{
              "excludedFromAvailable":[],
              "accountNames":{},
              "expenseCategories":["Τρόφιμα","Μετακίνηση","Άλλο"],
              "incomeCategories":["Μισθός","Άλλο"],
              "defaultExpenseAccount":"acc-main",
              "defaultIncomeAccount":"acc-main"
            },
            "events":[],
            "scheduled":[],
            "cards":[
              {"id":"card-credit","nickname":"Πιστωτική","kind":"credit","bankId":"piraeus","network":"visa","last4":"1881","active":true,"creditLimit":2000.0},
              {"id":"card-debit","nickname":"Χρεωστική","kind":"debit","network":"visa","last4":"4242","active":true}
            ],
            "budgets":[]
          }
        }
        """.trimIndent(),
    ).jsonObject,
)

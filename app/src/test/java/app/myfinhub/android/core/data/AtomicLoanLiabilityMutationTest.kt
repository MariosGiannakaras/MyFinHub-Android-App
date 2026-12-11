package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AtomicLoanLiabilityMutationTest {
    private val t1 = "2026-12-08T12:00:00Z"
    private val t2 = "2026-12-08T12:01:00Z"
    private val t3 = "2026-12-08T12:02:00Z"
    private fun row(s: String) = Json.parseToJsonElement(s).jsonObject
    private val base = CanonicalFinanceDocument(row("""
      {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
        "snapshots":[{"date":"2026-12-01","balances":{"cash":200,"bank":100}}],
        "loans":[{"id":"loan","name":"Δάνειο","accountingMode":"liability-repayment","total":100,
          "installment":25,"installments":4,"day":"15","principalBaseline":{"date":"2026-12-01","principal":80},"futureEvidence":{"keep":true}}]},
       "state":{"settings":{},"events":[],"futureState":{"keep":true}},"futureRoot":{"opaque":42}}
    """))
    private val draft = ExplicitLoanPaymentDraft("payment", "loan", "2026-12-08", "cash", 25.37, 20.10, 4.27, 1.0, 1, "Δάνεια")
    private val create get() = AtomicLoanLiabilityMutation.replace(base, draft, t1)
    private fun CanonicalFinanceDocument.withRows(vararg rows: JsonObject) =
        copy(raw = raw.updated("state", state.updated("events", JsonArray(rows.toList()))))
    private fun CanonicalFinanceDocument.event(id: String = "payment") = state.array("events").filterIsInstance<JsonObject>().single { it.string("id") == id }
    private fun AtomicLoanLiabilityMutation.roundTrip(): AtomicLoanLiabilityMutation {
        val intent = PendingCanonicalMutationIntent.fromMutation(this, "intent")
        assertEquals(PendingMutationKind.LOAN_LIABILITY_PAYMENT, intent.kind)
        assertEquals(setOf(eventId), intent.affectedTransactionIds)
        return intent.copy(payload = row(intent.payload.toString())).asMutation() as AtomicLoanLiabilityMutation
    }

    @Test fun capturedCreateRecipeReplaysExactlyAndPreservesUnrelatedFields() {
        val mutation = create.roundTrip()
        val unrelated = row("""{"id":"other","kind":"expense","date":"2026-12-07","amount":4,"accountId":"cash","legs":[{"accountId":"cash","amount":-4}],"opaque":true}""")
        val current = base.withRows(unrelated)
        val result = mutation.applyCandidate(current)
        assertEquals(unrelated, result.event("other"))
        assertEquals(base.raw["futureRoot"], result.raw["futureRoot"])
        assertEquals(base.state["futureState"], result.state["futureState"])
        assertEquals(170.63, result.accountBalances("2026-12-08").getValue("cash"), .00001)
        assertEquals(9.27, result.monthlyFlow("2026-12", "2026-12-08").expense, .00001)
        assertTrue(mutation.candidateSatisfiedBy(result))
        assertEquals(result, mutation.applyCandidate(result))
        assertFalse(mutation.candidateSatisfiedBy(current))
        val changed = result.event().updated("note", JsonPrimitive("changed independently"))
        assertFalse(mutation.candidateSatisfiedBy(result.withRows(unrelated, changed)))
        assertThrows(IllegalArgumentException::class.java) { mutation.applyCandidate(result.withRows(unrelated, changed)) }
    }

    @Test fun correctionAndRemovalUseExactReceiptsAndNeverRetypeOrLoseOriginalCreation() {
        val original = create.applyCandidate(base)
        val edit = AtomicLoanLiabilityMutation.replace(original, draft.copy(gross = 2.0, principal = 0.0,
            interest = 0.0, fee = 2.0, completedInstallments = 0), t2, original.event()).roundTrip()
        val corrected = edit.applyCandidate(original)
        assertEquals(t1, corrected.event().string("createdAt"))
        assertEquals(t2, corrected.event().string("updatedAt"))
        assertEquals(4, corrected.canonicalLoanBalanceRows().single().remainingInstallments)
        assertTrue(edit.candidateSatisfiedBy(corrected))
        val remove = AtomicLoanLiabilityMutation.remove(corrected, corrected.event(), t3).roundTrip()
        val saved = remove.applyCandidate(corrected)
        assertEquals(base.state, saved.state)
        assertTrue(remove.candidateSatisfiedBy(saved))
        assertFalse(remove.candidateSatisfiedBy(saved.withRows(corrected.event().updated("loanId", null).updated("kind", JsonPrimitive("expense")))))
        assertFalse(remove.candidateSatisfiedBy(corrected.withRows(corrected.event(), corrected.event())))
        assertEquals(setOf("payment"), PendingCanonicalMutationIntent.fromMutation(remove, "remove").deletedTransactionIds)
        assertThrows(IllegalArgumentException::class.java) { edit.applyCandidate(saved) }
    }

    @Test fun equivalentJsonNumberSpellingSurvivesActualServerStyleReceiptWithoutAcceptingChangedValues() {
        val mutation = create
        val saved = mutation.applyCandidate(base)
        val event = saved.event()
        val allocation = event.obj("loanAllocation")
        val normalized = event.updated("loanAllocation", allocation.updated("fee", JsonPrimitive(1)))
        val normalizedReadback = saved.withRows(normalized)
        assertTrue(mutation.candidateSatisfiedBy(normalizedReadback))
        assertFalse(mutation.candidateSatisfiedBy(saved.withRows(
            event.updated("loanAllocation",allocation.updated("fee",JsonPrimitive("1"))))))
        val remove = AtomicLoanLiabilityMutation.remove(saved,event,t2)
        assertTrue(remove.candidateSatisfiedBy(remove.applyCandidate(normalizedReadback)))
        val edited = AtomicLoanLiabilityMutation.replace(saved,draft.copy(note="corrected"),t2,event)
        assertTrue(edited.candidateSatisfiedBy(edited.applyCandidate(normalizedReadback)))
    }

    @Test fun staleLoanEvidenceOrOtherLinkedPaymentBlocksReplayEvenIfTargetStillAbsent() {
        val source = base.seed.array("loans").single() as JsonObject
        val changed = base.copy(raw = base.raw.updated("state", base.state.updated("loanOverrides",
            JsonObject(mapOf("loan" to source.updated("principalBaseline", row("""{"date":"2026-12-01","principal":79}""")))))))
        val other = draft.copy(id = "other-payment", completedInstallments = 0, gross = 1.0, principal = 0.0, interest = 1.0, fee = 0.0)
        val paid = AtomicLoanLiabilityMutation.replace(base, other, t2).applyCandidate(base)
        for (latest in listOf(changed, paid)) {
            assertFalse(create.candidateSatisfiedBy(latest))
            assertThrows(IllegalArgumentException::class.java) { create.applyCandidate(latest) }
        }
        val saved = create.applyCandidate(base)
        val otherAfter = AtomicLoanLiabilityMutation.replace(saved, other, t2).applyCandidate(saved)
        assertFalse(create.candidateSatisfiedBy(otherAfter))
    }

    @Test fun legacyAndReverseReferencesCannotBecomeAnExplicitPaymentOrADeletionReceipt() {
        val legacy = row("""{"id":"payment","type":"expense","date":"2026-12-07","amount":5,"accountId":"cash"}""")
        val collision = base.copy(raw = base.raw.updated("seed", base.seed.updated("transactions", JsonArray(listOf(legacy)))))
        assertThrows(IllegalArgumentException::class.java) { create.applyCandidate(collision) }
        val reverse = row("""{"id":"fee","kind":"expense","date":"2026-12-08","amount":1,"feeForEventId":"payment"}""")
        assertThrows(IllegalArgumentException::class.java) { create.applyCandidate(base.withRows(reverse)) }
        val saved = create.applyCandidate(base)
        val remove = AtomicLoanLiabilityMutation.remove(saved, saved.event(), t2)
        assertFalse(remove.candidateSatisfiedBy(collision))
        assertFalse(remove.candidateSatisfiedBy(base.withRows(reverse)))
        assertThrows(IllegalArgumentException::class.java) { AtomicLoanLiabilityMutation.remove(saved.withRows(saved.event(), reverse), saved.event(), t2) }
    }

    @Test fun malformedOrForgedSerializedResultNeverBecomesAReceipt() {
        val mutation = create
        val after = mutation.payload.obj("after")
        val event = after.array("linked").single() as JsonObject
        val forgedAfter = after.updated("linked", JsonArray(listOf(event.updated("amount", JsonPrimitive(99)))))
        assertThrows(IllegalArgumentException::class.java) {
            AtomicLoanLiabilityMutation.fromPayload(mutation.payload.updated("after", forgedAfter))
        }
        val forgedDraft = mutation.payload.obj("draft").updated("completedInstallments", JsonPrimitive(1.5))
        assertThrows(IllegalArgumentException::class.java) {
            AtomicLoanLiabilityMutation.fromPayload(mutation.payload.updated("draft", forgedDraft))
        }
    }

    @Test fun enabledRecipeAppliesExactlyAndRemainsIsolatedFromOrdinaryEdits() {
        val mutation = create
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "loan")
        val saved = mutation.applyCandidate(base)
        assertTrue(LOAN_LIABILITY_WRITES_ENABLED)
        assertTrue(intent.isSatisfiedBy(saved))
        assertFalse(intent.isSatisfiedBy(base))
        assertEquals(saved,intent.asMutation().apply(base))
        assertThrows(IllegalArgumentException::class.java) { base.withMutableState(saved.state, t1) }
        val ordinary = PendingCanonicalMutationIntent.fromMutation(DeleteCanonicalActivity("payment",t2),"ordinary")
        assertEquals(listOf(intent, ordinary), compactPendingMutationIntents(listOf(intent), ordinary))
        assertEquals(listOf(ordinary, intent), compactPendingMutationIntents(listOf(ordinary), intent))
        assertEquals(listOf(intent), nextPendingReplayBatch(listOf(intent, ordinary), true))
        assertEquals(listOf(ordinary), nextPendingReplayBatch(listOf(ordinary, intent), true))
        assertEquals(listOf(ordinary), reconcileSatisfiedPendingMutations(saved, listOf(intent, ordinary)))
        requireReconstructablePendingQueue(base, listOf(intent, ordinary))
        val projection = projectPendingMutationPrefix(base, listOf(intent, ordinary))
        assertEquals(saved, projection.document)
        assertEquals(1, projection.appliedCount)
        assertEquals("ordinary", projection.blockedIntentId)
        assertThrows(IllegalArgumentException::class.java) { applyValidatedPendingMutations(base,listOf(intent,ordinary)) }
        val replay = projectPendingMutationPrefix(base,listOf(intent))
        assertEquals(saved,replay.document)
        assertNull(replay.blockedIntentId)
        assertEquals(emptyList<PendingCanonicalMutationIntent>(), undoLatestNeverSentPendingMutation(listOf(intent)))
    }
}

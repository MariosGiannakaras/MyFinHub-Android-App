package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePendingMutationSemanticsTest {
    @Test fun onlyExactCandidateAndNextRevisionCanAcknowledgeAReplayBatch() {
        val server = document()
        val candidate = AppendCanonicalEvent(event("evt-receipt", "New"), NOW).apply(server)
        val baseline = CanonicalFinanceEnvelope(server, "7", NOW)
        assertTrue(pendingBatchReceiptMatches(baseline, candidate, CanonicalFinanceEnvelope(candidate, "8", NOW)))
        assertFalse(pendingBatchReceiptMatches(baseline, candidate, baseline))
        assertFalse(pendingBatchReceiptMatches(baseline, candidate, CanonicalFinanceEnvelope(candidate, "7", NOW)))
        assertFalse(pendingBatchReceiptMatches(baseline, candidate, CanonicalFinanceEnvelope(candidate, "9", NOW)))
        assertFalse(pendingBatchReceiptMatches(baseline, candidate, CanonicalFinanceEnvelope(server, "8", NOW)))
    }

    @Test
    fun everySupportedMutation_roundTripsThroughDurableIntent() {
        val base = document()
        val mutations = listOf<CanonicalFinanceMutation>(
            AppendCanonicalEvent(event("evt-new", "Νέα"), NOW),
            EditCanonicalActivity("evt-existing", "Νέα σημείωση", "Νέα κατηγορία", NOW),
            DeleteCanonicalActivity("evt-existing", NOW),
            UpsertOverallBudget("2026-09", 420.50, 73, "budget-new", NOW),
            CreateCanonicalCard("card-new", "issuer", "New", "debit", "visa", "physical", "1234", null, NOW),
            DeactivateCanonicalCard("card-1", NOW),
        )

        mutations.forEachIndexed { index, mutation ->
            val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "intent-$index")
            assertEquals(mutation.apply(base).raw, intent.asMutation().apply(base).raw)
        }
    }


    @Test
    fun fullHistoricalOverrideRoundTripsThroughEncryptedOfflineIntentWithoutEventExtras() {
        val legacy = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[
              {"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
              "transactions":[{"id":"old","date":"2026-09-17","type":"expense",
                "amount":15,"accountId":"cash","note":"Import"}]},
             "state":{"events":[]}}
        """.trimIndent()).jsonObject)
        val mutation = EditCanonicalActivity(
            "old", "New note", "Άλλο", NOW,
            date = "2026-09-19", subcategory = "",
            legacyType = "transfer", legacyAmount = 99.75,
            legacyFromAccountId = "cash", legacyToAccountId = "bank",
        )
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "legacy-override")
        assertEquals(PendingMutationKind.EDIT_ACTIVITY, intent.kind)
        assertEquals("transfer", intent.payload.string("legacyType"))
        assertEquals(99.75, intent.payload.number("legacyAmount")!!, 0.001)
        assertEquals(mutation, intent.asMutation())
        assertEquals(mutation.apply(legacy).raw, intent.asMutation().apply(legacy).raw)
        assertEquals(legacy.seed, intent.asMutation().apply(legacy).seed)
    }

    @Test
    fun restoreCardIntent_roundTripsAndReconcilesAgainstLatestServerCardState() {
        val archived = DeactivateCanonicalCard("card-1", NOW).apply(document())
        val intent = PendingCanonicalMutationIntent.fromMutation(
            RestoreCanonicalCard("card-1", "2026-10-14T19:00:00Z"),
            "restore-card",
        )
        assertEquals(PendingMutationKind.RESTORE_CARD, intent.kind)
        assertEquals("card-1", intent.affectedCardId)
        assertFalse(intent.isSatisfiedBy(archived))
        val restored = intent.asMutation().apply(archived)
        val active = restored.state.array("cards").single() as JsonObject
        assertTrue(active.bool("active") == true)
        assertEquals(null, active.string("archivedAt"))
        assertTrue(intent.isSatisfiedBy(restored))
        assertTrue(reconcileSatisfiedPendingMutations(restored, listOf(intent)).isEmpty())
    }

    @Test
    fun stableEventIdReplay_isIdempotentAndCannotCreateDuplicateEvent() {
        val pending = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-stable", "Offline"), NOW),
            intentId = "append-stable",
        )

        val once = pending.asMutation().apply(document())
        val twice = pending.asMutation().apply(once)

        assertEquals(
            1,
            twice.state.array("events").count { (it as? JsonObject)?.string("id") == "evt-stable" },
        )
    }

    @Test
    fun appendReceiptRejectsConflictingOrDuplicateIdsWithoutDroppingUncertainWork() {
        val mutation = AppendCanonicalEvent(event("evt-stable", "Offline"), NOW)
        val pending = PendingCanonicalMutationIntent.fromMutation(
            mutation, "append-conflict", PendingMutationSyncState.NEEDS_REVIEW,
        )
        val committed = mutation.apply(document())
        val original = committed.state.array("events").last() as JsonObject
        fun replace(vararg rows: JsonObject) = committed.withMutableState(
            committed.state.updated("events", JsonArray(committed.state.array("events").dropLast(1) + rows)), NOW)
        val normalized = replace(original.updated("amount", JsonPrimitive(5)))
        assertTrue(pending.isSatisfiedBy(normalized))
        assertEquals(normalized.raw, pending.asMutation().apply(normalized).raw)
        assertTrue(reconcileSatisfiedPendingMutations(normalized, listOf(pending)).isEmpty())

        val legacy = Json.parseToJsonElement(
            """{"id":"evt-stable","date":"2026-09-04","type":"expense","amount":5,"accountId":"cash"}"""
        ).jsonObject
        val collision = committed.withMutableState(
            committed.state.updated("customTransactions", JsonArray(listOf(legacy))), NOW)
        listOf(
            replace(original.updated("note", JsonPrimitive("Different"))),
            replace(original.updated("amount", JsonPrimitive(6))),
            replace(original, original),
            collision,
        ).forEach { conflicting ->
            assertFalse(pending.isSatisfiedBy(conflicting))
            assertEquals(listOf(pending), reconcileSatisfiedPendingMutations(conflicting, listOf(pending)))
            assertTrue(runCatching { pending.asMutation().apply(conflicting) }.isFailure)
        }

        val legacyOnly = document().withMutableState(
            document().state.updated("customTransactions", JsonArray(listOf(legacy))), NOW)
        assertFalse(pending.isSatisfiedBy(legacyOnly))
        assertTrue(runCatching { mutation.apply(legacyOnly) }.isFailure)
    }

    @Test
    fun conflictProjectionKeepsServerAndValidPrefixWithoutApplyingDependentTail() {
        val first = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-prefix", "Valid"), NOW), "prefix")
        val conflicting = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-existing", "Different"), NOW),
            "conflict", PendingMutationSyncState.NEEDS_REVIEW)
        val tail = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-existing", NOW), "tail")
        val server = document()
        val queue = listOf(first, conflicting, tail)
        val projection = projectPendingMutationPrefix(server, queue)
        assertEquals("conflict", projection.blockedIntentId)
        assertEquals(1, projection.appliedCount)
        assertEquals(first.asMutation().apply(server).raw, projection.document.raw)
        assertTrue(projection.document.state.array("events").any {
            (it as? JsonObject)?.string("id") == "evt-existing"
        })
        assertEquals(queue, reconcileSatisfiedPendingMutations(server, queue))
        assertTrue(runCatching {
            queue.fold(server) { current, intent -> intent.asMutation().apply(current) }
        }.isFailure)
        // The encrypted snapshot boundary must accept the original known recipes
        // after revalidation discovers a conflict, not declare the cache corrupt.
        requireReconstructablePendingQueue(server, queue)
        assertTrue(runCatching { applyValidatedPendingMutations(server, queue) }.isFailure)
        assertEquals(listOf(first), nextPendingReplayBatch(queue, false))
        assertEquals(queue, nextPendingReplayBatch(queue, true))
        val healthy = projectPendingMutationPrefix(server, listOf(first))
        assertEquals(null, healthy.blockedIntentId)
        assertEquals(1, healthy.appliedCount)
        assertEquals(first.asMutation().apply(server).raw, healthy.document.raw)
    }

    @Test
    fun freshServerState_reconcilesAlreadySatisfiedMutationsWithoutReplay() {
        val append = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-new", "Νέα"), NOW),
            "append",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val edit = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-existing", "Edited", "Food", NOW),
            "edit",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val budget = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget("2026-09", 500.0, 80, "budget-new", NOW),
            "budget",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val card = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-1", NOW),
            "card",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val delete = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-delete", NOW),
            "delete",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val pending = listOf(append, edit, budget, card, delete)
        val server = pending.fold(document()) { current, item -> item.asMutation().apply(current) }

        assertTrue(reconcileSatisfiedPendingMutations(server, pending).isEmpty())
    }

    @Test
    fun reconciliation_doesNotDropLaterDeleteBehindUnresolvedAmbiguousCreate() {
        val append = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-ambiguous-local", "Temporary"), NOW),
            "append-ambiguous",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val delete = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-ambiguous-local", NOW),
            "delete-unsent",
            PendingMutationSyncState.NEVER_SENT,
        )
        val queue = listOf(append, delete)

        val remaining = reconcileSatisfiedPendingMutations(document(), queue)

        assertEquals(listOf("append-ambiguous", "delete-unsent"), remaining.map { it.intentId })
    }

    @Test
    fun reconciliation_removesOnlySatisfiedPrefixAndPreservesFollowingIntent() {
        val append = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-prefix", "Created"), NOW),
            "append",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val delete = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-prefix", NOW),
            "delete",
            PendingMutationSyncState.NEVER_SENT,
        )
        val serverWithCreate = append.asMutation().apply(document())

        val remaining = reconcileSatisfiedPendingMutations(serverWithCreate, listOf(append, delete))

        assertEquals(listOf("delete"), remaining.map { it.intentId })
    }

    @Test
    fun remoteDeletion_resolvesStaleEditInsteadOfReplayingAgainstMissingTransaction() {
        val edit = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-existing", "Offline edit", "Food", NOW),
            "edit",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val serverWithoutTarget = DeleteCanonicalActivity("evt-existing", NOW).apply(document())

        assertTrue(edit.isSatisfiedBy(serverWithoutTarget))
        assertTrue(reconcileSatisfiedPendingMutations(serverWithoutTarget, listOf(edit)).isEmpty())
    }

    @Test
    fun missingServerCard_resolvesDeactivationAndAvoidsInvalidReplay() {
        val deactivate = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-1", NOW),
            "card",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val stateWithoutCards = document().state.updated("cards", kotlinx.serialization.json.JsonArray(emptyList()))
        val serverWithoutCard = CanonicalFinanceDocument(
            document().raw.updated("state", stateWithoutCards),
        )

        assertTrue(deactivate.isSatisfiedBy(serverWithoutCard))
        assertTrue(reconcileSatisfiedPendingMutations(serverWithoutCard, listOf(deactivate)).isEmpty())
    }

    @Test
    fun ambiguousAttempt_isNeverEligibleForAutomaticReplay() {
        val neverSent = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-existing", NOW),
            "never-sent",
        )
        val needsReview = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget("2026-09", 450.0, 75, "budget", NOW),
            "needs-review",
            PendingMutationSyncState.NEEDS_REVIEW,
        )

        val automaticReplay = listOf(neverSent, needsReview).filter {
            it.syncState == PendingMutationSyncState.NEVER_SENT
        }

        assertEquals(listOf("never-sent"), automaticReplay.map(PendingCanonicalMutationIntent::intentId))
        assertFalse(needsReview in automaticReplay)
    }

    @Test
    fun deletingNeverSentLocalAppend_compactsCreateEditDeleteToNothing() {
        val append = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-local", "Original"), NOW),
            "append",
        )
        val edit = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-local", "Edited", "Food", NOW),
            "edit",
        )
        val delete = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-local", NOW),
            "delete",
        )

        val afterAppend = compactPendingMutationIntents(emptyList(), append)
        val afterEdit = compactPendingMutationIntents(afterAppend, edit)
        val afterDelete = compactPendingMutationIntents(afterEdit, delete)

        assertTrue(afterDelete.isEmpty())
    }

    @Test
    fun repeatedEditAndBudget_compactOnlyNeverSentOlderIntent() {
        val edit1 = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-existing", "One", "A", NOW),
            "edit-1",
        )
        val edit2 = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-existing", "Two", "B", NOW),
            "edit-2",
        )
        val budget1 = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget("2026-09", 100.0, 60, "budget-1", NOW),
            "budget-1",
        )
        val budget2 = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget("2026-09", 200.0, 70, "budget-2", NOW),
            "budget-2",
        )

        var queue = compactPendingMutationIntents(emptyList(), edit1)
        queue = compactPendingMutationIntents(queue, edit2)
        queue = compactPendingMutationIntents(queue, budget1)
        queue = compactPendingMutationIntents(queue, budget2)

        assertEquals(listOf("edit-2", "budget-2"), queue.map(PendingCanonicalMutationIntent::intentId))
    }

    @Test
    fun undo_removesOnlyLatestNeverSentIntent_andPreservesPreviousUserAction() {
        val first = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-existing", "First", "A", NOW),
            "first",
        )
        val second = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("evt-existing", "Second", "B", NOW),
            "second",
        )

        val remaining = undoLatestNeverSentPendingMutation(listOf(first, second))
        assertEquals(listOf("first"), remaining.map(PendingCanonicalMutationIntent::intentId))
        val optimistic = remaining.fold(document()) { current, item -> item.asMutation().apply(current) }
        val event = optimistic.state.array("events").mapNotNull { it as? JsonObject }.first { it.string("id") == "evt-existing" }
        assertEquals("First", event.string("note"))
    }

    @Test
    fun undo_doesNotRemoveLatestNeedsReviewIntent() {
        val ambiguous = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-existing", NOW),
            "ambiguous",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        assertEquals(listOf(ambiguous), undoLatestNeverSentPendingMutation(listOf(ambiguous)))
    }


    @Test
    fun neverSentCardCreateThenArchive_keepsCausalIdentityForFutureRestore() {
        val create = PendingCanonicalMutationIntent.fromMutation(
            CreateCanonicalCard("card-local", "issuer", "Local", "debit", "visa", "physical", null, null, NOW),
            "create-card",
        )
        val deactivate = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-local", NOW),
            "delete-card",
        )
        val afterCreate = compactPendingMutationIntents(emptyList(), create)
        val afterDelete = compactPendingMutationIntents(afterCreate, deactivate)
        assertEquals(listOf("create-card", "delete-card"), afterDelete.map { it.intentId })
        // The archive must reach the server even if creation was still unsent,
        // otherwise an eventual restore could silently lose the card identity.
        val restored = PendingCanonicalMutationIntent.fromMutation(
            RestoreCanonicalCard("card-local", NOW), "restore-card",
        )
        val afterRestore = compactPendingMutationIntents(afterDelete, restored)
        assertEquals(3, afterRestore.size)
        val replay = afterRestore.fold(document()) { result, intent ->
            intent.asMutation().apply(result)
        }
        val card = replay.state.array("cards").mapNotNull { it as? JsonObject }
            .single { it.string("id") == "card-local" }
        assertTrue(card.bool("active") == true)
        assertEquals(null, card.string("archivedAt"))
        val archiveAgain = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-local", NOW), "archive-again",
        )
        val finalQueue = compactPendingMutationIntents(afterRestore, archiveAgain)
        assertEquals(4, finalQueue.size)
        val finalDoc = finalQueue.fold(document()) { result, intent ->
            intent.asMutation().apply(result)
        }
        val finalCard = finalDoc.state.array("cards").mapNotNull { it as? JsonObject }
            .single { it.string("id") == "card-local" }
        assertFalse(finalCard.bool("active") ?: true)
    }

    @Test
    fun ambiguousCardCreate_isNeverCompactedByLaterDeactivate() {
        val create = PendingCanonicalMutationIntent.fromMutation(
            CreateCanonicalCard("card-ambiguous", "issuer", "Ambiguous", "debit", "visa", "physical", null, null, NOW),
            "create-card",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        val deactivate = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-ambiguous", NOW),
            "delete-card",
        )
        val queue = compactPendingMutationIntents(listOf(create), deactivate)
        assertEquals(listOf("create-card", "delete-card"), queue.map { it.intentId })
    }

    @Test
    fun deleteIsSatisfiedWhenTransactionIsAlreadyAbsent() {
        val intent = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("does-not-exist", NOW),
            "delete",
            PendingMutationSyncState.NEEDS_REVIEW,
        )
        assertTrue(intent.isSatisfiedBy(document()))
    }

    private fun document(): CanonicalFinanceDocument = CanonicalFinanceDocument(
        Json.parseToJsonElement(
            """
            {
              "schemaVersion":3,
              "updatedAt":"2026-09-04T08:00:00Z",
              "seed":{"accounts":[],"transactions":[]},
              "state":{
                "events":[
                  {"id":"evt-existing","date":"2026-09-04","kind":"expense","amount":10.0,"note":"Original","category":"Old"},
                  {"id":"evt-delete","date":"2026-09-04","kind":"expense","amount":7.0,"note":"Delete me"}
                ],
                "cards":[{"id":"card-1","active":true,"nickname":"Test"}],
                "budgets":[{"id":"budget-old","month":"2026-09","scope":"overall","amount":300.0,"alertThreshold":60,"createdAt":"$NOW","updatedAt":"$NOW"}]
              }
            }
            """.trimIndent(),
        ).jsonObject,
    )

    private fun event(id: String, note: String): JsonObject = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "date" to JsonPrimitive("2026-09-04"),
            "kind" to JsonPrimitive("expense"),
            "amount" to JsonPrimitive(5.0),
            "note" to JsonPrimitive(note),
        ),
    )

    private companion object {
        const val NOW = "2026-09-04T08:00:00Z"
    }
}

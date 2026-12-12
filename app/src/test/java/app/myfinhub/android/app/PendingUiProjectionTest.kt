package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalEventDraft
import app.myfinhub.android.core.data.CreateCanonicalCard
import app.myfinhub.android.core.data.DeactivateCanonicalCard
import app.myfinhub.android.core.data.DeleteCanonicalActivity
import app.myfinhub.android.core.data.EditCanonicalActivity
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.PendingMutationSyncState
import app.myfinhub.android.core.data.UpsertOverallBudget
import app.myfinhub.android.core.data.canonicalFixture
import app.myfinhub.android.core.data.createCanonicalEventMutation
import app.myfinhub.android.core.data.projectPendingMutationPrefix
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingUiProjectionTest {
    private val today = LocalDate.of(2026, 8, 23)
    private val now = "2026-08-23T12:00:00Z"

    @Test
    fun pendingDelete_restoresVisibleTombstoneAfterOptimisticRemoval() {
        val server = canonicalFixture()
        val intent = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("tx-exp", now),
            intentId = "intent-delete",
        )

        val result = projectWithPending(server, listOf(intent))
        val tombstone = result.activityState.items.first { it.id == "tx-exp" }

        assertTrue(tombstone.pendingSync)
        assertEquals("Εκκρεμεί διαγραφή", tombstone.pendingLabel)
        assertTrue(tombstone.subtitle.contains("Εκκρεμεί διαγραφή"))
    }

    @Test
    fun ambiguousDelete_usesConfirmationLanguageInsteadOfSafeLocalUndoLanguage() {
        val server = canonicalFixture()
        val intent = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("tx-exp", now),
            intentId = "intent-delete-review",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )

        val result = projectWithPending(server, listOf(intent))
        val tombstone = result.activityState.items.first { it.id == "tx-exp" }

        assertTrue(tombstone.pendingSync)
        assertEquals("Αναμονή επιβεβαίωσης διαγραφής από τον server", tombstone.pendingLabel)
        assertTrue(tombstone.subtitle.contains("Αναμονή επιβεβαίωσης διαγραφής από τον server"))
        assertFalse(tombstone.subtitle.contains("Ακύρωση"))
    }

    @Test
    fun pendingEdit_exposesItsExactOperationInsteadOfGenericSyncCopy() {
        val server = canonicalFixture()
        val intent = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("tx-exp", "Διορθωμένη σημείωση", "Τρόφιμα", now),
            intentId = "intent-edit",
        )

        val result = projectWithPending(server, listOf(intent))
        val edited = result.activityState.items.first { it.id == "tx-exp" }

        assertTrue(edited.pendingSync)
        assertEquals("Εκκρεμεί επεξεργασία", edited.pendingLabel)
    }

    @Test
    fun ambiguousAddAndEdit_useOperationSpecificConfirmationLanguage() {
        val server = canonicalFixture()
        val add = PendingCanonicalMutationIntent.fromMutation(
            createCanonicalEventMutation(
                document = server,
                draft = CanonicalEventDraft(
                    kind = "expense",
                    date = "2026-08-23",
                    amount = 4.5,
                    note = "Νέα κίνηση",
                    category = "Τρόφιμα",
                    accountId = "acc-main",
                ),
                eventId = "evt-pending-add",
                nowIso = now,
            ),
            intentId = "intent-add-review",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )
        val edit = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("tx-exp", "Διορθωμένη σημείωση", "Τρόφιμα", now),
            intentId = "intent-edit-review",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )

        val result = projectWithPending(server, listOf(add, edit))

        assertEquals(
            "Αναμονή επιβεβαίωσης προσθήκης από τον server",
            result.activityState.items.first { it.id == "evt-pending-add" }.pendingLabel,
        )
        assertEquals(
            "Αναμονή επιβεβαίωσης επεξεργασίας από τον server",
            result.activityState.items.first { it.id == "tx-exp" }.pendingLabel,
        )
    }

    @Test
    fun pendingCardDeactivation_isRemovedFromInteractiveStackButRemainsVisibleAsTombstoneMessage() {
        val server = cardFixture()
        val intent = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-credit", now),
            intentId = "intent-card-delete",
        )

        val result = projectWithPending(server, listOf(intent))
        val message = result.moneyState.frontendMessage

        assertFalse(result.moneyState.cards.any { it.id == "card-credit" })
        assertNotNull(message)
        assertTrue(message.orEmpty().contains("Πιστωτική"))
        assertTrue(message.orEmpty().contains("Εκκρεμεί αρχειοθέτηση"))
        assertTrue(message.orEmpty().contains("Προς συγχρονισμό"))
    }

    @Test
    fun neverSentCreateThenDelete_remainsVisibleAsPendingDeletionAndCanBeUndoneCausally() {
        val server = cardFixture()
        val create = PendingCanonicalMutationIntent.fromMutation(
            CreateCanonicalCard(
                cardId = "card-local",
                bankId = "issuer-local",
                nickname = "Νέα κάρτα",
                kind = "debit",
                network = "visa",
                formFactor = "physical",
                last4 = "4242",
                creditLimit = null,
                nowIso = now,
            ),
            intentId = "intent-card-create",
        )
        val delete = PendingCanonicalMutationIntent.fromMutation(
            DeactivateCanonicalCard("card-local", now),
            intentId = "intent-card-delete-local",
        )

        val result = projectWithPending(server, listOf(create, delete))

        assertFalse(result.moneyState.cards.any { it.id == "card-local" })
        assertTrue(result.moneyState.frontendMessage.orEmpty().contains("Νέα κάρτα ••••4242"))
        assertTrue(result.moneyState.frontendMessage.orEmpty().contains("Εκκρεμεί αρχειοθέτηση"))
    }

    @Test
    fun pendingBudget_exposesNeedsReviewInlineState() {
        val server = canonicalFixture()
        val intent = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget(
                month = "2026-08",
                amount = 900.0,
                alertThreshold = 75,
                budgetId = "budget-pending",
                nowIso = now,
            ),
            intentId = "intent-budget",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )

        val result = projectWithPending(server, listOf(intent))

        assertEquals(
            "Αλλαγή budget · Αναμονή επιβεβαίωσης από τον server",
            result.planState.message,
        )
    }

    @Test
    fun confirmedBudget_clearsStalePendingInlineState() {
        val server = canonicalFixture()
        val base = projectCanonicalProduct(server, today)
        val stale = base.copy(
            planState = base.planState.copy(message = "Αλλαγή budget · Προς συγχρονισμό"),
        )

        val refreshed = projectCanonicalProduct(server, today, previous = stale)
        val result = projectPendingUi(
            projection = refreshed,
            serverDocument = server,
            pending = emptyList(),
            today = today,
        )

        assertNull(result.planState.message)
    }

    @Test
    fun emptyQueue_preservesNonPendingPlanMessage() {
        val server = canonicalFixture()
        val base = projectCanonicalProduct(server, today)
        val projection = base.copy(planState = base.planState.copy(message = "Έλεγξε το μηνιαίο όριο."))

        val result = projectPendingUi(
            projection = projection,
            serverDocument = server,
            pending = emptyList(),
            today = today,
        )

        assertEquals("Έλεγξε το μηνιαίο όριο.", result.planState.message)
    }

    @Test
    fun blockedReplayAnnotatesOnlyTheAppliedPrefixAndRetainsQueueCounts() {
        val server = canonicalFixture()
        val prefix = PendingCanonicalMutationIntent.fromMutation(
            EditCanonicalActivity("tx-exp", "Νέα σημείωση", "Τρόφιμα", now),
            intentId = "valid-edit",
        )
        val conflict = PendingCanonicalMutationIntent.fromMutation(
            createCanonicalEventMutation(
                document = server,
                draft = CanonicalEventDraft(
                    kind = "expense",
                    date = "2026-08-23",
                    amount = 4.5,
                    note = "Different event with existing ID",
                    category = "Τρόφιμα",
                    accountId = "acc-main",
                ),
                eventId = "evt-exp",
                nowIso = now,
            ),
            intentId = "conflicting-append",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )
        val deletion = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("tx-custom", now), "dependent-delete",
        )
        val budget = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget(
                month = "2026-08", amount = 900.0, alertThreshold = 75,
                budgetId = "budget-pending", nowIso = now,
            ),
            "dependent-budget",
        )
        val queue = listOf(prefix, conflict, deletion, budget)
        val replay = projectPendingMutationPrefix(server, queue)
        assertEquals("conflicting-append", replay.blockedIntentId)
        assertEquals(1, replay.appliedCount)
        val projection = projectCanonicalProduct(replay.document, today)
        val result = projectPendingUi(projection, server, queue, today, replay.appliedCount)
        val prepared = buildFinanceStartupProjection(server, queue, today, null, null)
        assertEquals(replay.appliedCount, prepared.appliedCount)
        assertEquals(replay.blockedIntentId, prepared.blockedIntentId)
        assertEquals(result.activityState.items, prepared.pendingProjection.activityState.items)
        assertEquals(projection.document, prepared.pendingProjection.document)
        assertEquals("Εκκρεμεί επεξεργασία", result.activityState.items.first { it.id == "tx-exp" }.pendingLabel)
        assertFalse(result.activityState.items.first { it.id == "evt-exp" }.pendingSync)
        assertFalse(result.activityState.items.first { it.id == "tx-custom" }.pendingSync)
        assertEquals(projection.activityState.items.map { it.id }, result.activityState.items.map { it.id })
        assertNull(result.planState.message)
        val counts = financePendingCounts(queue.size, 1, exposePending = true)
        assertEquals(4, counts.visibleChangeCount)
        assertEquals(4, counts.blockingBackupCount)
        assertEquals(1, counts.visibleReviewCount)

        val blockedAtStart = projectPendingMutationPrefix(server, queue.drop(1))
        assertEquals(0, blockedAtStart.appliedCount)
        val unchanged = projectCanonicalProduct(server, today)
        val stale = unchanged.copy(planState = unchanged.planState.copy(message = "Αλλαγή budget · Προς συγχρονισμό"))
        val cleared = projectPendingUi(stale, server, queue.drop(1), today, blockedAtStart.appliedCount)
        assertTrue(cleared.activityState.items.none { it.pendingSync })
        assertNull(cleared.planState.message)
    }

    private fun projectWithPending(
        server: CanonicalFinanceDocument,
        pending: List<PendingCanonicalMutationIntent>,
    ): CanonicalProductProjection {
        val optimistic = pending.fold(server) { document, intent -> intent.asMutation().apply(document) }
        return projectPendingUi(
            projection = projectCanonicalProduct(optimistic, today),
            serverDocument = server,
            pending = pending,
            today = today,
        )
    }
}

private fun cardFixture(): CanonicalFinanceDocument = CanonicalFinanceDocument(
    Json.parseToJsonElement(
        """
        {
          "app":"MyFinHub",
          "schemaVersion":3,
          "updatedAt":"2026-08-23T00:00:00Z",
          "seed":{
            "accounts":[],
            "snapshots":[],
            "transactions":[],
            "recurring":[],
            "loans":[],
            "lending":[]
          },
          "state":{
            "deleted":[],
            "overrides":{},
            "customTransactions":[],
            "settings":{},
            "events":[],
            "scheduled":[],
            "cards":[
              {
                "id":"card-credit",
                "nickname":"Πιστωτική",
                "kind":"credit",
                "network":"visa",
                "last4":"1881",
                "active":true,
                "creditLimit":2000.0
              }
            ],
            "budgets":[]
          }
        }
        """.trimIndent(),
    ).jsonObject,
)

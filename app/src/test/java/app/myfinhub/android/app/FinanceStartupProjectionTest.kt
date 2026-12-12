package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalDataIntegrity
import app.myfinhub.android.core.data.AppendCanonicalEvent
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.expenseAllocationsBetween
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.PendingMutationSyncState
import app.myfinhub.android.core.data.applyValidatedPendingMutations
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceStartupProjectionTest {
    @Test(timeout = 120_000L)
    fun productionScaleSyntheticHistoryReachesCompleteProjectionWithoutDroppingRows() = runBlocking {
        // Only synthetic dates, rows, categories and balances; no owner data.
        val today = LocalDate.of(2026, 12, 11)
        val dates = List(1_286) { today.minusDays(it.toLong()) }
        val transactions = List(3_000) { index ->
            buildJsonObject {
                put("id", "synthetic-tx-$index")
                put("date", dates[index % dates.size].toString())
                put("type", "expense")
                put("accountId", "acc-main")
                put("amount", 10)
                put("category", "Old groceries")
                put("subcategory", "Old food")
                put("note", "Synthetic history entry ".repeat(9))
            }
        }
        val snapshots = dates.map { day ->
            buildJsonObject {
                put("date", day.toString())
                put("balances", buildJsonObject { put("acc-main", 1000); put("acc-save", 500) })
            }
        }
        val document = CanonicalFinanceDocument(buildJsonObject {
            put("updatedAt", "2026-12-11T00:00:00Z")
            put("seed", buildJsonObject {
                put("accounts", Json.parseToJsonElement("""[{"id":"acc-main","name":"Main","kind":"bank"},{"id":"acc-save","name":"Savings","kind":"savings"}]"""))
                put("transactions", JsonArray(transactions))
                put("snapshots", JsonArray(snapshots))
            })
            put("state", buildJsonObject {
                put("settings", buildJsonObject {
                    put("categoryIdentities", buildJsonObject {
                        put("groceries", Json.parseToJsonElement("""{"id":"groceries","kind":"expense","label":"Groceries","aliases":["Old groceries","old groceries"]}"""))
                        put("food", Json.parseToJsonElement("""{"id":"food","kind":"expense","parentId":"new-parent","parentAliases":["groceries","groceries"],"label":"Food","aliases":["Old food"]}"""))
                        repeat(100) { index ->
                            put("other-$index", buildJsonObject {
                                put("id", "other-$index")
                                put("kind", "expense")
                                put("label", "Unrelated $index")
                            })
                        }
                    })
                })
            })
        })
        assertNull(CanonicalDataIntegrity.validateDocument(document))
        val expectedCurrentExpense = transactions.indices.count {
            dates[it % dates.size].toString().startsWith("2026-12")
        } * 10.0
        val prepared = prepareFinanceStartupProjection(document, emptyList(), today, null, null)
        assertEquals(document.raw, prepared.projection.document.raw)
        assertEquals(3_000, prepared.projection.activityState.items.size)
        assertEquals(expectedCurrentExpense, prepared.projection.homeState.monthFlow.expense, 0.001)
        assertEquals(12, prepared.projection.insightsState.historicalMonths.size)
        assertEquals(0, prepared.appliedCount)
        assertNull(prepared.blockedIntentId)
        val allocations = document.expenseAllocationsBetween("0001-01-01", "9999-12-31")
        assertEquals(3_000, allocations.size)
        assertEquals(setOf("Groceries"), allocations.map { it.category }.toSet())
        assertEquals(setOf("Food"), allocations.map { it.subcategory }.toSet())
        assertEquals(3_000_000L, allocations.sumOf { it.cents })

        val mutation = AppendCanonicalEvent(
            event = buildJsonObject {
                put("id", "synthetic-new-expense")
                put("date", today.toString())
                put("kind", "expense")
                put("accountId", "acc-main")
                put("amount", 5)
                put("category", "Old groceries")
            },
            nowIso = "2026-12-11T12:00:00Z",
        )
        val connected = prepareConnectedFinanceMutation(document, mutation, today, prepared.projection)
        assertEquals(mutation.apply(document), connected.document)
        assertEquals(3_001, connected.projection.activityState.items.size)
        assertEquals(expectedCurrentExpense + 5.0, connected.projection.homeState.monthFlow.expense, 0.001)
        val acknowledged = acknowledgedFinanceProjection(connected, connected.document, today, prepared.projection)
        assertSame(connected.projection, acknowledged)
        assertTrue(runCatching {
            acknowledgedFinanceProjection(connected, document, today, prepared.projection)
        }.isFailure)
        val nextDay = acknowledgedFinanceProjection(connected, connected.document, today.plusDays(1), prepared.projection)
        assertNotSame(connected.projection, nextDay)
        assertEquals(3_001, nextDay.activityState.items.size)

        val firstIntent = PendingCanonicalMutationIntent.fromMutation(
            mutation, "synthetic-pending-first", PendingMutationSyncState.NEEDS_REVIEW,
        )
        val secondMutation = mutation.copy(event = buildJsonObject {
            put("id", "synthetic-offline-expense")
            put("date", today.toString())
            put("kind", "expense")
            put("accountId", "acc-main")
            put("amount", 7)
            put("category", "Old groceries")
        })
        val originalQueue = listOf(firstIntent)
        val offline = prepareOfflineFinanceMutation(
            document, originalQueue, secondMutation, "synthetic-pending-second", today, connected.projection,
        )
        assertEquals(PendingMutationSyncState.NEVER_SENT, offline.intent.syncState)
        assertEquals(PendingMutationSyncState.NEEDS_REVIEW, originalQueue.single().syncState)
        assertEquals(
            applyValidatedPendingMutations(document, originalQueue + offline.intent),
            offline.projection.document,
        )
        assertEquals(3_002, offline.projection.activityState.items.size)
        assertEquals(expectedCurrentExpense + 12.0, offline.projection.homeState.monthFlow.expense, 0.001)
        val refreshed = prepareFinanceStartupProjection(
            document, originalQueue + offline.intent, today, offline.projection, null,
        )
        assertEquals(offline.projection.document, refreshed.projection.document)
        assertEquals(2, refreshed.appliedCount)
        assertEquals(refreshed.projection.document, refreshed.pendingProjection.document)
        assertEquals(refreshed.projection.homeState, refreshed.pendingProjection.homeState)
        assertTrue(refreshed.projection.activityState.items.none { it.pendingSync })
        assertEquals(
            setOf("synthetic-new-expense", "synthetic-offline-expense"),
            refreshed.pendingProjection.activityState.items.filter { it.pendingSync }.map { it.id }.toSet(),
        )
        val replay = prepareFinanceReplayBatch(
            document, originalQueue + offline.intent, originalQueue,
        )
        assertEquals(connected.document, replay.document)
        assertNull(replay.reviewedAtomicMutation)
        assertEquals(firstIntent, replay.stagedQueue.first())
        assertSame(offline.intent, replay.stagedQueue.last())
        val unsentFirst = firstIntent.copy(syncState = PendingMutationSyncState.NEVER_SENT)
        val unsentQueue = listOf(unsentFirst, offline.intent)
        val staged = prepareFinanceReplayBatch(document, unsentQueue, listOf(unsentFirst))
        assertEquals(PendingMutationSyncState.NEEDS_REVIEW, staged.stagedQueue.first().syncState)
        assertEquals(PendingMutationSyncState.NEVER_SENT, unsentQueue.first().syncState)
        assertSame(offline.intent, staged.stagedQueue.last())
        assertTrue(runCatching {
            prepareFinanceReplayBatch(document, unsentQueue, listOf(offline.intent))
        }.isFailure)
        val malformed = firstIntent.copy(payload = JsonObject(emptyMap()))
        assertTrue(runCatching {
            prepareFinanceReplayBatch(document, listOf(malformed, offline.intent), listOf(malformed))
        }.isFailure)
        assertTrue(runCatching {
            prepareOfflineFinanceMutation(
                document, listOf(malformed), secondMutation, "blocked-suffix", today, prepared.projection,
            )
        }.isFailure)
    }

    @Test
    fun aliasIndexDoesNotResolveAmbiguousPhysicalIdentities() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"transactions":[{"id":"tx","date":"2026-12-11","type":"expense","amount":7,
            "category":"old","subcategory":"child-old"}]},
            "state":{"settings":{"categoryIdentities":{
            "one":{"id":"one","kind":"expense","label":"First","aliases":["old","old"]},
            "two":{"id":"two","kind":"expense","label":"Second","aliases":["OLD"]},
            "child":{"id":"child","kind":"expense","label":"Child","parentId":"one","aliases":["child-old"]}
            }}}}
        """.trimIndent()).jsonObject)
        val allocation = document.expenseAllocationsBetween("2026-12-01", "2026-12-31").single()
        assertEquals("old", allocation.category)
        assertEquals("child-old", allocation.subcategory)
        assertEquals(700L, allocation.cents)
    }
}

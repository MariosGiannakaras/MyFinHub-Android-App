package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.runningBalanceAccountIds
import app.myfinhub.android.feature.activity.ledgerRowRunningBalance
import java.time.LocalDate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalRunningBalanceIndexTest {
    private val today = LocalDate.parse("2026-08-18")
    private val a = """{"id":"a","kind":"transfer","date":"2026-08-17","amount":5,
        "fromAccountId":"bank","toAccountId":"cash","legs":[{"accountId":"bank","amount":-5},{"accountId":"cash","amount":5}]}"""
    private val b = """{"id":"b","kind":"expense","date":"2026-08-17","amount":2.01,
        "accountId":"cash","legs":[{"accountId":"cash","amount":-2.01}]}"""
    private fun document(events: String, transactions: String = "", overrides: String = "",
        balances: String = """"cash":100,"bank":200""") =
        CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"},{"id":"bank","kind":"bank","name":"Bank"}],
          "snapshots":[{"date":"2026-08-16","balances":{$balances}}],"transactions":[$transactions]},
          "state":{"settings":{},"overrides":{$overrides},"events":[$events]}}
        """.trimIndent()).jsonObject)

    private fun rows(data: CanonicalFinanceDocument): List<ActivityItem> =
        projectCanonicalProduct(data,today).activityState.items

    @Test fun asyncVisibleLookupsKeepExactBalancesAndDoNotReusePreviousRevision() = runBlocking {
        val data = document("$b,$a")
        val activity = rows(data)
        val expected = CanonicalRunningBalanceIndex(data, activity)
        val source = AsyncCanonicalRunningBalances(data, activity, pendingChanges = false)
        val requests = List(12) { activity[it % activity.size] }
        val results = requests.map { item -> async { source.after(item) } }.awaitAll()
        assertEquals(requests.map(expected::after), results)
        assertTrue(source.after(activity.first().copy(pendingSync = true)).isEmpty())

        val changed = document(b)
        val changedRows = rows(changed)
        val fresh = AsyncCanonicalRunningBalances(changed, changedRows, pendingChanges = false)
        assertEquals(mapOf("cash" to 97.99), fresh.after(changedRows.single()))
        assertEquals(mapOf("cash" to 102.99), source.after(activity.single { it.id == "b" }))
        val blocked = AsyncCanonicalRunningBalances(data, activity, pendingChanges = true)
        assertTrue(blocked.after(activity.first()).isEmpty())
    }

    @Test fun exactAfterRowBalancesReconcileBothTransferLegsAndRecomputeAfterDeletion() {
        val data = document("$b,$a")
        val before = data.raw
        val rows = rows(data)
        val index = CanonicalRunningBalanceIndex(data,rows)
        assertEquals(mapOf("bank" to 195.0,"cash" to 105.0),index.after(rows.single { it.id=="a" }))
        assertEquals(mapOf("cash" to 102.99),index.after(rows.single { it.id=="b" }))
        assertEquals(before,data.raw)
        val removed = document(b)
        val changed = rows(removed)
        assertEquals(mapOf("cash" to 97.99),CanonicalRunningBalanceIndex(removed,changed).after(changed.single()))
    }

    @Test fun unfilteredTransferNeverSubstitutesAnotherLegWhenOneBalanceIsUnknown() {
        val data = document(a,balances=""""bank":200""")
        val activity = rows(data)
        val transfer = activity.single()
        val balances = CanonicalRunningBalanceIndex(data,activity).after(transfer)
        assertEquals(mapOf("bank" to 195.0),balances)
        assertEquals(setOf("cash","bank"),transfer.runningBalanceAccountIds())
        assertNull(transfer.ledgerRowRunningBalance(balances,null))
        assertNull(transfer.ledgerRowRunningBalance(balances,"cash"))
        assertEquals("bank" to 195.0,transfer.ledgerRowRunningBalance(balances,"bank"))
        assertNull(transfer.copy(pendingSync=true).ledgerRowRunningBalance(balances,"bank"))
        val expense = rows(document(b)).single()
        assertEquals("cash" to 97.99,expense.ledgerRowRunningBalance(mapOf("cash" to 97.99),null))
        assertNull(expense.ledgerRowRunningBalance(mapOf("cash" to Double.NaN),null))
    }

    @Test fun missingOpeningBalanceAndMovedLegacyOverrideDoNotInventIntermediateBalance() {
        val missing = document(b,balances=""""bank":200""")
        val missingRows = rows(missing)
        assertTrue(CanonicalRunningBalanceIndex(missing,missingRows).after(missingRows.single()).isEmpty())
        val old = """{"id":"legacy-a","type":"expense","date":"2026-08-17","amount":10,"accountId":"cash"}"""
        val moved = old.replace("2026-08-17","2026-08-18")
        val data = document(b,transactions=old,overrides=""""legacy-a":$moved""")
        val rows = rows(data)
        val index = CanonicalRunningBalanceIndex(data,rows)
        assertTrue(index.after(rows.single { it.id=="b" }).isEmpty())
        assertEquals(mapOf("cash" to 97.99),index.after(rows.single { it.id=="legacy-a" }))
    }

    @Test fun duplicateIdsAndPendingRevisionsAreNotCertifiedBalances() {
        val duplicate = document("$b,$b")
        val rows = rows(duplicate)
        val index = CanonicalRunningBalanceIndex(duplicate,rows)
        assertTrue(rows.all { index.after(it).isEmpty() })
        val data = document("$a,$b")
        val valid = rows(data)
        val pending = CanonicalRunningBalanceIndex(data,valid,pendingChanges=true)
        assertTrue(valid.all { pending.after(it).isEmpty() })
        val ready = CanonicalRunningBalanceIndex(data,valid)
        assertTrue(ready.after(valid.first().copy(pendingSync=true)).isEmpty())
    }

    @Test fun signedHistoricalAdjustmentUsesSameCashLegInLedgerAndRunningBalance() {
        val original = """{"id":"adjust","type":"adjustment","date":"2026-08-16","amount":10,"accountId":"cash"}"""
        val changed = original.replace("2026-08-16","2026-08-17").replace(":10,",":-5,")
        val data = document(b,transactions=original,overrides=""""adjust":$changed""")
        val rows = rows(data)
        val index = CanonicalRunningBalanceIndex(data,rows)
        assertEquals(mapOf("cash" to 85.0),index.after(rows.single { it.id=="adjust" }))
        assertEquals(mapOf("cash" to 82.99),index.after(rows.single { it.id=="b" }))
        val positive = original.replace("2026-08-16","2026-08-17").replace(":10,",":5,")
        val data2 = document(b,transactions=original,overrides=""""adjust":$positive""")
        val rows2 = rows(data2)
        assertEquals(mapOf("cash" to 95.0),CanonicalRunningBalanceIndex(data2,rows2).after(rows2.single { it.id=="adjust" }))
    }

    @Test fun creditLegsAreSignedLedgerAmountsNotCardDebtOrOperatingExpense() {
        val purchase = """{"id":"p","kind":"card_purchase","date":"2026-08-17","amount":10,
            "legs":[{"accountId":"credit-card","amount":-10}]}"""
        val payment = """{"id":"q","kind":"card_payment","date":"2026-08-17","amount":6.25,
            "fromAccountId":"bank","legs":[{"accountId":"bank","amount":-6.25},{"accountId":"credit-card","amount":6.25}]}"""
        val data = document("$payment,$purchase")
        val rows = rows(data)
        val index = CanonicalRunningBalanceIndex(data,rows)
        val p = rows.single { it.id=="p" }
        val q = rows.single { it.id=="q" }
        assertEquals(mapOf("credit-card" to -10.0),index.after(p))
        assertEquals(mapOf("bank" to 193.75,"credit-card" to -3.75),index.after(q))
        assertEquals(setOf("credit-card"),p.runningBalanceAccountIds())
        assertEquals(setOf("bank","credit-card"),q.runningBalanceAccountIds())
        assertEquals("credit-card" to -10.0,p.ledgerRowRunningBalance(index.after(p),null))
        assertNull(q.ledgerRowRunningBalance(index.after(q),null))
        assertEquals("bank" to 193.75,q.ledgerRowRunningBalance(index.after(q),"bank"))
    }
}

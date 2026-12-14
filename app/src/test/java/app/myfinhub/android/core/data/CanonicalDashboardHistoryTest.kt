package app.myfinhub.android.core.data

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CanonicalDashboardHistoryTest {
    @Test
    fun firstSnapshotReconstructsOpeningAndLaterSnapshotsResetSeries() {
        val data = fixture("""
         {"seed":{"accounts":[{"id":"cash","kind":"cash","cashRole":"daily"}],
           "snapshots":[
             {"date":"2026-09-03","balances":{"cash":100}},
             {"date":"2026-09-06","balances":{"cash":120}}
           ],"transactions":[]},
          "state":{"events":[
             {"id":"before","date":"2026-09-02","kind":"income","amount":10,"legs":[{"accountId":"cash","amount":10}]},
             {"id":"after","date":"2026-09-04","kind":"expense","amount":5,"legs":[{"accountId":"cash","amount":-5}]},
             {"id":"after-reset","date":"2026-09-07","kind":"income","amount":7,"legs":[{"accountId":"cash","amount":7}]}
          ]}}
        """)
        val actual = data.dashboardAccountHistory(listOf("cash"), LocalDate.of(2026,9,1), LocalDate.of(2026,9,7)).getValue("cash")
        assertEquals(listOf(100.0,110.0,110.0,105.0,105.0,125.0,132.0), actual)
        assertEquals(132.0, data.accountBalances("2026-09-07")["cash"] ?: 0.0, 0.001)
    }

    @Test
    fun snapshotBeforeWindowPreservesOpeningAndCustomTransfer() {
        val data = fixture("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","cashRole":"daily"},{"id":"bank","kind":"bank"}],
           "snapshots":[{"date":"2026-09-01","balances":{"cash":100,"bank":250}}],
           "transactions":[]},
           "state":{"customTransactions":[
             {"id":"tr","type":"transfer","date":"2026-09-03","amount":20,"fromAccountId":"cash","toAccountId":"bank"}
           ]}}
        """)
        val result = data.dashboardAccountHistory(listOf("cash","bank"),LocalDate.of(2026,9,4),LocalDate.of(2026,9,5))
        assertEquals(listOf(80.0,80.0),result.getValue("cash"))
        assertEquals(listOf(270.0,270.0),result.getValue("bank"))
    }

    @Test
    fun historyDatesAndThirtyDayDeltaMatchWebPeriodRules() {
        assertEquals(LocalDate.of(2026,9,23), dashboardHistoryStart(YearMonth.of(2026,10)))
        val data = fixture("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","cashRole":"daily"}],
          "snapshots":[{"date":"2026-09-01","balances":{"cash":50}}]},
          "state":{"events":[{"id":"gain","date":"2026-10-02","kind":"income","amount":25,
            "legs":[{"accountId":"cash","amount":25}]}]}}
        """)
        assertEquals(25.0,data.dashboardBalanceChange("cash",LocalDate.of(2026,10,14)),0.001)
    }

    @Test
    fun batchedThirtyDayChangesMatchIndividualHistoryAcrossAccountsAndReanchoring() {
        val data = fixture("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"},{"id":"save","kind":"savings"}],
            "snapshots":[{"date":"2026-09-01","balances":{"cash":100,"bank":250,"save":500}},
              {"date":"2026-09-20","balances":{"cash":120,"bank":300,"save":500}}]},
           "state":{"customTransactions":[
             {"id":"transfer","date":"2026-09-12","type":"transfer","fromAccountId":"bank","toAccountId":"cash","amount":7.25}],
             "events":[{"id":"saving","date":"2026-10-02","kind":"transfer","amount":10.25,
                "legs":[{"accountId":"cash","amount":-10.25},{"accountId":"save","amount":10.25}]},
               {"id":"future","date":"2026-10-15","kind":"income","amount":100,
                "legs":[{"accountId":"bank","amount":100}]}]}}
        """)
        val asOf = LocalDate.of(2026, 10, 14)
        val ids = listOf("cash", "bank", "save")
        val before = data.raw
        val changes = data.dashboardBalanceChanges(ids, asOf)
        assertEquals(ids.toSet(), changes.keys)
        for (id in ids) {
            val series = data.dashboardAccountHistory(listOf(id), asOf.minusDays(30), asOf).getValue(id)
            assertEquals(kotlin.math.round((series.last() - series.first()) * 100.0) / 100.0,
                changes.getValue(id), 0.0)
        }
        assertEquals(10.25, changes.getValue("save"), 0.0)
        assertEquals(emptyMap<String, Double>(), data.dashboardBalanceChanges(emptyList(), asOf))
        assertEquals(data.dashboardBalanceChanges(listOf("cash"), asOf, 1),
            data.dashboardBalanceChanges(listOf("cash", "cash"), asOf, 0))
        assertEquals(before, data.raw)
    }

    @Test
    fun historyDoesNotInventPartialTransferOrSameAccountMovement() {
        val data = fixture("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
           "snapshots":[{"date":"2026-09-01","balances":{"cash":100,"bank":250}}]},
           "state":{"customTransactions":[
             {"id":"partial","type":"transfer","date":"2026-09-03","fromAccountId":"cash","amount":20},
             {"id":"same","type":"transfer","date":"2026-09-04","fromAccountId":"cash","toAccountId":"cash","amount":50},
             {"id":"valid","type":"transfer","date":"2026-09-05","fromAccountId":"cash","toAccountId":"bank","amount":7.25}
           ]}}
        """)
        val history = data.dashboardAccountHistory(listOf("cash", "bank"),
            LocalDate.of(2026, 9, 2), LocalDate.of(2026, 9, 6))
        assertEquals(listOf(100.0, 100.0, 100.0, 92.75, 92.75), history.getValue("cash"))
        assertEquals(listOf(250.0, 250.0, 250.0, 257.25, 257.25), history.getValue("bank"))
        assertEquals(data.accountBalances("2026-09-06").getValue("cash"), history.getValue("cash").last(), 0.0)
    }

    @Test
    fun preparedBalanceReaderPreservesSnapshotTiesDeltasOrderAndIndependentResults() {
        val data = fixture("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
           "snapshots":[
             {"date":"2026-09-01","balances":{"cash":100,"bank":250,"credit-card":999}},
             {"date":"2026-09-01","balances":{"cash":900,"bank":800}},
             {"date":"2026-09-10","balances":{"cash":120,"bank":300}}
           ],
           "transactions":[
             {"id":"removed","type":"expense","date":"2026-09-02","accountId":"cash","amount":5},
             {"id":"edited","type":"income","date":"2026-09-03","accountId":"bank","amount":10}
           ]},"state":{
             "deleted":["removed"],
             "overrides":{
               "removed":{"id":"removed","type":"expense","date":"2026-09-02","accountId":"cash","amount":99},
               "edited":{"id":"edited","type":"income","date":"2026-09-03","accountId":"bank","amount":12}
             },
             "customTransactions":[{"id":"transfer","type":"transfer","date":"2026-09-04",
               "fromAccountId":"bank","toAccountId":"cash","amount":7.25}],
             "events":[{"id":"future","date":"2026-09-12","kind":"expense","amount":2,
               "legs":[{"accountId":"cash","amount":-2}]}]}}
        """)
        val original = data.raw
        val reader = data.prepareAccountBalanceReader()
        // Query out of order so an earlier lookup cannot inherit later changes.
        assertEquals(130.25, reader("2026-09-12").getValue("cash"), 0.0)
        assertEquals(0.0, reader("2026-08-31").getValue("cash"), 0.0)
        assertEquals(100.0, reader("2026-09-01").getValue("cash"), 0.0)
        assertEquals(112.25, reader("2026-09-04").getValue("cash"), 0.0)
        assertEquals(244.75, reader("2026-09-04").getValue("bank"), 0.0)
        assertEquals(132.25, reader("2026-09-10").getValue("cash"), 0.0)
        assertEquals(0.0, reader("2026-09-01").getValue("credit-card"), 0.0)
        val dates = listOf("2026-08-31", "2026-09-01", "2026-09-04", "2026-09-10", "2026-09-12")
        dates.forEach { assertEquals(data.accountBalances(it), reader(it)) }
        assertEquals(original, data.raw)
    }

    private fun fixture(raw: String): CanonicalFinanceDocument =
        CanonicalFinanceDocument(Json.parseToJsonElement(raw.trimIndent()).jsonObject)
}
